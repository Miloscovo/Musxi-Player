#include "../src/application/account_state.hpp"
#include "../src/application/library_catalog.hpp"
#include "../src/application/playback_queue.hpp"
#include "../src/application/request_scheduler.hpp"
#include <iostream>
#include <thread>
#include <stdexcept>

using Json=nlohmann::json;
void check(bool condition,const char* message) {
    if(!condition)throw std::runtime_error(message);
}

void checkQueueEntries() {
    musxi::PlaybackQueue queue;
    const Json a={{"id","a"},{"name","A"}}, b={{"id","b"}}, c={{"id","c"}}, d={{"id","d"}};
    const auto rows=Json::array({a,b,c,d});
    check(!queue.entryAt(-1) && !queue.entryAt(0) && queue.find("a")==-1,"empty queue lookup");
    queue.appendPlaylist(rows);
    const auto first=queue.entryAt(0).value(), second=queue.entryAt(1).value();
    const auto third=queue.entryAt(2).value(), fourth=queue.entryAt(3).value();
    const auto initial=queue.revision();
    queue.select(2);
    queue.appendPlaylist(rows);
    check(queue.rows()==rows && queue.revision()==initial && queue.findEntry(first)==0 && queue.findEntry(fourth)==3,
        "duplicate playlist changed entries or revision");
    auto renamed=a;
    renamed["name"]="Edited A";
    check(queue.insertNext(renamed,"c") && queue.rows()==Json::array({b,c,renamed,d}) && queue.cursor()==1 &&
        queue.findEntry(first)==2 && queue.findEntry(third)==1,"move before cursor or metadata lost the instance");
    check(queue.insertNext(d,"c") && queue.rows()==Json::array({b,c,d,renamed}) && queue.cursor()==1 &&
        queue.findEntry(fourth)==2 && queue.findEntry(first)==3,"move after cursor lost the instance");
    const auto beforeMove=queue.revision();
    check(!queue.insertNext(c,"c") && queue.revision()==beforeMove && queue.findEntry(third)==1,"moving the playing row changed the queue");
    check(queue.insertNext(d,"c") && queue.findEntry(fourth)==2,"moving the immediate successor lost its instance");
    const auto added=Json{{"id","e"}};
    check(queue.insertNext(added,"c") && queue.findEntry(queue.entryAt(2).value())==2 && queue.findEntry(fourth)==3,
        "inserting new successor corrupted existing entries");
    const auto inserted=queue.entryAt(2).value();
    const auto snapshot=queue.revision();
    check(queue.snapshotRow(snapshot,4,[](const Json& row){return row;})==renamed,"snapshot row leaked identity or wrong metadata");
    renamed["cover"]="cover.png";
    queue.replaceTrack("a",renamed);
    check(queue.findEntry(first)==4 && queue.revision()!=snapshot && queue.rows()[4]==renamed,"same-ID data edit retired entry");
    bool oldSnapshotRejected=false;
    try {queue.snapshotRow(snapshot,4,[](const Json& row){return row;});}
    catch(const std::runtime_error&) {oldSnapshotRejected=true;}
    check(oldSnapshotRejected,"old version read after metadata change");

    // A throwing filter used to leave the first surviving row partially moved.
    const auto beforeFilter=queue.rows();
    const auto beforeFilterVersion=queue.revision();
    bool filterThrew=false;
    try {
        queue.removeMatching([](const std::string& id) {
            if(id=="d")throw std::runtime_error("fixture filter failure");
            return id=="b";
        });
    } catch(const std::runtime_error&) {filterThrew=true;}
    check(filterThrew && queue.rows()==beforeFilter && queue.cursor()==1 && queue.revision()==beforeFilterVersion &&
        queue.findEntry(second)==0 && queue.findEntry(third)==1 && queue.findEntry(inserted)==2,
        "throwing filter changed queue state");
    queue.removeMatching([](const std::string& id){return id=="c" || id=="e";});
    check(queue.rows()==Json::array({b,d,renamed}) && queue.cursor()==0 && queue.findEntry(third)==-1 &&
        queue.findEntry(inserted)==-1 && queue.findEntry(fourth)==1,"batch removal lost survivors or predecessor");
    check(queue.detached() && queue.selection()==-1,"batch removal selected the predecessor");
    queue.truncate(2);
    check(queue.findEntry(first)==-1 && queue.findEntry(second)==0 && queue.findEntry(fourth)==1,"truncate lost entry alignment");
    const auto noChange=queue.revision();
    queue.truncate(2);
    check(!queue.remove("absent") && queue.revision()==noChange && !queue.entryAt(2),"no-op invalidated queue");

    queue.clear();
    const auto cleared=queue.revision();
    queue.clear();
    check(queue.revision()==cleared && queue.cursor()==-1 && queue.findEntry(second)==-1,"clear or repeated clear failed");
    queue.enqueue(a);
    const auto pending=queue.entryAt(0).value();
    check(queue.remove("a"),"remove pending selection");
    queue.enqueue(renamed);
    check(queue.find("a")==0 && queue.findEntry(pending)==-1 && queue.findEntry(queue.entryAt(0).value())==0,
        "late selection attached to same-ID replacement");
    const auto reinserted=queue.entryAt(0).value();
    queue.select(0);
    queue.replace(queue.rows());
    check(queue.cursor()==0 && queue.selection()==-1 && queue.findEntry(reinserted)==-1,"identical queue replacement reused a handle");
    musxi::PlaybackQueue fresh,another;
    fresh.enqueue(renamed);
    another.enqueue(renamed);
    check(another.findEntry(fresh.entryAt(0).value())==-1 && fresh.findEntry(another.entryAt(0).value())==-1,"queue handle crossed owners");
    const auto beforeRekey=queue.entryAt(0).value();
    queue.resolve("a",b);
    const auto intermediate=queue.entryAt(0).value();
    queue.resolve("b",a);
    check(queue.findEntry(beforeRekey)==-1 && queue.findEntry(intermediate)==-1 && queue.findEntry(queue.entryAt(0).value())==0,
        "A to B to A revived an old handle");

    queue.replace(Json::array({a,b}));
    const auto earlier=queue.entryAt(0).value(), later=queue.entryAt(1).value();
    queue.select(1);
    auto resolvedA=a;
    resolvedA["name"]="resolved A";
    resolvedA["cover"]="new.png";
    resolvedA["sources"]=Json::array({{{"id","resolved:a"}}});
    const auto earlierRevision=queue.revision();
    queue.resolve("b",resolvedA);
    check(queue.rows()==Json::array({a}) && queue.cursor()==0 && queue.revision()==earlierRevision+2 &&
        queue.findEntry(earlier)==0 && queue.findEntry(later)==-1,
        "collision retired the earlier existing target");
    queue.replace(Json::array({a,b}));
    const auto source=queue.entryAt(0).value(), removedTarget=queue.entryAt(1).value();
    auto resolvedB=b;
    resolvedB["name"]="resolved B";
    resolvedB["cover"]="new.png";
    resolvedB["sources"]=Json::array({{{"id","resolved:b"}}});
    const auto sourceRevision=queue.revision();
    queue.resolve("a",resolvedB);
    check(queue.rows()==Json::array({resolvedB}) && queue.cursor()==0 && queue.revision()==sourceRevision+2 &&
        queue.findEntry(source)==-1 && queue.findEntry(removedTarget)==-1 &&
        queue.findEntry(queue.entryAt(0).value())==0,"collision assigned a deleted handle to the survivor");

    const auto previous=queue.entryAt(0).value();
    const auto revision=queue.revision();
    bool malformedRejected=false;
    try {queue.replace(Json::object());} catch(const std::invalid_argument&) {malformedRejected=true;}
    check(malformedRejected && queue.revision()==revision && queue.findEntry(previous)==0,"invalid replace changed the queue");
    bool badAppendRejected=false;
    try {queue.appendPlaylist(Json::array({a,{{"id",123}}}));} catch(const Json::exception&) {badAppendRejected=true;}
    check(badAppendRejected && queue.rows()==Json::array({resolvedB,a}) && queue.revision()==revision+1 &&
        queue.findEntry(previous)==0 && queue.findEntry(queue.entryAt(1).value())==1,"failed batch append misaligned completed entries");
    queue.select(1);
    queue.replace(Json::array({a}));
    check(queue.cursor()==-1 && !queue.entryAt(1),"short replacement retained an invalid cursor");
    queue.select(10);
    check(queue.cursor()==-1,"out-of-range selection accepted");
}

