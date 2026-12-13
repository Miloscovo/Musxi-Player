#include "../src/application/application.cpp"
#include <chrono>
#include <iostream>

void checkHistory(bool ok,const char* message) {
    if(!ok)throw std::runtime_error(message);
}
Json fixture(size_t count) {
    Json rows=Json::array();
    for(size_t i=0;i<count;++i)
        rows.push_back({{"id","local:"+std::to_string(i+1)},{"name","Song"},{"artist","Artist"},
            {"album","Album"},{"duration",180000},{"cover",""}});
    return rows;
}
void restart(const fs::path& file,size_t count) {
    historyStore::committed={};
    playbackQueue.clear();
    checkHistory(restorePlaybackHistory(file) && cloudQueue.size()==count,"restart failed");
    for(size_t i=0;i<count;++i)
        checkHistory(cloudQueue[i].at("id")=="local:"+std::to_string(i+1),"queue order changed");
}
using Clock=std::chrono::steady_clock;
double elapsed(Clock::time_point start) {
    return std::chrono::duration<double,std::milli>(Clock::now()-start).count();
}
int main() try {
    cloud::testProfile=true;
    (void)playerService();
    const auto dir=fs::temp_directory_path()/("musxi-history-"+std::to_string(GetCurrentProcessId()));
    checkHistory(fs::create_directory(dir),"temporary profile");
    const auto file=dir/"playback-history.json";
    for(size_t n:{9999,10000,10001,100000}) {
        playbackQueue.replace(fixture(n));
        const auto start=Clock::now();
        checkHistory(savePlaybackHistory(file),"initial save");
        std::cout<<n<<" first_ms="<<elapsed(start);
        const auto ref=historyStore::readRecord(file).at("snapshot");
        std::cout<<" bytes="<<ref.at("bytes")<<" progress_ms=";
        for(int i=0;i<3;++i) {
            playbackQueue.select(i);
            playbackOrder=i%2?"random":"sequential";
            const auto tick=Clock::now();
            checkHistory(savePlaybackHistory(file),"progress save");
            std::cout<<elapsed(tick)<<",";
            const auto record=historyStore::readRecord(file);
            checkHistory(record.at("snapshot")==ref && record.at("mode")==playbackOrder,"stale progress or redundant queue");
        }
        const auto load=Clock::now();
        restart(file,n);
        std::cout<<" restore_check_ms="<<elapsed(load)<<std::endl;
        checkHistory(savePlaybackHistory(file,true),"shutdown");
        const auto record=historyStore::readRecord(file);
        checkHistory(record.at("version")== (n<=10000?1:2),"rollback format");
        if(n>10000)checkHistory(record.at("snapshot")==ref,"restart rewrote queue");
        restart(file,n);
    }
    const auto summary=musxi::applicationLibrary("library.getState",R"({"pagedQueue":true})");
    const auto state=Json::parse(summary.json);
    checkHistory(state.at("queue").empty() && state.at("queueSnapshot").at("count")==100000,"queue summary");
    const auto params=Json{{"page",2000},{"version",state.at("queueSnapshot").at("version")}}.dump();
    const auto tail=Json::parse(musxi::applicationLibrary("library.getQueuePage",params).json).at("queue");
    checkHistory(tail.size()==50 && tail.back()["id"]=="local:100000","queue tail");
    std::cout<<"summary_bytes="<<summary.json.size()<<std::endl;
    for(int i=0;i<3;++i) {
        auto start=Clock::now();
        const auto full=musxi::applicationLibrary("library.getState","{}");
        const auto fullMs=elapsed(start);
        checkHistory(Json::parse(full.json).at("queue").size()==100000,"legacy queue truncated");
        start=Clock::now();
        const auto compact=musxi::applicationLibrary("library.getState",R"({"pagedQueue":true})");
        const auto compactMs=elapsed(start);
        start=Clock::now();
        const auto last=musxi::applicationLibrary("library.getQueuePage",params);
        const auto pageMs=elapsed(start);
        checkHistory(!compact.code && !last.code,"queue read failed");
        std::cout<<"full_bytes="<<full.json.size()<<" full_ms="<<fullMs
            <<" summary_ms="<<compactMs<<" tail_ms="<<pageMs<<std::endl;
    }
    const auto duplicates=fixture(100000);
    const auto indexStart=Clock::now();
    checkHistory(playbackQueue.find("local:100000")==99999,"index tail");
    const auto indexMs=elapsed(indexStart);
    const auto lookups=Clock::now();
    for(int i=0;i<100000;++i)
        checkHistory(playbackQueue.find("local:"+std::to_string(i+1))==i,"indexed row mismatch");
    const auto lookupMs=elapsed(lookups);
    const auto appendStart=Clock::now();
    const auto revision=playbackQueue.revision();
    playbackQueue.appendPlaylist(duplicates);
    checkHistory(playbackQueue.revision()==revision,"duplicate batch invalidated snapshot");
    std::cout<<"index_ms="<<indexMs<<" lookup_100k_ms="<<lookupMs<<" append_duplicates_ms="<<elapsed(appendStart)<<std::endl;
    const auto original=historyStore::readRecord(file);
    (void)musxi::takeApplicationChanges();
    playbackQueue.select(1);
    checkHistory(!musxi::takeApplicationChanges().library,"cursor invalidated queue");
    playbackQueue.remove("local:2");
    checkHistory(musxi::takeApplicationChanges().library && !musxi::takeApplicationChanges().library,
        "queue changes must publish once");
    checkHistory(musxi::applicationLibrary("library.getQueuePage",params).code==409,"stale page accepted");
    {
        historyStore::WriterLock held(file);
        requestPlaybackSave(file);
        historyStore::staging.task.wait();
        checkHistory(!savePlaybackHistory(file) && historyStore::readRecord(file)==original,
            "failed background writer damaged manifest");
    }
    auto blocked=file;blocked+=L".tmp";
    fs::create_directory(blocked);
    checkHistory(!savePlaybackHistory(file),"interrupted commit accepted");
    fs::remove(blocked);
    checkHistory(historyStore::readRecord(file)==original,"previous history changed");
    restart(file,100000);
    playbackQueue.replaceTrack("local:1",{{"id","local:1"},{"name","Changed"}});
    const auto dispatch=Clock::now();
    requestPlaybackSave(file);
    std::cout<<"background_dispatch_ms="<<elapsed(dispatch)<<std::endl;
    checkHistory(historyStore::staging.task.valid(),"snapshot was synchronous");
    playbackQueue.replaceTrack("local:2",{{"id","local:2"},{"name","Newer"}});
    historyStore::staging.task.wait();
    requestPlaybackSave(file);
    checkHistory(historyStore::readRecord(file)==original,"stale worker replaced manifest");
    checkHistory(historyStore::staging.task.valid(),"latest revision not scheduled");
    playbackOrder="random";
    historyStore::staging.task.wait();
    requestPlaybackSave(file);
    checkHistory(!historyStore::staging.task.valid() && historyStore::readRecord(file).at("mode")=="random","stale progress committed");
    const auto updated=historyStore::readRecord(file);
    checkHistory(updated.at("snapshot")!=original.at("snapshot"),"stale snapshot");
    restart(file,100000);
    checkHistory(cloudQueue[0].at("name")=="Changed" && cloudQueue[1].at("name")=="Newer","metadata missing");
    const auto path=historyStore::slotPath(file,updated.at("snapshot").at("slot").get<int>());
    auto invalid=updated;
    invalid["snapshot"]["generation"]=std::string(38,'0');
    {std::ofstream out(file);out<<invalid;}
    playbackQueue.clear();
    checkHistory(!restorePlaybackHistory(file) && cloudQueue.empty(),"swapped generation");
    {std::ofstream out(file);out<<updated;}
    fs::resize_file(path,5);
    playbackQueue.replace(fixture(1));
    checkHistory(!restorePlaybackHistory(file) && cloudQueue.size()==1,"truncated snapshot applied");
    auto rich=fixture(1900);
    for(auto& row:rich)row["cover"]=std::string(3900,'a');
    playbackQueue.replace(std::move(rich));
    checkHistory(savePlaybackHistory(file,true) && historyStore::readRecord(file).at("version")==1,"below 8 MiB");
    restart(file,1900);
    rich=fixture(2200);
    for(auto& row:rich)row["cover"]=std::string(3900,'a');
    playbackQueue.replace(std::move(rich));
    checkHistory(savePlaybackHistory(file,true) && historyStore::readRecord(file).at("version")==2,"8 MiB overflow");
    restart(file,2200);
    playbackQueue.replace(Json::array({{{"id","qq:1"},{"sources",Json::array({{{"id","netease:2"}}})}},
        {{"id","ext:sample.source:0123456789abcdef0123456789abcdef:ab"},{"platformLabel","Demo"}}}));
    playbackQueue.appendPlaylist(fixture(70));
    requestPlaybackSave(file);
    checkHistory(savePlaybackHistory(file,true) && !historyStore::staging.task.valid() &&
        historyStore::readRecord(file).at("version")==1,"exit failed to drain pending save");
    checkHistory(savePlaybackHistory(file),"mixed save");
    playbackQueue.clear();
    checkHistory(restorePlaybackHistory(file) && cloudQueue[0]["sources"][0]["id"]=="netease:2" &&
        cloudQueue[1]["platformLabel"]=="Demo","mixed sources lost");
    auto missing=historyStore::readRecord(file);
    missing["current"]={{"id","local:deleted"},{"name","Missing"}};
    {std::ofstream out(file);out<<missing;}
    playbackQueue.clear();
    checkHistory(restorePlaybackHistory(file) && cloudQueue.size()==72 && cloudCurrent==-1 &&
        !audioBackend().snapshot().opened,"deleted local track discarded queue or resumed");
    playbackQueue.replace(Json::array({{{"id","qq:1"}},{{"id","qq:1"}}}));
    checkHistory(!savePlaybackHistory(file) && historyStore::readRecord(file)==missing,"duplicate IDs published");
    Json excessive=Json::array();
    excessive.get_ref<Json::array_t&>().resize(historyStore::maxRows+1);
    playbackQueue.replace(std::move(excessive));
    checkHistory(!savePlaybackHistory(file) && historyStore::committed.oversized && !savePlaybackHistory(file),"limit retry");
    playbackQueue.clear();
    checkHistory(savePlaybackHistory(file) && restorePlaybackHistory(file) && cloudQueue.empty(),"clear after limit");
    checkHistory(!fs::exists(historyStore::slotPath(file,0)) && !fs::exists(historyStore::slotPath(file,1)),"obsolete slots");
    fs::remove_all(dir);
    return 0;
} catch(const std::exception& error) {std::cerr<<error.what()<<std::endl;return 1;}
