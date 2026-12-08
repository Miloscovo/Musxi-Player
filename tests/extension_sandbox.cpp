#include "extension_sandbox.hpp"
#include "../src/cef/extension_child.hpp"
#include "../src/cef/extension_crypto.hpp"
#include "../third_party/json.hpp"
#include <aclapi.h>
#include <userenv.h>
#include <objbase.h>
#include <fstream>

namespace musxi::cef_adapter {
namespace {
namespace fs=std::filesystem;
using Json=nlohmann::json;
constexpr char workerName[]="worker.exe";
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
    auto digest=extension_crypto::sha256(raw);
    if(extension_crypto::hex(digest)!=expectedDigest)throw std::runtime_error("invalid_signed_package");
    auto signature=read(package/L"manifest.sig",64);
    extension_crypto::verifyP256(digest,signature,publicPoint);
    const auto manifest=Json::parse(raw);
    if(manifest.value("id",std::string{})!="org.musxi-labs.sandbox-fixture"
        || manifest.at("permissions")!=Json::array({"fixture.account.read"})
        || manifest.at("points")!=Json::array({Json{{"type","SandboxFixture"},{"version",1},{"entry",workerName}}})
        || manifest.at("files").size()!=1 || manifest["files"][0].at("path")!=workerName)
        throw std::runtime_error("invalid_signed_package");
    auto image=read(package/L"worker.exe",4*1024*1024);
    if(manifest["files"][0].at("size")!=image.size() || manifest["files"][0].at("sha256")!=extension_crypto::hex(extension_crypto::sha256(image)))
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