void checkBulkQueueEntries() {
    musxi::PlaybackQueue queue;
    const Json first={{"id","a"},{"name","First"}}, other={{"id","a"},{"name","Other"}}, b={{"id","b"}};
    queue.replace(Json::array({first,other,b}));
    const auto original=queue.entryAt(0).value();
    check(!queue.entryAt(1),"unindexed duplicate received a handle");
    queue.select(2);
    check(queue.insertNext(first,"b") && queue.rows()==Json::array({other,b,first}) && queue.find("a")==0 &&
        queue.findEntry(original)==2,"moving behind a duplicate hid the original entry");
    const auto promoted=queue.entryAt(0).value();
    check(queue.remove("a") && queue.findEntry(promoted)==-1 && queue.findEntry(original)==1 &&
        queue.rows()==Json::array({b,first}),"removing a duplicate retired the wrong entry");
    queue.replace(Json::array({first,other,b}));
    check(queue.findEntry(original)==-1 && queue.findEntry(promoted)==-1,"duplicate lookup revived a retired entry");
    const auto removed=queue.entryAt(0).value();
    check(queue.remove("a") && queue.findEntry(removed)==-1 && queue.rows()[0]==other &&
        queue.findEntry(queue.entryAt(0).value())==0,"duplicate inherited the removed handle");

    for(const auto& invalid:Json::array({nullptr,Json::object(),{{"id",123}},{{"id",""}}})) {
        queue.replace(Json::array({first,invalid,b}));
        const auto version=queue.revision();
        const auto tail=queue.entryAt(2).value();
        check(!queue.entryAt(1) && queue.find("")==-1 && queue.find("a")==0 && queue.findEntry(tail)==2 &&
            queue.revision()==version,"invalid row blocked neighboring entries");
        queue.removeMatching([](const std::string& id){return id=="a";});
        check(queue.rows()==Json::array({invalid,b}) && queue.findEntry(tail)==1 && !queue.entryAt(0),
            "invalid row broke batch removal or reindexing");
    }
    queue.replace(Json::array({first}));
    const auto valid=queue.entryAt(0).value();
    const auto version=queue.revision();
    const Json empty={{"id",""}};
    const auto rejectsEmpty=[&](auto write) {
        try {write();} catch(const std::invalid_argument&) {return true;}
        return false;
    };
    check(rejectsEmpty([&]{queue.enqueue(empty);}) && rejectsEmpty([&]{queue.insertNext(empty,"a");}) &&
        rejectsEmpty([&]{queue.resolve("a",empty);}) && queue.revision()==version && queue.findEntry(valid)==0 &&
        queue.rows()==Json::array({first}),"empty ID changed the queue");
}

