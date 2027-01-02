#include "../src/application/application.cpp"
#include <iostream>
#include <stdexcept>
void require(bool value,const char* message) {if(!value) throw std::runtime_error(message);}
class SwitchAudio final:public musxi::IAudioBackend {
public:
    musxi::AudioState state;
    bool failNext=false;
    std::set<std::wstring> brokenPaths,rejectedPaths;
    std::vector<musxi::AudioEvent> events;
    musxi::AudioResult load(const std::wstring& path) override {
        ++state.generation;state.opened=true;state.pending=true;state.playing=false;state.phase="loading";state.error.clear();
        failNext=brokenPaths.count(path)!=0;
        return rejectedPaths.count(path)?musxi::AudioResult{musxi::AudioError::BackendFailure,0}:musxi::AudioResult{};
    }
    musxi::AudioResult play() override {state.requestedPlaying=state.playing=true;state.phase="buffering";return {};}
    musxi::AudioResult pause() override {state.requestedPlaying=state.playing=false;return {};}
    musxi::AudioResult resume() override {return play();}
    musxi::AudioResult stop() override {return pause();}
    musxi::AudioResult seek(std::uint32_t position) override {state.positionMs=position;return {};}
    musxi::AudioResult setVolume(int value) override {state.volumePercent=value;return {};}
    musxi::AudioResult unload() override {const auto generation=state.generation+1;state={};state.generation=generation;events.clear();return {};}
    musxi::AudioState snapshot() const override {return state;}
    void poll() override {
        if((state.phase=="ended" || state.phase=="failed") && !failNext)return;
        state.pending=false;state.phase=failNext?"failed":state.requestedPlaying?"playing":"paused";
        if(failNext){state.playing=false;state.error="Simulated decode failure";events.push_back({musxi::AudioEventKind::Error,state.generation,{musxi::AudioError::BackendFailure,0}});}
        failNext=false;
    }
    std::vector<musxi::AudioEvent> takeEvents() override {std::vector<musxi::AudioEvent> result;result.swap(events);return result;}
};
#include "library-benchmark.hpp"

