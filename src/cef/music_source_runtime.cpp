#include "music_source_runtime.hpp"
#include "extension_audio_cache.hpp"
#include "extension_crypto.hpp"
#include "extension_packages.hpp"
#include "extension_registry.hpp"
#include "extension_storage.hpp"
#include "extension_worker.hpp"
#include "../application/music_source_id.hpp"
#include <set>
#include <mutex>
#include <wincred.h>

namespace musxi::cef_adapter {
#ifdef MUSXI_MUSIC_SOURCE_TEST
ExtensionHttpResponse musicSourceFixtureTransport(const ExtensionHttpTarget&,std::span<const unsigned char>,ExtensionClock::time_point);
#endif
namespace {
using Json=nlohmann::json;
namespace fs=std::filesystem;
fs::path profile;
std::mutex credentialMutex;
constexpr auto rpcBudget=std::chrono::seconds(9);
constexpr size_t pageSize=50;

fs::path fromUtf8(const std::string& text) {return fs::path(std::u8string(text.begin(),text.end()));}
std::wstring wide(const std::string& text) {return fromUtf8(text).wstring();}

std::string connection(const std::string& id) {
    const auto digest=extension_crypto::sha256({reinterpret_cast<const unsigned char*>(id.data()),id.size()});
    return extension_crypto::hex(std::span{digest}.first<16>());
}

std::string platform(const Json& source) {
    const auto id=source.at("id").get<std::string>();
    return "ext:"+id+":"+connection(id);
}

std::string opaqueId(const std::string& publicId) {
    const auto source=externalMusicPlatform(publicId);
    if(source.empty() || source.size()==publicId.size())throw std::runtime_error("invalid_music_source_id");
    const auto bytes=publicId.substr(source.size()+1);
    std::string id;
    id.reserve(bytes.size()/2);
    constexpr std::string_view hex="0123456789abcdef";
    for(size_t i=0;i<bytes.size();i+=2)id+=static_cast<char>(hex.find(bytes[i])*16+hex.find(bytes[i+1]));
    if(id.find('\0')!=id.npos)throw std::runtime_error("invalid_music_source_id");
    return id;
}

std::string field(const Json& object,const char* name,size_t limit,bool required=false) {
    const auto value=object.value(name,std::string{});
    if((required && value.empty()) || value.size()>limit || value.find('\0')!=value.npos)
        throw std::runtime_error("invalid_music_source_result");
    return value;
}

bool has(const Json& source,std::string_view capability) {
    const auto& list=source.at("capabilities");
    return std::any_of(list.begin(),list.end(),[&](const Json& item){return item.get_ref<const std::string&>()==capability;});
}

Json row(const Json& item,const Json& source,bool track) {
    const auto id=field(item,"id",384,true);
    const auto namespaced=platform(source);
    Json result={{"id",namespaced+":"+extension_crypto::hex({reinterpret_cast<const unsigned char*>(id.data()),id.size()})},
        {"name",field(item,"name",512,true)},{"platform",namespaced},{"platformLabel",source.at("name")},
        {"cover",""},{"artist",track?field(item,"artist",512):std::string{}},{"album",track?field(item,"album",512):std::string{}}};
    if(track && item.contains("durationMs")){
        const auto& duration=item.at("durationMs");
        if(!duration.is_number_unsigned() || duration.get<uint64_t>()>24*60*60*1000)
            throw std::runtime_error("invalid_music_source_result");
        result["duration"]=duration.get<uint64_t>();
    }
    if(!track)result["editable"]=has(source,"playlistWrite") && item.value("editable",false);
    return result;
}

Json rows(const Json& result,const Json& source,bool tracks) {
    const auto& items=result.at("items");
    if(!items.is_array() || items.size()>pageSize)throw std::runtime_error("invalid_music_source_result");
    Json list=Json::array();
    std::set<std::string> ids;
    for(const auto& item:items){
        auto value=row(item,source,tracks);
        if(!ids.insert(value.at("id").get<std::string>()).second)throw std::runtime_error("invalid_music_source_result");
        list.push_back(std::move(value));
    }
    return list;
}

std::vector<unsigned char> readImage(const Json& descriptor) {
    const auto key=descriptor.at("key").get<std::string>();
    if(key.size()!=32 || key.find_first_not_of("0123456789abcdef")!=key.npos)
        throw std::runtime_error("invalid_music_source_image");
    const auto entry=fromUtf8(descriptor.at("entry").get<std::string>());
    if(entry.is_absolute() || entry.has_root_name())throw std::runtime_error("invalid_music_source_image");
    const auto path=profile/L"extension-packages/versions"/key/entry;
    extension_storage::PinnedDirectories pinned(path.parent_path());
    ExtensionHandle file;
    file.value=CreateFileW(path.c_str(),GENERIC_READ,FILE_SHARE_READ,nullptr,OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT|FILE_FLAG_SEQUENTIAL_SCAN,nullptr);
    extension_storage::verifyFile(file.value,false);
    LARGE_INTEGER size{};
    if(!GetFileSizeEx(file.value,&size) || size.QuadPart<sizeof(IMAGE_DOS_HEADER) || size.QuadPart>16*1024*1024 ||
       size.QuadPart!=descriptor.at("size").get<long long>())
        throw std::runtime_error("invalid_music_source_image");
    std::vector<unsigned char> image(static_cast<size_t>(size.QuadPart));
    DWORD count=0;
    if(!ReadFile(file.value,image.data(),static_cast<DWORD>(image.size()),&count,nullptr) || count!=image.size() ||
       extension_crypto::hex(extension_crypto::sha256(image))!=descriptor.at("sha256").get_ref<const std::string&>())
        throw std::runtime_error("invalid_music_source_image");
    IMAGE_DOS_HEADER dos{};
    std::memcpy(&dos,image.data(),sizeof(dos));
    if(dos.e_magic!=IMAGE_DOS_SIGNATURE || dos.e_lfanew<sizeof(dos) || static_cast<size_t>(dos.e_lfanew)>image.size() ||
       image.size()-static_cast<size_t>(dos.e_lfanew)<sizeof(IMAGE_NT_HEADERS64))
        throw std::runtime_error("invalid_music_source_image");
    IMAGE_NT_HEADERS64 nt{};
    std::memcpy(&nt,image.data()+dos.e_lfanew,sizeof(nt));
    if(nt.Signature!=IMAGE_NT_SIGNATURE || nt.FileHeader.Machine!=IMAGE_FILE_MACHINE_AMD64 ||
       !(nt.FileHeader.Characteristics&IMAGE_FILE_EXECUTABLE_IMAGE) || (nt.FileHeader.Characteristics&IMAGE_FILE_DLL) ||
       nt.FileHeader.SizeOfOptionalHeader<sizeof(nt.OptionalHeader) || nt.OptionalHeader.Magic!=IMAGE_NT_OPTIONAL_HDR64_MAGIC ||
       (nt.OptionalHeader.Subsystem!=IMAGE_SUBSYSTEM_WINDOWS_CUI && nt.OptionalHeader.Subsystem!=IMAGE_SUBSYSTEM_WINDOWS_GUI))
        throw std::runtime_error("invalid_music_source_image");
    return image;
}

std::shared_ptr<ExtensionBroker> brokerFor(const Json& descriptor) {
    ExtensionBroker::Policy policy;
    const auto id=descriptor.at("id").get<std::string>();
    std::string service="anonymous";
    const auto& operations=descriptor.at("operations");
    for(auto it=operations.begin();it!=operations.end();++it){
        const auto host=it->at("host").get<std::string>();
        ExtensionHttpOperation rule;
        rule.url=L"https://"+wide(host)+wide(it->at("path").get<std::string>());
        for(const auto& value:descriptor.at("apiHosts"))rule.redirectHosts.push_back(wide(value.get<std::string>()));
        rule.responseFields=it->value("responseFields",std::vector<std::string>{});
        rule.queryKeys=it->value("queryKeys",std::vector<std::string>{});
        rule.bodyKeys=it->value("bodyKeys",std::vector<std::string>{});
        rule.authenticated=it->value("authenticated",false);
        rule.publicOnly=rule.structured=true;
        if(rule.authenticated)service=host;
        policy.emplace(it.key(),std::move(rule));
    }
    return std::make_shared<ExtensionBroker>(ExtensionScope{id,connection(id),service},ExtensionCredentials(profile,id),std::move(policy)
#ifdef MUSXI_MUSIC_SOURCE_TEST
        ,musicSourceFixtureTransport,[](const std::wstring&,ExtensionClock::time_point){return std::vector<std::wstring>{L"93.184.216.34"};}
#endif
    );
}

std::shared_ptr<ExtensionWorker> workerFor(const Json& source) {
    const auto id=source.at("id").get<std::string>(),approval=source.at("approval").get<std::string>();
    if(auto worker=musicSourceWorker(id,approval))return worker;
    const auto descriptor=musicSourceDescriptor(id,approval);
    const auto image=readImage(descriptor);
    auto broker=brokerFor(descriptor);
    auto worker=std::make_shared<ExtensionWorker>(profile,broker->scope(),image,ExtensionWorkerOptions{},broker);
    if(bindMusicSourceWorker(id,approval,worker))return worker;
    if(auto existing=musicSourceWorker(id,approval))return existing;
    throw std::runtime_error("music_source_changed");
}

Json invoke(const Json& source,std::string_view method,const Json& params) {
    if(!has(source,method))throw std::runtime_error("music_source_capability");
    return workerFor(source)->request(method,params,rpcBudget);
}

Json allRows(const Json& source,bool tracks,const std::string& id={}) {
    const auto worker=workerFor(source);
    const auto deadline=ExtensionClock::now()+std::chrono::seconds(15);
    Json list=Json::array();
    std::set<std::string> ids;
    for(unsigned page=1;page<=20;++page){
        const auto remaining=std::chrono::duration_cast<std::chrono::milliseconds>(deadline-ExtensionClock::now());
        if(remaining.count()<=0)throw std::runtime_error("music_source_timeout");
        Json params={{"page",page},{"limit",pageSize}};
        if(tracks)params["collectionId"]=id;
        const auto reply=worker->request(tracks?"listTracks":"listCollections",params,
            (std::min)(remaining,std::chrono::duration_cast<std::chrono::milliseconds>(rpcBudget)));
        for(auto& item:rows(reply,source,tracks)){
            if(!ids.insert(item.at("id").get<std::string>()).second)throw std::runtime_error("invalid_music_source_result");
            list.push_back(std::move(item));
        }
        if(!reply.value("hasMore",false))return list;
    }
    throw std::runtime_error("music_source_page_limit");
}

Json run(const Json& request) {
    const auto op=request.at("op").get<std::string>();
    const auto enabled=enabledMusicSources();
    const auto id=request.value("id",std::string{});
    const auto key=externalMusicPlatform(id);
    const auto found=std::find_if(enabled.begin(),enabled.end(),[&](const Json& source){
        return op=="search" || op=="collections"?source.at("id")==id:platform(source)==key;
    });
    if(found==enabled.end())throw std::runtime_error("music_source_disabled");
    const auto& source=*found;
    if(op=="collections")return {{"playlists",allRows(source,false)},{"extensionId",id}};
    if(op=="search"){
        const auto page=request.at("page").get<int>();
        const auto query=field(request,"keywords",360,true);
        const auto reply=invoke(source,"search",{{"query",query},{"page",page},{"limit",pageSize}});
        return {{"tracks",rows(reply,source,true)},{"keywords",query},{"page",page},
            {"hasMore",reply.value("hasMore",false)},{"total",reply.value("total",0u)}};
    }
    if(op=="tracks")return {{"tracks",allRows(source,true,opaqueId(id))},{"playlist",{{"id",id},{"name",request.at("name")}}}};
    if(op=="lyrics"){
        if(!has(source,"lyrics"))return {{"text",""}};
        const auto reply=invoke(source,"lyrics",{{"id",opaqueId(id)}});
        return {{"text",field(reply,"text",128*1024)}};
    }
    if(op=="song_menu" || op=="favorite" || op=="add"){
        const auto worker=workerFor(source);
        const auto opaque=opaqueId(id);
        Json result={{"id",id},{"canFavorite",has(source,"favorites")},{"liked",false},{"playlists",Json::array()}};
        if(op=="favorite"){
            if(!has(source,"favorites"))throw std::runtime_error("music_source_capability");
            const auto liked=request.at("enabled").get<bool>();
            if(worker->request("setFavorite",{{"id",opaque},{"enabled",liked}},rpcBudget).at("liked")!=Json(liked))
                throw std::runtime_error("invalid_music_source_result");
            result["liked"]=liked;
        }else if(has(source,"favorites")){
            result["liked"]=worker->request("favoriteStatus",{{"id",opaque}},rpcBudget).at("liked").get<bool>();
        }
        if(op=="add"){
            const auto collection=request.at("playlistId").get<std::string>();
            if(!has(source,"playlistWrite") || externalMusicPlatform(collection)!=key)
                throw std::runtime_error("music_source_capability");
            if(worker->request("addToCollection",{{"id",opaque},{"collectionId",opaqueId(collection)}},rpcBudget).at("added")!=Json(true))
                throw std::runtime_error("invalid_music_source_result");
        }
        if(has(source,"playlistWrite")){
            for(const auto& item:rows(invoke(source,"listCollections",{{"page",1},{"limit",pageSize}}),source,false))
                if(item.value("editable",false))result["playlists"].push_back(item);
        }
        return result;
    }
    if(op=="audio" || op=="audio_prepare"){
#ifdef MUSXI_ENABLE_FFMPEG
        const auto worker=workerFor(source);
        const auto audio=worker->request("resolveAudio",{{"id",opaqueId(id)}},rpcBudget);
        if(worker->stopped())throw std::runtime_error("music_source_changed");
        auto broker=brokerFor({{"id",source.at("id")},{"operations",Json::object()}});
        std::vector<std::wstring> hosts;
        for(const auto& host:source.at("audioHosts"))hosts.push_back(wide(host.get<std::string>()));
        auto local=cacheExtensionAudio(profile,*broker,wide(field(audio,"url",2048,true)),
            audio.value("headers",Json::object()),hosts,worker->cancellation(),std::chrono::seconds(op=="audio"?60:12));
        if(worker->stopped()){
            std::error_code ec;fs::remove(local,ec);
            throw std::runtime_error("music_source_changed");
        }
        const auto path=local.u8string();
        Json result={{"path",std::string(path.begin(),path.end())},{"track",request.at("track")}};
        return op=="audio"?result:Json{{"status","ready"},{"data",std::move(result)}};
#else
        throw std::runtime_error("music_source_audio_unavailable");
#endif
    }
    throw std::runtime_error("music_source_method");
}
}

void initMusicSourceRuntime(const fs::path& path) {profile=path;}
LibraryReply musicSourceRequest(const std::string& params) {
    try {return {0,{},run(Json::parse(params)).dump()};}
    catch(const std::exception& error){
        if(std::string_view(error.what())=="extension_worker_circuit_open")
            return {503,"外置音源已暂停，请在扩展页重试",{}};
        return {503,"外置音源请求失败，请检查扩展状态",{}};
    }
}

LibraryReply configureMusicSource(const std::string& params,void* owner) {
    try {
        const auto data=Json::parse(params);
        if(!data.is_object() || data.size()!=2)return {400,"无效音源凭据参数",{}};
        const auto id=field(data,"id",95,true),approval=field(data,"approval",64,true);
        const auto find=[&] {
            for(const auto& source:enabledMusicSources())
                if(source.at("id")==id && source.at("approval")==approval && source.contains("authHost"))return source;
            return Json{};
        };
        const auto source=find();
        if(source.is_null())return {409,"请先启用当前版本的音源",{}};
        const auto service=source.at("authHost").get<std::string>();
        const auto target=wide(service);
        const auto message=L"请输入访问 "+target+L" 的 Bearer 令牌。播放器只会向此主机发送令牌。";
        CREDUI_INFOW prompt{sizeof(prompt),static_cast<HWND>(owner),message.c_str(),L"配置外置音源凭据",nullptr};
        struct Password {
            std::array<wchar_t,CREDUI_MAX_PASSWORD_LENGTH+1> value{};
            ~Password(){SecureZeroMemory(value.data(),sizeof(value));}
        } password;
        wchar_t user[CREDUI_MAX_USERNAME_LENGTH+1]=L"Bearer token";
        BOOL save=FALSE;
        const auto result=CredUIPromptForCredentialsW(&prompt,target.c_str(),nullptr,0,user,static_cast<ULONG>(std::size(user)),
            password.value.data(),static_cast<ULONG>(password.value.size()),&save,
            CREDUI_FLAGS_GENERIC_CREDENTIALS|CREDUI_FLAGS_DO_NOT_PERSIST|CREDUI_FLAGS_ALWAYS_SHOW_UI|
            CREDUI_FLAGS_KEEP_USERNAME|CREDUI_FLAGS_EXCLUDE_CERTIFICATES);
        if(result==ERROR_CANCELLED)return {0,{},"null"};
        if(result!=NO_ERROR)return {503,"无法打开音源凭据窗口",{}};
        std::wstring_view raw(password.value.data());
        if(raw.empty() || !std::ranges::all_of(raw,[](wchar_t c){return c>32 && c<127;}))
            return {400,"请输入有效的 Bearer 令牌",{}};
        std::vector<unsigned char> bytes;
        bytes.reserve(raw.size());
        for(const auto character:raw)bytes.push_back(static_cast<unsigned char>(character));
        ExtensionSecret secret(std::move(bytes));
        std::lock_guard lock(credentialMutex);
        if(find()!=source)return {409,"音源已变更，请重新确认",{}};
        ExtensionCredentials(profile,id).store({id,connection(id),service},secret.bytes());
        return {0,{},"true"};
    }catch(const std::exception&){return {503,"无法保存音源凭据",{} };}
}

void eraseMusicSourceCredentials(const std::string& id) {
    std::lock_guard lock(credentialMutex);
    if(fs::exists(profile/L"extension-credentials"/id))ExtensionCredentials(profile,id).eraseExtension();
}
}
