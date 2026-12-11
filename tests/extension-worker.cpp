#include <winsock2.h>
#include "../src/cef/extension_worker.hpp"
#include "../src/cef/extension_storage.hpp"
#include "../src/cef/extension_registry.hpp"
#ifdef MUSXI_ENABLE_FFMPEG
#include "../src/cef/extension_audio_cache.hpp"
#endif
#include <future>
#include <fstream>
#include <iostream>
#include <optional>
#include <thread>

namespace musxi::cef_adapter {
namespace { nlohmann::json fixtureMusicSources=nlohmann::json::array(); }
nlohmann::json installedMusicSources(bool) {return fixtureMusicSources;}
musxi::LibraryReply accessWallpaperExtension(std::optional<bool>,ExtensionState& state) {
    state={0, {{"source","official"}}};
    return {0,{},{}};
}
}

namespace {
using namespace musxi::cef_adapter;
using namespace std::chrono_literals;
namespace fs=std::filesystem;
using Json=nlohmann::json;
const ExtensionScope scope{"org.musxi.worker-fixture","connection-a","service-a"};
const std::string secret="temporary-broker-secret";

void check(bool value,const char* message){if(!value)throw std::runtime_error(message);}
template<class Action> void rejected(Action action,std::string_view expected){
    try {action();}
    catch(const std::exception& e){if(expected==e.what())return;throw;}
    throw std::runtime_error("operation unexpectedly succeeded");
}

struct Profile {
    fs::path path=fs::temp_directory_path()/(L"Musxi.WorkerTest."+extension_storage::uniqueName());
    Profile(){fs::create_directory(path);}
    ~Profile(){std::error_code ec;fs::remove_all(path,ec);}
};

struct Listener {
    SOCKET handle=INVALID_SOCKET;
    unsigned short port=0;
    Listener(){
        WSADATA wsa{};
        check(WSAStartup(MAKEWORD(2,2),&wsa)==0,"winsock");
        handle=socket(AF_INET,SOCK_STREAM,IPPROTO_TCP);
        sockaddr_in address{};
        address.sin_family=AF_INET;
        address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
        check(handle!=INVALID_SOCKET && bind(handle,reinterpret_cast<sockaddr*>(&address),sizeof(address))==0 &&
              listen(handle,4)==0,"listen");
        int size=sizeof(address);
        check(getsockname(handle,reinterpret_cast<sockaddr*>(&address),&size)==0,"socket address");
        port=ntohs(address.sin_port);
    }
    ~Listener(){closesocket(handle);WSACleanup();}
};

std::string readSecret(const ExtensionCredentials& store,const ExtensionScope& binding){
    const auto opened=store.load(binding);
    return {opened.bytes().begin(),opened.bytes().end()};
}

void credentials(const ExtensionCredentials& store,const fs::path& root,const fs::path& original){
    check(readSecret(store,scope)==secret,"DPAPI same scope");
    for(const auto& other:{ExtensionScope{"org.musxi.other",scope.connectionId,scope.service},
                           ExtensionScope{scope.extensionId,"connection-b",scope.service},
                           ExtensionScope{scope.extensionId,scope.connectionId,"service-b"}}){
        const std::vector<unsigned char> replacement{1,2,3};
        store.store(other,replacement);
        fs::path target;
        for(const auto& entry:fs::directory_iterator(root)){
            if(entry.path()==original)continue;
            check(target.empty(),"ambiguous test credential");
            target=entry.path();
        }
        fs::copy_file(original,target,fs::copy_options::overwrite_existing);
        rejected([&]{store.load(other);},"extension_credential_decrypt");
        fs::remove(target);
    }
    auto parked=root;
    parked+=L".parked";
    fs::rename(root,parked);
    const auto link=CreateSymbolicLinkW(root.c_str(),parked.c_str(),
        SYMBOLIC_LINK_FLAG_DIRECTORY|SYMBOLIC_LINK_FLAG_ALLOW_UNPRIVILEGED_CREATE);
    if(link){
        rejected([&]{store.load(scope);},"extension_storage_unavailable");
        RemoveDirectoryW(root.c_str());
    }
    fs::rename(parked,root);
    check(readSecret(store,scope)==secret,"DPAPI restored scope");
}

void brokerPolicy(const ExtensionCredentials& store){
    const auto deadline=ExtensionClock::now()+10s;
    unsigned calls=0;
    const ExtensionBroker policy(scope,store,{
        {"check",{L"https://api.example.test/first",{L"files.example.test"},{"public","echo"},true}},
        {"insecure",{L"http://api.example.test/first",{}, {},false}},
        {"wrong-host",{L"https://api.example.test/blocked",{}, {},true}},
        {"loop",{L"https://api.example.test/loop",{}, {},false}},
        {"large",{L"https://api.example.test/large",{}, {},false}},
        {"downgrade",{L"https://api.example.test/downgrade",{}, {},false}},
    },[&](const auto& target,std::span<const unsigned char> credential,auto){
        ++calls;
        if(target.path==L"/blocked")return ExtensionHttpResponse{302,L"https://wrong.example.test/other",{}};
        if(target.path==L"/loop")return ExtensionHttpResponse{307,L"/loop",{}};
        if(target.path==L"/large")return ExtensionHttpResponse{200,{},std::string(ExtensionBroker::BodyLimit+1,'x')};
        if(target.path==L"/downgrade")return ExtensionHttpResponse{302,L"http://api.example.test/",{}};
        if(target.path==L"/first"){
            check(std::string(credential.begin(),credential.end())==secret,"missing bound authorization");
            return ExtensionHttpResponse{302,L"https://files.example.test/second",{}};
        }
        if(target.path==L"/second"){
            check(credential.empty(),"credential leaked to redirect");
            return ExtensionHttpResponse{302,L"https://api.example.test/third",{}};
        }
        check(target.path==L"/third" && credential.empty(),"credential restored after cross-host redirect");
        return ExtensionHttpResponse{200,{},Json{{"public",true},{"private","restricted"},{"echo",secret}}.dump()};
    });
    rejected([&]{policy.request("unknown",deadline);},"extension_http_denied");
    rejected([&]{policy.request("insecure",deadline);},"extension_http_denied");
    check(calls==0,"unauthorized requests reached transport");
    check(policy.request("check",deadline)==Json{{"public",true}} && calls==3,"HTTPS response projection");
    rejected([&]{policy.request("wrong-host",deadline);},"extension_http_denied");
    rejected([&]{policy.request("downgrade",deadline);},"extension_http_denied");
    check(calls==5,"unauthorized redirect reached transport");
    rejected([&]{policy.request("loop",deadline);},"extension_http_redirect_limit");
    check(calls==11,"redirect hop limit");
    rejected([&]{policy.request("large",deadline);},"extension_http_response_limit");
    rejected([&]{policy.request("check",ExtensionClock::now());},"extension_http_timeout");
}

void publicBrokerPolicy(const ExtensionCredentials& store) {
    const ExtensionScope binding{scope.extensionId,scope.connectionId,"api.example.test"};
    store.store(binding,std::span(reinterpret_cast<const unsigned char*>(secret.data()),secret.size()));
    unsigned hops=0;
    ExtensionBroker::Policy rules{
        {"search",{L"https://api.example.test/search",{L"files.example.test"},{"tracks","echo"},true,
            {"cursor"},{},true,true}},
        {"private",{L"https://private.example.test/search",{},{"tracks"},false,{"cursor"},{},true,true}}
    };
    const ExtensionBroker broker(binding,store,std::move(rules),[&](const auto& target,auto bearer,auto){
        ++hops;
        check(target.address==L"1.1.1.1","extended broker passed a pinned address");
        if(target.host==L"api.example.test"){
            check(target.path==L"/search?cursor=a%26b%3Dc%2F%2B","only encoded cursor values reach endpoint");
            check(std::string(bearer.begin(),bearer.end())==secret,"scoped token missing");
            return ExtensionHttpResponse{302,L"https://files.example.test/result",{}};
        }
        check(bearer.empty(),"credential crossed API hosts");
        return ExtensionHttpResponse{200,{},Json{{"tracks",Json::array({Json{{"id","fixture"}}})},
            {"echo",{{"secret",secret}}},{"other","excluded"}}.dump()};
    },[](const auto& host,auto){
        return host==L"private.example.test"?std::vector<std::wstring>{L"1.1.1.1",L"127.0.0.1"}:
            std::vector<std::wstring>{L"1.1.1.1"};
    });
    const auto deadline=ExtensionClock::now()+3s;
    rejected([&]{broker.request("private",deadline);},"extension_http_denied");
    rejected([&]{broker.request("search",{{"query",{{"unexpected","value"}}}},deadline);},"extension_http_denied");
    check(hops==0,"unapproved address or argument reached transport");
    check(broker.request("search",{{"query",{{"cursor","a&b=c/+"}}}},deadline)==
        Json{{"tracks",Json::array({Json{{"id","fixture"}}})}} && hops==2,"structured response filtered");
    store.erase(binding);
    store.erase(binding);
    rejected([&]{store.load(binding);},"extension_storage_unavailable");
    check(readSecret(store,scope)==secret,"credential removal preserves unrelated scopes");

    const std::vector<std::wstring> audioHosts{L"audio.example.test",L"files.example.test"};
    const ExtensionBroker audio(scope,store,{},[&](const auto& target,auto bearer,auto){
        check(bearer.empty(),"audio request received credentials");
        if(target.host==audioHosts.front()){
            check(target.referer==L"https://audio.example.test/list" && target.userAgent==L"Fixture","safe audio headers missing");
            return ExtensionHttpResponse{302,L"https://files.example.test/media",{}};
        }
        check(target.referer.empty() && target.userAgent.empty(),"redirect copied audio headers across hosts");
        return ExtensionHttpResponse{200,{},"synthetic audio bytes"};
    });
    std::string bytes;
    const auto sink=[&](std::span<const char> chunk){bytes.append(chunk.data(),chunk.size());};
    rejected([&]{audio.downloadAudio(L"file:///host.dat",Json::object(),audioHosts,sink,deadline);},"extension_http_denied");
    rejected([&]{audio.downloadAudio(L"https://audio.example.test/media",{{"Authorization","not allowed"}},
        audioHosts,sink,deadline);},"extension_http_denied");
    audio.downloadAudio(L"https://audio.example.test/media",{{"Referer","https://audio.example.test/list"},{"User-Agent","Fixture"}},
        audioHosts,sink,deadline);
    check(bytes=="synthetic audio bytes","download returned wrong bytes");
}

#ifdef MUSXI_ENABLE_FFMPEG
void audioCachePolicy(const ExtensionCredentials& store) {
    std::string wav="RIFF";
    const auto appendLE=[&](unsigned n,unsigned bytes){
        for(unsigned i=0;i<bytes;i++)wav.push_back(static_cast<char>(n>>(8*i)));
    };
    constexpr unsigned samples=2400;
    appendLE(samples*2+36,4);wav+="WAVEfmt ";
    appendLE(16,4);appendLE(1,2);appendLE(1,2);appendLE(48000,4);
    appendLE(96000,4);appendLE(2,2);appendLE(16,2);wav+="data";appendLE(samples*2,4);
    wav.append(samples*2,'\0');
    const ExtensionBroker broker(scope,store,{},[&](const auto& target,auto,auto){
        return ExtensionHttpResponse{200,{},target.path==L"/fixture"?wav:"#EXTM3U\nfile:///secret.wav\n"};
    });
    const std::vector<std::wstring> hosts{L"audio.example.test"};
    std::atomic_bool cancelled=false;
    const auto cache=cacheExtensionAudio(store.profile(),broker,L"https://audio.example.test/fixture",Json::object(),hosts,cancelled);
    check(cache.extension()==L".audio" && fs::file_size(cache)==wav.size(),"verified audio cache was not published");
    bool invalid=false;
    try{cacheExtensionAudio(store.profile(),broker,L"https://audio.example.test/playlist",Json::object(),hosts,cancelled);}
    catch(const std::exception&){invalid=true;}
    check(invalid,"playlist accepted as audio");
    check(std::distance(fs::directory_iterator(cache.parent_path()),fs::directory_iterator{})==1,"partial audio was retained");
    cancelled=true;
    rejected([&]{cacheExtensionAudio(store.profile(),broker,L"https://audio.example.test/fixture",Json::object(),hosts,cancelled);},
        "extension_audio_cancelled");
}
#endif

void worker(const fs::path& profile,std::span<const unsigned char> image,const ExtensionCredentials& store,
    const fs::path& marker,const fs::path& ciphertext) {
    const auto broker=std::make_shared<ExtensionBroker>(scope,store,
        ExtensionBroker::Policy{{"profile",{L"https://api.example.test/test",{},{"public"},true}},
                                {"slow",{L"https://api.example.test/slow",{},{"public"},true}}},
        [&](const auto& target,auto token,auto end){
            check(std::string(token.begin(),token.end())==secret,"worker broker missing credentials");
            if(target.path==L"/slow")std::this_thread::sleep_until(end+30ms);
            return ExtensionHttpResponse{200,{},R"({"public":true,"private":"omitted"})"};
        });
    ExtensionWorker session(profile,scope,image,{400ms,5s},broker);
    const auto first=session.request("info",{},3s);
    const auto second=session.request("info",{},3s);
    check(first.at("pid")==second.at("pid") && first.at("id").get<uint64_t>()<second.at("id").get<uint64_t>(),"reused LPAC PID and monotonic IDs");
    check(session.request("large",std::string(60*1024,'x'),3s).get<std::string>().size()==256*1024,"framed large JSON");
    rejected([&]{session.request("large",std::string(64*1024,'x'),3s);},"extension_worker_request_limit");
    check(session.request("broker",{{"operation","profile"}},3s).at("result")==Json{{"public",true}},"broker through worker frame");
    check(session.request("broker",{{"operation","unknown"}},3s).at("error").at("message")=="extension_http_failed","redacted broker rejection");
    Listener listener;
    auto utf8=[](const fs::path& path){auto text=path.u8string();return std::string(text.begin(),text.end());};
    check(session.request("isolation",{{"files",{utf8(marker),utf8(ciphertext)}},{"port",listener.port}},3s)==
        Json{{"read",false},{"write",false},{"spawn",false},{"network",false}},"LPAC file, process and network isolation");
    rejected([&]{session.request("slow",{},120ms);},"extension_worker_timeout");
    check(!session.running() && session.request("info",{},3s).at("pid")!=first.at("pid"),"expired worker was reaped");
    rejected([&]{session.request("stale",{},3s);},"extension_worker_protocol");
    rejected([&]{session.request("crash",{},3s);},"extension_worker_io");
    rejected([&]{session.request("info",{},3s);},"extension_worker_circuit_open");
    session.retry();
    const auto recovered=session.request("info",{},3s);
    const auto idleDeadline=ExtensionClock::now()+3s;
    while(session.running() && ExtensionClock::now()<idleDeadline)std::this_thread::sleep_for(20ms);
    check(!session.running(),"idle worker reaped");
    for(const auto& entry:fs::directory_iterator(profile)){
        check(!entry.path().filename().wstring().starts_with(L"Musxi.Extension."),"staged worker directory leaked");
    }
    check(session.request("info",{},3s).at("pid")!=recovered.at("pid"),"idle restart returned fresh PID");
    rejected([&]{session.request("partial",{},3s);},"extension_worker_io");
    rejected([&]{session.request("oversized",{},3s);},"extension_worker_protocol");
    rejected([&]{session.request("duplicate",{},3s);},"extension_worker_protocol");
    session.retry();
    session.request("stallAfterReply",{},3s);
    const auto start=ExtensionClock::now();
    rejected([&]{session.request("info",std::string(60*1024,'x'),120ms);},"extension_worker_timeout");
    check(ExtensionClock::now()-start<2s,"blocked write exceeded deadline");
    session.request("info",{},3s);
    rejected([&]{session.request("broker",{{"operation","slow"}},120ms);},"extension_worker_timeout");
    check(!session.running(),"broker deadline left worker running");
}

void registry(const fs::path& profile,std::span<const unsigned char> image) {
    const std::string approval(64,'a');
    const Json source={{"id",scope.extensionId},{"name","Fixture"},{"version","1.0.0"},
        {"source","unverified"},{"permissions",Json::array()},{"approval",approval}};
    fixtureMusicSources=Json::array({source});
    initExtensionRegistry(profile);
    const auto snapshot=[] {
        const auto reply=extensionsCommand("extensions.list","{}");
        check(reply.code==0,"registry snapshot");
        return Json::parse(reply.json);
    };
    const auto toggle=[&](bool enabled,const std::string& consent={}) {
        Json data={{"id",scope.extensionId},{"enabled",enabled}};
        if(!consent.empty())data["approval"]=consent;
        return extensionsCommand("extensions.setEnabled",data.dump()).code;
    };
    const auto retry=[&]{
        return extensionsCommand("extensions.retry",Json{{"id",scope.extensionId}}.dump()).code;
    };
    const auto initial=snapshot();
    check(initial.at("extensions").back().at("state")=="disabled","import remains disabled");
    check(toggle(true)==409 && toggle(true,std::string(64,'b'))==409,"activation requires current consent");
    check(toggle(true,approval)==0,"enable current version");
    check(snapshot().at("revision")>initial.at("revision"),"unified revision advances");
    auto session=std::make_shared<ExtensionWorker>(profile,scope,image);
    check(bindMusicSourceWorker(scope.extensionId,approval,session),"attach approved worker");
    check(retry()==409,"healthy worker has no retry action");
    for(int i=0;i<3;i++)rejected([&]{session->request("crash",{},2s);},"extension_worker_io");
    check(snapshot().at("extensions").back().at("state")=="failed","circuit in registry snapshot");
    check(retry()==0 && snapshot().at("extensions").back().at("state")=="idle","registry resets circuit");
    session->request("info",{},2s);
    check(snapshot().at("extensions").back().at("state")=="running","registry reports running session");

    auto pending=std::async(std::launch::async,[&]{
        rejected([&]{session->request("slow",{},4s);},"extension_worker_stopped");
    });
    const auto started=ExtensionClock::now();
    std::this_thread::sleep_for(100ms);
    check(toggle(false)==0,"disable approved source");
    check(pending.wait_for(1s)==std::future_status::ready,"disable cancels in-flight worker immediately");
    pending.get();
    check(ExtensionClock::now()-started<2s && !session->running(),"disabled session stopped");
    check(toggle(true,approval)==0,"authorize installed version again");
    session=std::make_shared<ExtensionWorker>(profile,scope,image);
    check(bindMusicSourceWorker(scope.extensionId,approval,session),"bind after reauthorization");
    fixtureMusicSources[0]["approval"]=std::string(64,'c');
    reconcileMusicSourceWorkers();
    check(snapshot().at("extensions").back().at("state")=="disabled","a changed activation cannot inherit consent");
    rejected([&]{session->request("info",{},1s);},"extension_worker_stopped");
    fixtureMusicSources.clear();
    reconcileMusicSourceWorkers();
    check(snapshot().at("extensions").size()==4,"remove external contribution only");
    shutdownExtensionRegistry();
}
}

