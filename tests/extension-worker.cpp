#include <winsock2.h>
#include "../src/cef/extension_worker.hpp"
#include "../src/cef/extension_storage.hpp"
#include <fstream>
#include <iostream>
#include <thread>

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
        stage="verify worker runtime";
        worker(profile.path,image,store,marker,ciphertext);
        std::cout<<"Persistent LPAC, DPAPI scope and HTTPS broker policy passed.\n";
        return 0;
    }catch(const std::exception& e){std::cerr<<stage<<": "<<e.what()<<'\n';return 1;}
}
