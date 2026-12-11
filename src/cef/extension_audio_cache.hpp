#pragma once
#include "extension_broker.hpp"
#include <atomic>

namespace musxi::cef_adapter {
// Called by the host only. The path comes from a fresh host-owned cache entry.
std::filesystem::path cacheExtensionAudio(const std::filesystem::path& profile,
    const ExtensionBroker&,std::wstring_view url,const nlohmann::json& headers,
    std::span<const std::wstring> hosts,const std::atomic_bool& cancelled,
    std::chrono::seconds budget=std::chrono::seconds(60));
}
