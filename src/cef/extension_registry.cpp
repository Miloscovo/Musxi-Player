#include "extension_registry.hpp"
#include "dynamic_wallpaper.hpp"
#include "extension_packages.hpp"
#include "extension_preferences.hpp"
#include "extension_worker.hpp"
#include <map>
#include <set>

namespace musxi::cef_adapter {
namespace {
using Json = nlohmann::json;
namespace fs = std::filesystem;
std::mutex registryMutex;
fs::path preferencesPath;
Json lastEntries;
std::uint64_t revision = 0;
std::uint64_t wallpaperRevision = 0;
bool registryClosing=false;

struct WorkerSession {
    std::string approval;
    std::shared_ptr<ExtensionWorker> worker;
};
std::map<std::string, WorkerSession> workers;
std::set<std::string> invalidated;

void stopWorkers() {
    for (const auto& [id, entry] : workers) {entry.worker->stop();invalidated.insert(id);}
    workers.clear();
}

Json approvedPreferences() {
    auto prefs = readExtensionPreferences(preferencesPath);
    if (!prefs.contains("musicSourceApprovals")) prefs["musicSourceApprovals"] = Json::object();
    if (!prefs["musicSourceApprovals"].is_object()) throw std::runtime_error("invalid_extension_preferences");
    return prefs;
}

bool isEnabled(const Json& source, const Json& prefs) {
    const auto& id = source.at("id").get_ref<const std::string&>();
    const auto& enabled = prefs.at("enabled");
    const auto& approvals = prefs.at("musicSourceApprovals");
    return enabled.contains(id) && enabled.at(id) == true && approvals.contains(id)
        && approvals.at(id) == source.at("approval");
}

auto findSource(const Json& sources, const std::string& id) {
    return std::find_if(sources.begin(), sources.end(), [&](const auto& source){return source.at("id") == id;});
}

void reconcile(const Json& sources, const Json& prefs) {
    for (auto it = workers.begin(); it != workers.end();) {
        const auto source = findSource(sources, it->first);
        if (source == sources.end() || it->second.approval != source->at("approval").get_ref<const std::string&>()
            || !isEnabled(*source, prefs)) {
            it->second.worker->stop();
            invalidated.insert(it->first);
            it = workers.erase(it);
        } else ++it;
    }
}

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

LibraryReply snapshot(const SwitchableExtension& extension, const Json& sources, const Json& prefs,
                      std::optional<bool> enabled = std::nullopt) {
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
    for (auto source : sources) {
        const auto worker = workers.find(source.at("id").get<std::string>());
        const bool active = isEnabled(source, prefs);
        const bool starting = active && worker != workers.end() && worker->second.worker->starting();
        const bool failed = active && !starting && worker != workers.end() && worker->second.worker->circuitOpen();
        source.update(Json{{"point", "MusicSourceProvider"}, {"canDisable", true}, {"enabled", active},
            {"state", !active ? "disabled" : starting ? "starting" : failed ? "failed" :
                worker != workers.end() && worker->second.worker->running() ? "running" : "idle"}});
        if (failed) source["reason"] = {{"code", "extension_worker_circuit_open"}, {"retryable", true}};
        entries.push_back(std::move(source));
    }
    if (lastEntries != entries || wallpaperRevision != state.revision) {
        ++revision;
        lastEntries = entries;
        wallpaperRevision = state.revision;
    }
    return {0, {}, Json{{"revision", revision}, {"extensions", std::move(entries)}}.dump()};
}
}

void initExtensionRegistry(const fs::path& profile) {
    preferencesPath = profile/L"extensions.json";
    registryClosing=false;
}

std::vector<std::string> takeMusicSourceInvalidations() {
    std::unique_lock lock(registryMutex,std::try_to_lock);
    if(!lock.owns_lock())return {};
    std::vector<std::string> ids(invalidated.begin(),invalidated.end());
    invalidated.clear();
    return ids;
}

void shutdownExtensionRegistry() {
    std::lock_guard lock(registryMutex);
    registryClosing=true;
    stopWorkers();
}

bool bindMusicSourceWorker(const std::string& id, const std::string& approval, std::shared_ptr<ExtensionWorker> worker) {
    std::lock_guard lock(registryMutex);
    if(registryClosing)return false;
    try {
        const auto sources = installedMusicSources();
        std::lock_guard prefsLock(extensionPreferencesMutex);
        const auto source = findSource(sources, id);
        if (!worker || source == sources.end() || source->at("approval").get_ref<const std::string&>() != approval
            || !isEnabled(*source, approvedPreferences())) return false;
        return workers.try_emplace(id, WorkerSession{approval, std::move(worker)}).second;
    } catch (const std::exception&) { return false; }
}

Json enabledMusicSources() {
    std::lock_guard lock(registryMutex);
    if(registryClosing)return Json::array();
    const auto sources=installedMusicSources();
    std::lock_guard prefsLock(extensionPreferencesMutex);
    const auto prefs=approvedPreferences();
    reconcile(sources,prefs);
    Json enabled=Json::array();
    for(const auto& source:sources)if(isEnabled(source,prefs))enabled.push_back(source);
    return enabled;
}

std::shared_ptr<ExtensionWorker> musicSourceWorker(const std::string& id,const std::string& approval) {
    std::lock_guard lock(registryMutex);
    const auto found=workers.find(id);
    if(found==workers.end() || found->second.approval!=approval)return {};
    return found->second.worker;
}

void reconcileMusicSourceWorkers() {
    std::lock_guard lock(registryMutex);
    try {
        const auto sources = installedMusicSources();
        std::lock_guard prefsLock(extensionPreferencesMutex);
        auto prefs = approvedPreferences();
        reconcile(sources, prefs);
        auto& approvals = prefs["musicSourceApprovals"];
        const auto count = approvals.size();
        for (auto it = approvals.begin(); it != approvals.end();) {
            const auto source = findSource(sources, it.key());
            if (source == sources.end() || !isEnabled(*source, prefs)) {
                prefs["enabled"].erase(it.key());
                it = approvals.erase(it);
            } else ++it;
        }
        if (approvals.size() != count) saveExtensionJson(preferencesPath, prefs);
    } catch (const std::exception&) {
        stopWorkers();
    }
}

LibraryReply extensionsCommand(const std::string& command, const std::string& params) {
    const auto data = Json::parse(params);
    const bool list = command == "extensions.list" && data.empty();
    const bool toggle = command == "extensions.setEnabled" && data.contains("enabled") && data["enabled"].is_boolean()
        && (data.size() == 2 || (data.size() == 3 && data.contains("approval") && data["approval"].is_string()));
    const bool retry = command == "extensions.retry" && data.size() == 1;
    if (!list && ((!toggle && !retry) || !data.contains("id") || !data["id"].is_string()))
        return {400, "无效扩展操作或参数", {}};

    const auto id = list ? std::string{} : data.at("id").get<std::string>();
    const bool wallpaperToggle = toggle && id == wallpaper.id && data.size() == 2;
    if (id == wallpaper.id && !wallpaperToggle) return {400, "无效扩展操作或参数", {}};
    for (const auto& [builtin, name] : musicSources) {
        if (id == builtin) return {403, "内置音源始终启用", {}};
    }

    std::lock_guard lock(registryMutex);
    Json sources = Json::array();
    Json prefs = {{"enabled", Json::object()}, {"musicSourceApprovals", Json::object()}};
    try {
        sources = installedMusicSources(toggle && !wallpaperToggle && data.at("enabled") == true);
        std::lock_guard prefsLock(extensionPreferencesMutex);
        prefs = approvedPreferences();
        reconcile(sources, prefs);
        if (!list && !wallpaperToggle) {
            const auto source = findSource(sources, id);
            if (source == sources.end()) return {404, "未知扩展", {}};
            if (toggle) {
                const bool next = data.at("enabled").get<bool>();
                if (next && !isEnabled(*source, prefs) &&
                    (!data.contains("approval") || data.at("approval") != source->at("approval")))
                    return {409, "请确认当前版本及其权限后启用音源", {}};
                if (next != isEnabled(*source, prefs) || (!next && prefs["musicSourceApprovals"].contains(id))) {
                    if (next) {
                        prefs["enabled"][id] = true;
                        prefs["musicSourceApprovals"][id] = source->at("approval");
                    } else {
                        prefs["enabled"].erase(id);
                        prefs["musicSourceApprovals"].erase(id);
                    }
                    saveExtensionJson(preferencesPath, prefs);
                    reconcile(sources, prefs);
                }
            } else {
                const auto worker = workers.find(id);
                if (worker == workers.end() || !worker->second.worker->circuitOpen())
                    return {409, "此音源当前无需重试", {}};
                worker->second.worker->retry();
            }
        }
    } catch (const std::exception&) {
        if (!list && !wallpaperToggle) return {500, "无法读取或保存外置音源配置", {}};
        stopWorkers();
    }
    return snapshot(wallpaper, sources, prefs, wallpaperToggle ? std::optional(data.at("enabled").get<bool>()) : std::nullopt);
}
}
