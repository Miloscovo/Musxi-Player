// The history file is the commit point. Never write to its active queue slot.
namespace historyStore {
constexpr size_t legacyBytes=8*1024*1024, legacyRows=10000;
constexpr size_t maxRows=200000, maxBytes=128*1024*1024;
struct QueueLimit {};
struct Snapshot {
    fs::path history;
    std::uint64_t revision=0;
    Json reference=nullptr;
    bool oversized=false;
    bool matches(const fs::path& file) const {
        return history==file && revision==playbackQueue.revision();
    }
};
Snapshot committed;

// Two players sharing a profile must not choose and replace the same inactive slot.
class WriterLock {
    HANDLE handle_;
public:
    explicit WriterLock(fs::path file) {
        file+=L".lock";
        handle_=CreateFileW(file.c_str(),GENERIC_WRITE|DELETE,0,nullptr,OPEN_ALWAYS,
            FILE_ATTRIBUTE_TEMPORARY|FILE_FLAG_DELETE_ON_CLOSE,nullptr);
        if(handle_==INVALID_HANDLE_VALUE)throw std::runtime_error("Playback history busy");
    }
    WriterLock(const WriterLock&)=delete;
    WriterLock& operator=(const WriterLock&)=delete;
    ~WriterLock(){CloseHandle(handle_);}
};

fs::path slotPath(fs::path file,int slot) {
    if(slot!=0 && slot!=1)throw std::runtime_error("Invalid queue slot");
    file+=slot?L".queue1":L".queue0";
    return file;
}
template<class Write>
void publish(const fs::path& file,Write write) {
    auto temporary=file;temporary+=L".tmp";
    try {
        std::ofstream out(temporary,std::ios::binary);
        out.exceptions(std::ios::badbit|std::ios::failbit);
        write(out);
        out.close();
        if(!MoveFileExW(temporary.c_str(),file.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH))
            throw std::runtime_error("History replace failed");
    } catch(...) {
        DeleteFileW(temporary.c_str());
        throw;
    }
}
Json readRecord(const fs::path& file) {
    if(fs::file_size(file)>legacyBytes)throw std::runtime_error("Playback record too large");
    std::ifstream input(file,std::ios::binary);
    if(!input)throw std::runtime_error("Cannot open playback history");
    input.exceptions(std::ios::badbit);
    return Json::parse(input);
}
int inactiveSlot(const fs::path& file) {
    if(fs::exists(file)) {
        try {
            const auto saved=readRecord(file);
            if(saved.at("version")==2 && saved.at("snapshot").at("slot")==0)return 1;
        } catch(const Json::exception&) {} // No readable commit to preserve.
    }
    return 0;
}
Json writeQueue(const fs::path& file,std::uint64_t revision,size_t count) {
    if(count>maxRows)throw QueueLimit{};
    const int slot=inactiveSlot(file);
    GUID guid{};
    wchar_t buffer[40]{};
    if(FAILED(CoCreateGuid(&guid)) || !StringFromGUID2(guid,buffer,40))
        throw std::runtime_error("Queue generation failed");
    const auto generation=utf8(buffer);
    size_t bytes=generation.size()+1;
    publish(slotPath(file,slot),[&](std::ostream& out){
        out<<generation<<'\n';
        std::set<std::string> ids;
        for(size_t i=0;i<count;++i) {
            const auto track=playbackQueue.snapshotRow(revision,i,[](const Json& row){return playbackTrack(row);});
            if(!ids.insert(track.at("id").get<std::string>()).second)
                throw std::runtime_error("Duplicate playback ID");
            const auto line=track.dump();
            bytes+=line.size()+1;
            if(bytes>maxBytes)throw QueueLimit{};
            out<<line<<'\n';
        }
    });
    return {{"slot",slot},{"generation",generation},{"count",count},{"bytes",bytes}};
}
bool available(const fs::path& file,const Json& ref) {
    std::error_code error;
    const auto size=fs::file_size(slotPath(file,ref.at("slot").get<int>()),error);
    if(error || size>maxBytes || ref.at("bytes")!=size)return false;
    std::ifstream in(slotPath(file,ref.at("slot").get<int>()),std::ios::binary);
    char header[39]{};
    return in.read(header,sizeof header) && header[38]=='\n' && ref.at("generation")==std::string(header,38);
}
Json readQueue(const fs::path& file,const Json& saved) {
    Json queue=Json::array();
    std::set<std::string> ids;
    const auto append=[&](const Json& row) {
        auto track=playbackTrack(row);
        if(!ids.insert(track.at("id").get<std::string>()).second)
            throw std::runtime_error("Duplicate playback ID");
        queue.push_back(std::move(track));
    };
    if(saved.at("version")==1) {
        const auto& rows=saved.at("queue");
        if(!rows.is_array() || rows.size()>legacyRows)throw std::runtime_error("Invalid playback queue");
        for(const auto& row:rows)append(row);
    } else if(saved.at("version")==2) {
        const auto& ref=saved.at("snapshot");
        if(!ref.at("count").is_number_unsigned() || ref.at("count")>maxRows ||
           !(ref.at("slot")==0 || ref.at("slot")==1) || !available(file,ref))
            throw std::runtime_error("Invalid queue snapshot");
        std::ifstream in(slotPath(file,ref.at("slot").get<int>()),std::ios::binary);
        std::string line;
        if(!std::getline(in,line) || line.size()!=38 || ref.at("generation")!=line)
            throw std::runtime_error("Wrong queue generation");
        while(std::getline(in,line)) {
            if(queue.size()>=maxRows || in.eof())throw std::runtime_error("Invalid queue row");
            append(Json::parse(line));
        }
        if(!in.eof() || in.bad() || ref.at("count")!=queue.size())
            throw std::runtime_error("Incomplete queue snapshot");
    } else throw std::runtime_error("Invalid playback version");
    return queue;
}

// The worker only stages an inactive slot. Only the application thread commits
// the manifest, with a fresh audio snapshot and after checking the revision.
struct Staging {
    fs::path file;
    std::uint64_t revision=0;
    std::future<Json> task;
    bool ready() const {
        return task.valid() && task.wait_for(std::chrono::seconds(0))==std::future_status::ready;
    }
    bool current(const fs::path& path) const {
        return file==path && revision==playbackQueue.revision();
    }
    void start(const fs::path& path) {
        file=path;
        revision=playbackQueue.revision();
        task=std::async(std::launch::async,[path,version=revision,count=cloudQueue.size()]{
            WriterLock lock(path);
            return writeQueue(path,version,count);
        });
    }
    Json finish(const fs::path& path) {
        if(!task.valid())return nullptr;
        if(current(path))return task.get();
        task.wait();
        task={};
        return nullptr;
    }
} staging;

void save(const fs::path& file,Json record,bool shutdown,Json staged) {
    WriterLock lock(file);
    bool reuse=false;
    Json ref=nullptr;
    std::string bytes;
    // Keep tiny queues inline. Export v1 at clean shutdown whenever it fits.
    if(cloudQueue.size()<=64 || (shutdown && cloudQueue.size()<=legacyRows)) {
        record["version"]=1;
        record["queue"]=Json::array();
        std::set<std::string> ids;
        size_t estimated=0;
        for(const auto& row:cloudQueue) {
            auto track=playbackTrack(row);
            if(!ids.insert(track.at("id").get<std::string>()).second)
                throw std::runtime_error("Duplicate playback ID");
            estimated+=track.dump().size();
            if(estimated>legacyBytes)break;
            record["queue"].push_back(std::move(track));
        }
        if(estimated<=legacyBytes)bytes=record.dump();
        record.erase("queue");
    }
    if(bytes.empty() || bytes.size()>legacyBytes) {
        reuse=committed.matches(file) && committed.reference.is_object() && available(file,committed.reference);
        if(reuse)
            ref=committed.reference;
        else if(staged.is_object() && available(file,staged))ref=std::move(staged);
        else ref=writeQueue(file,playbackQueue.revision(),cloudQueue.size());
        record["version"]=2;
        record["snapshot"]=ref;
        bytes=record.dump();
        if(bytes.size()>legacyBytes)throw std::length_error("Playback progress too large");
    }
    publish(file,[&](std::ostream& out){out<<bytes;});
    committed={file,playbackQueue.revision(),ref};
    if(!reuse) {
        for(int slot:{0,1})if(ref.is_null() || ref.at("slot")!=slot)
            DeleteFileW(slotPath(file,slot).c_str());
    }
}
}
