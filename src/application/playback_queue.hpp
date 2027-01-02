#pragma once
#include "../../third_party/json.hpp"
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <limits>
#include <mutex>
#include <optional>
#include <stdexcept>
#include <unordered_map>
#include <string>
#include <utility>
#include <vector>

namespace musxi {

class PlaybackQueue {
    using Json = nlohmann::json;
public:
    class EntryHandle {
        friend class PlaybackQueue;
        std::string id_;
        std::uint64_t queueId_,serial_;
        EntryHandle(std::string id,std::uint64_t queueId,std::uint64_t serial)
            :id_(std::move(id)),queueId_(queueId),serial_(serial){}
    public:
        bool operator==(const EntryHandle& other) const {
            return queueId_==other.queueId_ && serial_==other.serial_;
        }
    };

private:
    Json rows_ = Json::array();
    // One serial per row, in queue order. A lazy index rebuild only changes positions.
    std::vector<std::uint64_t> entrySerials_;
    const std::uint64_t queueId_=allocateQueueId();
    std::uint64_t lastEntrySerial_=0;
    std::uint64_t revision_ = 0;
    int selected_ = -1;
    // Detached playback has a gap after the predecessor, including before row zero.
    std::optional<int> predecessor_;
    // Only the history worker visits rows off the application thread.
    mutable std::mutex mutex_;
    struct Position {
        int first;
        bool repeated=false;
    };
    mutable std::unordered_map<std::string,Position> positions_;
    mutable bool indexed_=true;

    static std::uint64_t allocateQueueId() {
        static std::atomic<std::uint64_t> last{0};
        auto current=last.load(std::memory_order_relaxed);
        do {
            if(current==(std::numeric_limits<std::uint64_t>::max)())throw std::overflow_error("Queue identity exhausted");
        } while(!last.compare_exchange_weak(current,current+1,std::memory_order_relaxed));
        return current+1;
    }
    std::uint64_t allocateEntrySerials(std::size_t count) {
        if(count>(std::numeric_limits<std::uint64_t>::max)()-lastEntrySerial_)
            throw std::overflow_error("Queue entry identity exhausted");
        const auto previous=lastEntrySerial_;
        lastEntrySerial_+=count;
        return previous;
    }
    // Bulk replacement preserves raw rows for history validation. Only valid IDs are addressable.
    static const std::string* rowId(const Json& row) {
        const auto id=row.find("id");
        if(id==row.end())return nullptr;
        const auto* key=id->get_ptr<const std::string*>();
        return key && !key->empty()?key:nullptr;
    }
    static const std::string& requiredId(const Json& row) {
        const auto& id=row.at("id").get_ref<const std::string&>();
        if(id.empty())throw std::invalid_argument("Empty queue track ID");
        return id;
    }
    void ensureIndex() const {
        if(indexed_)return;
        positions_.clear();
        positions_.reserve(rows_.size());
        for(int i=0;i<static_cast<int>(rows_.size());++i) {
            const auto* id=rowId(rows_[i]);
            if(!id)continue;
            const auto [position,inserted]=positions_.try_emplace(*id,Position{i});
            if(!inserted)position->second.repeated=true;
        }
        indexed_=true;
    }
    void append(const Json& row) {
        const auto [position,inserted]=positions_.try_emplace(requiredId(row),Position{static_cast<int>(rows_.size())});
        if(!inserted)return;
        try {insertRow(rows_.size(),row);}
        catch(...) {positions_.erase(position);throw;}
        ++revision_;
    }
    void invalidate() {indexed_=false;++revision_;}

