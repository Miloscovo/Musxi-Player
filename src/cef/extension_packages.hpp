#pragma once
#include <filesystem>
#include "../application/application.hpp"

namespace musxi::cef_adapter {
void initExtensionPackages(const std::filesystem::path& profile,const std::filesystem::path& application);
std::string officialWallpaperPackage(const std::string& operation);
std::filesystem::path chooseExtensionPackage(void* owner);
LibraryReply extensionPackageCommand(const std::string& command,const std::string& params,const std::filesystem::path& selected);
}