int main(int argc,char** argv) try {
    if(argc==2 && std::string(argv[1])=="--benchmark")return benchmarkLibrary();
    if(argc==2 && std::string(argv[1])=="--verify-catalog") {
        // The storage experiment runs this reader in an isolated fixture directory.
        std::ifstream input("export.json",std::ios::binary);
        const auto expected=Json::parse(input);
        loadLocalCatalog("export.json");
        require(localTracks==expected.at("tracks") && localFolders==expected.at("folders") &&
            localIdHighWater==expected.at("idHighWater"),"v2 export did not survive native reload");
        for(size_t i=0;i<localTracks.size();++i)
            require(localCatalog.indexOf(localTracks[i].at("id"))==static_cast<int>(i),"wrong restored position");
        return 0;
    }
    require(argc==1,"unexpected library-interface arguments");
    {
        musxi::takeApplicationChanges();
        ++libraryOperationId;
        require(musxi::takeApplicationChanges().library,"operation not notified");
        --libraryOperationId;
        musxi::takeApplicationChanges();
        std::promise<Json> completed;
        lyricsFuture=completed.get_future();
        completed.set_value(nullptr);
        lyricsTick();
        const auto lyrics=musxi::takeApplicationChanges();
        require(lyrics.lyrics && !lyrics.library && !lyrics.extensions,"lyrics domain isolation");
        const auto idle=musxi::takeApplicationChanges();
        require(!idle.library && !idle.lyrics && !idle.extensions,"duplicate notification");
    }
    {
        const std::string provider="ext:org.example.fixture:"+std::string(32,'a');
        const auto row=Json{{"id",provider+":6162"},{"name","Fixture"},{"platformLabel","Fixture"}};
        require(musicPlatformOf(row.at("id").get<std::string>())==provider,"external identity lost connection");
        require(musicPlatformOf(provider+":6").empty(),"non-canonical external ID accepted");
        const auto saved=playbackTrack(row);
        require(saved.at("platform")==Json(provider) && saved.at("platforms")==Json::array({provider}),"external history identity");
        Json history=Json::array();
        prependRecentTrack(history,row);
        prependRecentTrack(history,Json{{"id","old-id"},{"name","Fixture"}});
        require(history.size()==2,"external track merged with same-name legacy track");
    }
    require(!musxi::applicationHasQueuedTracks(),"Empty queue reported playable tracks");
    playbackQueue.enqueue({{"id","taskbar-queue-check"}});
    require(musxi::applicationHasQueuedTracks(),"Queued track was not reported");
    playbackQueue.clear();
    const auto productionData=cloud::dataDir();
    cloud::testProfile=true;
    require(cloud::dataDir()!=productionData && cloud::dataDir().filename()==L"MusxiPlayer-Test","test profile shares production storage");
    cloud::testProfile=false;
    (void)playerService();
    auto invoke=[](const char* name,const Json& p=Json::object()) {return musxi::applicationLibrary(name,p.dump());};
    {
        cloud::testProfile=true;
        const Json guest={{"platform","multi"},{"accounts",{{"kugou",{{"platform","lite"},{"cookie",{{"guid","guest"}}}}},
            {"netease",{{"cookie",""}}},{"qq",{{"credential",nullptr}}}}}};
        Json dispatched;
        cloudRequestOverride=[&](const Json& request){dispatched=request;return Json::object();};
        cloudConnect(guest);
        require(dispatched.is_null() && !cloudFuture.valid() && !cloudBridge.running(),"guest startup launched the online bridge");
        require(!startupPending && !playlistsRefreshing && favoritesCountKnown && cloudAccounts.size()==3,"guest startup left account state loading");
        require(invoke("library.search",{{"keywords","fixture"},{"page",1}}).code==0,"first guest search could not start the online bridge");
        require(dispatched["op"]=="search" && dispatched["profileDir"]==cloud::dataDir().u8string(),"guest search used the wrong profile");
        (void)cloudFuture.get();
        auto saved=guest;saved["accounts"]["netease"]["cookie"]="fixture";
        cloudConnect(saved);
        require(dispatched["op"]=="startup" && cloudAccounts[1]["verifying"]==true
            && cloudAccounts[0]["verifying"]==false && cloudAccounts[2]["verifying"]==false,"saved startup did not isolate account verification");
        (void)cloudFuture.get();
        cloudConnect(guest);
        const Json recommended={{"id","netease:recommend:1"},{"name","Public collection"},{"platform","netease"},{"cookie","PRIVATE"}};
        cloudRequestOverride=[&](const Json& request)->Json {
            dispatched=request;
            return {{"ok",true},{"data",{{"status","completed"},{"rows",Json::array({recommended})}}}};
        };
        const Json discover={{"platform","netease"},{"kind","playlists"},{"token","guest-check"}};
        require(invoke("library.discover",discover).code==0 && dispatched["op"]=="discovery","guest could not request recommendations");
        cloudTick();
        const auto reply=invoke("library.discover",discover);
        require(reply.code==0 && Json::parse(reply.json)["rows"][0]["id"]==recommended["id"] &&
            reply.json.find("PRIVATE")==std::string::npos,"discovery response lost its public row boundary");
        require(invoke("library.discover",{{"platform","netease"},{"kind","songs"},{"token","guest-check"}}).code==409,
            "guest could access personalized song recommendations");
        require(invoke("library.open",{{"id",recommended["id"]}}).code==0 && dispatched["op"]=="tracks_start",
            "guest could not open a recommended playlist");
        (void)cloudFuture.get();playlistJob.reset();cloudPlaylistId.clear();
        require(invoke("library.discover",{{"platform","netease"},{"kind","playlists"},{"token","next-view"}}).code==0
            && dispatched["op"]=="discovery","second discovery request did not start");
        require(invoke("library.login",{{"platform","netease"}}).code==0 && dispatched["op"]=="discovery",
            "login was rejected while discovery was in flight");
        const bool wasInitialized=cloudInitialized;
        cloudInitialized=true;
        cloudTick();
        require(dispatched["op"]=="qr" && dispatched["platform"]=="netease","queued login did not request a QR code");
        (void)cloudFuture.get();cloudInitialized=wasInitialized;
        accountState.update(Json::array({{{"platform","netease"},{"connected",true}}}),cloudConnected);
        const Json queued={{"id","netease:queued"}},selected={{"id","netease:selected"}},other={{"id","netease:other"}};
        discoveryRows["netease:songs"]=Json::array({queued,selected,other});
        playbackQueue.replace(Json::array({queued,{{"id","existing"}}}));
        const auto playRecommendation=[&]{return invoke("library.playDiscovery",{{"platform","netease"},{"id",selected["id"]}});};
        require(playRecommendation().code==0 && libraryNextPlay["id"]==selected["id"],"recommendation did not schedule selected song");
        require(cloudQueue==Json::array({queued,{{"id","existing"}},selected}),"recommendation changed the existing queue or added other songs");
        require(playRecommendation().code==0 && cloudQueue.size()==3,"replaying a recommendation duplicated the queue entry");
        require(invoke("library.cancel").code==0,"could not clear recommendation test intent");
        playbackQueue.clear();
        discoveryRows.clear();discoveryResponses.clear();
        cloudRequestOverride={};libraryOperationStatus="idle";
        cloudConnect(guest);accountState.update(Json::array(),false);cloud::testProfile=false;
    }
    {
        musxi::PlaylistSnapshots snapshots;
        const auto folder=fs::temp_directory_path()/(L"musxi-playlist-snapshot-"+std::to_wstring(GetCurrentProcessId()));
        fs::create_directories(folder);const auto file=folder/L"lists.json";
        const Json row={{"id","netease:one"},{"name","Cached"},{"count",12},{"editable",true},{"cookie","PRIVATE"},{"path","PRIVATE"}};
        Json data={{"verifiedAccounts",{{"netease","owner"}}},{"playlistSnapshots",{{"netease",{{"accountId","owner"},{"playlists",Json::array({row})}}}}}};
        require(snapshots.save(file,data),"playlist snapshot save failed");
        std::ifstream stream(file);const std::string bytes((std::istreambuf_iterator<char>(stream)),{});stream.close();
        require(bytes.find("PRIVATE")==std::string::npos,"playlist snapshot persisted private service fields");
        const Json session={{"platform","multi"},{"accounts",{{"netease",{{"profile",{{"id","owner"}}}}}}}};
        require(snapshots.load(file,session).size()==1,"matching-account cache did not load");
        auto invalid=data;invalid["playlistSnapshots"]["netease"]["playlists"][0]["count"]=0.5;
        require(!snapshots.save(file,invalid) && snapshots.load(file,session).size()==1,"invalid metadata replaced the last successful snapshot");
        auto changed=session;changed["accounts"]["netease"]["profile"]["id"]="other";
        require(snapshots.load(file,changed).empty(),"another account saw cached playlists");
        require(snapshots.load(file,Json::object()).empty(),"cache became visible without a protected account");
        snapshots.load(file,session);
        require(snapshots.save(file,{{"verifiedAccounts",{{"netease",""}}}}),"logout cache invalidation failed");
        require(snapshots.load(file,session).empty(),"logout left reusable playlist cache");
        require(snapshots.save(file,data),"cache reseed failed");
        data["playlistSnapshots"]["netease"]["playlists"]=Json::array();
        require(snapshots.save(file,data) && snapshots.load(file,session).empty(),"successful empty list retained stale cards");
        {std::ofstream bad(file);bad<<"invalid JSON";}
        require(snapshots.load(file,session).empty(),"corrupt cache did not fail closed");
        fs::remove(file);fs::remove(folder);
        const auto previousAccounts=cloudAccounts;const bool wasConnected=cloudConnected;
        accountState.update(Json::array({{{"platform","netease"},{"connected",true},{"playlistsReady",true}},{{"platform","qq"},{"connected",false},{"playlistsReady",false}}}),true);
        require(musxi::playlistAccountReady("netease:list") && !musxi::playlistAccountReady("qq:cached"),"native cache interaction guard ignored platform readiness");
        accountState.update(previousAccounts,wasConnected);
    }
    require(invoke("library.getPlaybackSettings",{{"extra",true}}).code==400,"extra playback settings parameters accepted");
    require(invoke("library.setPlaybackSettings",{{"defaultQuality","invalid"},{"outputDevice",""}}).code==400,"invalid default quality accepted");
    require(invoke("library.setPlaybackSettings",{{"defaultQuality","128"},{"outputDevice",42}}).code==400,"non-string output device accepted");
    require(invoke("library.setReplayGain",{{"enabled","true"}}).code==400,"non-boolean ReplayGain accepted");
    const auto settingsFile=fs::temp_directory_path()/L"musxi-playback-settings-test"/L"settings.json";
    require(invoke("library.setExclusiveMode",{{"enabled",1}}).code==400,"non-boolean exclusive mode accepted");
    require(savePlaybackSettings(settingsFile,"flac","saved-output",true,true),"settings save failed");
    loadPlaybackSettings(settingsFile);
    require(defaultAudioQuality=="flac" && preferredOutputDevice=="saved-output" && playbackReplayGain && playbackExclusive,"settings did not restore after restart");
    {std::ofstream file(settingsFile);file<<"{\"defaultQuality\":\"invalid\",\"outputDevice\":\"bad\"}";}
    loadPlaybackSettings(settingsFile);
    require(defaultAudioQuality=="flac" && preferredOutputDevice=="saved-output","invalid settings replaced valid preferences");
    {std::ofstream file(settingsFile);file<<R"({"defaultQuality":"best","outputDevice":"saved-output"})";}
    loadPlaybackSettings(settingsFile);
    require(defaultAudioQuality=="best" && !playbackReplayGain && !playbackExclusive,"legacy playback settings did not default new options off");
    for(const auto quality:{"netease:hires","netease:jyeffect","kugou:high"})require(validAudioQuality(quality),"advanced quality rejected");
    require(!validAudioQuality("qq:nac") && !validDefaultQuality("qq:master"),"unsupported quality accepted");
    fs::remove(settingsFile);defaultAudioQuality="128";preferredOutputDevice.clear();
    cloudTracks=Json::array();
    for(int i=0;i<63;++i) cloudTracks.push_back({{"id",std::to_string(i)},{"name","song"},{"token","PRIVATE"},{"path","PRIVATE"}});
    {
        localView=true;localFolderId="local-folder:2";
        auto rows=Json::array();
        for(int i=0;i<101;++i) {
            auto folders=Json::array({"local-folder:1"});
            if(i%2==0)folders.push_back(localFolderId);
            rows.push_back({{"id","local:"+std::to_string(i)},{"folders",folders},{"path","PRIVATE"}});
        }
        localCatalog.replace(std::move(rows),Json::array({{{"id",localFolderId},{"name","Nested"}}}));
        const auto first=Json::parse(invoke("library.getState").json);
        require(first.at("tracks").size()==50 && first.at("tracks").at(49).at("id")=="local:98",
            "folder matches must retain their original order across pages");
        const auto page=invoke("library.getState",{{"page",2}});
        const auto data=Json::parse(page.json);
        require(page.code==0 && data.at("trackCount")==51 && data.at("tracks").size()==1 &&
            data.at("tracks")[0].at("id")=="local:100" && !data.at("tracks")[0].contains("folders") &&
            data.at("localPlaylists")[0].at("count")==51 && page.json.find("PRIVATE")==std::string::npos,
            "folder pagination, membership count or path redaction changed");
        const auto beyond=Json::parse(invoke("library.getState",{{"page",3}}).json);
        const auto& version=data.at("trackSnapshot");
        const Json read={{"playlistId",localFolderId},{"session",version.at("session")},{"revision",version.at("revision")},{"page",2}};
        require(Json::parse(invoke("library.getTrackPage",read).json).at("tracks")==data.at("tracks"),"indexed folder page mismatch");
        localCatalog.replace(localTracks,localFolders);
        require(invoke("library.getTrackPage",read).code==0,"unchanged rescan invalidated cache");
        require(beyond.at("tracks")==Json::array() && beyond.at("trackCount")==51,"out-of-range page lost total");
        localFolderId.clear();
        require(invoke("library.getTrackPage",read).code==409,"old folder page survived view change");
        const auto all=Json::parse(invoke("library.getState",{{"page",3}}).json);
        require(all.at("trackCount")==101 && all.at("tracks")==data.at("tracks"),"all-local tail differs from folder tail");
        localFolderId="local-folder:2";
        localCatalog.replace(Json::array());
        require(invoke("library.getTrackPage",read).code==409,"old folder page survived catalog replacement");
        localFolderId.clear();localView=false;
    }
    cloudTracks[50]["album"]="Sample Album";
    cloudPlaylists=Json::array({{{"id","p"},{"name","playlist"},{"cookie","PRIVATE"},{"favorite",true}}});
    auto snapshot=invoke("library.getState",{{"page",2}});
    require(snapshot.code==0 && snapshot.json.find("PRIVATE")==std::string::npos,"snapshot leaked internal fields");
    auto state=Json::parse(snapshot.json);
    require(state["playlists"][0]["favorite"]==true,"favorite playlist flag missing from public rows");
    require(state["tracks"].size()==13 && state["trackCount"]==63,"library pagination");
    const auto pageRequest=[](const Json& state,int page) {
        const auto& version=state.at("trackSnapshot");
        return Json{{"playlistId",state.at("playlistId")},{"session",version.at("session")},{"revision",version.at("revision")},{"page",page}};
    };
    {
        auto request=pageRequest(state,2);
        const auto page=Json::parse(invoke("library.getTrackPage",request).json);
        require(page.size()==4 && page.at("page")==2 && page.at("tracks")==state.at("tracks") &&
            page.at("trackSnapshot")==state.at("trackSnapshot") && page.at("playlistId")==state.at("playlistId"),"lightweight page differs from snapshot");
        for(const auto invalid:{Json(0),Json(1.5),Json(100001),Json(4294967297ULL)}) {
            request["page"]=invalid;
            require(invoke("library.getTrackPage",request).code==400,"invalid track page accepted");
        }
        request=pageRequest(state,1);request["session"]="other";
        require(invoke("library.getTrackPage",request).code==409,"stale session accepted");
        request=pageRequest(state,1);request["playlistId"]="other";
        require(invoke("library.getTrackPage",request).code==409,"wrong playlist accepted");
        request=pageRequest(state,1);request.erase("revision");
        require(invoke("library.getTrackPage",request).code==400,"missing revision accepted");
    }
    require(state["tracks"][0]["album"]=="Sample Album" && state["tracks"][1]["album"]=="","album title missing from public rows");
    searchTracks=Json::array();
    for(int i=0;i<120;++i)searchTracks.push_back({{"id",std::to_string(i)},{"name","search song"},{"platforms",Json::array({"netease","qq"})},{"sources",Json::array({{{"id","qq:source"},{"token","PRIVATE"}}})}});
    auto searched=Json::parse(invoke("library.getState").json);
    require(searched["search"].size()==120 && searched["search"][0]["platforms"].size()==2,"accumulated search rows or tags truncated");
    require(!searched["search"][0].contains("sources"),"search exposed internal source metadata");
    auto restored=playbackTrack({{"id","original"},{"sources",Json::array({{{"id","qq:song"},{"platform","qq"}}})}});
    require(restored["sources"][0]["id"]=="qq:song","restart lost search playback sources");
    require(restored["platforms"]==Json::array({"kugou","qq"}),"restart did not reconstruct supported platform tags");
    bool rejectedSources=false;
    try {playbackTrack({{"id","original"},{"sources",Json::array({{{"id","qq:song"},{"sources",Json::array()}}})}});}catch(...) {rejectedSources=true;}
    require(rejectedSources,"nested playback sources were accepted");
    searchTracks=Json::array();
    require(invoke("library.getState",{{"page",0}}).code==400,"invalid page accepted");
    require(invoke("library.getState",{{"page",1.5}}).code==400,"fractional page accepted");
    require(invoke("library.search",{{"keywords"," "},{"page",1}}).code==400,"blank search accepted");
    require(invoke("library.sync").code==409,"unauthenticated sync accepted");
    require(invoke("library.play",{{"source","library"},{"id","0"}}).code==409,"unauthenticated play accepted");
    require(invoke("library.image",{{"url","https://example.com/private"}}).code==403,"arbitrary image fetch accepted");
    accountState.setConnected(true);
    require(invoke("library.play",{{"source","library"},{"id","missing"}}).code==404,"unknown track accepted");
    auto first=invoke("library.play",{{"source","library"},{"id","0"}});
    require(first.code==0 && libraryOperationStatus=="pending" && !opened,"play acceptance claimed playback success");
    const auto generation=cloudGeneration;
    auto second=invoke("library.play",{{"source","library"},{"id","1"}});
    require(second.code==0 && first.json!=second.json && cloudGeneration>generation && libraryNextPlay["id"]=="1","latest selection did not supersede");
    require(invoke("library.cancel").code==0 && libraryNextPlay.is_null() && libraryOperationStatus=="cancelled","play cancellation");
    {
        const auto previousOperation=cloudOperation;
        const auto previousQueue=cloudQueue;
        std::promise<Json> sync;
        cloudOperation="sync";
        cloudFuture=sync.get_future();
        for(const auto* id:{"1","2","0"}) {
            require(invoke("library.play",{{"source","library"},{"id",id}}).code==0,
                "pending sync blocked direct play");
            require(libraryNextPlay.at("id")==id && cloudBusy() && cloudOperation=="sync",
                "direct play lost the latest selection or displaced sync");
        }
        require(cloudQueue==previousQueue,"pending selections rewrote the queue");
        sync.set_value(Json::object());
        (void)cloudFuture.get();
        cloudOperation=previousOperation;
        require(invoke("library.cancel").code==0,"pending selection cleanup failed");
    }
    {
        const auto previousQueue=cloudQueue;
        const auto previousStatus=cloudStatus;
        Json dispatch;
        cloudRequestOverride=[&](const Json& request) {
            dispatch=request;
            return Json{{"ok",true},{"data",{{"token",request.value("token","")},{"status","pending"}}}};
        };
        audioJob.observeCapabilities({{"ok",true},{"data",{{"audioJobs",true}}}});
        const auto oldGeneration=++cloudGeneration;
        cloudRequest({{"op","audio"},{"id","0"}});
        require(dispatch["op"]=="audio_start" && dispatch["token"]==std::to_string(oldGeneration),
            "audio job capability did not select the short request path");
        cloudTick();
        require(cloudAudioInFlight() && cloudPlaybackMessage() && dispatch["op"]=="audio_result",
            "pending audio did not yield to a short poll");
        require(invoke("library.play",{{"source","library"},{"id","1"}}).code==0,"a pending audio job blocked the next selection");
        cloudTick();
        require(dispatch["op"]=="audio_start" && dispatch["id"]=="1" && libraryPlayTrackId=="1","the next song waited for the old audio job");
        (void)cloudFuture.get();
        const auto currentStatus=cloudStatus;
        std::promise<Json> late;cloudFuture=late.get_future();cloudOperation="audio_result";requestGeneration=oldGeneration;
        late.set_value({{"ok",true},{"data",{{"token",std::to_string(oldGeneration)},{"status","failed"},{"error","late fixture failure"}}}});
        cloudTick();
        require(cloudAudioInFlight() && cloudStatus==currentStatus && libraryOperationStatus=="pending" && libraryPlayTrackId=="1",
            "a superseded failure overwrote the new selection");
        require(invoke("library.cancel").code==0,"could not clear playback test intent");
        cloudTick();
        require(dispatch["op"]=="audio_job_cancel","cancel did not release the pending service job");
        (void)cloudFuture.get();
        audioJob.disconnect();
        cloudRequestOverride=nullptr;playbackQueue.replace(previousQueue);cloudStatus=previousStatus;
    }
    cloudTracks[0]["cover"]="https://example.com/known";
    require(invoke("library.image",{{"url","https://example.com/known"}}).code==0 && webWantedCovers.size()==1,"known cover was not queued");
    const std::string coverUrl="https://example.com/known";
    require(invoke("library.image",{{"url",coverUrl},{"size",300}}).code==0 && webWantedCovers.size()==2,"thumbnail request replaced HD request");
    for(const auto size:{Json(0),Json(400),Json(300.5),Json("300"),Json(nullptr)})
        require(invoke("library.image",{{"url",coverUrl},{"size",size}}).code==400,"invalid image size accepted");
    require(invoke("library.image",{{"url","https://example.com/private"},{"size",300}}).code==403,"thumbnail bypassed known URL check");
    auto thumb=std::make_unique<CoverImage>();thumb->data="small";coverCache[{coverUrl,300}]=std::move(thumb);
    auto large=std::make_unique<CoverImage>();large->data="large";coverCache[{coverUrl,1200}]=std::move(large);
    require(Json::parse(invoke("library.image",{{"url",coverUrl},{"size",300}}).json)=="small","thumbnail received HD cache");
    require(Json::parse(invoke("library.image",{{"url",coverUrl}}).json)=="large","HD received thumbnail cache");
    coverCache.clear();webWantedCovers.clear();
    for(const auto size:{300,1200}) {
        const auto image=std::string("data:image/png;base64,")+(size==300?"c21hbGw=":"bGFyZ2U=");
        std::promise<Json> downloaded;coverFuture=downloaded.get_future();
        downloaded.set_value({{"ok",true},{"data",{{"size",size},{"images",Json::array({{{"url",coverUrl},{"image",image}}})}}}});
        coverTick();
        require(coverCache.at({coverUrl,size})->data==image,"download completion used the wrong cover size");
    }
    require(coverCache.size()==2,"download completion replaced the other size");coverCache.clear();
    auto complete=[&](const std::string& operation,const Json& response) {
        libraryOperationKind=cloudOperation=operation;libraryOperationStatus="pending";
        std::promise<Json> p;cloudFuture=p.get_future();p.set_value(response);cloudTick();
    };
    {
        const auto beforeAccounts=cloudAccounts,beforeLists=cloudPlaylists,beforeTracks=cloudTracks;const auto beforeId=cloudPlaylistId;
        const bool beforeInitialized=cloudInitialized;startupPollAt=GetTickCount64()+60000;
        const Json accounts=Json::array({{{"platform","netease"},{"connected",true},{"playlistsReady",true}},{{"platform","qq"},{"connected",false},{"verifying",true},{"playlistsReady",false}}});
        const Json lists=Json::array({{{"id","netease:ready"},{"name","Ready"}},{{"id","qq:cached"},{"name","Cached"}}});
        complete("startup_state",{{"ok",true},{"data",{{"accounts",accounts},{"connected",true},{"profile",{{"name","Ready"}}},{"playlists",lists},
            {"startupPending",true},{"startupRevision",1},{"playlistsRefreshing",true},{"favoritesCountKnown",false}}}});
        const auto startupState=Json::parse(invoke("library.getState").json);
        require(startupState["playlists"].size()==2 && !startupState["busy"].get<bool>() && startupState["playlistsRefreshing"]==true,"startup hid cards or blocked ready platforms");
        require(startupState["favoritesCountKnown"]==false,"startup advertised an unknown favorite count as exact");
        cloudRequestOverride=[](const Json& request){return Json{{"ok",true},{"data",{{"token",request.value("token","")},{"status","pending"}}}};};
        require(invoke("library.open",{{"id","netease:ready"}}).code==0,"ready platform waited for slow startup work");
        require(invoke("library.open",{{"id","qq:cached"}}).code==409,"unverified cached playlist was interactive");
        cloudFuture.get();cloudRequestOverride=nullptr;
        startupPending=playlistsRefreshing=false;playlistJob.reset();favoritesCountKnown=true;startupRevision=-1;
        accountState.update(beforeAccounts,cloudConnected);cloudPlaylists=beforeLists;cloudTracks=beforeTracks;cloudPlaylistId=beforeId;cloudInitialized=beforeInitialized;
    }
    complete("search",{{"ok",true},{"data",{{"tracks",Json::array()},{"keywords","needle"},{"page",2},{"total",0},{"hasMore",false}}}});
    require(libraryOperationStatus=="completed" && searchQuery=="needle" && searchPage==2,"search completion not applied");
    complete("search",{{"ok",false},{"error","offline"}});
    require(libraryOperationStatus=="failed" && !libraryOperationError.empty(),"search failure not reported");
    for(const Json& response:{Json(nullptr),Json::array(),Json{{"ok","invalid"}},Json{{"ok",false},{"fatal","invalid"}}}) {
        complete("song_update",response);
        require(libraryOperationStatus=="failed" && !libraryOperationError.empty(),
            "malformed favorite response escaped the timer completion path");
    }
    complete("tracks",{{"ok",true},{"data",Json::object()}});
    require(libraryOperationStatus=="failed","malformed response reported success");
    {
        const auto previousTracks=cloudTracks,previousQueue=cloudQueue;const auto previousId=cloudPlaylistId;
        accountState.setConnected(true);
        const auto start=playlistJob.start("list");
        // Simulate an already-dispatched poll without allowing network access.
        const auto poll=playlistJob.poll(GetTickCount64()+60000);
        require(poll && poll->at("token")==start.at("token"),"progress token mismatch");
        cloudPlaylistId="list";cloudTracks=Json::array();
        auto progress=Json{{"token",start.at("token")},{"status","pending"},{"playlist",{{"id","list"},{"name","Fixture"}}},
            {"tracks",Json::array({{{"id","partial"},{"name","First"}}})}};
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        const auto partial=Json::parse(invoke("library.getState").json);
        require(partial["trackCount"]==1 && partial["playlistLoading"]==true,"partial playlist was not usable");
        progress["revision"]=2;
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        require(Json::parse(invoke("library.getState").json).at("trackSnapshot")==partial.at("trackSnapshot"),"identical tracks invalidated cached pages");
        auto stale=progress;
        stale["revision"]=1;
        stale["tracks"]=Json::array();
        stale["playlists"]=Json::array();
        stale["favoritesCount"]=123456u;
        const auto beforeLists=cloudPlaylists;
        const auto beforeFavorites=cloudFavoritesCount;
        complete("tracks_progress",{{"ok",true},{"data",stale}});
        require(cloudPlaylists==beforeLists && cloudFavoritesCount==beforeFavorites &&
            Json::parse(invoke("library.getState").json).at("trackSnapshot")==partial.at("trackSnapshot"),
            "stale playlist metadata changed published state");
        progress["tracks"].push_back({{"id","extra"},{"name","Second"}});
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        const auto appended=Json::parse(invoke("library.getState").json);
        require(appended["trackSnapshot"]["unchangedPrefix"]==1 && invoke("library.getTrackPage",pageRequest(partial,1)).code==409,"append did not invalidate old revision");
        progress["tracks"][0]["name"]="Replaced";
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        const auto replaced=Json::parse(invoke("library.getState").json);
        require(replaced["trackSnapshot"]["unchangedPrefix"]==0 && invoke("library.getTrackPage",pageRequest(appended,1)).code==409,"metadata-only edit retained old revision");
        progress["tracks"].erase(1);
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        require(Json::parse(invoke("library.getState").json)["trackSnapshot"]["unchangedPrefix"]==1,"truncation discarded common prefix");
        require(invoke("library.playPlaylist",{{"id","list"}}).code==409,"partial list was queued as a complete playlist");
        require(invoke("library.play",{{"source","library"},{"id","partial"}}).code==0,"loaded song could not play during refresh");
        cloudTracks=Json::array();bool requested=false;
        cloudRequestOverride=[&](const Json& request){requested=request.value("op","")=="audio" && request.value("id","")=="partial";return Json{{"ok",false},{"error","Fixture"}};};
        cloudTick();require(requested,"a refreshed playlist discarded the song that was just clicked");
        if(cloudFuture.valid())cloudFuture.get();cloudRequestOverride=nullptr;
        invoke("library.cancel");
        progress["status"]="failed";progress["error"]="Incomplete";
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        require(!playlistJob.loading() && playlistJob.incomplete() && cloudTracks.size()==1,"failed playlist lost its partial/incomplete state");
        require(invoke("library.playPlaylist",{{"id","list"}}).code==409,"failed partial list was queued as complete");
        progress.erase("playlist");progress["token"]=playlistJob.start("list").at("token");
        complete("tracks_progress",{{"ok",true},{"data",progress}});
        require(!playlistJob.loading() && playlistJob.incomplete(),"malformed progress left the playlist loading forever");
        playlistJob.reset();
        cloudTracks=previousTracks;playbackQueue.replace(previousQueue);cloudPlaylistId=previousId;
        const auto previousStart=playlistJob.start("old");
        std::promise<Json> polling;cloudFuture=polling.get_future();cloudOperation="tracks_progress";
        require(invoke("library.open",{{"id","p"}}).code==0 && libraryNextOpen.value("id","")=="p","progress polling rejected the next playlist selection");
        require(invoke("library.open",{{"id","missing"}}).code==404,"queued playlist selection bypassed validation");
        Json dispatched;
        cloudRequestOverride=[&](const Json& request)->Json {
            dispatched=request;
            return {{"ok",true},{"data",{{"token",request.at("token")},{"status","completed"},
                {"revision",1},{"playlist",{{"id","p"},{"name","Next"}}},{"tracks",Json::array()}}}};
        };
        stale["token"]=previousStart.at("token");
        stale["playlist"]["id"]="old";
        polling.set_value({{"ok",true},{"data",stale}});
        cloudTick();
        require(dispatched["op"]=="tracks_start" && dispatched["id"]=="p" &&
            dispatched["token"]!=previousStart.at("token") && cloudPlaylists==beforeLists &&
            cloudFavoritesCount==beforeFavorites && libraryOperationStatus=="pending",
            "old response displaced the queued playlist");
        cloudTick();
        require(playlistJob.complete() && cloudPlaylistId=="p" && libraryOperationStatus=="completed",
            "new playlist did not finish");
        cloudRequestOverride=nullptr;
        cloudTracks=previousTracks;cloudPlaylistId=previousId;
    }
    libraryMenuRequested=true;
    complete("song_menu",{{"ok",true},{"data",{{"id","0"},{"liked",true},{"canFavorite",true},{"playlists",Json::array()}}}});
    require(libraryMenu.value("liked",false) && !libraryMenuRequested,"web song menu did not receive response");
    libraryMenu["providers"]=Json::array({{{"platform","qq"},{"id","qq:song"},{"liked",true},{"canFavorite",true},{"token","PRIVATE"},{"playlists",Json::array({{{"id","qq:list"},{"editable",true},{"cookie","PRIVATE"}}})}}});
    const auto menuSnapshot=invoke("library.getState");
    require(menuSnapshot.json.find("PRIVATE")==std::string::npos,"provider menu leaked internal data");
    require(Json::parse(menuSnapshot.json)["menu"]["providers"][0]["liked"]==true,"provider favorite state lost");
    require(invoke("library.favorite",{{"id","0"},{"enabled",false},{"platform","netease"}}).code==409,"unsupported favorite platform accepted");
    require(invoke("library.add",{{"id","0"},{"playlistId","other"},{"platform","qq"}}).code==409,"unlisted platform playlist accepted");
    libraryPlayGeneration=requestGeneration=cloudGeneration;
    complete("audio",{{"ok",false},{"error","download failed"}});
    require(libraryOperationStatus=="failed" && !opened,"failed download completed playback");
    require(invoke("library.setPlatform",{{"id","0"},{"platform","invalid"}}).code==400,"invalid source platform accepted");
    require(invoke("library.setPlatform",{{"id","0"},{"platform","qq"}}).code==409,"closed player source switch accepted");
    auto backend=std::make_unique<SwitchAudio>();auto* switched=backend.get();audioBackendStorage()=std::move(backend);
    {
        const auto cache=fs::temp_directory_path()/L"musxi-retry-download.mp3";
        {std::ofstream failed(cache.wstring()+L".failed");failed<<"download failed";}
        audioTrackId="retry";playbackIntent.retarget(audioTrackId);cloudTempPath=cache.wstring();
        switched->state.phase="failed";libraryOperationStatus="failed";libraryOperationKind="audio";
        playbackQueue.replace(Json::array({{{"id","retry"}}}));
        playbackQueue.select(0);
        require(bool(setPlaying(true)) && libraryNextPlay.value("id","")=="retry" && libraryOperationStatus=="pending",
            "retry reopened the failed partial file instead of requesting audio again");
        invoke("library.cancel");cloudTempPath.clear();fs::remove(cache.wstring()+L".failed");
    }
    const auto seed=[&] {
        switched->state={};switched->state.opened=true;switched->state.positionMs=42000;
        ordinaryOutput.reset();accountState.update(Json::array(),true);
        opened=true;audioTrackId="original";cloudTempPath=(fs::temp_directory_path()/L"original-cache").wstring();currentQuality="320";
        {std::ofstream file(cloudTempPath);file<<"original";}
        currentPlaybackTrack={{"id","original"},{"name","Song"},{"artist","Artist"},{"album","Album"}};
        currentPlaybackTrack["sources"]=Json::array({currentPlaybackTrack});
        playbackQueue.replace(Json::array({currentPlaybackTrack}));playbackIntent.retarget("original");
        playbackQueue.select(0);libraryPlayGeneration=cloudGeneration;
        require(beginSourceSwitch("original","qq"),"switch setup failed");requestGeneration=cloudGeneration;
    };
    const auto audioReply=Json{{"ok",true},{"data",{{"path","new-cache"},{"quality","128"},{"requestedId","original"},{"track",{{"id","qq:song"},{"name","Song"},{"artist","Artist"},{"album","Album"},{"platform","qq"}}}}}};
    seed();complete("audio",audioReply);
    require(audioTrackId=="qq:song" && switched->state.positionMs==42000 && !switched->state.requestedPlaying,"source switch lost position or paused state");
    require(Json::parse(invoke("library.getState").json)["now"]["platform"]=="qq","playback badge not actual platform");
    require(Json::parse(invoke("library.getState").json)["now"]["platforms"]==Json::array({"kugou","qq"}),"source menu did not use matched platforms");
    pollAudio();require(platformRollback.path.empty() && libraryOperationStatus=="completed","successful switch did not release rollback state");
    {
        const auto switchedState=Json::parse(invoke("library.getState",{{"pagedQueue",true}}).json);
        const auto queuePage=Json::parse(invoke("library.getQueuePage",{{"version",musxi::queueVersion()},{"page",1}}).json);
        const auto& row=switchedState.at("queue").at(0);
        require(switchedState.at("queueCurrentId")=="qq:song" && switchedState.at("now").at("platform")=="qq" &&
            row.at("id")=="qq:song" && row.at("platform")=="qq" && queuePage.at("queue")==switchedState.at("queue"),
            "committed source switch disagrees with public queue or now playing");
    }
    seed();complete("audio",audioReply);switched->failNext=true;pollAudio();
    require(audioTrackId=="original" && currentQuality=="320" && switched->state.positionMs==42000 && !switched->state.requestedPlaying,"decoder failure did not restore original source");
    require(cloudQueue[0]["id"]=="original" && libraryOperationStatus=="failed","rollback lost queue or error status");
    pollAudio();
    {
        // Natural end: the next song is unplayable. It must be
        // located by the request, skipped after the notice, and not retried.
        std::vector<std::string> requested;
        cloudRequestOverride=[&](const Json& request) {
            requested.push_back(request.value("id",""));
            return request.value("id","")=="locked"?Json{{"ok",false},{"error","需要购买或会员权限"}}:
                Json{{"ok",true},{"data",{{"path","next-cache"},{"track",{{"id",request.value("id","")},{"name","Next"}}}}}};
        };
        platformRollback={};libraryQualityChange=libraryPlatformChange=libraryPlayPaused=false;cancelUnplayableSkip();
        playbackQueue.replace(Json::array({{{"id","played"}},{{"id","locked"}},{{"id","free"}}}));
        playbackQueue.select(0);playbackIntent.retarget("played");libraryOperationKind="audio";libraryOperationStatus="completed";
        const auto order=playbackOrder;playbackOrder="sequential";
        skip(1);cloudTick();cloudTick();
        require(requested==std::vector<std::string>{"locked"},"auto-advance did not request the next song");
        require(unplayableQueueIndex()==1 && unplayableSkipAt!=0,"unplayable song was not located by its request");
        require(utf8(toast).find("3 秒后播放下一首")!=std::string::npos,"skip notice missing");
        unplayableSkipAt=1;cloudTick();cloudTick();
        require(requested.size()==2 && requested[1]=="free","auto-skip retried the unplayable song instead of moving on");
        if(cloudFuture.valid())cloudFuture.get();
        const auto failAgain=[&] {
            if(cloudFuture.valid())cloudFuture.get();
            cancelUnplayableSkip();requested.clear();playbackIntent.cancelPending();
            playbackQueue.replace(Json::array({{{"id","played"}},{{"id","locked"}},{{"id","free"}}}));
            playbackQueue.select(0);playbackOrder="sequential";libraryPlayPaused=false;
            libraryOperationStatus="completed";libraryOperationKind="audio";
            require(!invoke("library.play",{{"source","queue"},{"id","locked"}}).code,"failed-song play rejected");
            cloudTick();cloudTick();require(unplayableSkipAt!=0,"failed song did not schedule skip");
        };
        failAgain();invoke("library.cancel");cloudTick();
        require(!unplayableSkipAt && requested.size()==1,"cancel retained automatic skip");
        failAgain();setPlaying(false);cloudTick();
        require(!unplayableSkipAt && requested.size()==1,"pause retained automatic skip");
        setPlaying(true);require(!libraryPlayPaused,"resume kept stale paused intent");
        require(!invoke("library.play",{{"source","queue"},{"id","locked"}}).code,"retry play rejected");
        cloudTick();cloudTick();require(unplayableSkipAt!=0,"resume disabled future failure skipping");
        failAgain();invoke("library.setPlaybackOrder",{{"order","repeat-one"}});cloudTick();
        require(!unplayableSkipAt && requested.size()==1,"single repeat retained automatic skip");
        failAgain();invoke("library.queueRemove",{{"id","played"}});
        unplayableSkipAt=1;cloudTick();cloudTick();
        require(requested==std::vector<std::string>({"locked","free"}),"queue edit moved failed song to the wrong index");
        failAgain();invoke("library.queueRemove",{{"id","locked"}});
        require(!unplayableSkipAt,"removing failed song retained automatic skip");
        failAgain();invoke("library.queueClear");require(!unplayableSkipAt,"queue clear retained automatic skip");
        requested.clear();playbackQueue.replace(Json::array({{{"id","a"}},{{"id","b"}},{{"id","c"}}}));
        playbackOrder="random";
        require(scheduleFailedTrackSkip("a",0) && scheduleFailedTrackSkip("b",0),"random failure fixture");
        for(int n=0;n<20;++n)require(nextUnplayedQueueIndex()==2,"random skip retried a failed song");
        cancelUnplayableSkip();
        cloudRequestOverride=[&](const Json& request) {
            requested.push_back(request.value("id",""));return Json{{"ok",false},{"error","no rights"}};
        };
        require(!invoke("library.play",{{"source","queue"},{"id","a"}}).code,"random failed-song play rejected");
        cloudTick();cloudTick();
        for(int n=0;n<4 && unplayableSkipAt;++n){unplayableSkipAt=1;cloudTick();cloudTick();cloudTick();}
        require(requested.size()==3 && std::set<std::string>(requested.begin(),requested.end()).size()==3 && !unplayableSkipAt,
            "random failure pass did not visit each song exactly once");
        playbackOrder=order;cloudRequestOverride=nullptr;cancelUnplayableSkip();
        if(cloudFuture.valid())cloudFuture.get();
    }
    {
        std::vector<std::string> requested;
        const auto seedQueue=[&](const std::vector<std::string>& ids,const std::set<std::string>& broken) {
            if(cloudFuture.valid())cloudFuture.get();
            closeAudio();cancelUnplayableSkip();playbackIntent.cancelPending();platformRollback={};
            libraryQualityChange=libraryPlatformChange=libraryPlayPaused=false;
            playbackOrder="sequential";accountState.setConnected(true);localActive=false;playbackQueue.replace(Json::array());auto locals=Json::array();
            requested.clear();switched->brokenPaths.clear();switched->rejectedPaths.clear();switched->failNext=false;
            for(const auto& id:ids) {
                Json row={{"id",id},{"name",id},{"artist","Test"},{"album","Test"},{"path","skip-fixture-"+id}};
                playbackQueue.enqueue(row);if(id.rfind("local:",0)==0)locals.push_back(row);
                if(broken.count(id))switched->brokenPaths.insert(cloud::toWide(row["path"].get<std::string>()));
            }
            localCatalog.replace(std::move(locals));
            playbackQueue.select(0);audioTrackId=ids.front();playbackIntent.retarget(audioTrackId);currentPlaybackTrack=cloudQueue[0];
            libraryPlayGeneration=++cloudGeneration;libraryOperationKind="audio";libraryOperationStatus="completed";
            recentRecordedGeneration=cloudGeneration;recentTracks=Json::array();
            switched->state.opened=switched->state.playing=switched->state.requestedPlaying=true;switched->state.phase="playing";
            cloudRequestOverride=[&](const Json& request) {
                const auto id=request.value("id","");requested.push_back(id);
                return Json{{"ok",true},{"data",{{"path","skip-fixture-"+id},{"track",{{"id",id},{"name",id},{"artist","Test"},{"album","Test"}}}}}};
            };
        };
        const auto finish=[&] {
            switched->state.playing=false;switched->state.phase="ended";
            switched->events.push_back({musxi::AudioEventKind::Ended,switched->state.generation,{}});pollAudio();
        };
        const auto pump=[] {cloudTick();pollAudio();};
        const auto decodeNextFailure=[&] {
            finish();pump();pump();
            require(switched->state.phase=="failed" && unplayableSkipAt && unplayableSkipAt<=GetTickCount64(),"decode failure did not schedule immediate skip");
        };
        seedQueue({"played","a","b","c"},{});
        require(!invoke("library.skip",{{"delta",1}}).code,"skip A rejected");
        cloudTick();
        require(!invoke("library.skip",{{"delta",1}}).code && !invoke("library.skip",{{"delta",1}}).code,"rapid skip rejected");
        cloudTick();
        require(audioTrackId=="played" && requested==std::vector<std::string>({"a","c"}),"late A displaced playback or B was dispatched");
        pump();
        require(audioTrackId=="c" && libraryOperationStatus=="completed","rapid skip did not reach C");

        seedQueue({"played","target"},{});
        cloudRequestOverride=[](const Json&){
            return Json{{"ok",true},{"data",{{"path","skip-fixture-wrong"},{"track",{{"id","wrong"}}}}}};
        };
        require(!invoke("library.skip",{{"delta",1}}).code,"wrong-track fixture rejected");
        cloudTick();cloudTick();
        require(audioTrackId=="played" && libraryOperationStatus=="cancelled" && unplayableTrackId=="target",
            "wrong identity bypassed the normal unplayable-track policy");

        seedQueue({"played","bad1","bad2","good"},{"bad1","bad2"});
        finish();
        require(libraryPlayTrackId=="bad1" && libraryOperationStatus=="pending" && !libraryNextPlay.is_null(),"Ended did not initialize the same request as manual Next");
        for(int i=0;i<9;++i)pump();
        require(requested==std::vector<std::string>({"bad1","bad2","good"}) && audioTrackId=="good" && switched->state.playing,"consecutive decoder failures did not reach the playable song");
        require(libraryPlayTrackId=="good" && libraryPlayGeneration==cloudGeneration && libraryOperationStatus=="completed" &&
            recentTracks.size()==1 && recentTracks[0]["id"]=="good" && unplayableTracks.empty(),"automatic playback lost request state, recent history or failure cleanup");

        for(const auto& order:{"sequential","random"}) {
            seedQueue({"played","bad1","bad2"},{"played","bad1","bad2"});playbackOrder=order;
            finish();for(int i=0;i<20;++i)pump();
            require(requested.size()==3 && std::set<std::string>(requested.begin(),requested.end()).size()==3 &&
                !unplayableSkipAt && libraryNextPlay.is_null() && !switched->state.playing,"all-broken queue retried a song or failed to stop");
        }
        seedQueue({"played","bad","good"},{});switched->rejectedPaths.insert(L"skip-fixture-bad");
        finish();for(int i=0;i<8;++i)pump();
        require(audioTrackId=="good" && switched->state.playing,"synchronous load rejection did not skip immediately");

        seedQueue({"local:played","local:bad1","local:bad2"},{"local:played","local:bad1","local:bad2"});
        const auto localOperationStart=libraryOperationId;
        accountState.setConnected(false);localActive=true;finish();for(int i=0;i<15;++i)pump();
        require(unplayableTracks.empty() && !unplayableSkipAt && !switched->state.playing &&
            libraryOperationId==localOperationStart+3,"offline local failures did not stop after one pass");
        seedQueue({"played","local:bad","good"},{"local:bad"});
        finish();for(int i=0;i<8;++i)pump();
        require(audioTrackId=="good" && switched->state.playing,"mixed local/cloud failure did not advance");

        for(const auto& action:{"pause","cancel","clear","remove","manual"}) {
            seedQueue({"played","bad","good"},{"bad"});decodeNextFailure();
            if(std::string(action)=="pause")setPlaying(false);
            else if(std::string(action)=="cancel")invoke("library.cancel");
            else if(std::string(action)=="clear")invoke("library.queueClear");
            else if(std::string(action)=="remove")invoke("library.queueRemove",{{"id","bad"}});
            else require(invoke("library.skip",{{"delta",1}}).code==0,"manual Next after failure was rejected");
            for(int i=0;i<5;++i)pump();
            const auto expected=std::string(action)=="manual"?std::vector<std::string>{"bad","good"}:std::vector<std::string>{"bad"};
            require(requested==expected,"user action left an unwanted automatic skip");
        }
        seedQueue({"played","bad","good"},{"bad"});
        require(invoke("library.skip",{{"delta",1}}).code==0,"manual failure test rejected");pump();pump();
        require(unplayableSkipAt && unplayableSkipAt<=GetTickCount64(),"manual decode failure did not use the shared immediate skip");
        for(int i=0;i<5;++i)pump();require(audioTrackId=="good","manual failure did not advance");

        seedQueue({"played","good"},{});playbackOrder="repeat-one";switched->failNext=true;pollAudio();
        for(int i=0;i<4;++i)pump();require(requested.empty() && !unplayableSkipAt,"single-repeat decode failure changed songs");
        seedQueue({"played","good"},{});libraryQualityChange=true;switched->failNext=true;pollAudio();
        for(int i=0;i<4;++i)pump();require(requested.empty() && !unplayableSkipAt,"quality-switch failure changed songs");
        seedQueue({"played","good"},{});
        switched->events.push_back({musxi::AudioEventKind::Error,switched->state.generation-1,{musxi::AudioError::BackendFailure,0}});pollAudio();
        require(!unplayableSkipAt,"stale backend error skipped the current song");
        seedQueue({"played","next","good"},{});
        require(invoke("library.skip",{{"delta",1}}).code==0,"manual next before EOF rejected");finish();
        for(int i=0;i<4;++i)pump();
        require(requested==std::vector<std::string>{"next"} && audioTrackId=="next","old EOF overrode a manual next request");
        seedQueue({"played","good"},{});
        libraryQualityChange=true;cloudOperation="audio";requestGeneration=cloudGeneration;
        libraryOperationKind="audio";libraryOperationStatus="pending";
        std::promise<Json> qualityFailure;cloudFuture=qualityFailure.get_future();finish();
        require(deferredAdvance.has_value(),"EOF during a quality download was lost");
        qualityFailure.set_value({{"ok",false},{"error","Quality unavailable"}});
        for(int i=0;i<5;++i)pump();
        require(audioTrackId=="good" && switched->state.playing,"failed quality download swallowed natural next playback");
        seedQueue({"played","good"},{});
        cloudOperation="song_menu";requestGeneration=cloudGeneration;
        std::promise<Json> menuResult;cloudFuture=menuResult.get_future();finish();
        require(deferredAdvance && requested.empty(),"busy menu request lost or duplicated automatic next");
        menuResult.set_value({{"ok",true},{"data",Json::object()}});
        for(int i=0;i<5;++i)pump();
        require(audioTrackId=="good" && requested==std::vector<std::string>{"good"},"deferred next did not play exactly once");
        for(const std::string action:{"pause","seek","generation","transition"}) {
            seedQueue({"played","good"},{});
            cloudOperation="song_menu";requestGeneration=cloudGeneration;
            std::promise<Json> reply;cloudFuture=reply.get_future();finish();
            require(deferredAdvance.has_value(),"EOF was not deferred");
            if(action=="pause")require(bool(musxi::applicationPlayerCommand(musxi::PlayerCommand::Pause,0)),"pause failed");
            if(action=="seek")require(bool(musxi::applicationPlayerCommand(musxi::PlayerCommand::Seek,100)),"seek failed");
            if(action=="generation")++switched->state.generation;
            if(action=="transition")++switched->state.transitionToken;
            reply.set_value({{"ok",true},{"data",Json::object()}});
            for(int i=0;i<4;++i)pump();
            require(!deferredAdvance && requested.empty() && audioTrackId=="played","stale EOF advanced playback");
        }
        seedQueue({"played","good"},{});playbackOrder="repeat-one";finish();
        require(requested.empty() && audioTrackId=="played" && switched->state.playing,"natural EOF broke single repeat");
        seedQueue({"played","bad"},{});
        cloudRequestOverride=[&](const Json& request){requested.push_back(request.value("id",""));return Json{{"ok",false},{"error","Unavailable"}};};
        invoke("library.skip",{{"delta",1}});pump();pump();
        require(switched->state.playing,"download failure prematurely interrupted the old song");
        for(int i=0;i<8;++i){if(unplayableSkipAt)unplayableSkipAt=1;pump();}
        require(requested.size()==2 && !switched->state.playing && !unplayableSkipAt,"all unavailable downloads left old playback running");
        cloudRequestOverride=nullptr;switched->brokenPaths.clear();switched->rejectedPaths.clear();localCatalog.replace(Json::array());
        cancelUnplayableSkip();playbackIntent.cancelPending();closeAudio();
    }
    cloud::testProfile=true;
    Json aggregate={{"playlist",{{"id","musxi:cloud-favorites"},{"name","云端收藏整合"}}},{"playlists",Json::array({{{"id","qq:liked"},{"editable",true}}})}};
    aggregate["tracks"]=Json::array({{{"id","merged"},{"name","Song"},{"platforms",Json::array({"netease","qq"})},{"sources",Json::array({{{"id","netease:song"}},{{"id","qq:song"}}})}}});
    aggregate["favoritesCount"]=std::size_t{1};
    complete("tracks",{{"ok",true},{"data",aggregate}});
    const auto aggregateSnapshot=Json::parse(invoke("library.getState").json);
    require(cloudPlaylistId=="musxi:cloud-favorites" && cloudPlaylists[0]["id"]=="qq:liked","aggregate playlist completion lost real playlists");
    require(aggregateSnapshot["favoritesCount"]==1,"aggregate count missing from library state");
    require(aggregateSnapshot["tracks"][0]["platforms"].size()==2 && !aggregateSnapshot["tracks"][0].contains("sources"),"aggregate tags or redaction failed");
    auto updated=aggregate;updated["tracks"]=Json::array();updated["message"]="Updated";
    opened=true;audioTrackId="merged";currentPlaybackTrack=aggregate["tracks"][0];
    libraryNowMenu={{"id","merged"},{"liked",true}};
    const auto favoriteQueue=cloudQueue;const auto favoriteGeneration=switched->state.generation;
    const auto favoritePlaying=switched->state.playing;
    cloudRequestOverride=[&](const Json& request){
        require(request.value("op","")=="song_menu" && request.at("track")==currentPlaybackTrack,"favorite edit refreshed the wrong playback menu");
        return Json{{"ok",true},{"data",{{"id","merged"},{"liked",false},{"playlists",Json::array()}}}};
    };
    complete("song_update",{{"ok",true},{"data",updated}});
    require(cloudPlaylistId=="musxi:cloud-favorites" && cloudTracks.empty(),"favorite edit did not refresh aggregate view");
    cloudTick();
    require(!libraryNowMenu.value("liked",true),"favorite edit retained stale now-playing heart state");
    require(cloudQueue==favoriteQueue && switched->state.generation==favoriteGeneration && switched->state.playing==favoritePlaying,"favorite edit changed playback or queue");
    cloudRequestOverride=nullptr;closeAudio();
    complete("tracks",{{"ok",true},{"data",aggregate}});
    const auto beforeLogout=pageRequest(Json::parse(invoke("library.getState").json),1);
    musxi::takeApplicationChanges();
    complete("logout",{{"ok",true},{"data",{{"platform","netease"},{"playlists",Json::array()},{"profile",{{"name","QQ"}}}}}});
    require(musxi::takeApplicationChanges().library,"logout did not notify account readers");
    require(cloudPlaylistId.empty() && cloudTracks.empty(),"logout retained departed provider favorites");
    require(invoke("library.getTrackPage",beforeLogout).code==409,"logged-out playlist pages remained readable");
    {
        resetCloudPlaylist("ext:org.example.fixture:collection");
        cloudTrackRevision.replace(cloudTracks,Json::array({{{"id","ext:org.example.fixture:track"}}}));
        const auto externalPage=pageRequest(Json::parse(invoke("library.getState").json),1);
        hostHooks.takeMusicSourceInvalidations=[] {return std::vector<std::string>{"org.example.fixture"};};
        cloudTick();
        hostHooks.takeMusicSourceInvalidations=nullptr;
        const auto changes=musxi::takeApplicationChanges();
        require(changes.extensions && changes.library,"source removal did not notify both readers");
        require(cloudTracks.empty() && invoke("library.getTrackPage",externalPage).code==409,
            "disabled extension retained readable pages");
    }
    recentTracks=Json::array();recentRecordedGeneration=0;playbackSaveAt=GetTickCount64()+5000;
    seed();discardPlatformRollback();switched->state.playing=switched->state.requestedPlaying=true;
    ++cloudGeneration;pollAudio();require(recentTracks.empty(),"old audio recorded while new request pending");
    libraryPlayGeneration=cloudGeneration;pollAudio();
    require(recentTracks.size()==1 && recentTracks[0]["id"]=="original","successful playback not recorded");
    require(playbackSaveAt==0,"new recent history did not schedule immediate persistence");
    {
        const auto validTrack=currentPlaybackTrack,history=recentTracks;
        for(const auto& album:Json::array({nullptr,std::string(4097,'x'),Json::object()})) {
            currentPlaybackTrack=validTrack;currentPlaybackTrack["album"]=album;
            ++cloudGeneration;libraryPlayGeneration=cloudGeneration;
            pollAudio();
            require(recentTracks==history && switched->state.playing,"invalid history metadata escaped the audio tick or interrupted playback");
            require(recentRecordedGeneration==cloudGeneration,"invalid history metadata retried on every tick");
        }
        currentPlaybackTrack=validTrack;
    }
    recordRecentTrack({{"id","qq:other"},{"name","Other"},{"path","PRIVATE"},{"cookie","PRIVATE"}});
    ++cloudGeneration;libraryPlayGeneration=cloudGeneration;libraryQualityChange=true;libraryPlatformChange=false;pollAudio();
    require(recentTracks[0]["id"]=="qq:other","quality reload reordered recent history");
    ++cloudGeneration;libraryPlayGeneration=cloudGeneration;libraryQualityChange=false;switched->failNext=true;pollAudio();
    require(recentTracks[0]["id"]=="qq:other","failed decoder added recent history");
    const auto recentSnapshot=invoke("library.getState");
    require(recentSnapshot.json.find("PRIVATE")==std::string::npos && Json::parse(recentSnapshot.json)["recent"].size()==2,"recent metadata leaked or missing");
    const auto queueBefore=cloudQueue;const auto playingBefore=audioTrackId;
    require(invoke("library.recentRemove",{{"id","original"}}).code==0 && recentTracks.size()==1,"recent removal failed");
    require(cloudQueue==queueBefore && audioTrackId==playingBefore,"recent removal changed playback queue");
    recentTracks=Json::array();
    recordRecentTrack({{"id","netease:merged"},{"name"," Same Song "},{"artist","Artist"},{"album","Album"}});
    recordRecentTrack({{"id","qq:merged"},{"name","same song"},{"artist","artist"},{"album","album"}});
    require(recentTracks.size()==1 && recentTracks[0]["id"]=="qq:merged" && recentTracks[0]["platforms"]==Json::array({"netease","qq"}),"platform switch duplicated recent song or lost sources");
    recordRecentTrack({{"id","qq:other-album"},{"name","same song"},{"artist","artist"},{"album","Other Album"}});
    recordRecentTrack({{"id","local:same"},{"name","same song"},{"artist","artist"},{"album","album"}});
    require(recentTracks.size()==3,"different album or local track merged into online history");
    recentTracks=Json::array();
    for(int i=0;i<510;++i)recordRecentTrack({{"id","qq:"+std::to_string(i)},{"name","Recent "+std::to_string(i)}});
    recordRecentTrack({{"id","qq:505"},{"name","Replay"},{"sources",Json::array({{{"id","netease:same"}},{{"id","original"}},{{"id","qq:505"}}})}});
    require(recentTracks.size()==500 && recentTracks[0]["id"]=="qq:505","recent limit or move-to-front failed");
    const auto recentFile=cloud::dataDir()/L"recent-history-test.json";
    switched->state.opened=false;cloudTempPath.clear();currentQuality="netease:hires";
    require(savePlaybackHistory(recentFile),"recent persistence save failed");recentTracks=Json::array();
    require(restorePlaybackHistory(recentFile) && recentTracks.size()==500 && recentTracks[0]["id"]=="qq:505","recent restart restore failed");
    require(currentQuality=="netease:hires","advanced quality lost after restart");
    currentQuality="netease:jyeffect";
    require(savePlaybackHistory(recentFile),"HD pristine quality save failed");currentQuality.clear();
    require(restorePlaybackHistory(recentFile) && currentQuality=="netease:jyeffect","HD pristine quality lost after restart");
    Json retired;{std::ifstream stream(recentFile);stream>>retired;}
    for(const auto quality:{"netease:jymaster","qq:master","qq:atmos2","kugou:viper_clear","kugou:viper_tape"}) {
        require(!validAudioQuality(quality),"removed quality still accepted");
        retired["quality"]=quality;{std::ofstream stream(recentFile);stream<<retired;}
        require(restorePlaybackHistory(recentFile) && currentQuality.empty() && recentTracks.size()==500,"removed quality discarded saved history");
    }
    require(Json::parse(invoke("library.getState").json)["recent"][0]["platforms"]==Json::array({"netease","kugou","qq"}),"recent restart lost multi-platform tags");
    Json duplicated;{std::ifstream stream(recentFile);stream>>duplicated;}
    auto duplicate=duplicated["recent"][0];duplicate["id"]="netease:older";duplicate.erase("sources");
    duplicated["recent"].erase(duplicated["recent"].end()-1);duplicated["recent"].push_back(duplicate);
    {std::ofstream stream(recentFile);stream<<duplicated;}
    require(restorePlaybackHistory(recentFile) && recentTracks.size()==499 && recentTracks[0]["id"]=="qq:505","old cross-platform duplicates not merged on restore");
    Json legacy;{std::ifstream stream(recentFile);stream>>legacy;}legacy.erase("recent");{std::ofstream stream(recentFile);stream<<legacy;}
    require(restorePlaybackHistory(recentFile) && recentTracks.empty(),"legacy playback file incompatible with recent history");
    require(invoke("library.recentClear").code==0 && recentTracks.empty(),"recent clear failed");
    require(invoke("library.play",{{"source","recent"},{"id","missing"}}).code==404,"unknown recent song accepted");
    std::filesystem::remove(recentFile);
    {
    // Lyrics: parameter validation, local sidecar priority, async polling and stale-song isolation.
    require(invoke("library.lyrics",{{"source","library"}}).code==400,"lyrics accepted missing id");
    require(invoke("library.lyrics",{{"source","nowhere"},{"id","0"}}).code==400,"lyrics accepted unknown source");
    require(invoke("library.lyrics",{{"source","library"},{"id","missing"}}).code==404,"lyrics accepted unknown song");
    cloudTracks=Json::array({{{"id","netease:lyric"},{"name","Online"}}});
    require(invoke("library.lyrics",{{"source","library"},{"id","netease:lyric"}}).code==400,"invalid online recording ID accepted");
    const auto lyricsFolder=cloud::dataDir()/(L"lyrics-check-"+std::to_wstring(GetCurrentProcessId()));
    fs::create_directories(lyricsFolder);
    {std::ofstream audio(lyricsFolder/L"歌曲.mp3",std::ios::binary);audio<<"not audio";}
    {std::ofstream lrc(lyricsFolder/L"歌曲.lrc",std::ios::binary);lrc<<"\xEF\xBB\xBF[00:01.00]\xE4\xBD\xA0\xE5\xA5\xBD\n[00:00.50]First";}
    {std::ofstream gbk(lyricsFolder/L"旧歌.lrc",std::ios::binary);gbk<<"[00:02.00]\xC4\xE3\xBA\xC3";}
    {std::ofstream audio(lyricsFolder/L"旧歌.mp3",std::ios::binary);audio<<"not audio";}
    localCatalog.replace(Json::array({{{"id","local:1"},{"path",(lyricsFolder/L"歌曲.mp3").u8string()},{"name","歌曲.mp3"}},
        {{"id","local:2"},{"path",(lyricsFolder/L"旧歌.mp3").u8string()},{"name","旧歌.mp3"}},
        {{"id","local:3"},{"path",(lyricsFolder/L"没有歌词.mp3").u8string()},{"name","没有歌词.mp3"}}}));
    require(invoke("library.lyrics",{{"source","local"},{"id","local:9"}}).code==404,"lyrics accepted unknown local song");
    const auto pollLyrics=[&](const char* id) {
        const auto until=GetTickCount64()+5000;
        while(GetTickCount64()<until) {
            auto reply=invoke("library.lyrics",{{"source","local"},{"id",id}});
            require(reply.code==0,"local lyrics request failed");
            auto value=Json::parse(reply.json);
            require(value["id"]==id && value["source"]=="local","lyrics reply belongs to another song");
            if(value["status"]=="ready")return value;
            Sleep(5);
        }
        throw std::runtime_error("local lyrics never completed");
    };
    auto local=pollLyrics("local:1");
    require(local["kind"]=="synced" && local["origin"]=="lrc-file" && local["platform"]=="local","sidecar lyrics");
    require(local["lines"].size()==2 && local["lines"][0]["timeMs"]==500 && local["lines"][1]["text"]=="\xE4\xBD\xA0\xE5\xA5\xBD","sidecar lines or UTF-8 BOM");
    require(local.dump().find(lyricsFolder.u8string())==std::string::npos,"lyrics reply exposed a private path");
    auto gbkLyrics=pollLyrics("local:2");
    require(gbkLyrics["kind"]=="synced" && gbkLyrics["lines"][0]["text"]=="\xE4\xBD\xA0\xE5\xA5\xBD","GBK sidecar not decoded");
    auto none=pollLyrics("local:3");
    require(none["kind"]=="none" && none["origin"]=="" && none["lines"].empty(),"missing local lyrics");
    // Switching songs mid-lookup must never surface the previous song's lines.
    auto cached=Json::parse(invoke("library.lyrics",{{"source","local"},{"id","local:1"}}).json);
    require(cached["id"]=="local:1","cached lyrics lost");
    auto nextSong=pollLyrics("local:2");
    require(nextSong["lines"][0]["timeMs"]==2000,"stale lyrics after switching songs");
    stopLyrics();fs::remove_all(lyricsFolder);localCatalog.replace(Json::array());
    }
    {
        // Stage 3: PlaybackQueue::move cursor tracking and versioned library.queueMove.
        playbackQueue.replace(Json::array({
            {{"id","local:mv1"},{"name","A"}},
            {{"id","local:mv2"},{"name","B"}},
            {{"id","local:mv3"},{"name","C"}}
        }));
        playbackQueue.select(1);
        require(!playbackQueue.move(-1,0) && !playbackQueue.move(0,3),"queue move accepted out-of-range index");
        require(playbackQueue.move(1,2),"queue move 1->2 failed");
        require(cloudQueue[0]["id"]=="local:mv1" && cloudQueue[1]["id"]=="local:mv3" && cloudQueue[2]["id"]=="local:mv2" &&
            playbackQueue.selection()==2,"queue move 1->2 wrong order or cursor");
        require(playbackQueue.move(0,2),"queue move 0->2 failed");
        require(cloudQueue[0]["id"]=="local:mv3" && cloudQueue[1]["id"]=="local:mv2" && cloudQueue[2]["id"]=="local:mv1" &&
            playbackQueue.selection()==1,"queue move 0->2 wrong order or cursor");
        const auto beforeState=Json::parse(invoke("library.getState").json);
        const auto version=beforeState.at("queueVersion").get<std::string>();
        require(invoke("library.queueMove",{{"fromIndex",0},{"toIndex",1},{"version","stale-version"}}).code==409,
            "queueMove accepted stale version");
        const auto movedReply=invoke("library.queueMove",{{"fromIndex",2},{"toIndex",0},{"version",version}});
        require(movedReply.code==0,"queueMove failed");
        const auto moved=Json::parse(movedReply.json);
        require(moved.at("version").get<std::string>()!=version && moved.at("currentIndex").get<int>()==2 &&
            cloudQueue[0]["id"]=="local:mv1" && cloudQueue[1]["id"]=="local:mv3" && cloudQueue[2]["id"]=="local:mv2",
            "queueMove did not update version, cursor or order");
        playbackQueue.clear();
    }
    {
        // Stage 3: 3-band EQ validation/persistence & real audio info snapshot.
        require(invoke("library.setEqualizer",{{"gains",Json::array({0,0})}}).code==400,"EQ accepted 2 bands");
        require(invoke("library.setEqualizer",{{"gains",Json::array({13,0,0})}}).code==400,"EQ accepted +13 dB");
        require(invoke("library.setEqualizer",{{"gains",Json::array({0,-13,0})}}).code==400,"EQ accepted -13 dB");
        const auto eqReply=invoke("library.setEqualizer",{{"gains",Json::array({4,-2,3})}});
        require(eqReply.code==0 && Json::parse(eqReply.json).at("equalizer")==Json::array({4,-2,3}),
            "EQ valid gains not persisted");
        const auto activeInfo=Json::parse(invoke("library.getAudioInfo").json);
        require(activeInfo.contains("sampleRate") && activeInfo.contains("channels") &&
            activeInfo.contains("outputDeviceName") && activeInfo.contains("exclusiveMode") &&
            activeInfo.contains("replayGain") && activeInfo.contains("underruns") &&
            activeInfo.at("equalizerActive")==true && activeInfo.at("equalizer")==Json::array({4,-2,3}),
            "audio info snapshot missing fields or EQ state");
        require(invoke("library.setEqualizer",{{"gains",Json::array({0,0,0})}}).code==0,"EQ reset failed");
        const auto flatInfo=Json::parse(invoke("library.getAudioInfo").json);
        require(flatInfo.at("equalizerActive")==false,"audio info still reports EQ active after reset");
    }
    {
        // Stage 3: sleep timer validation and modes (minutes, end_of_track, off).
        require(invoke("library.setSleepTimer",{{"mode","hours"}}).code==400,"sleepTimer accepted invalid mode");
        require(invoke("library.setSleepTimer",{{"mode","minutes"},{"minutes",0}}).code==400,"sleepTimer accepted 0 minutes");
        require(invoke("library.setSleepTimer",{{"mode","minutes"},{"minutes",481}}).code==400,"sleepTimer accepted 481 minutes");
        const auto minReply=Json::parse(invoke("library.setSleepTimer",{{"mode","minutes"},{"minutes",15}}).json);
        require(minReply.at("mode")=="minutes" && minReply.at("remainingMs").get<std::uint64_t>()>0,
            "sleepTimer minutes mode invalid");
        const auto eotReply=Json::parse(invoke("library.setSleepTimer",{{"mode","end_of_track"}}).json);
        require(eotReply.at("mode")=="end_of_track" && sleepTimerMode==SleepTimerMode::EndOfTrack,
            "sleepTimer end_of_track mode invalid");
        const auto offReply=Json::parse(invoke("library.setSleepTimer",{{"mode","off"}}).json);
        require(offReply.at("mode")=="off" && sleepTimerMode==SleepTimerMode::Off,
            "sleepTimer off mode invalid");
    }
    {
        // Codex audit regressions: 64-bit integer narrowing, no-op queueMove, idle exclusiveMode, EndOfTrack track change.
        playbackQueue.replace(Json::array({
            {{"id","local:rg1"},{"name","R1"}},
            {{"id","local:rg2"},{"name","R2"}}
        }));
        playbackQueue.select(0);
        const auto version=Json::parse(invoke("library.getState").json).at("queueVersion").get<std::string>();
        require(invoke("library.queueMove",{{"fromIndex",4294967296LL},{"toIndex",1},{"version",version}}).code==400,
            "queueMove narrowed 64-bit fromIndex");
        require(cloudQueue[0]["id"]=="local:rg1" && cloudQueue[1]["id"]=="local:rg2",
            "queueMove overflow mutated queue");
        const auto noopReply=invoke("library.queueMove",{{"fromIndex",0},{"toIndex",0},{"version",version}});
        require(noopReply.code==0 && Json::parse(noopReply.json).at("version").get<std::string>()==version,
            "queueMove no-op changed version");
        require(invoke("library.setSleepTimer",{{"mode","minutes"},{"minutes",4294967297LL}}).code==400,
            "sleepTimer narrowed 64-bit minutes");
        require(invoke("library.setEqualizer",{{"gains",Json::array({4294967308LL,0,0})}}).code==400,
            "EQ narrowed 64-bit gain");
        require(playbackEqualizer==musxi::EqualizerGains{0,0,0},"EQ overflow mutated gains");
        playbackExclusive=true;
        const auto idleInfo=Json::parse(invoke("library.getAudioInfo").json);
        require(idleInfo.at("sampleRate").get<int>()==0 && idleInfo.at("exclusiveMode").get<bool>()==false,
            "idle audio info reported exclusiveMode active");
        playbackExclusive=false;
        opened=true;audioTrackId="local:rg1";
        require(invoke("library.setSleepTimer",{{"mode","end_of_track"}}).code==0,"arm end_of_track failed");
        require(sleepTimerMode==SleepTimerMode::EndOfTrack && sleepTimerArmedOpened,"end_of_track not bound to opened track");
        onSleepTimerTrackChanged("local:rg2");
        require(sleepTimerMode==SleepTimerMode::Off && !sleepTimerArmedOpened,"end_of_track survived manual track change");
        opened=false;audioTrackId.clear();
        // ST-R01: EndOfTrack armed while idle binds when a pending track is adopted, then clears on manual switch.
        require(invoke("library.setSleepTimer",{{"mode","end_of_track"}}).code==0,"arm idle end_of_track failed");
        require(sleepTimerMode==SleepTimerMode::EndOfTrack && !sleepTimerArmedOpened,"idle end_of_track unexpectedly bound");
        opened=true;audioTrackId="local:rg1";
        commitPlaybackSelection({"local:rg1",*playbackQueue.entryAt(0)},cloudQueue[0],false);
        require(sleepTimerArmedOpened && sleepTimerTrackId=="local:rg1","end_of_track did not bind on adopted track");
        onSleepTimerTrackChanged("local:rg2");
        require(sleepTimerMode==SleepTimerMode::Off && !sleepTimerArmedOpened,"adopted end_of_track survived manual track change");
        ordinaryOutput.reset();opened=false;audioTrackId.clear();
        playbackQueue.clear();
    }
    std::cout<<"PASS library boundary, pagination, operation lifecycle and redaction\n";
} catch(const std::exception& error) {std::cerr<<error.what()<<'\n';return 1;}
