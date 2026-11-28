#include <winsock2.h>
#include <windows.h>
#include <wincrypt.h>
#include "extension_sandbox.hpp"
#include "../third_party/json.hpp"
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <iterator>
#include <vector>

int wmain(int argc,wchar_t** argv) {
    if(argc!=5)return 2;
    using Json=nlohmann::json;
    namespace fs=std::filesystem;
    try{
        const fs::path fixture=argv[1];
        const fs::path other=argv[3];
        const std::string digest=fs::path(argv[2]).string(), publicPoint=fs::path(argv[4]).string();
        const auto sensitive=other/L"host-profile.bin",foreign=other/L"other-extension.txt";
        fs::create_directories(other);
        BYTE secret[]="synthetic host credential";
        BYTE scope[]="org.musxi-labs.sandbox-fixture";
        BYTE otherScope[]="org.musxi-labs.other-fixture";
        DATA_BLOB plain{sizeof(secret),secret}, entropy{sizeof(scope),scope}, encrypted{};
        if(!CryptProtectData(&plain,nullptr,&entropy,nullptr,nullptr,CRYPTPROTECT_UI_FORBIDDEN,&encrypted))return 7;
        {
            std::ofstream file(sensitive,std::ios::binary);
            file.write(reinterpret_cast<const char*>(encrypted.pbData),encrypted.cbData);
            file.close();
            LocalFree(encrypted.pbData);
            if(!file)return 7;
        }
        std::ofstream(foreign)<<"other extension fixture";
        WSADATA data{};
        if(WSAStartup(MAKEWORD(2,2),&data)!=0)return 3;
        const SOCKET listener=socket(AF_INET,SOCK_STREAM,IPPROTO_TCP);
        if(listener==INVALID_SOCKET)return 3;
        sockaddr_in address{};address.sin_family=AF_INET;address.sin_addr.s_addr=htonl(INADDR_LOOPBACK);
        int length=sizeof(address);
        if(bind(listener,reinterpret_cast<sockaddr*>(&address),sizeof(address))!=0
            || listen(listener,1)!=0 || getsockname(listener,reinterpret_cast<sockaddr*>(&address),&length)!=0)return 3;
        const auto pathText=[](const fs::path& path){const auto utf8=path.u8string();return std::string(utf8.begin(),utf8.end());};
        const Json probe={{"files",{pathText(sensitive),pathText(foreign)}},{"port",ntohs(address.sin_port)}};
        const auto check=musxi::cef_adapter::runSandboxFixture(fixture,digest,publicPoint,"check",[&](const std::string& request){
            if(Json::parse(request)!=Json{{"request","check"}})throw std::runtime_error("unexpected request");
            return Json{{"ok",true},{"probe",probe}}.dump()+"\n";
        });
        closesocket(listener);WSACleanup();
        if(Json::parse(check)!=Json{{"ok",true}})return 4;
        const auto account=musxi::cef_adapter::runSandboxFixture(fixture,digest,publicPoint,"account",[&](const std::string& request){
            if(Json::parse(request)!=Json{{"request","account"}})throw std::runtime_error("unexpected request");
            std::ifstream file(sensitive,std::ios::binary);
            std::vector<BYTE> bytes(std::istreambuf_iterator<char>(file),{});
            DATA_BLOB stored{static_cast<DWORD>(bytes.size()),bytes.data()}, wrongEntropy{sizeof(otherScope),otherScope}, decoded{};
            if(CryptUnprotectData(&stored,nullptr,&wrongEntropy,nullptr,nullptr,CRYPTPROTECT_UI_FORBIDDEN,&decoded)){
                LocalFree(decoded.pbData);
                throw std::runtime_error("credential read with another scope succeeded");
            }
            if(!CryptUnprotectData(&stored,nullptr,&entropy,nullptr,nullptr,CRYPTPROTECT_UI_FORBIDDEN,&decoded))
                throw std::runtime_error("scoped credential read failed");
            const bool matches=decoded.cbData==sizeof(secret) && std::memcmp(decoded.pbData,secret,sizeof(secret))==0;
            LocalFree(decoded.pbData);
            if(!matches)throw std::runtime_error("incorrect credential");
            return Json{{"ok",true},{"result",{{"connected",true},{"nickname","fixture"}}}}.dump()+"\n";
        });
        if(Json::parse(account)!=Json{{"ok",true}})return 5;
        bool rejected=false;
        try{musxi::cef_adapter::runSandboxFixture(fixture,std::string(64,'0'),publicPoint,"account",{});}
        catch(const std::runtime_error& e){rejected=std::string(e.what())=="invalid_signed_package";}
        if(!rejected)return 6;
        {
            std::fstream signature(fixture/L"manifest.sig",std::ios::binary|std::ios::in|std::ios::out);
            const auto first=signature.get();
            if(first==EOF)return 8;
            signature.seekp(0);
            signature.put(static_cast<char>(first^1));
            signature.close();
            if(!signature)return 8;
        }
        rejected=false;
        try{musxi::cef_adapter::runSandboxFixture(fixture,digest,publicPoint,"account",{});}
        catch(const std::runtime_error& e){rejected=std::string(e.what())=="invalid_signature";}
        if(!rejected)return 8;
        return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}
}
