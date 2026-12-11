#include "extension_credentials.hpp"
#include "extension_crypto.hpp"
#include "extension_storage.hpp"
#include <wincrypt.h>

namespace musxi::cef_adapter {
namespace {
using namespace extension_storage;
constexpr DWORD secretLimit=4096,blobLimit=64*1024;

std::vector<unsigned char> entropy(const fs::path& root,const ExtensionScope& scope) {
    constexpr std::string_view label="Musxi.ExtensionCredentials.v1";
    std::vector<unsigned char> value(label.begin(),label.end());
    for(const auto* field:{&scope.extensionId,&scope.connectionId,&scope.service}){
        if(field->empty() || field->size()>256 || field->find('\0')!=std::string::npos)
            throw std::runtime_error("extension_credential_scope");
        value.push_back(0);
        value.insert(value.end(),field->begin(),field->end());
    }
    value.push_back(0);
    const auto path=root.u8string();
    value.insert(value.end(),path.begin(),path.end());
    return value;
}

struct DpapiResult {
    DATA_BLOB blob{};
    ~DpapiResult(){if(blob.pbData){SecureZeroMemory(blob.pbData,blob.cbData);LocalFree(blob.pbData);}}
};
}

ExtensionSecret::~ExtensionSecret(){if(!bytes_.empty())SecureZeroMemory(bytes_.data(),bytes_.size());}

ExtensionCredentials::ExtensionCredentials(fs::path profile,const std::string& extensionId)
    :profile_(std::move(profile)),root_(profile_/L"extension-credentials"),extensionId_(extensionId) {
    PinnedDirectories parent(root_.parent_path());
    DirectorySecurity security(hostAcl());
    auto attributes=security.attributes();
    if(!CreateDirectoryW(root_.c_str(),&attributes) && GetLastError()!=ERROR_ALREADY_EXISTS)
        throw std::runtime_error("extension_storage_unavailable");
    PinnedDirectories root(root_,READ_CONTROL|FILE_READ_ATTRIBUTES);
    security.verify(root.leaf());
    if(!extensionId_.empty()){
        if(extensionId_.size()>95 || extensionId_.find_first_not_of("abcdefghijklmnopqrstuvwxyz0123456789-.")!=extensionId_.npos ||
           extensionId_.front()=='.' || extensionId_.back()=='.')
            throw std::runtime_error("extension_credential_scope");
        root_/=extensionId_;
        if(!CreateDirectoryW(root_.c_str(),&attributes) && GetLastError()!=ERROR_ALREADY_EXISTS)
            throw std::runtime_error("extension_storage_unavailable");
        PinnedDirectories extension(root_,READ_CONTROL|FILE_READ_ATTRIBUTES);
        security.verify(extension.leaf());
    }
}

void ExtensionCredentials::store(const ExtensionScope& scope,std::span<const unsigned char> secret) const {
    if(!extensionId_.empty() && extensionId_!=scope.extensionId)throw std::runtime_error("extension_credential_scope");
    if(secret.empty() || secret.size()>secretLimit)throw std::runtime_error("extension_credential_size");
    PinnedDirectories root(root_,READ_CONTROL|FILE_READ_ATTRIBUTES);
    DirectorySecurity security(hostAcl());
    security.verify(root.leaf());
    auto binding=entropy(root_,scope);
    const auto target=root_/(extension_crypto::hex(extension_crypto::sha256(binding))+".bin");
    DATA_BLOB input{static_cast<DWORD>(secret.size()),const_cast<unsigned char*>(secret.data())};
    DATA_BLOB extra{static_cast<DWORD>(binding.size()),binding.data()};
    DpapiResult encrypted;
    if(!CryptProtectData(&input,nullptr,&extra,nullptr,nullptr,CRYPTPROTECT_UI_FORBIDDEN,&encrypted.blob) ||
       encrypted.blob.cbData>blobLimit)throw std::runtime_error("extension_credential_encrypt");

    const auto temporary=root_/(uniqueName()+L".tmp");
    auto attributes=security.attributes();
    ExtensionHandle file;
    file.value=CreateFileW(temporary.c_str(),GENERIC_WRITE,0,&attributes,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,nullptr);
    if(file.value==INVALID_HANDLE_VALUE)throw std::runtime_error("extension_credential_write");
    try {
        DWORD written=0;
        if(!WriteFile(file.value,encrypted.blob.pbData,encrypted.blob.cbData,&written,nullptr) ||
           written!=encrypted.blob.cbData || !FlushFileBuffers(file.value))throw std::runtime_error("extension_credential_write");
        file.reset();
        ExtensionHandle existing;
        existing.value=CreateFileW(target.c_str(),FILE_READ_ATTRIBUTES,FILE_SHARE_READ|FILE_SHARE_WRITE|FILE_SHARE_DELETE,
            nullptr,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
        if(existing.value!=INVALID_HANDLE_VALUE)verifyFile(existing.value,false);
        else if(GetLastError()!=ERROR_FILE_NOT_FOUND)throw std::runtime_error("extension_credential_write");
        if(!MoveFileExW(temporary.c_str(),target.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH))
            throw std::runtime_error("extension_credential_write");
    } catch(...) {
        file.reset();
        DeleteFileW(temporary.c_str());
        throw;
    }
}

ExtensionSecret ExtensionCredentials::load(const ExtensionScope& scope) const {
    if(!extensionId_.empty() && extensionId_!=scope.extensionId)throw std::runtime_error("extension_credential_scope");
    PinnedDirectories root(root_,READ_CONTROL|FILE_READ_ATTRIBUTES);
    DirectorySecurity security(hostAcl());
    security.verify(root.leaf());
    auto binding=entropy(root_,scope);
    const auto target=root_/(extension_crypto::hex(extension_crypto::sha256(binding))+".bin");
    ExtensionHandle file;
    file.value=CreateFileW(target.c_str(),GENERIC_READ,FILE_SHARE_READ|FILE_SHARE_DELETE,nullptr,OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
    verifyFile(file.value,false);
    LARGE_INTEGER size{};
    if(!GetFileSizeEx(file.value,&size) || size.QuadPart<=0 || size.QuadPart>blobLimit)
        throw std::runtime_error("extension_credential_read");
    std::vector<unsigned char> encrypted(static_cast<size_t>(size.QuadPart));
    DWORD read=0;
    if(!ReadFile(file.value,encrypted.data(),static_cast<DWORD>(encrypted.size()),&read,nullptr) || read!=encrypted.size())
        throw std::runtime_error("extension_credential_read");
    DATA_BLOB input{read,encrypted.data()},extra{static_cast<DWORD>(binding.size()),binding.data()};
    DpapiResult decrypted;
    if(!CryptUnprotectData(&input,nullptr,&extra,nullptr,nullptr,CRYPTPROTECT_UI_FORBIDDEN,&decrypted.blob) ||
       !decrypted.blob.cbData || decrypted.blob.cbData>secretLimit)throw std::runtime_error("extension_credential_decrypt");
    return ExtensionSecret({decrypted.blob.pbData,decrypted.blob.pbData+decrypted.blob.cbData});
}

void ExtensionCredentials::erase(const ExtensionScope& scope) const {
    if(!extensionId_.empty() && extensionId_!=scope.extensionId)throw std::runtime_error("extension_credential_scope");
    PinnedDirectories root(root_,READ_CONTROL|FILE_READ_ATTRIBUTES);
    DirectorySecurity(hostAcl()).verify(root.leaf());
    const auto target=root_/(extension_crypto::hex(extension_crypto::sha256(entropy(root_,scope)))+".bin");
    ExtensionHandle file;
    file.value=CreateFileW(target.c_str(),DELETE|FILE_READ_ATTRIBUTES,0,nullptr,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
    if(file.value==INVALID_HANDLE_VALUE && GetLastError()==ERROR_FILE_NOT_FOUND)return;
    verifyFile(file.value,false);
    FILE_DISPOSITION_INFO deletion{TRUE};
    if(!SetFileInformationByHandle(file.value,FileDispositionInfo,&deletion,sizeof(deletion)))
        throw std::runtime_error("extension_credential_delete");
}

void ExtensionCredentials::eraseExtension() const {
    if(extensionId_.empty())throw std::runtime_error("extension_credential_scope");
    PinnedDirectories root(root_,READ_CONTROL|FILE_READ_ATTRIBUTES);
    DirectorySecurity(hostAcl()).verify(root.leaf());
    for(const auto& entry:fs::directory_iterator(root_)){
        ExtensionHandle file;
        file.value=CreateFileW(entry.path().c_str(),DELETE|FILE_READ_ATTRIBUTES,0,nullptr,OPEN_EXISTING,FILE_FLAG_OPEN_REPARSE_POINT,nullptr);
        verifyFile(file.value,false);
        FILE_DISPOSITION_INFO deletion{TRUE};
        if(!SetFileInformationByHandle(file.value,FileDispositionInfo,&deletion,sizeof(deletion)))
            throw std::runtime_error("extension_credential_delete");
    }
}
}
