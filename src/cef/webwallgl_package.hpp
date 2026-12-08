#pragma once
#include <filesystem>
#include <string_view>
#include "../../third_party/json.hpp"

namespace musxi::cef_adapter {
nlohmann::json selectWebWallglPackage(const std::filesystem::path& root,const std::string& hostVersion,
                                    std::string_view publicPoint);
}
