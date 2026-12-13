#pragma once
#include "../../third_party/json.hpp"
#include <algorithm>
#include <cstdint>
#include <set>
#include <string>
#include <utility>

namespace musxi {

class PlaybackQueue {
    using Json = nlohmann::json;
    Json rows_ = Json::array();
    int cursor_ = -1;
    std::uint64_t revision_ = 0;

    void eraseAt(int index) {
        rows_.erase(rows_.begin()+index);
        if(index<=cursor_)--cursor_;
    }

public:
    const Json& rows() const { return rows_; }
    const int& cursor() const { return cursor_; }
    std::uint64_t revision() const { return revision_; }
    void replace(Json rows) {
        if(rows_==rows)return;
        rows_=std::move(rows);
        ++revision_;
    }
    void select(int index) { cursor_=index; }
    void clear() {
        if(!rows_.empty())++revision_;
        rows_.clear();cursor_=-1;
    }

    int find(const std::string& id) const {
        for(int i=0;i<static_cast<int>(rows_.size());++i)
            if(rows_[i].value("id","")==id)return i;
        return -1;
    }
    void enqueue(const Json& row) {
        if(find(row.value("id",""))>=0)return;
        rows_.push_back(row);
        ++revision_;
    }
    template<class Rows>
    void appendPlaylist(const Rows& tracks) {
        std::set<std::string> ids;
        for(const auto& row:rows_)ids.insert(row.value("id",""));
        for(size_t i=0;i<tracks.size();++i)
            if(ids.insert(tracks[i].value("id","")).second) {
                rows_.push_back(tracks[i]);
                ++revision_;
            }
    }
    bool remove(const std::string& id) {
        const auto index=find(id);
        if(index<0)return false;
        eraseAt(index);
        ++revision_;
        return true;
    }
    bool insertNext(Json row,const std::string& playingId) {
        const auto id=row.value("id","");
        const int index=find(id);
        if(index>=0) {
            if(id==playingId)return false;
            if(index==cursor_+1 && rows_[index]==row)return true;
            eraseAt(index);
        }
        ++revision_;
        rows_.insert(rows_.begin()+std::clamp(cursor_+1,0,static_cast<int>(rows_.size())),std::move(row));
        return true;
    }
    template<class Predicate>
    void removeMatching(Predicate matches) {
        int index=0,removedBefore=0;
        rows_.erase(std::remove_if(rows_.begin(),rows_.end(),[&](const Json& row){
            const bool remove=matches(row.value("id",""));
            if(index++<=cursor_ && remove)++removedBefore;
            return remove;
        }),rows_.end());
        if(index!=static_cast<int>(rows_.size()))++revision_;
        cursor_-=removedBefore;
    }
    void replaceTrack(const std::string& id,const Json& track) {
        for(auto& row:rows_)if(row.value("id","")==id && row!=track) {
            row=track;
            ++revision_;
        }
    }
    void resolve(const std::string& requestedId,const Json& track) {
        replaceTrack(requestedId,track);
        const auto previousSize=rows_.size();
        std::set<std::string> ids;
        rows_.erase(std::remove_if(rows_.begin(),rows_.end(),[&](const Json& row){
            return !ids.insert(row.value("id","")).second;
        }),rows_.end());
        if(rows_.size()!=previousSize)++revision_;
    }
};

class PlaybackIntent {
    using Json = nlohmann::json;
    Json pending_ = nullptr;
    std::string target_;
public:
    const Json& pending() const { return pending_; }
    const std::string& target() const { return target_; }
    void schedule(Json request) {
        target_=request.value("id","");
        pending_=std::move(request);
    }
    void retarget(std::string id) { target_=std::move(id); }
    void cancelPending() { pending_=nullptr; }
    Json take() { return std::exchange(pending_,nullptr); }
};
}
