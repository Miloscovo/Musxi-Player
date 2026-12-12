#pragma once
#include <filesystem>
#include <optional>
#include "../application/application.hpp"
namespace musxi::cef_adapter {
inline constexpr char WallpaperOrigin[]="https://wallpaper.musxi.invalid";
std::uint64_t wallpaperExtensionRevision();
bool wallpaperFrameUrl(const std::string& url);
void initDynamicWallpaper(const std::filesystem::path& profile,const std::filesystem::path& assets,bool smoke=false);
struct ExtensionState;
musxi::LibraryReply accessWallpaperExtension(std::optional<bool> next,ExtensionState& state);
musxi::LibraryReply wallpaperPackageCommand(const std::string& command,const std::filesystem::path& source={});
musxi::LibraryReply dynamicWallpaperCommand(const std::string& command,const std::string& params,void* owner);
}
