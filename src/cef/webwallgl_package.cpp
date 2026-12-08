#include "webwallgl_package.hpp"
#include "extension_child.hpp"
#include "extension_crypto.hpp"
#include "../updates/updates.hpp"
#include <objbase.h>
#include <regex>
#include <set>

namespace musxi::cef_adapter {
namespace {
namespace fs=std::filesystem;
using Json=nlohmann::json;
constexpr char packageId[]="com.github.miloscovo.webwallgl";
constexpr const char* assets[]={"player.html","renderer.js","renderer.css"};
constexpr size_t maxFile=16*1024*1024;
constexpr size_t maxRegistry=1024*1024;
constexpr char storageError[]="package_or_storage_error";

void require(bool valid,const char* error="invalid_package") {
    if(!valid)throw std::runtime_error(error);
}

// Open the entry itself and pin directories while accessing their children.
DWORD openPlain(ExtensionHandle& handle,const fs::path& path,DWORD access,DWORD sharing,
                bool allowMissing=false) {
    handle.value=CreateFileW(path.c_str(),access,sharing,nullptr,OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT|FILE_FLAG_BACKUP_SEMANTICS,nullptr);
    if(handle.value==INVALID_HANDLE_VALUE) {
        const auto error=GetLastError();
        if(allowMissing && (error==ERROR_FILE_NOT_FOUND || error==ERROR_PATH_NOT_FOUND))return INVALID_FILE_ATTRIBUTES;
        throw std::runtime_error(storageError);
    }
    BY_HANDLE_FILE_INFORMATION info{};
    require(GetFileInformationByHandle(handle.value,&info)!=0,storageError);
    require(!(info.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT),"storage_conflict");
    return info.dwFileAttributes;
}

void openDirectory(ExtensionHandle& handle,const fs::path& path) {
    const auto attributes=openPlain(handle,path,FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE);
    require(attributes&FILE_ATTRIBUTE_DIRECTORY,"storage_conflict");
}

std::vector<unsigned char> readFile(HANDLE file,size_t limit,const char* error) {
    LARGE_INTEGER size{};
    require(GetFileSizeEx(file,&size)!=0,storageError);
    require(size.QuadPart>=0 && static_cast<unsigned long long>(size.QuadPart)<=limit,error);
    std::vector<unsigned char> bytes(static_cast<size_t>(size.QuadPart));
    DWORD read=0;
    if(!bytes.empty())
        require(ReadFile(file,bytes.data(),static_cast<DWORD>(bytes.size()),&read,nullptr) && read==bytes.size(),storageError);
    return bytes;
}

std::vector<unsigned char> readFile(const fs::path& path,size_t limit,const char* error) {
    ExtensionHandle handle;
    require(!(openPlain(handle,path,GENERIC_READ,FILE_SHARE_READ)&FILE_ATTRIBUTE_DIRECTORY),storageError);
    return readFile(handle.value,limit,error);
}

Json strictJson(const std::vector<unsigned char>& bytes) {
    require(bytes.size()<3 || bytes[0]!=0xef || bytes[1]!=0xbb || bytes[2]!=0xbf,storageError);
    std::vector<std::set<std::string>> keys;
    const auto parsed=Json::parse(bytes,[&](int,Json::parse_event_t event,Json& value) {
        switch(event) {
        case Json::parse_event_t::object_start: keys.emplace_back();break;
        case Json::parse_event_t::key: require(keys.back().insert(value.get<std::string>()).second);break;
        case Json::parse_event_t::object_end: keys.pop_back();break;
        default: break;
        }
        return true;
    },false);
    require(!parsed.is_discarded(),storageError);
    return parsed;
}

bool lowerHex(std::string_view value,size_t length) {
    return value.size()==length && value.find_first_not_of("0123456789abcdef")==value.npos;
}

const std::string& stringField(const Json& item,const char* key,const char* error="invalid_package") {
    require(item.contains(key) && item.at(key).is_string(),error);
    return item.at(key).get_ref<const std::string&>();
}

bool validPackageId(const std::string& id) {
    static const std::regex pattern(R"([a-z][a-z0-9-]{0,31}(\.[a-z][a-z0-9-]{0,31})+)");
    return id.size()<=95 && !id.starts_with("musxi.") && std::regex_match(id,pattern);
}

fs::path versionPath(const fs::path& versions,const Json& item) {
    const auto& key=stringField(item,"key","package_not_found");
    require(lowerHex(key,32),"package_not_found");
    return versions/key;
}

Json readRegistry(const fs::path& root,const fs::path& versions) {
    ExtensionHandle file;
    const auto attributes=openPlain(file,root/L"registry.json",GENERIC_READ,FILE_SHARE_READ,true);
    if(attributes==INVALID_FILE_ATTRIBUTES)return Json::object();
    require(!(attributes&FILE_ATTRIBUTE_DIRECTORY),storageError);
    auto registry=strictJson(readFile(file.value,maxRegistry,"storage_conflict"));
    require(registry.is_object() && registry.size()<=128,"storage_conflict");
    for(const auto& [id,record]:registry.items()) {
        require(validPackageId(id),"invalid_extension_id");
        require(record.contains("active") && record.at("active").is_object(),"storage_conflict");
        for(const auto* slot:{"active","previous"}) {
            if(!record.contains(slot) || record.at(slot).is_null())continue;
            const auto& item=record.at(slot);
            require(item.contains("id") && item.at("id")==id,"storage_conflict");
            ExtensionHandle directory;
            openPlain(directory,versionPath(versions,item),FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE,true);
        }
    }
    return registry;
}

bool validName(std::string_view name) {
    static constexpr std::pair<char32_t,char32_t> nonPrintable[]={
#include "webwallgl_nonprintable.inc"
    };
    const auto start=name.find_first_not_of(' ');
    if(start==name.npos)return false;
    name=name.substr(start,name.find_last_not_of(' ')-start+1);
    if(name.size()>400)return false;
    wchar_t wide[200];
    const int size=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,name.data(),static_cast<int>(name.size()),wide,200);
    if(size<=0)return false;
    int count=0;
    for(int i=0;i<size;++i) {
        char32_t cp=wide[i];
        if(cp>=0xd800 && cp<=0xdbff) {
            if(i+1==size)return false;
            cp=0x10000+((cp-0xd800)<<10)+(wide[++i]-0xdc00);
        }
        const auto found=std::lower_bound(std::begin(nonPrintable),std::end(nonPrintable),cp,
            [](const auto& range,char32_t cp){return range.second<cp;});
        if((found!=std::end(nonPrintable) && found->first<=cp) || ++count>100)return false;
    }
    return true;
}

std::string lowerAscii(std::string text) {
    for(auto& ch:text)if(ch>='A' && ch<='Z')ch=static_cast<char>(ch-'A'+'a');
    return text;
}

bool reservedName(std::string_view stem) {
    return stem=="con" || stem=="prn" || stem=="aux" || stem=="nul"
        || (stem.size()==4 && (stem.starts_with("com") || stem.starts_with("lpt")) && stem[3]>='0' && stem[3]<='9');
}

bool validPath(std::string_view folded) {
    constexpr std::string_view first="abcdefghijklmnopqrstuvwxyz0123456789_";
    constexpr std::string_view all="abcdefghijklmnopqrstuvwxyz0123456789_.-";
    if(folded.size()>120)return false;
    for(size_t start=0;;) {
        const auto end=folded.find('/',start);
        const auto part=folded.substr(start,end-start);
        if(part.empty() || part.size()>64 || first.find(part.front())==first.npos
            || part.back()=='.' || part.find_first_not_of(all)!=part.npos
            || reservedName(part.substr(0,part.find('.'))))return false;
        if(end==folded.npos)return true;
        start=end+1;
    }
}

bool versionBounds(const std::string& version) {
    if(version.empty() || version.size()>64 || version.front()=='v')return false;
    const auto core=std::string_view(version).substr(0,version.find_first_of("-+"));
    size_t digits=0;
    for(const auto ch:core) {
        if(ch=='.')digits=0;
        else if(++digits>9)return false;
    }
    return true;
}

int versionOrder(const std::string& version,const std::string& other) {
    require(versionBounds(version) && versionBounds(other));
    const auto order=updates::compareVersions(version,other);
    require(order.has_value());
    return *order;
}

Json checkedPackage(const fs::path& directory,const std::string& hostVersion,std::string_view publicPoint) {
    ExtensionHandle version;
    openDirectory(version,directory);
    const auto raw=readFile(directory/L"manifest.json",64*1024,"invalid_signature");
    const auto signature=readFile(directory/L"manifest.sig",64,"invalid_signature");
    extension_crypto::verifyP256(extension_crypto::sha256(raw),signature,publicPoint);
    const auto manifest=strictJson(raw);
    require(manifest.contains("schemaVersion") && manifest.at("schemaVersion").is_number_integer()
        && manifest.at("schemaVersion")==1);
    require(stringField(manifest,"id")==packageId,"invalid_wallpaper_package");
    const auto& versionName=stringField(manifest,"version");
    versionOrder(versionName,"0.0.0");
    require(versionOrder(stringField(manifest,"minHostVersion"),hostVersion)<=0,"requires_newer_host");
    require(validName(stringField(manifest,"name")));
    require(manifest.at("permissions")==Json::array({"wallpaper.directory.read"}),"invalid_wallpaper_package");
    const auto& points=manifest.at("points");
    require(points==Json::array({Json{{"type","Wallpaper"},{"version",1},{"entry","player.html"}}})
        && points[0].at("version").is_number_integer(),"invalid_wallpaper_package");

    const auto& files=manifest.at("files");
    require(files.is_array() && !files.empty() && files.size()<512);
    std::map<std::string,const Json*> declared;
    size_t total=0;
    for(const auto& item:files) {
        const auto path=lowerAscii(stringField(item,"path"));
        require(validPath(path) && path!="manifest.json" && path!="manifest.sig" && declared.emplace(path,&item).second);
        const auto& size=item.at("size");
        require(size.is_number_integer() && (size.is_number_unsigned() || size.get<int64_t>()>=0)
            && size.get<uint64_t>()<=maxFile && lowerHex(stringField(item,"sha256"),64));
        total+=size.get<size_t>();
    }
    require(total<=64*1024*1024,"package_too_large");

    Json hashes=Json::object();
    for(const auto* name:assets) {
        const auto found=declared.find(name);
        require(found!=declared.end(),"invalid_wallpaper_package");
        const auto& item=*found->second;
        require(item.at("path")==name,"digest_mismatch");
        const auto size=item.at("size").get<size_t>();
        const auto bytes=readFile(directory/name,size,"digest_mismatch");
        const auto hash=extension_crypto::hex(extension_crypto::sha256(bytes));
        require(bytes.size()==size && item.at("sha256")==hash,"digest_mismatch");
        hashes[name]=hash;
    }
    const auto path=directory.u8string();
    return {{"path",std::string(path.begin(),path.end())},{"version",versionName},{"hashes",std::move(hashes)}};
}

void writeRegistry(const fs::path& registry,const Json& value) {
    const auto bytes=value.dump();
    GUID guid{};
    wchar_t text[40]{};
    require(SUCCEEDED(CoCreateGuid(&guid)) && StringFromGUID2(guid,text,40)!=0,storageError);
    const auto temp=registry.parent_path()/(std::wstring(text)+L".tmp");
    ExtensionHandle file;
    file.value=CreateFileW(temp.c_str(),GENERIC_WRITE,0,nullptr,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,nullptr);
    require(file.value!=INVALID_HANDLE_VALUE,storageError);
    DWORD written=0;
    const bool saved=WriteFile(file.value,bytes.data(),static_cast<DWORD>(bytes.size()),&written,nullptr)
        && written==bytes.size() && FlushFileBuffers(file.value);
    file.reset();
    if(saved && MoveFileExW(temp.c_str(),registry.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH))return;
    DeleteFileW(temp.c_str());
    throw std::runtime_error(storageError);
}

void removeVersionTree(const fs::path& path) {
    ExtensionHandle directory;
    openDirectory(directory,path);
    for(const auto& entry:fs::directory_iterator(path)) {
        const auto& child=entry.path();
        const auto attributes=GetFileAttributesW(child.c_str());
        require(attributes!=INVALID_FILE_ATTRIBUTES,storageError);
        if(!(attributes&FILE_ATTRIBUTE_DIRECTORY))require(DeleteFileW(child.c_str())!=0,storageError);
        else if(attributes&FILE_ATTRIBUTE_REPARSE_POINT)require(RemoveDirectoryW(child.c_str())!=0,storageError);
        else removeVersionTree(child);
    }
    directory.reset();
    require(RemoveDirectoryW(path.c_str())!=0,storageError);
}

void collectVersions(const fs::path& versions,const Json& registry) {
    std::set<std::string> keep;
    for(const auto& record:registry)
        for(const auto& item:record)keep.insert(item.at("key").get<std::string>());
    for(const auto& entry:fs::directory_iterator(versions)) {
        const auto key=entry.path().filename().u8string();
        const std::string keyBytes(key.begin(),key.end());
        if(lowerHex(keyBytes,32) && !keep.contains(keyBytes))removeVersionTree(entry.path());
    }
}
}

