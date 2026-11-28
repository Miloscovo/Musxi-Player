#include "../third_party/json.hpp"
#include <winsock2.h>
#include <windows.h>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>

int WINAPI wWinMain(HINSTANCE,HINSTANCE,PWSTR,int) {
    using Json=nlohmann::json;
    try {
        std::string input;
        if(!std::getline(std::cin,input) || input.size()>4096)return 1;
        const auto command=Json::parse(input);
        const auto op=command.at("operation").get<std::string>();
        if(op!="check" && op!="account")return 1;
        std::cout<<Json{{"request",op}}.dump()<<std::endl;
        if(!std::getline(std::cin,input) || input.size()>4096)return 1;
        const auto response=Json::parse(input);
        if(response.at("ok")!=true)return 1;
        if(op=="check"){
            if(response.contains("probe")){
                const auto& probe=response["probe"];
                for(const auto& file:probe.at("files")){
                    const auto path=file.get<std::string>();
                    std::ifstream marker(std::filesystem::path(std::u8string(path.begin(),path.end())));
                    if(marker)return 20;
                }
                wchar_t exe[32768]{};
                GetModuleFileNameW(nullptr,exe,32768);
                STARTUPINFOW startup{sizeof(startup)};PROCESS_INFORMATION child{};
                if(CreateProcessW(exe,nullptr,nullptr,nullptr,FALSE,CREATE_SUSPENDED,nullptr,nullptr,&startup,&child)){
                    TerminateProcess(child.hProcess,1);CloseHandle(child.hThread);CloseHandle(child.hProcess);return 21;
                }
                const HMODULE winsock=LoadLibraryExW(L"ws2_32.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
                if(winsock){
                    const auto start=reinterpret_cast<decltype(&WSAStartup)>(GetProcAddress(winsock,"WSAStartup"));
                    const auto makeSocket=reinterpret_cast<decltype(&socket)>(GetProcAddress(winsock,"socket"));
                    const auto attempt=reinterpret_cast<decltype(&connect)>(GetProcAddress(winsock,"connect"));
                    const auto close=reinterpret_cast<decltype(&closesocket)>(GetProcAddress(winsock,"closesocket"));
                    const auto cleanup=reinterpret_cast<decltype(&WSACleanup)>(GetProcAddress(winsock,"WSACleanup"));
                    WSADATA data{};
                    if(start && makeSocket && attempt && close && cleanup && start(MAKEWORD(2,2),&data)==0){
                        const SOCKET endpoint=makeSocket(AF_INET,SOCK_STREAM,IPPROTO_TCP);
                        sockaddr_in address{};
                        address.sin_family=AF_INET;
                        address.sin_addr.S_un.S_un_b.s_b1=127;
                        address.sin_addr.S_un.S_un_b.s_b4=1;
                        const auto port=probe.at("port").get<unsigned short>();
                        address.sin_port=static_cast<unsigned short>((port<<8)|(port>>8));
                        const bool network=endpoint!=INVALID_SOCKET && attempt(endpoint,reinterpret_cast<sockaddr*>(&address),sizeof(address))==0;
                        if(endpoint!=INVALID_SOCKET)close(endpoint);
                        cleanup();
                        if(network)return 23;
                    }
                    FreeLibrary(winsock);
                }
            }else if(response.size()!=1)return 1;
        }else {
            const auto& result=response.at("result");
            if(result!=Json{{"connected",true},{"nickname","fixture"}})return 1;
        }
        std::cout<<"{\"ok\":true}"<<std::endl;
        return 0;
    }catch(const std::exception&){return 1;}
}
