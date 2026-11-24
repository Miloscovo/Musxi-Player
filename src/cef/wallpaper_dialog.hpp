#pragma once
#include <windows.h>
#include <filesystem>
#include <string>

namespace musxi { struct LibraryReply; }
namespace musxi::cef_adapter {
void initWallpaper(const std::filesystem::path& profile,bool smoke);
LibraryReply staticWallpaperCommand(const std::string& command,const std::string& params,HWND owner);
}
