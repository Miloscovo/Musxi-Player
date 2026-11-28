#pragma once
#include <filesystem>
#include <functional>
#include <string>

namespace musxi::cef_adapter {
std::string runSandboxFixture(const std::filesystem::path& package,const std::string& digest,
    const std::string& publicPoint,const std::string& operation,const std::function<std::string(const std::string&)>& broker);
}