void checkAudioJob() {
    musxi::AudioJob job;
    Json request={{"op","audio"},{"id","a"}};
    job.observeCapabilities({{"ok",false},{"data",{{"audioJobs",true}}}});
    job.prepare(request,1);
    check(request["op"]=="audio" && !request.contains("token") && !job.poll(0),"legacy audio changed");
    job.observeCapabilities({{"ok",true},{"data",{{"audioJobs",true}}}});
    job.prepare(request,2);
    check(request["op"]=="audio_start" && request["token"]=="2" && job.owns(2),"job dispatch");
    std::string op="audio_start";
    Json reply={{"ok",true},{"data",{{"token","2"},{"status","pending"}}}};
    check(!job.consume(op,reply,2) && op.empty() && job.owns(2),"pending job ended");
    check(job.poll(100)==Json{{"op","audio_result"},{"token","2"}} &&
        !job.poll(114) && job.poll(115).has_value(),"audio poll deadline");

    request={{"op","audio"},{"id","a"}};
    job.prepare(request,3);
    op="audio_result";
    reply={{"ok",true},{"data",{{"token","2"},{"status","ready"},{"data",{{"path","old"}}}}}};
    check(!job.consume(op,reply,2) && op=="audio" && reply["data"]["path"]=="old" &&
        job.owns(3) && job.poll(116).value()["token"]=="3","late cache or new job lost");
    check(!job.cancelSuperseded(3) && job.cancelSuperseded(4)==Json{{"op","audio_job_cancel"},{"token","3"}} &&
        !job.cancelSuperseded(4) && !job.poll(500),"cancel must release once");

    request={{"op","audio"}};
    job.prepare(request,4);
    op="audio_result";
    reply={{"ok",true},{"data",{{"token","wrong"},{"status","pending"}}}};
    check(job.consume(op,reply,4) && op=="audio" && !reply.at("ok").get<bool>() &&
        !job.owns(4),"malformed reply kept job alive");
    request={{"op","audio"}};
    job.prepare(request,5);
    job.disconnect();
    request={{"op","audio"}};
    job.prepare(request,6);
    check(!job.owns(5) && !job.poll(600) && request["op"]=="audio","stale capability after disconnect");
}

