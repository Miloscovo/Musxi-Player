#pragma once
#include "../../third_party/json.hpp"
#include "music_source_id.hpp"
#include <algorithm>
#include <string>
#include <utility>

namespace musxi {

// Public connection status only. Credentials stay with the platform service.
class AccountState {
    using Json = nlohmann::json;
    Json rows_ = Json::array();
    bool connected_ = false;
public:
    const Json& rows() const { return rows_; }
    const bool& connected() const { return connected_; }
    void setConnected(bool connected) { connected_=connected; }
    void update(Json rows,bool connected) {
        rows_=std::move(rows);
        connected_=connected;
    }
    bool platformConnected(const std::string& platform) const {
        return std::any_of(rows_.begin(),rows_.end(),[&](const Json& account){
            return account.value("platform","")==platform && account.value("connected",false);
        });
    }
    bool playlistReady(const std::string& id,bool refreshing) const {
        if(rows_.empty())return connected_;
        if(id=="musxi:cloud-favorites")return connected_ && !refreshing;
        const auto platform=musicPlatformOf(id);
        for(const auto& account:rows_)if(account.value("platform","")==platform)
            return account.value("connected",false) && account.value("playlistsReady",true);
        return false;
    }
};
}