    void insertRow(std::size_t index,Json row) {
        entrySerials_.push_back(allocateEntrySerials(1)+1);
        try {rows_.push_back(std::move(row));}
        catch(...) {
            entrySerials_.pop_back();
            throw;
        }
        if(index+1<rows_.size()) {
            std::rotate(rows_.begin()+index,rows_.end()-1,rows_.end());
            std::rotate(entrySerials_.begin()+index,entrySerials_.end()-1,entrySerials_.end());
        }
    }
    void adjustAfterRemoval(int countThroughCursor,bool removedSelection) {
        const int position=cursor()-countThroughCursor;
        if(predecessor_ || removedSelection) {
            selected_=-1;
            predecessor_=position;
        } else selected_=position;
    }
    void eraseAt(int index) {
        rows_.erase(rows_.begin()+index);
        entrySerials_.erase(entrySerials_.begin()+index);
        invalidate();
        adjustAfterRemoval(index<=cursor(),index==selected_);
    }

public:
    // The application thread owns the queue. The history worker uses snapshotRow only.
    const Json& rows() const { return rows_; }
    int cursor() const { return predecessor_.value_or(selected_); }
    const int& selection() const { return selected_; }
    bool detached() const { return predecessor_.has_value(); }
    std::uint64_t revision() const { return revision_; }
    template<class Project>
    Json snapshotRow(std::uint64_t version,size_t index,Project project) const {
        std::lock_guard lock(mutex_);
        if(version!=revision_)throw std::runtime_error("Queue changed during snapshot");
        return project(rows_.at(index));
    }
    void replace(Json rows) {
        std::lock_guard lock(mutex_);
        if(!rows.is_array())throw std::invalid_argument("Playback queue must be an array");
        std::vector<std::uint64_t> serials(rows.size());
        auto serial=allocateEntrySerials(serials.size());
        for(auto& entry:serials)entry=++serial;
        rows_=std::move(rows);
        entrySerials_.swap(serials);
        if(cursor()>=static_cast<int>(rows_.size()))select(-1);
        else detachSelection();
        invalidate();
    }
    void detachSelection() {
        if(selected_>=0)adjustAfterRemoval(0,true);
    }
    void select(int index) {
        selected_=index>=0 && static_cast<std::size_t>(index)<rows_.size()?index:-1;
        predecessor_.reset();
    }
    void clear() {
        std::lock_guard lock(mutex_);
        if(!rows_.empty())++revision_;
        rows_.clear();entrySerials_.clear();positions_.clear();indexed_=true;select(-1);
    }
    void truncate(size_t length) {
        std::lock_guard lock(mutex_);
        if(length>=rows_.size())return;
        rows_.erase(rows_.begin()+length,rows_.end());
        entrySerials_.resize(length);
        if(cursor()>=static_cast<int>(length))select(-1);
        invalidate();
    }
    int find(const std::string& id) const {
        ensureIndex();
        const auto hit=positions_.find(id);
        return hit==positions_.end()?-1:hit->second.first;
    }
    std::optional<EntryHandle> entryAt(int index) const {
        if(index<0 || static_cast<std::size_t>(index)>=entrySerials_.size())return std::nullopt;
        const auto* id=rowId(rows_[index]);
        if(!id || find(*id)!=index)return std::nullopt;
        return EntryHandle(*id,queueId_,entrySerials_[index]);
    }
    int findEntry(const EntryHandle& entry) const {
        if(entry.queueId_!=queueId_)return -1;
        ensureIndex();
        const auto hit=positions_.find(entry.id_);
        if(hit==positions_.end())return -1;
        const auto index=hit->second.first;
        if(entrySerials_[index]==entry.serial_)return index;
        if(!hit->second.repeated)return -1;
        // A previously indexed row may have moved behind a duplicate. Serials are unique per queue.
        const auto match=std::find(entrySerials_.begin()+index+1,entrySerials_.end(),entry.serial_);
        return match==entrySerials_.end()?-1:static_cast<int>(match-entrySerials_.begin());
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
    bool move(int fromIndex,int toIndex) {
        std::lock_guard lock(mutex_);
        const int count=static_cast<int>(rows_.size());
        if(fromIndex<0 || fromIndex>=count || toIndex<0 || toIndex>=count)return false;
        if(fromIndex==toIndex)return true;
        const auto rotateRange=[&](auto& values) {
            auto begin=values.begin();
            if(fromIndex<toIndex)std::rotate(begin+fromIndex,begin+fromIndex+1,begin+toIndex+1);
            else std::rotate(begin+toIndex,begin+fromIndex,begin+fromIndex+1);
        };
        rotateRange(rows_);
        rotateRange(entrySerials_);
        const auto adjustCursor=[&](int cur) {
            if(cur==fromIndex)return toIndex;
            if(fromIndex<cur && cur<=toIndex)return cur-1;
            if(toIndex<=cur && cur<fromIndex)return cur+1;
            return cur;
        };
        if(predecessor_)predecessor_=adjustCursor(*predecessor_);
        else if(selected_>=0)selected_=adjustCursor(selected_);
        invalidate();
        return true;
    }
    bool insertNext(Json row,const std::string& playingId) {
        std::lock_guard lock(mutex_);
        const auto& id=requiredId(row);
        const int index=find(id);
        if(index<0) {
            insertRow(std::clamp(cursor()+1,0,static_cast<int>(rows_.size())),std::move(row));
            invalidate();
            return true;
        }
        if(id==playingId)return false;
        const int position=cursor()-(index<=cursor());
        const auto destination=std::clamp(position+1,0,static_cast<int>(rows_.size())-1);
        // The legacy move replaces the row's metadata and advances the version twice.
        const auto moveToNext=[&](auto& values) {
            auto begin=values.begin();
            if(index<destination)std::rotate(begin+index,begin+index+1,begin+destination+1);
            else std::rotate(begin+destination,begin+index,begin+index+1);
        };
        rows_[index]=std::move(row);
        moveToNext(rows_);
        moveToNext(entrySerials_);
        if(predecessor_)predecessor_=position;
        else selected_=position;
        invalidate();
        ++revision_;
        return true;
    }
    template<class Predicate>
    void removeMatching(Predicate matches) {
        std::lock_guard lock(mutex_);
        // Evaluate all predicates before moving either column, so a throw leaves the queue intact.
        auto& rows=rows_.get_ref<Json::array_t&>();
        std::vector<std::size_t> removed;
        int removedBefore=0;
        bool removedSelection=false;
        for(std::size_t index=0;index<rows.size();++index) {
            const auto* id=rowId(rows[index]);
            if(!id || !matches(*id))continue;
            removed.push_back(index);
            if(static_cast<int>(index)<=cursor())++removedBefore;
            if(static_cast<int>(index)==selected_)removedSelection=true;
        }
        if(removed.empty())return;
        auto nextRemoved=removed.begin();
        auto write=removed.front();
        for(auto read=write;read<rows.size();++read) {
            if(nextRemoved!=removed.end() && read==*nextRemoved) {++nextRemoved;continue;}
            rows[write]=std::move(rows[read]);
            entrySerials_[write++]=entrySerials_[read];
        }
        rows.erase(rows.begin()+write,rows.end());
        entrySerials_.resize(write);
        adjustAfterRemoval(removedBefore,removedSelection);
        invalidate();
    }
    void replaceTrack(const std::string& id,const Json& track) {
        std::lock_guard lock(mutex_);
        const int index=find(id);
        if(index<0 || rows_[index]==track)return;
        const auto& resolved=requiredId(track);
        const bool rekey=id!=resolved;
        const int duplicate=find(resolved);
        if(rekey && duplicate>=0 && duplicate<index) {
            // This row loses the legacy collision. Keep the earlier row and its handle.
            eraseAt(index);
            ++revision_;
            return;
        }
        Json replacement=track;
        if(rekey)entrySerials_[index]=allocateEntrySerials(1)+1; // A → B → A must not revive the old handle.
        rows_[index]=std::move(replacement);
        ++revision_;
        if(rekey) {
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
    std::optional<PlaybackQueue::EntryHandle> entry_;
    std::string target_;
public:
    const Json& pending() const { return pending_; }
    const auto& pendingEntry() const { return entry_; }
    const std::string& target() const { return target_; }
    void schedule(Json request,std::optional<PlaybackQueue::EntryHandle> entry) {
        target_=request.value("id","");
        pending_=std::move(request);
        entry_=std::move(entry);
    }
    void retarget(std::string id) { target_=std::move(id); }
    void cancelPending() { pending_=nullptr;entry_.reset(); }
    auto take() { return std::make_pair(std::exchange(pending_,nullptr),std::exchange(entry_,std::nullopt)); }
};
}
