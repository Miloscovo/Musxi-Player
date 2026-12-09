#pragma once
#include <cstdint>
#include <filesystem>
#include <functional>
#include <optional>
#include "../application/application.hpp"

namespace musxi::cef_adapter {
struct WallpaperDownloadProgress {
    std::string phase;
    std::uint64_t receivedBytes=0;
    std::optional<std::uint64_t> totalBytes;
    bool operator==(const WallpaperDownloadProgress&) const=default;
};
using WallpaperProgressCallback=std::function<void(WallpaperDownloadProgress)>;
void initExtensionPackages(const std::filesystem::path& profile,const std::filesystem::path& application);
std::string officialWallpaperPackage(const std::string& operation,const std::filesystem::path& source={},
                                     const WallpaperProgressCallback& progress={});
std::filesystem::path chooseExtensionPackage(void* owner,const wchar_t* confirmLabel=nullptr);
LibraryReply extensionPackageCommand(const std::string& command,const std::string& params,const std::filesystem::path& selected);
}
