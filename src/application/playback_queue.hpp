#pragma once
#include "../../third_party/json.hpp"
#include <algorithm>
#include <cstdint>
#include <mutex>
#include <unordered_map>
#include <string>
#include <utility>

namespace musxi {

class PlaybackQueue {
    using Json = nlohmann::json;
    Json rows_ = Json::array();
    std::uint64_t revision_ = 0;
    int cursor_ = -1;
    // Only the history worker visits rows off the application thread.
    mutable std::mutex mutex_;
    mutable std::unordered_map<std::string,int> positions_;
    mutable bool indexed_=true;

    void ensureIndex() const {
        if(indexed_)return;
        positions_.clear();
        positions_.reserve(rows_.size());
        for(int i=0;i<static_cast<int>(rows_.size());++i)
            positions_.emplace(rows_[i].value("id",""),i);
        indexed_=true;
    }
    void append(const Json& row) {
        const auto id=row.value("id","");
        if(!positions_.emplace(id,static_cast<int>(rows_.size())).second)return;
        try {rows_.push_back(row);}
        catch(...) {positions_.erase(id);throw;}
        ++revision_;
    }
    void invalidate() {indexed_=false;++revision_;}

    void eraseAt(int index) {
        rows_.erase(rows_.begin()+index);
        invalidate();
        if(index<=cursor_)--cursor_;
    }

public:
    const Json& rows() const { return rows_; }
    const int& cursor() const { return cursor_; }
    std::uint64_t revision() const { return revision_; }
    template<class Project>
    Json snapshotRow(std::uint64_t version,size_t index,Project project) const {
        std::lock_guard lock(mutex_);
        if(version!=revision_)throw std::runtime_error("Queue changed during snapshot");
        return project(rows_.at(index));
    }
    void replace(Json rows) {
        std::lock_guard lock(mutex_);
        rows_=std::move(rows);invalidate();
    }
    void select(int index) { cursor_=index; }
    void clear() {
        std::lock_guard lock(mutex_);
        if(!rows_.empty())++revision_;
        rows_.clear();positions_.clear();indexed_=true;cursor_=-1;
    }
    void truncate(size_t length) {
        std::lock_guard lock(mutex_);
        if(length>=rows_.size())return;
        rows_.erase(rows_.begin()+length,rows_.end());
        if(cursor_>=static_cast<int>(length))cursor_=-1;
        invalidate();
    }
    int find(const std::string& id) const {
        ensureIndex();
        const auto hit=positions_.find(id);
        return hit==positions_.end()?-1:hit->second;
    }
    void enqueue(const Json& row) {
        std::lock_guard lock(mutex_);
        ensureIndex();append(row);
    }
    template<class Rows>
    void appendPlaylist(const Rows& tracks) {
        std::lock_guard lock(mutex_);
        ensureIndex();
        const auto count=tracks.size();
        for(size_t i=0;i<count;++i)append(tracks[i]);
    }
    bool remove(const std::string& id) {
        std::lock_guard lock(mutex_);
        const auto index=find(id);
        if(index<0)return false;
        eraseAt(index);
        return true;
    }
    bool insertNext(Json row,const std::string& playingId) {
        std::lock_guard lock(mutex_);
        const auto id=row.value("id","");
        const int index=find(id);
        if(index>=0) {
            if(id==playingId)return false;
            eraseAt(index);
        }
        rows_.insert(rows_.begin()+std::clamp(cursor_+1,0,static_cast<int>(rows_.size())),std::move(row));
        invalidate();
        return true;
    }
    template<class Predicate>
    void removeMatching(Predicate matches) {
        std::lock_guard lock(mutex_);
        int index=0,removedBefore=0;
        const auto before=rows_.size();
        rows_.erase(std::remove_if(rows_.begin(),rows_.end(),[&](const Json& row){
            const bool remove=matches(row.value("id",""));
            if(index++<=cursor_ && remove)++removedBefore;
            return remove;
        }),rows_.end());
        if(rows_.size()!=before)invalidate();
        cursor_-=removedBefore;
    }
    void replaceTrack(const std::string& id,const Json& track) {
        std::lock_guard lock(mutex_);
        const int index=find(id);
        if(index<0 || rows_[index]==track)return;
        const auto resolved=track.value("id","");
        const int duplicate=find(resolved);
        rows_[index]=track;
        ++revision_;
        if(id!=resolved) {
            indexed_=false;
            if(duplicate>=0)eraseAt(std::max(index,duplicate));
        }
    }
    void resolve(const std::string& requestedId,const Json& track) {
        replaceTrack(requestedId,track);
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
