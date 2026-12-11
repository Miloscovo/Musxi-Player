#pragma once
#include <windows.h>
#include <filesystem>
#include <fstream>
#include <mutex>
#include <stdexcept>
#include "../../third_party/json.hpp"
#include "extension_registry.hpp"

namespace musxi::cef_adapter {

inline std::mutex extensionPreferencesMutex;

inline void saveExtensionJson(const std::filesystem::path& path,const nlohmann::json& value) {
    auto temp=path;
    temp+=L".tmp";
    std::ofstream output(temp,std::ios::binary|std::ios::trunc);
    output<<value.dump(2);
    output.close();
    if(output && MoveFileExW(temp.c_str(),path.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH))return;
    DeleteFileW(temp.c_str());
    throw std::runtime_error("settings_write_failed");
}

inline nlohmann::json readExtensionPreferences(const std::filesystem::path& path) {
    std::error_code ec;
    const bool exists=std::filesystem::exists(path,ec);
    if(ec)throw std::runtime_error("settings_read_failed");
    if(!exists)return {{"schemaVersion",1},{"enabled",nlohmann::json::object()}};
    if(std::filesystem::file_size(path,ec)>1024*1024 || ec)throw std::runtime_error("settings_read_failed");
    std::ifstream input(path,std::ios::binary);
    auto prefs=nlohmann::json::parse(input,nullptr,false);
    if(!prefs.is_object() || !prefs.contains("schemaVersion") || !prefs["schemaVersion"].is_number_integer()
        || prefs["schemaVersion"]!=1 || !prefs.contains("enabled") || !prefs["enabled"].is_object()
        || (prefs["enabled"].contains(WallpaperExtensionId) && !prefs["enabled"][WallpaperExtensionId].is_boolean()))
        throw std::runtime_error("invalid_extension_preferences");
    return prefs;
}

inline nlohmann::json loadExtensionPreferences(const std::filesystem::path& path,
    const std::filesystem::path& wallpaperPath,nlohmann::json& wallpaper) {
    auto prefs=readExtensionPreferences(path);
    if(!wallpaper.contains("enabled"))return prefs;
    if(!prefs["enabled"].contains(WallpaperExtensionId) && wallpaper["enabled"].is_boolean()) {
        prefs["enabled"][WallpaperExtensionId]=wallpaper["enabled"];
        saveExtensionJson(path,prefs);
    }
    wallpaper.erase("enabled");
    try {saveExtensionJson(wallpaperPath,wallpaper);}
    catch(const std::exception&) { /* The authoritative preference is saved. Retry cleanup on startup. */ }
    return prefs;
}
}
