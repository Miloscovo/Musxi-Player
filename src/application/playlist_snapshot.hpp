#pragma once
#include "../../third_party/json.hpp"
#include <filesystem>

namespace musxi {
class PlaylistSnapshots {
public:
    nlohmann::json load(const std::filesystem::path& file,const nlohmann::json& session);
    bool save(const std::filesystem::path& file,const nlohmann::json& data);
    bool empty() const { return accounts_.empty(); }
    void clear() { accounts_.clear(); }

private:
    nlohmann::json accounts_=nlohmann::json::object();
};
}
