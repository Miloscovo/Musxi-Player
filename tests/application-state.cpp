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
    intent.schedule(a);
    intent.schedule(b);
    check(intent.take()==b && intent.pending().is_null() && intent.target()=="b","latest selection");
    intent.schedule(c);
    intent.cancelPending();
    check(intent.take().is_null(),"cancelled selection");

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