int wmain(int argc,wchar_t** argv){
    const char* stage="configure";
    try{
        check(argc==2,"expected worker fixture binary");
        std::ifstream executable(fs::path(argv[1]),std::ios::binary);
        const std::vector<unsigned char> image(std::istreambuf_iterator<char>(executable),{});
        Profile profile;
        const auto marker=profile.path/L"host.txt";
        std::ofstream(marker)<<"host only";
        stage="open credential store";
        const ExtensionCredentials store(profile.path);
        const std::vector<unsigned char> bytes(secret.begin(),secret.end());
        stage="store credentials";
        store.store(scope,bytes);
        const auto root=profile.path/L"extension-credentials";
        const auto ciphertext=fs::directory_iterator(root)->path();
        stage="verify credential scope";
        credentials(store,root,ciphertext);
        stage="verify broker policy";
        brokerPolicy(store);
        stage="verify parameterized broker policy";
        publicBrokerPolicy(store);
#ifdef MUSXI_ENABLE_FFMPEG
        stage="verify extension audio cache";
        audioCachePolicy(store);
#endif
        stage="verify worker runtime";
        worker(profile.path,image,store,marker,ciphertext);
        stage="verify registered worker lifecycle";
        registry(profile.path,image);
        std::cout<<"Persistent LPAC, DPAPI scope and HTTPS broker policy passed.\n";
        return 0;
    }catch(const std::exception& e){std::cerr<<stage<<": "<<e.what()<<'\n';return 1;}
}
