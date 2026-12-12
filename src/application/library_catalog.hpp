#pragma once
#include "../../third_party/json.hpp"
#include <map>
#include <string>
#include <vector>

namespace musxi {

// A view lives only for the synchronous read. Catalog replacement invalidates it.
class TrackView {
    using Json = nlohmann::json;
    const Json& rows_;
    const std::vector<size_t>* indices_;
public:
    explicit TrackView(const Json& rows, const std::vector<size_t>* indices = nullptr)
        : rows_(rows), indices_(indices) {}
    size_t size() const { return indices_ ? indices_->size() : rows_.size(); }
    const Json& operator[](size_t i) const { return rows_.at(indices_ ? indices_->at(i) : i); }
};

class LibraryCatalog {
    using Json = nlohmann::json;
    Json tracks_ = Json::array(), folders_ = Json::array();
    std::map<std::string,std::vector<size_t>> members_;
public:
    const Json& tracks() const { return tracks_; }
    const Json& folders() const { return folders_; }

    // Build positions in catalog order, counting repeated membership only once.
    void replace(Json tracks, Json folders = Json::array()) {
        decltype(members_) next;
        for(size_t i=0;i<tracks.size();++i) {
            const auto it=tracks[i].find("folders");
            if(it==tracks[i].end())continue;
            for(const auto& id:*it) {
                if(!id.is_string())continue;
                auto& positions=next[id.get_ref<const std::string&>()];
                if(positions.empty() || positions.back()!=i)positions.push_back(i);
            }
        }
        tracks_.swap(tracks);
        folders_.swap(folders);
        members_.swap(next);
    }

    TrackView view(const std::string& folder) const {
        if(folder.empty())return TrackView(tracks_);
        static const std::vector<size_t> empty;
        const auto found=members_.find(folder);
        return TrackView(tracks_,found==members_.end()?&empty:&found->second);
    }

    Json playlists() const {
        auto result=Json::array();
        for(const auto& folder:folders_) {
            const auto id=folder.at("id").get<std::string>();
            result.push_back({{"id",id},{"name",folder.at("name")},{"artist",""},{"cover",""},
                {"duration",0},{"count",view(id).size()},{"editable",false}});
        }
        return result;
    }
};
}
