#include "extension_sandbox.hpp"
#include "../src/cef/extension_child.hpp"
#include "../third_party/json.hpp"
#include <aclapi.h>
#include <bcrypt.h>
#include <userenv.h>
#include <objbase.h>
#include <array>
#include <fstream>

namespace musxi::cef_adapter {
namespace {
namespace fs=std::filesystem;
using Json=nlohmann::json;
constexpr char workerName[]="worker.exe";
struct Algorithm {
    BCRYPT_ALG_HANDLE handle=nullptr;
    explicit Algorithm(LPCWSTR name){if(BCryptOpenAlgorithmProvider(&handle,name,nullptr,0)<0)throw std::runtime_error("signature_unavailable");}
    ~Algorithm(){BCryptCloseAlgorithmProvider(handle,0);}
};
std::vector<unsigned char> read(const fs::path& path,size_t limit) {
    const auto attributes=GetFileAttributesW(path.c_str());
    if(attributes==INVALID_FILE_ATTRIBUTES || attributes&(FILE_ATTRIBUTE_REPARSE_POINT|FILE_ATTRIBUTE_DIRECTORY))
        throw std::runtime_error("invalid_signed_package");
    std::ifstream file(path,std::ios::binary|std::ios::ate);
    const auto count=file.tellg();
    if(count<=0 || static_cast<uintmax_t>(count)>limit)throw std::runtime_error("invalid_signed_package");
    std::vector<unsigned char> bytes(static_cast<size_t>(count));
    file.seekg(0);
    if(!file.read(reinterpret_cast<char*>(bytes.data()),static_cast<std::streamsize>(bytes.size())))
        throw std::runtime_error("invalid_signed_package");
    return bytes;
}
std::array<unsigned char,32> hash(std::vector<unsigned char>& bytes) {
    Algorithm provider(BCRYPT_SHA256_ALGORITHM);
    std::array<unsigned char,32> digest{};
    if(BCryptHash(provider.handle,nullptr,0,bytes.data(),static_cast<ULONG>(bytes.size()),digest.data(),static_cast<ULONG>(digest.size()))<0)
        throw std::runtime_error("signature_unavailable");
    return digest;
}
std::string hex(const std::array<unsigned char,32>& bytes) {
    std::string result;
    for(const auto value:bytes){result+="0123456789abcdef"[value>>4];result+="0123456789abcdef"[value&15];}
    return result;
}
void verify(std::array<unsigned char,32>& digest,std::vector<unsigned char>& signature,const std::string& publicPoint) {
    if(publicPoint.size()!=128 || publicPoint.find_first_not_of("0123456789abcdef")!=std::string::npos || signature.size()!=64)throw std::runtime_error("invalid_signature");
    struct {BCRYPT_ECCKEY_BLOB header;unsigned char point[64];} blob{{BCRYPT_ECDSA_PUBLIC_P256_MAGIC,32},{}};
    for(size_t i=0;i<64;++i)blob.point[i]=static_cast<unsigned char>(std::stoi(publicPoint.substr(2*i,2),nullptr,16));
    Algorithm provider(BCRYPT_ECDSA_P256_ALGORITHM);
    BCRYPT_KEY_HANDLE key=nullptr;
    if(BCryptImportKeyPair(provider.handle,nullptr,BCRYPT_ECCPUBLIC_BLOB,&key,reinterpret_cast<PUCHAR>(&blob),sizeof(blob),0)<0)
        throw std::runtime_error("invalid_signature");
    const auto status=BCryptVerifySignature(key,nullptr,digest.data(),static_cast<ULONG>(digest.size()),signature.data(),
        static_cast<ULONG>(signature.size()),0);
    BCryptDestroyKey(key);
    if(status<0)throw std::runtime_error("invalid_signature");
}
void allowWorkerRead(const fs::path& path,PSID sid) {
    PSECURITY_DESCRIPTOR descriptor=nullptr;
    PACL old=nullptr,updated=nullptr;
    const auto name=path.wstring();
    auto status=GetNamedSecurityInfoW(name.c_str(),SE_FILE_OBJECT,DACL_SECURITY_INFORMATION,nullptr,nullptr,&old,nullptr,&descriptor);
    if(status==ERROR_SUCCESS && old){
        EXPLICIT_ACCESSW grant{};
        grant.grfAccessPermissions=FILE_GENERIC_READ|FILE_GENERIC_EXECUTE;
        grant.grfAccessMode=GRANT_ACCESS;
        grant.Trustee.TrusteeForm=TRUSTEE_IS_SID;grant.Trustee.TrusteeType=TRUSTEE_IS_UNKNOWN;
        grant.Trustee.ptstrName=reinterpret_cast<LPWSTR>(sid);
        status=SetEntriesInAclW(1,&grant,old,&updated);
        if(status==ERROR_SUCCESS)status=SetNamedSecurityInfoW(const_cast<LPWSTR>(name.c_str()),SE_FILE_OBJECT,DACL_SECURITY_INFORMATION,
            nullptr,nullptr,updated,nullptr);
    }else if(status==ERROR_SUCCESS)status=ERROR_INVALID_ACL;
    LocalFree(updated);LocalFree(descriptor);
    if(status!=ERROR_SUCCESS)throw extensionSandboxError("worker_acl",status);
}
struct Sandbox {
    std::wstring name;
    PSID sid=nullptr;
    fs::path directory;
    ~Sandbox(){
        if(sid){DeleteAppContainerProfile(name.c_str());FreeSid(sid);}
        if(!directory.empty()){
            std::error_code ec;
            fs::remove(directory/L"worker.exe",ec);
            fs::remove(directory,ec);
        }
    }
    void create(){
        GUID guid{};
        wchar_t text[40]{};
        if(FAILED(CoCreateGuid(&guid)) || !StringFromGUID2(guid,text,40))throw std::runtime_error("extension_sandbox_unavailable");
        name=L"Musxi.Extension."+std::wstring(text+1,36);
        const auto result=CreateAppContainerProfile(name.c_str(),name.c_str(),L"Musxi extension worker",nullptr,0,&sid);
        if(FAILED(result))throw extensionSandboxError("profile",result);
        const auto path=fs::temp_directory_path()/name;
        if(!fs::create_directory(path))throw std::runtime_error("extension_sandbox_unavailable");
        directory=path;
        allowWorkerRead(directory,sid);
    }
};
}
std::string runSandboxFixture(const fs::path& package,const std::string& expectedDigest,const std::string& publicPoint,const std::string& operation,
    const std::function<std::string(const std::string&)>& broker) {
    auto raw=read(package/L"manifest.json",64*1024);
    auto digest=hash(raw);
    if(hex(digest)!=expectedDigest)throw std::runtime_error("invalid_signed_package");
    auto signature=read(package/L"manifest.sig",64);
    verify(digest,signature,publicPoint);
    const auto manifest=Json::parse(raw);
    if(manifest.value("id",std::string{})!="org.musxi-labs.sandbox-fixture"
        || manifest.at("permissions")!=Json::array({"fixture.account.read"})
        || manifest.at("points")!=Json::array({Json{{"type","SandboxFixture"},{"version",1},{"entry",workerName}}})
        || manifest.at("files").size()!=1 || manifest["files"][0].at("path")!=workerName)
        throw std::runtime_error("invalid_signed_package");
    auto image=read(package/L"worker.exe",4*1024*1024);
    if(manifest["files"][0].at("size")!=image.size() || manifest["files"][0].at("sha256")!=hex(hash(image)))
        throw std::runtime_error("invalid_signed_package");
    Sandbox sandbox;
    sandbox.create();
    const auto worker=sandbox.directory/L"worker.exe";
    {
        std::ofstream out(worker,std::ios::binary);
        out.write(reinterpret_cast<const char*>(image.data()),static_cast<std::streamsize>(image.size()));
        out.close();
        if(!out)throw std::runtime_error("extension_sandbox_unavailable");
    }
    allowWorkerRead(worker,sandbox.sid);
    SECURITY_CAPABILITIES capabilities{sandbox.sid,nullptr,0,0};
    return extensionChild(worker,L"",sandbox.directory,Json{{"operation",operation}}.dump()+"\n",&capabilities,broker);
}
}