void checkPlaylistJob() {
    using Result=musxi::PlaylistJob::Result;
    musxi::PlaylistJob job;
    const auto first=job.start("list");
    check(job.loading() && !job.complete() && !job.incomplete(),"initial playlist state");
    Json data={{"token",first.at("token")},{"revision",1},{"status","pending"}};
    check(job.consume(data)==Result::Accepted && job.poll(100).value().at("revision")==1 &&
        !job.poll(299) && job.poll(300).has_value(),"playlist poll deadline");
    const auto second=job.start("list");
    check(job.consume(data)==Result::Stale && job.loading() &&
        job.poll(301).value().at("revision")==-1,"reopen inherited previous job");
    data["token"]=second.at("token");
    data["revision"]=5;
    check(job.consume(data)==Result::Accepted,"missing pending metadata");
    data["revision"]=3;data["status"]="completed";
    check(job.consume(data)==Result::Stale && job.loading(),"late completion closed a newer revision");
    data["revision"]=6;data["playlist"]={{"id","other"}};data["tracks"]=Json::array();
    check(job.consume(data)==Result::Invalid && job.incomplete() && !job.poll(800),
        "wrong playlist accepted");
    data["playlist"]["id"]="list";
    data["token"]=job.start("list").at("token");
    data["warnings"]=Json::array({"partial"});
    check(job.consume(data)==Result::Accepted && !job.loading() && job.incomplete(),
        "warnings allowed incomplete snapshot");
    data["token"]=job.start("list").at("token");
    job.interrupt();
    check(job.consume(data)==Result::Stale && !job.complete() && !job.poll(900),"interrupted job revived");
    job.reset();
    check(job.complete() && job.start("list").at("token")!=first.at("token"),"reused playlist token");
    data["token"]=job.start("list").at("token");
    data["status"]="unknown";
    check(job.consume(data)==Result::Invalid && job.incomplete(),"unknown playlist status accepted");
}