Json selectWebWallglPackage(const fs::path& root,const std::string& hostVersion,std::string_view publicPoint) {
    ExtensionHandle directory,staging,versionDirectory;
    const auto attributes=openPlain(directory,root,FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE,true);
    if(attributes==INVALID_FILE_ATTRIBUTES || !(attributes&FILE_ATTRIBUTE_DIRECTORY))return nullptr;
    openPlain(staging,root/L"staging",FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE,true);
    const auto versions=root/L"versions";
    openPlain(versionDirectory,versions,FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE,true);
    auto registry=readRegistry(root,versions);
    if(!registry.contains(packageId))return nullptr;
    auto& record=registry.at(packageId);
    for(const auto* slot:{"active","previous"}) {
        if(!record.contains(slot) || record.at(slot).is_null())continue;
        Json result;
        try {
            result=checkedPackage(versionPath(versions,record.at(slot)),hostVersion,publicPoint);
        } catch(const std::runtime_error&) {
            continue;
        } catch(const Json::exception&) {
            continue;
        }
        const bool rolledBack=std::string_view(slot)=="previous";
        if(rolledBack) {
            record=Json{{"active",record.at("previous")}};
            writeRegistry(root/L"registry.json",registry);
            collectVersions(versions,registry);
        }
        result["rolledBack"]=rolledBack;
        return result;
    }
    throw std::runtime_error("invalid_wallpaper_package");
}
}
