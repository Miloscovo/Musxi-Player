#include "extension_registry.hpp"
#include "dynamic_wallpaper.hpp"

namespace musxi::cef_adapter {
namespace {
using Json = nlohmann::json;

constexpr std::pair<const char*, const char*> musicSources[] = {
    {"musxi.netease", "网易云音乐"}, {"musxi.qq", "QQ 音乐"}, {"musxi.kugou", "酷狗概念版"}
};

struct SwitchableExtension {
    const char* id;
    const char* name;
    const char* point;
    const char* permission;
    LibraryReply (*access)(std::optional<bool>, ExtensionState&);
};

constexpr SwitchableExtension wallpaper = {
    WallpaperExtensionId, "Wallpaper 动态壁纸", "Wallpaper", "读取壁纸资源目录", accessWallpaperExtension
};

LibraryReply snapshot(const SwitchableExtension& extension, std::optional<bool> enabled = std::nullopt) {
    ExtensionState state;
    const auto reply = extension.access(enabled, state);
    if (reply.code) return reply;

    Json entries = Json::array();
    for (const auto& [id, name] : musicSources) {
        entries.push_back({{"id", id}, {"name", name}, {"version", MUSXI_VERSION}, {"point", "MusicSourceProvider"},
            {"source", "builtin"}, {"permissions", {"该平台的网络访问", "该平台的账号会话"}},
            {"canDisable", false}, {"enabled", true}, {"state", "idle"}});
    }
    state.fields.update(Json{{"id", extension.id}, {"name", extension.name}, {"point", extension.point},
        {"permissions", {extension.permission}}, {"canDisable", true}});
    entries.push_back(std::move(state.fields));
    return {0, {}, Json{{"revision", state.revision}, {"extensions", std::move(entries)}}.dump()};
}
}

LibraryReply extensionsCommand(const std::string& command, const std::string& params) {
    const auto data = Json::parse(params);
    if (command == "extensions.list" && data.empty()) return snapshot(wallpaper);
    if (command != "extensions.setEnabled" || data.size() != 2 || !data.contains("id") || !data["id"].is_string()
        || !data.contains("enabled") || !data["enabled"].is_boolean())
        return {400, "无效扩展操作或参数", {}};

    if (data["id"] == wallpaper.id) return snapshot(wallpaper, data["enabled"].get<bool>());
    for (const auto& [id, name] : musicSources) {
        if (data["id"] == id) return {403, "内置音源始终启用", {}};
    }
    return {404, "未知扩展", {}};
}
}
