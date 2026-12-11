#include "extension_audio_cache.hpp"
#include "extension_storage.hpp"
#include "../audio/ffmpeg_decoder.hpp"
#include <mutex>

namespace musxi::cef_adapter {
namespace {
using namespace extension_storage;
constexpr std::uintmax_t cacheLimit=512ull*1024*1024;
std::mutex cacheMutex;
std::uintmax_t reserved=0;

[[noreturn]] void cacheError(){throw std::runtime_error("extension_audio_cache");}
void checkCancellation(const std::atomic_bool& cancelled){
    if(cancelled.load())throw std::runtime_error("extension_audio_cancelled");
}

class Reservation {
public:
    explicit Reservation(const fs::path& directory) {
        std::lock_guard lock(cacheMutex);
        auto remaining=cacheLimit-reserved;
        for(const auto& entry:fs::directory_iterator(directory)){
            const auto attributes=GetFileAttributesW(entry.path().c_str());
            if(attributes==INVALID_FILE_ATTRIBUTES || (attributes&(FILE_ATTRIBUTE_REPARSE_POINT|FILE_ATTRIBUTE_DIRECTORY)))
                cacheError();
            const auto bytes=entry.file_size();
            if(bytes>=remaining)cacheError();
            remaining-=bytes;
        }
        if(remaining<ExtensionBroker::AudioLimit)cacheError();
        reserved+=ExtensionBroker::AudioLimit;
    }
    ~Reservation(){std::lock_guard lock(cacheMutex);reserved-=ExtensionBroker::AudioLimit;}
    Reservation(const Reservation&)=delete;
    Reservation& operator=(const Reservation&)=delete;
};
}

std::filesystem::path cacheExtensionAudio(const fs::path& profile,const ExtensionBroker& broker,
    std::wstring_view url,const nlohmann::json& headers,std::span<const std::wstring> hosts,
    const std::atomic_bool& cancelled,std::chrono::seconds budget) {
    checkCancellation(cancelled);
    if(profile!=broker.profile())cacheError();
    PinnedDirectories parent(profile);
    const auto cloudCache=profile/L"cloud-cache";
    fs::create_directory(cloudCache);
    PinnedDirectories cloud(cloudCache);
    const auto directory=cloudCache/L"extension-audio";
    DirectorySecurity security(hostAcl());
    auto attributes=security.attributes();
    if(!CreateDirectoryW(directory.c_str(),&attributes) && GetLastError()!=ERROR_ALREADY_EXISTS)cacheError();
    PinnedDirectories pinned(directory,READ_CONTROL|FILE_READ_ATTRIBUTES);
    security.verify(pinned.leaf());
    const Reservation quota(directory);
    const auto key=uniqueName();
    const auto temporary=directory/(key+L".part");
    const auto ready=directory/(key+L".audio");
    ExtensionHandle file;
    file.value=CreateFileW(temporary.c_str(),GENERIC_WRITE,0,&attributes,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,nullptr);
    if(file.value==INVALID_HANDLE_VALUE)cacheError();
    try {
        broker.downloadAudio(url,headers,hosts,[&](std::span<const char> bytes){
            checkCancellation(cancelled);
            DWORD written=0;
            if(!WriteFile(file.value,bytes.data(),static_cast<DWORD>(bytes.size()),&written,nullptr) || written!=bytes.size())
                cacheError();
        },ExtensionClock::now()+budget,&cancelled);
        if(!FlushFileBuffers(file.value))cacheError();
        file.reset();
        FfmpegDecoder probe(&cancelled);
        probe.verifyExtensionAudio(temporary.wstring());
        checkCancellation(cancelled);
        if(!MoveFileExW(temporary.c_str(),ready.c_str(),MOVEFILE_WRITE_THROUGH))cacheError();
        return ready;
    } catch(...) {
        file.reset();
        DeleteFileW(temporary.c_str());
        throw;
    }
}
}
