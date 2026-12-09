#pragma once
#include "extension_child.hpp"
#include <aclapi.h>
#include <objbase.h>
#include <cstring>
#include <memory>

namespace musxi::cef_adapter::extension_storage {
namespace fs=std::filesystem;

inline std::wstring uniqueName() {
    GUID guid{};
    wchar_t name[40]{};
    if(FAILED(CoCreateGuid(&guid)) || !StringFromGUID2(guid,name,40))
        throw std::runtime_error("extension_storage_unavailable");
    return std::wstring(name+1,36);
}

struct LocalFreeDeleter { void operator()(void* value) const { LocalFree(value); } };

inline std::wstring sidString(PSID sid) {
    LPWSTR result=nullptr;
    if(!ConvertSidToStringSidW(sid,&result))throw std::runtime_error("extension_storage_unavailable");
    std::unique_ptr<wchar_t,LocalFreeDeleter> owner(result);
    return result;
}

inline std::wstring hostAcl() {
    ExtensionHandle token;
    DWORD bytes=0;
    if(!OpenProcessToken(GetCurrentProcess(),TOKEN_QUERY,&token.value))
        throw std::runtime_error("extension_storage_unavailable");
    GetTokenInformation(token.value,TokenUser,nullptr,0,&bytes);
    std::vector<unsigned char> user(bytes);
    if(!bytes || !GetTokenInformation(token.value,TokenUser,user.data(),bytes,&bytes))
        throw std::runtime_error("extension_storage_unavailable");
    return L"D:P(A;OICI;FA;;;SY)(A;OICI;FA;;;"+sidString(reinterpret_cast<TOKEN_USER*>(user.data())->User.Sid)+L")";
}

struct DirectorySecurity {
    explicit DirectorySecurity(const std::wstring& acl) {
        PSECURITY_DESCRIPTOR result=nullptr;
        if(!ConvertStringSecurityDescriptorToSecurityDescriptorW(acl.c_str(),SDDL_REVISION_1,&result,nullptr))
            throw std::runtime_error("extension_storage_unavailable");
        descriptor.reset(result);
    }
    SECURITY_ATTRIBUTES attributes() const { return {sizeof(SECURITY_ATTRIBUTES),descriptor.get(),FALSE}; }
    void verify(HANDLE handle) const {
        PACL expected=nullptr,actual=nullptr;
        PSECURITY_DESCRIPTOR result=nullptr;
        BOOL present=FALSE,defaulted=FALSE;
        if(!GetSecurityDescriptorDacl(descriptor.get(),&present,&expected,&defaulted) || !present || !expected ||
           GetSecurityInfo(handle,SE_FILE_OBJECT,DACL_SECURITY_INFORMATION,nullptr,nullptr,&actual,nullptr,&result)!=ERROR_SUCCESS)
            throw std::runtime_error("extension_storage_acl");
        std::unique_ptr<void,LocalFreeDeleter> owner(result);
        SECURITY_DESCRIPTOR_CONTROL flags{};
        DWORD revision=0;
        if(!actual || !GetSecurityDescriptorControl(result,&flags,&revision) || !(flags&SE_DACL_PROTECTED) ||
           actual->AceCount!=expected->AceCount)throw std::runtime_error("extension_storage_acl");
        for(DWORD i=0;i<expected->AceCount;++i){
            void* left=nullptr;
            void* right=nullptr;
            if(!GetAce(expected,i,&left) || !GetAce(actual,i,&right) ||
               static_cast<ACE_HEADER*>(left)->AceSize!=static_cast<ACE_HEADER*>(right)->AceSize ||
               std::memcmp(left,right,static_cast<ACE_HEADER*>(left)->AceSize)!=0)
                throw std::runtime_error("extension_storage_acl");
        }
    }
    std::unique_ptr<void,LocalFreeDeleter> descriptor;
};

inline void verifyFile(HANDLE handle,bool directory) {
    BY_HANDLE_FILE_INFORMATION info{};
    if(!GetFileInformationByHandle(handle,&info) || (info.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT) ||
       ((info.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY)!=0)!=directory || (!directory && info.nNumberOfLinks!=1))
        throw std::runtime_error("extension_storage_unavailable");
}

// Hold each directory without delete sharing so checked path components cannot be replaced.
struct PinnedDirectories {
    explicit PinnedDirectories(const fs::path& path,DWORD access=FILE_READ_ATTRIBUTES) {
        if(!path.is_absolute() || path.root_name().wstring().size()!=2 || path.root_name().wstring()[1]!=L':')
            throw std::runtime_error("extension_storage_unavailable");
        auto current=path.root_path();
        const auto relative=path.relative_path();
        if(relative.empty())pin(current,access);
        else {
            pin(current,FILE_READ_ATTRIBUTES);
            for(auto part=relative.begin();part!=relative.end();++part){
                const auto text=part->wstring();
                if(text.empty() || text.back()==L'.' || text.back()==L' ' || text.find(L':')!=text.npos)
                    throw std::runtime_error("extension_storage_unavailable");
                current/=*part;
                pin(current,std::next(part)==relative.end()?access:FILE_READ_ATTRIBUTES);
            }
        }
    }
    HANDLE leaf() const { return handles.back()->value; }
private:
    void pin(const fs::path& path,DWORD access) {
        auto handle=std::make_unique<ExtensionHandle>();
        handle->value=CreateFileW(path.c_str(),access,FILE_SHARE_READ|FILE_SHARE_WRITE,nullptr,OPEN_EXISTING,
            FILE_FLAG_BACKUP_SEMANTICS|FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
        verifyFile(handle->value,true);
        handles.push_back(std::move(handle));
    }
    std::vector<std::unique_ptr<ExtensionHandle>> handles;
};
}
