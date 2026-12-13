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

int main() try {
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
    const auto originalRevision=queue.revision();
    queue.enqueue(a);
    queue.replace(queue.rows());
    queue.remove("missing");
    queue.removeMatching([](const std::string&){return false;});
    check(queue.revision()==originalRevision,"no-op queue edit invalidated preparation");
    queue.select(1);
    check(!queue.insertNext(a,"a") && queue.insertNext(b,"a"),"current song guard");
    check(queue.cursor()==0 && queue.rows()==Json::array({a,b,c}),"move earlier song to next");
    check(queue.revision()!=originalRevision,"reordering retained the previous version");
    const auto reordered=queue.revision();
    queue.select(2);
    queue.removeMatching([](const std::string& id){return id!="c";});
    check(queue.cursor()==0 && queue.rows()==Json::array({c}),"prune cursor");
    check(queue.revision()!=reordered,"removal retained the previous version");
    queue.enqueue(a);
    queue.resolve("c",a);
    check(queue.rows()==Json::array({a}) && queue.remove("a") && queue.cursor()==-1,"resolved identity");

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
