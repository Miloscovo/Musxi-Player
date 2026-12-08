#pragma once
#include <cstdint>
#include "../application/application.hpp"
#include "../../third_party/json.hpp"

namespace musxi::cef_adapter {
inline constexpr char WallpaperExtensionId[] = "musxi.webwallgl";

struct ExtensionState {
    std::uint64_t revision = 0;
    nlohmann::json fields;
};

LibraryReply extensionsCommand(const std::string& command, const std::string& params);
}