int main() try {
    checkQueueEntries();
    checkBulkQueueEntries();
    checkAudioJob();
    checkPlaylistJob();
    musxi::LibraryJob job;
    Json request={{"op","sync"}};
    job.prepare(request);
    std::string op="sync";
    Json reply={{"ok",true},{"data",{{"libraryToken",request["libraryToken"]},{"status","pending"}}}};
    job.consume(op,reply,10);
    check(op.empty() && job.active() && !job.due(109) && job.due(110),"job poll deadline");
    op="library_result";
    reply["data"]["libraryToken"]="0";
    job.consume(op,reply,110);
    check(!job.active() && op=="sync" && reply["ok"]==false,"wrong job token was accepted");
    job.prepare(request);
    reply={{"ok",true},{"data",{{"playlists",Json::array()}}}};
    job.consume(op,reply,120);
    check(!job.active() && reply.at("data").contains("playlists"),"inline legacy response");
    musxi::ScanTask scan;
    scan.start([&] {
        while(!scan.cancelled.load())std::this_thread::yield();
        return Json::object();
    });
    bool blocked=false;
    try {scan.start([]{return Json::object();});}catch(const std::logic_error&){blocked=true;}
    scan.stop();
    check(blocked && !scan.valid(),"scan overlap or shutdown");
    scan.start([]{return Json{{"added",1}};});
    check(scan.take().at("added")==1 && !scan.valid(),"restart after stopped scan");

    musxi::LibraryCatalog catalog;
    const Json folders=Json::array({{{"id","root"},{"name","Root"}},{{"id","nested"},{"name","Child"}}});
    const Json a={{"id","a"},{"folders",{"root","nested","root"}}};
    const Json b={{"id","b"},{"folders",{"root"}}};
    const Json c={{"id","c"},{"folders",{"nested"}}};
    catalog.replace(Json::array({a,b,c}),folders);
    check(catalog.view("").size()==3 && catalog.view("missing").size()==0,"all and missing views");
    check(catalog.playlists()[0]["count"]==2 && catalog.playlists()[1]["count"]==2,"duplicate membership");
    check(&catalog.view("nested")[1]==&catalog.tracks()[2],"view must borrow the matching row");
    musxi::PlaybackQueue queue;
    queue.enqueue(b);
    queue.appendPlaylist(catalog.view("nested"));
    queue.appendPlaylist(catalog.view(""));
    check(queue.rows()==Json::array({b,a,c}),"playlist order and deduplication");
    catalog.replace(Json::array({b}),folders);
    check(catalog.view("nested").size()==0 && catalog.playlists()[0]["count"]==1,"stale positions");
    const auto initialRevision=queue.revision();
    queue.select(1);
    queue.enqueue(a);
    queue.removeMatching([](const std::string&){return false;});
    queue.replaceTrack("a",a);
    check(queue.revision()==initialRevision,"unchanged rows invalidated queue snapshot");
    check(!queue.insertNext(a,"a") && queue.insertNext(b,"a"),"current song guard");
    check(queue.cursor()==0 && queue.rows()==Json::array({a,b,c}),"move earlier song to next");
    check(queue.revision()!=initialRevision,"move did not invalidate snapshot");
    queue.select(2);
    queue.removeMatching([](const std::string& id){return id!="c";});
    check(queue.cursor()==0 && queue.rows()==Json::array({c}),"prune cursor");
    queue.enqueue(a);
    queue.resolve("c",a);
    check(queue.rows()==Json::array({a}) && queue.remove("a") && queue.cursor()==-1,"resolved identity");

    queue.appendPlaylist(Json::array({a,b,c}));
    queue.select(1);
    queue.truncate(2);
    check(queue.find("c")==-1 && queue.find("b")==1 && queue.cursor()==1,"rollback index");
    queue.insertNext(a,"b");
    check(queue.find("b")==0 && queue.find("a")==1,"reorder index");
    queue.resolve("a",b);
    check(queue.rows().size()==1 && queue.find("a")==-1 && queue.find("b")==0,"resolved duplicate index");

    musxi::PlaybackIntent intent;
    intent.schedule(a,std::nullopt);
    const auto selected=queue.entryAt(0);
    intent.schedule(b,selected);
    const auto [choice,entry]=intent.take();
    check(choice==b && intent.pending().is_null() && intent.target()=="b","latest selection");
    check(entry && entry==selected && !intent.pendingEntry(),"selection lost its instance on dispatch");
    intent.schedule(b,selected);
    intent.cancelPending();
    check(intent.take().first.is_null() && !intent.pendingEntry(),"cancelled selection");

    musxi::AccountState accounts;
    accounts.setConnected(true);
    check(accounts.playlistReady("qq:list",false),"legacy connection");
    accounts.update(Json::array({{{"platform","qq"},{"connected",true},{"playlistsReady",false}},
        {{"platform","netease"},{"connected",true}}}),true);
    check(accounts.platformConnected("qq") && !accounts.playlistReady("qq:list",false),"verification pending");
    check(accounts.playlistReady("netease:list",false) && !accounts.playlistReady("musxi:cloud-favorites",true),
        "platform readiness and aggregate refresh");
    return 0;
} catch(const std::exception& error) {
    std::cerr<<error.what()<<'\n';
    return 1;
}
