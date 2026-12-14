#pragma once
#include "../../third_party/json.hpp"
#include <map>
#include <unordered_map>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <vector>

namespace musxi {

// A prefix is valid only between consecutive commits of the same session.
class TrackRevision {
    using Json=nlohmann::json;
    std::uint64_t session_=0, revision_=0;
    size_t prefix_=0;
public:
    void reset() { ++session_; revision_=0; prefix_=0; }
    void changed(size_t prefix=0) { ++revision_; prefix_=prefix; }
    void replace(Json& rows,const Json& next) {
        if(!next.is_array())throw std::invalid_argument("Invalid playlist tracks");
        size_t prefix=0;
        while(prefix<rows.size() && prefix<next.size() && rows[prefix]==next[prefix])++prefix;
        if(prefix==rows.size() && prefix==next.size())return;
        rows=next;
        changed(prefix);
    }
    Json snapshot(const std::string& scope) const {
        return {{"session",scope+"-"+std::to_string(session_)},{"revision",revision_},{"unchangedPrefix",prefix_}};
    }
};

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
    std::unordered_map<std::string,int> positions_;
    TrackRevision version_;
public:
    const TrackRevision& version() const { return version_; }
    const Json& tracks() const { return tracks_; }
    const Json& folders() const { return folders_; }

    int indexOf(const std::string& id) const {
        const auto found=positions_.find(id);
        return found==positions_.end()?-1:found->second;
    }

    // Keep the live catalog's revision and references when publishing a worker-built index.
    void publish(LibraryCatalog& prepared) {
        tracks_.swap(prepared.tracks_);
        folders_.swap(prepared.folders_);
        members_.swap(prepared.members_);
        positions_.swap(prepared.positions_);
        version_.changed();
    }

    // Build positions in catalog order, counting repeated membership only once.
    void replace(Json tracks, Json folders = Json::array()) {
        decltype(members_) next;
        decltype(positions_) nextPositions;
        nextPositions.reserve(tracks.size());
        for(size_t i=0;i<tracks.size();++i) {
            const auto key=tracks[i].find("id");
            if(key!=tracks[i].end() && key->is_string())
                nextPositions.emplace(key->get_ref<const std::string&>(),static_cast<int>(i));
            const auto it=tracks[i].find("folders");
            if(it==tracks[i].end())continue;
            for(const auto& id:*it) {
                if(!id.is_string())continue;
                auto& positions=next[id.get_ref<const std::string&>()];
                if(positions.empty() || positions.back()!=i)positions.push_back(i);
            }
        }
        // Folder projections can reorder when membership changes. Invalidate all
        // their pages together rather than using a prefix of the unfiltered list.
        if(tracks_!=tracks)version_.changed();
        tracks_.swap(tracks);
        folders_.swap(folders);
        members_.swap(next);
        positions_.swap(nextPositions);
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
