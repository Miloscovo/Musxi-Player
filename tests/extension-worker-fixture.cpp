#include "../third_party/json.hpp"
#include <winsock2.h>
#include <windows.h>
#include <array>
#include <filesystem>
#include <stdexcept>

namespace {
using Json=nlohmann::json;

void transfer(DWORD channel,void* data,DWORD size,bool write) {
    const auto pipe=GetStdHandle(channel);
    auto bytes=static_cast<char*>(data);
    while(size){
        DWORD count=0;
        if(!(write?WriteFile(pipe,bytes,size,&count,nullptr):ReadFile(pipe,bytes,size,&count,nullptr)) || !count)
            throw std::runtime_error("fixture_pipe");
        size-=count;
        bytes+=count;
    }
}

void write(const Json& json) {
    auto body=json.dump();
    auto size=static_cast<DWORD>(body.size()); // Windows x64 is little endian.
    transfer(STD_OUTPUT_HANDLE,&size,sizeof(size),true);
    transfer(STD_OUTPUT_HANDLE,body.data(),size,true);
}

Json read() {
    DWORD size=0;
    transfer(STD_INPUT_HANDLE,&size,sizeof(size),false);
    if(!size || size>1024*1024)throw std::runtime_error("fixture_limit");
    std::string body(size,'\0');
    transfer(STD_INPUT_HANDLE,body.data(),size,false);
    return Json::parse(body);
}

Json isolation(const Json& params) {
    bool readFile=false;
    for(const auto& value:params.at("files")){
        const auto utf8=value.get<std::string>();
        const auto path=std::filesystem::path(std::u8string(utf8.begin(),utf8.end()));
        const auto file=CreateFileW(path.c_str(),GENERIC_READ,FILE_SHARE_READ,nullptr,OPEN_EXISTING,0,nullptr);
        if(file!=INVALID_HANDLE_VALUE){CloseHandle(file);readFile=true;}
    }
    const auto file=CreateFileW(L"blocked.txt",GENERIC_WRITE,0,nullptr,CREATE_NEW,0,nullptr);
    const bool wrote=file!=INVALID_HANDLE_VALUE;
    if(wrote)CloseHandle(file);
    wchar_t executable[32768]{};
    GetModuleFileNameW(nullptr,executable,32768);
    STARTUPINFOW startup{sizeof(startup)};
    PROCESS_INFORMATION child{};
    const bool spawned=CreateProcessW(executable,nullptr,nullptr,nullptr,FALSE,CREATE_SUSPENDED,nullptr,nullptr,&startup,&child)!=FALSE;
    if(spawned){TerminateProcess(child.hProcess,1);CloseHandle(child.hProcess);CloseHandle(child.hThread);}
    bool network=false;
    WSADATA wsa{};
    if(WSAStartup(MAKEWORD(2,2),&wsa)==0){
        const auto socketHandle=socket(AF_INET,SOCK_STREAM,IPPROTO_TCP);
        if(socketHandle!=INVALID_SOCKET){
            sockaddr_in address{};
            address.sin_family=AF_INET;
            address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
            address.sin_port=htons(params.at("port").get<unsigned short>());
            network=connect(socketHandle,reinterpret_cast<const sockaddr*>(&address),sizeof(address))==0;
            closesocket(socketHandle);
        }
        WSACleanup();
    }
    return {{"read",readFile},{"write",wrote},{"spawn",spawned},{"network",network}};
}
}

int WINAPI wWinMain(HINSTANCE,HINSTANCE,PWSTR,int) {
    uint64_t brokerId=0;
    try {
        for(;;){
            auto request=read();
            auto id=request.at("id").get<uint64_t>();
            if(!request.at("timeoutMs").is_number_unsigned() || request.at("timeoutMs")==0)return 16;
            const auto method=request.at("method").get<std::string>();
            const auto& params=request.at("params");
            Json result;
            if(method=="search"){
                if(params.at("query")=="stop")return 20;
                if(params.at("query")=="broker" || params.at("query")=="denied"){
                    write({{"jsonrpc","2.0"},{"id",++brokerId},{"method","http.request"},
                        {"params",{{"requestId",id},{"operation",params.at("query")=="broker"?"catalog.read":"catalog.denied"}}}});
                    const auto broker=read();
                    if(broker.at("id")!=brokerId)return 23;
                    if(!broker.contains("result")){
                        write({{"jsonrpc","2.0"},{"id",id},{"error",{{"code",-32000},{"message","fixture request failed"}}}});
                        continue;
                    }
                    result=broker.at("result");
                    write({{"jsonrpc","2.0"},{"id",id},{"result",result}});
                    continue;
                }
                result={{"items",Json::array({{{"id","tone/一"},{"name","Synthetic tone"},{"durationMs",1000}}})},{"total",1}};
            }else if(method=="listCollections"){
                result={{"items",Json::array({{{"id","collection"},{"name","Offline collection"}}})}};
            }else if(method=="listTracks"){
                if(params.at("collectionId")!="collection")return 21;
                result={{"items",Json::array({{{"id","tone/一"},{"name","Synthetic tone"}}})}};
            }else if(method=="resolveAudio"){
                if(params.at("id")!="tone/一")return 22;
                result={{"url","https://audio.example.test/tone.wav"}};
            }else if(method=="info")result={{"pid",GetCurrentProcessId()},{"id",id}};
            else if(method=="large")result=std::string(256*1024,'a');
            else if(method=="isolation")result=isolation(params);
            else if(method=="crash")return 17;
            else if(method=="slow"){Sleep(2000);result="late";}
            else if(method=="stallAfterReply"){write({{"jsonrpc","2.0"},{"id",id},{"result",true}});Sleep(5000);continue;}
            else if(method=="stale")--id;
            else if(method=="partial"){
                DWORD size=1000;
                transfer(STD_OUTPUT_HANDLE,&size,sizeof(size),true);
                return 0;
            }else if(method=="oversized"){
                DWORD size=1024*1024+1;
                transfer(STD_OUTPUT_HANDLE,&size,sizeof(size),true);
                Sleep(1000);
                return 0;
            }else if(method=="duplicate"){
                auto body="{\"jsonrpc\":\"2.0\",\"id\":"+std::to_string(id)+",\"result\":true,\"result\":false}";
                auto size=static_cast<DWORD>(body.size());
                transfer(STD_OUTPUT_HANDLE,&size,sizeof(size),true);
                transfer(STD_OUTPUT_HANDLE,body.data(),size,true);
                continue;
            }else if(method=="broker"){
                write({{"jsonrpc","2.0"},{"id",++brokerId},{"method","http.request"},
                       {"params",{{"requestId",id},{"operation",params.at("operation")}}}});
                const auto reply=read();
                if(reply.at("id")!=brokerId)return 18;
                result=reply;
            }else return 19;
            write({{"jsonrpc","2.0"},{"id",id},{"result",result}});
        }
    }catch(const std::exception&){return 1;}
}
