#pragma once
#include <cstdint>
#include <filesystem>
#include <memory>
#include "../application/application.hpp"
#include "../../third_party/json.hpp"

namespace musxi::cef_adapter {
inline constexpr char WallpaperExtensionId[] = "musxi.webwallgl";

struct ExtensionState {
    std::uint64_t revision = 0;
    nlohmann::json fields;
};

class ExtensionWorker;
void initExtensionRegistry(const std::filesystem::path& profile);
void shutdownExtensionRegistry();
bool bindMusicSourceWorker(const std::string& id, const std::string& approval, std::shared_ptr<ExtensionWorker>);
void reconcileMusicSourceWorkers();
nlohmann::json enabledMusicSources();
std::shared_ptr<ExtensionWorker> musicSourceWorker(const std::string& id,const std::string& approval);
std::vector<std::string> takeMusicSourceInvalidations();
LibraryReply extensionsCommand(const std::string& command, const std::string& params);
}
