#include "../src/application/application.cpp"
#include <iostream>
#include <stdexcept>

static const std::filesystem::path& gaplessTestRoot() {
    struct TestDirectory {
        std::filesystem::path path;
        TestDirectory() {
            const auto temp=std::filesystem::temp_directory_path();
            const auto prefix="musxi-gapless-"+std::to_string(GetCurrentProcessId())+"-";
            for(unsigned attempt=0;attempt<1024;++attempt) {
                path=temp/(prefix+std::to_string(attempt));
                if(std::filesystem::create_directory(path))return;
            }
            throw std::runtime_error("Cannot reserve gapless test directory");
        }
        ~TestDirectory() {
            std::error_code ignored;
            std::filesystem::remove_all(path,ignored);
        }
    };
    static const TestDirectory directory;
    return directory.path;
}

void require(bool condition,const char* message){if(!condition)throw std::runtime_error(message);}
class GaplessAudio final:public musxi::IAudioBackend {
public:
    musxi::AudioState state;
    std::wstring current,next;
    std::uint64_t token=0;
    int loads=0,cancels=0,unloads=0;
    std::function<void()> onLoad,onUnload;
    std::vector<musxi::AudioEvent> events;
    std::wstring releasing;
    bool holdLoading=false,holdRelease=false,holdCancelledNext=false;
    bool crossOnCancel=false,rejectLoad=false,rejectUnload=false,rejectPause=false;
    musxi::AudioResult load(const std::wstring& path) override {
        ++loads;
        if(onLoad)onLoad();
        if(rejectLoad)return {musxi::AudioError::BackendFailure};
        current=path;state.opened=true;state.pending=holdLoading;state.error.clear();++state.generation;state.transitionToken=0;return {};}
    musxi::AudioResult play() override {
        if(holdLoading) {
            state.requestedPlaying=true;
            state.playing=false;
            state.pending=true;
            state.phase="loading";
            return {};
        }
        state.playing=state.requestedPlaying=true;state.phase="playing";return {};}
    musxi::AudioResult pause() override {
        if(rejectPause)return {musxi::AudioError::BackendFailure};
        state.playing=state.requestedPlaying=false;return {};
    }
    musxi::AudioResult resume() override{return play();}
    musxi::AudioResult stop() override {state.playing=state.requestedPlaying=false;return {};}
    musxi::AudioResult seek(std::uint32_t ms) override {state.positionMs=ms;++state.generation;return {};}
    musxi::AudioResult setVolume(int volume) override {state.volumePercent=volume;return {};}
    musxi::AudioResult unload() override {
        ++unloads;
        if(onUnload)onUnload();
        if(rejectUnload)return {musxi::AudioError::BackendFailure};
        if(holdRelease)releasing=current;
        const auto generation=state.generation;
        current.clear();next.clear();state={};state.generation=generation+1;return {};}
    musxi::AudioResult prepareNext(const std::wstring& path,std::uint64_t value) override {next=path;token=value;return {};}
    musxi::AudioResult cancelNext() override {
        ++cancels;
        if(crossOnCancel)transition();
        if(holdCancelledNext)releasing=next;
        next.clear();token=0;return {};
    }
    musxi::AudioState snapshot() const override {return state;}
    void poll() override {}
    std::vector<musxi::AudioEvent> takeEvents() override {return std::exchange(events,{});}
    bool sourceReleased(const std::wstring& path) const override {return path!=current && path!=next && path!=releasing;}
    void transition() {current=next;next.clear();state.transitionToken=token;token=0;state.positionMs=5;}
};
int playbackBindingExperiment(const std::string& scenario) {
    const std::string actual=scenario=="borrow-same"?"netease:22":"qq:11";
    const Json a={{"id","netease:11"},{"name","Original"},{"cover","original"}},
        alternate={{"id",actual},{"name","Other queue row"},{"cover","other"}},
        b={{"id","netease:12"},{"name","Successor"}},
        resolved={{"id",actual},{"name","Actual source"},{"cover","actual"},
            {"sources",Json::array({{{"id","netease:11"}},{{"id",actual}}})}};
    accountState.setConnected(true);
    playbackQueue.clear();playbackOrder="sequential";audioJob.disconnect();cloudInitialized=false;
    recentTracks=Json::array();
    auto backend=std::make_unique<GaplessAudio>();auto* output=backend.get();audioBackendStorage()=std::move(backend);
    const auto invoke=[](const char* method,const Json& params) {return musxi::applicationLibrary(method,params.dump()).code;};
    const auto observe=[&](const char* stage) {
        std::cout<<Json{{"stage",stage},{"rows",cloudQueue},{"cursor",cloudCurrent},
            {"next",nextQueueIndex(1)},{"revision",playbackQueue.revision()},
            {"operation",libraryOperationId},{"status",libraryOperationStatus},{"requestGeneration",requestGeneration},
            {"loadCount",output->loads},{"unloads",output->unloads},{"transition",output->state.transitionToken},{"audioGeneration",output->state.generation},{"actualId",audioTrackId},
            {"actualTrack",currentPlaybackTrack}}.dump()<<'\n';
    };
    const bool stale=scenario=="stale";
    const bool manual=scenario=="borrow-manual";
    bool switched=false;
    const auto rows=stale || scenario=="borrow" || scenario=="legacy"?Json::array({a,alternate,b}):
        scenario=="borrow-reversed"?Json::array({alternate,a,b}):Json::array({alternate,b,a});
    playbackQueue.replace(rows);
    const auto original=playbackQueue.entryAt(playbackQueue.find("netease:11"));
    require(original.has_value(),"fixture missing original instance");
    cloudRequestOverride=[&](const Json& request)->Json {
        require(request.at("op")=="audio" && request.at("id")=="netease:11","wrong service request");
        if(manual && !request.contains("platform"))return {{"ok",true},{"data",{{"track",a},{"path","initial.wav"}}}};
        if(manual)switched=request.at("platform")=="qq";
        Json data={{"track",stale?a:resolved},{"path","binding-fixture.mp3"}};
        if(!stale)data["requestedId"]="netease:11";
        return {{"ok",true},{"data",data}};
    };
    require(invoke("library.play",{{"source","queue"},{"id","netease:11"}})==0,"queue play rejected");
    cloudTick();require(cloudBusy() && output->loads==0,"request did not dispatch before edit");
    if(stale) {
        auto reinserted=a;reinserted["name"]="Reinserted";
        searchTracks=Json::array({reinserted});
        require(invoke("library.queueRemove",{{"id","netease:11"}})==0,"queue removal rejected");
        require(invoke("library.queueNext",{{"source","search"},{"id","netease:11"}})==0,"queue reinsertion rejected");
        require(playbackQueue.findEntry(*original)<0 && playbackQueue.find("netease:11")==0,"fixture did not replace the original at the same index");
    }
    if(manual) {
        cloudTick();
        accountState.update(Json::array({{{"platform","qq"},{"connected",true}}}),true);
        require(audioTrackId=="netease:11" && !invoke("library.setPlatform",{{"id","netease:11"},{"platform","qq"}}) && switched,
            "manual switch missed the requested platform");
    }
    const auto expectedLoads=manual?2:1;
    observe("before-reply");
    const auto revision=playbackQueue.revision();
    if(stale || scenario=="legacy")cloudTick();
    else cloudTick(QueueResolution::PreserveEntry);
    observe("after-reply");
    if(stale) {
        require(output->loads==0 && output->unloads==0 && cloudCurrent==-1 && libraryOperationStatus=="failed" &&
            cloudQueue[0].at("name")=="Reinserted","expired selection loaded or selected its replacement");
    } else if(scenario=="legacy") {
        require(cloudQueue==Json::array({resolved,b}) && cloudCurrent==0 && currentPlaybackTrack==resolved,
            "legacy borrow merge changed");
    } else {
        const auto index=playbackQueue.findEntry(*original);
        require(cloudQueue==rows && playbackQueue.revision()==revision && index>=0 && cloudCurrent==index &&
            nextQueueIndex(1)==(index+1)%3 && output->loads==expectedLoads && currentPlaybackTrack==resolved &&
            audioTrackId==actual && libraryOperationStatus=="completed","borrowed source replaced the original selection or queue contents");
    }
    if(!stale) {
        pollAudio();
        require(output->loads==expectedLoads && output->current==L"binding-fixture.mp3" && cloudNowTitle==L"Actual source" &&
            cloudNowCover=="actual" && recentTracks.at(0).at("id")==actual,"actual source metadata or file lost");
        if(scenario!="legacy") {
            // The rollback path protects the previous source until the first successful poll.
            pollAudio();
            const int next=(cloudCurrent+1)%3;
            require(gapless.currentEntry==original && gapless.entry==playbackQueue.entryAt(next) &&
                gapless.requestedId==rows[next].at("id"),"preload followed actual ID instead of accepted entry");
        }
        if(scenario=="borrow") {
            cancelGapless();playbackOrder="repeat-one";pollAudio();
            require(gapless.prepared && gapless.entry==original && output->next==output->current,"borrowed loop used wrong source");
            output->transition();pollAudio();
            require(ordinaryOutput && ordinaryOutput->index()==0 && ordinaryOutput->selection.requestedId=="netease:11" &&
                audioTrackId==actual && output->loads==expectedLoads,"loop rebound the borrowed source to another row");
            require(bool(seekMilliseconds(0)) && playbackOwnsAudio(output->state),"seek lost borrowed output");
            playbackOrder="sequential";pollAudio();
            const auto operation=libraryOperationId;
            const auto boundary=gapless.token;
            require(gapless.prepared && output->next==output->current && cloudCurrent==0,"adjacent same-source setup");
            output->transition();pollAudio();pollAudio();
            require(ordinaryOutput && ordinaryOutput->index()==1 && ordinaryOutput->transition==boundary &&
                cloudCurrent==1 && gapless.requestedId==b.at("id") && libraryOperationId==operation+1 &&
                audioTrackId==actual && output->loads==expectedLoads && cloudQueue==rows && playbackQueue.revision()==revision,
                "same-source boundary skipped a row, reloaded or committed twice");
        }
    }
    if(manual) {
        require(invoke("library.setPlatform",{{"id","netease:11"},{"platform","qq"}})==409,"switch accepted original ID as actual source");
        require(ordinaryOutput && ordinaryOutput->selection.requestedId=="netease:11" && ordinaryOutput->index()==2,"manual choice lost");
    }
    libraryQualityChange=false;cloudRequestOverride={};closeAudio();
    return 0;
}
void playbackBindingMatrix() {
    auto backend=std::make_unique<GaplessAudio>();
    auto& output=*backend;
    audioBackendStorage()=std::move(backend);
    const Json a={{"id","netease:11"},{"name","A"}},b={{"id","netease:12"},{"name","B"}},c={{"id","netease:13"},{"name","C"}};
    const auto rows=Json::array({a,b,c});
    const auto invoke=[](const char* method,const Json& params) {return musxi::applicationLibrary(method,params.dump());};
    const auto play=[&](const Json& row,const char* source="queue") {
        const auto reply=invoke("library.play",{{"source",source},{"id",row.at("id")}});
        require(!reply.code && Json::parse(reply.json).at("id")==std::to_string(libraryOperationId),"selection receipt");
        return libraryOperationId;
    };
    const auto ready=[](const Json& track,const std::string& path) {
        return Json{{"ok",true},{"data",{{"track",track},{"path",path},{"quality","320"}}}};
    };
    const auto trace=[&](const char* stage) {
        std::cout<<Json{{"stage",stage},{"operation",libraryOperationId},{"status",libraryOperationStatus},
            {"generation",cloudGeneration},{"service",requestGeneration},{"token",audioJob.owns(cloudGeneration)?cloudGeneration:-1},
            {"pendingIndex",pendingPlaybackIndex()},{"outputIndex",ordinaryOutput?ordinaryOutput->index():-1},
            {"cursor",cloudCurrent},{"revision",playbackQueue.revision()},{"rows",cloudQueue},
            {"audio",audioTrackId},{"decoder",output.state.generation},{"transition",output.state.transitionToken},
            {"cache",fs::path(output.current).filename().u8string()},{"retired",retiredAudioCaches.size()},
            {"loads",output.loads},{"unloads",output.unloads}}.dump()<<'\n';
    };
    accountState.update(Json::array({{{"platform","netease"},{"connected",true}}}),true);
    cloudInitialized=false;audioJob.disconnect();playbackOrder="sequential";
    localView=false;playlistJob.reset();
    playbackQueue.clear();playbackQueue.replace(rows);searchTracks=cloudTracks=rows;
    int calls=0;
    const auto direct=[&](const Json& req) {
        ++calls;
        return ready(req.at("track"),"binding-"+std::to_string(calls)+".wav");
    };
    cloudRequestOverride=direct;
    const auto first=play(a);
    const auto revision=playbackQueue.revision();
    require(invoke("library.queueRemove",{{"id","netease:11"}}).code==409 &&
        invoke("library.queueNext",{{"id","netease:11"},{"source","search"}}).code==409 &&
        invoke("library.queueClear",Json::object()).code==409 && libraryOperationId==first && cloudQueue==rows &&
        playbackQueue.revision()==revision && pendingPlaybackIndex()==0,"pending edit contract");
    // Internal edits simulate catalog pruning and replacement while public edits are blocked.
    playbackQueue.replace(rows);cloudTick();trace("replace-before-dispatch");
    require(!calls && libraryOperationStatus=="failed" && libraryOperationId==first,"rebound before dispatch");
    for(const auto source:{"search","library"}) {
        const auto callsBefore=calls;
        play(a,source);playbackQueue.remove("netease:11");playbackQueue.enqueue(a);cloudTick();
        require(calls==callsBefore && libraryOperationStatus=="failed","snapshot resurrected a retired entry");
        playbackQueue.clear();play(a,source);
        auto& list=std::string(source)=="search"?searchTracks:cloudTracks;
        list=Json::array();
        if(std::string(source)=="library")playbackQueue.enqueue(a);
        const auto existing=playbackQueue.entryAt(0);
        cloudTick();cloudTick();trace(source);
        require(cloudQueue==Json::array({a}) && cloudCurrent==0 && currentPlaybackTrack.at("name")=="A" &&
            (!existing || playbackQueue.findEntry(*existing)==0),"snapshot or explicit dedup lost");
        list=rows;closeAudio();
    }
    playbackQueue.replace(rows);playbackQueue.select(-1);
    const auto original=playbackQueue.entryAt(2);
    play(c);playbackQueue.insertNext(c,"");
    require(pendingPlaybackIndex()==0,"queued move lost identity");
    cloudTick();require(pendingPlaybackIndex()==0,"dispatch lost moved row");
    require(!invoke("library.queueNext",{{"source","library"},{"id","netease:12"}}).code,"in-flight reorder rejected");
    cloudTick();trace("moved-twice");
    require(cloudCurrent==1 && playbackQueue.findEntry(*original)==1 && audioTrackId=="netease:13","wrong row after moves");
    const auto loads=output.loads;
    play(a);cloudTick();playbackQueue.replace(cloudQueue);cloudTick();
    require(output.loads==loads && audioTrackId=="netease:13" && libraryOperationStatus=="failed","whole replacement accepted");
    closeAudio();
    const auto retire=[&] {playbackQueue.remove("netease:11");playbackQueue.enqueue(a);};
    play(a);cloudTick();output.onUnload=retire;cloudTick();output.onUnload={};trace("retired-during-unload");
    require(output.loads==loads && libraryOperationStatus=="failed","loaded after retirement during close");
    play(a);cloudTick();output.onLoad=retire;cloudTick();output.onLoad={};trace("retired-during-load");
    require(output.loads==loads+1 && cloudCurrent==-1 && ordinaryOutput && ordinaryOutput->index()==-1 &&
        audioTrackId=="netease:11" && libraryOperationStatus=="completed","accepted output attached to replacement");
    closeAudio();
    playbackQueue.replace(Json::array({c}));playbackQueue.select(0);
    const auto survivor=playbackQueue.entryAt(0);
    recentTracks=Json::array({a});cloudPlaylistId="list";cloudTracks=Json::array({a,c,b});
    std::promise<Json> init;
    cloudOperation="init";cloudFuture=init.get_future();
    require(invoke("library.playPlaylist",{{"id","list"}}).code==409 &&
        invoke("library.play",{{"source","recent"},{"id","netease:11"}}).code==409 && cloudQueue==Json::array({c}) &&
        playbackQueue.findEntry(*survivor)==0 && cloudCurrent==0,"append rollback lost existing row");
    init.set_value(Json::object());cloudFuture.get();
    require(!invoke("library.playPlaylist",{{"id","list"}}).code && pendingPlaybackIndex()==1,"playlist binding");
    cloudTick();cloudTick();require(cloudCurrent==1 && cloudQueue==Json::array({c,a,b}),"playlist order");
    play(a,"recent");cloudTick();cloudTick();require(cloudCurrent==1 && cloudQueue.size()==3,"recent binding");
    discoveryRows["netease:songs"]=rows;
    require(!invoke("library.playDiscovery",{{"platform","netease"},{"id","netease:12"}}).code,"discovery play rejected");
    cloudTick();cloudTick();trace("discovery");require(cloudCurrent==2 && cloudQueue.size()==3,"recommendation binding");
    closeAudio();
    const Json local={{"id","local:binding"},{"name","Local"},{"path","binding-local.wav"}};
    localCatalog.replace(Json::array({local}));
    play(local,"local");pollAudio();trace("local");
    require(ordinaryOutput && ordinaryOutput->index()==3 && cloudCurrent==3 && output.current==L"binding-local.wav","local entry");
    cancelGapless();closeAudio();
    playbackQueue.replace(rows);
    const auto beforeQuick=output.loads;
    cloudRequestOverride=[](const Json&){return Json{{"ok",false},{"fatal",true}};};
    play(a);cloudTick();const auto newer=play(b);cloudTick();
    require(!cloudConnected && !cloudBusy() && libraryOperationId==newer && libraryOperationStatus=="failed" &&
        output.loads==beforeQuick,"lost connection dispatched another request");
    accountState.setConnected(true);cloudRequestOverride=direct;
    const auto old=play(a);cloudTick();const auto previousGeneration=requestGeneration;
    const auto latest=play(a);cloudTick();trace("A-A");
    require(latest==old+1 && requestGeneration>previousGeneration && output.loads==beforeQuick && libraryOperationStatus=="pending","same ID adopted old reply");
    cloudTick();require(output.loads==beforeQuick+1 && libraryPlayGeneration==cloudGeneration && libraryOperationId==latest,"A-A did not settle");
    const auto shared=output.current;
    for(const auto& bad:std::vector<Json>{Json(nullptr),Json("netease:12"),Json(123)}) {
        cloudRequestOverride=[&](const Json&) {
            auto result=ready(b,utf8(shared));
            if(!bad.is_null())result["data"]["requestedId"]=bad;
            return result;
        };
        play(a);cloudTick();cloudTick();collectAudioCaches();
        require(output.current==shared && output.loads==beforeQuick+1 && unplayableTrackId=="netease:11" &&
            libraryOperationStatus=="cancelled","mismatched result replaced audio");
    }
    cancelUnplayableSkip();
    cloudRequestOverride=[&](const Json&) {
        auto result=ready(a,"invalid.wav");result["data"]["quality"]=nullptr;return result;
    };
    play(a);cloudTick();cloudTick();
    require(output.current==shared && !unplayableSkipAt && libraryOperationStatus=="failed","bad quality skipped a valid song");
    cloudRequestOverride=[](const Json&) {return Json{{"ok",false},{"fatal",true}};};
    play(a);cloudTick();playbackQueue.replace(rows);cloudTick();
    require(!cloudConnected && output.current==shared && libraryOperationStatus=="failed","retired row hid a broken connection");
    accountState.setConnected(true);closeAudio();
    // The service has one IPC slot. Save three dispatched job tokens, then inject delayed polls in either order.
    audioJob.observeCapabilities({{"ok",true},{"data",{{"audioJobs",true}}}});
    std::vector<std::string> tokens;
    cloudRequestOverride=[&](const Json& req) {
        tokens.push_back(req.at("token").get<std::string>());
        return Json{{"ok",true},{"data",{{"status","pending"},{"token",tokens.back()}}}};
    };
    const auto start=[&](const Json& track) {
        const auto operation=play(track);cloudTick();audioJob.poll(GetTickCount64()+60000);cloudTick();trace("job");
        require(cloudAudioInFlight() && !cloudBusy() && tokens.back()==std::to_string(cloudGeneration),"job binding");
        return operation;
    };
    const auto deliver=[&](int generation,const std::string& token,const Json& data) {
        std::promise<Json> reply;cloudFuture=reply.get_future();cloudOperation="audio_result";requestGeneration=generation;
        reply.set_value({{"ok",true},{"data",{{"token",token},{"status",data.is_null()?"failed":"ready"},{"data",data}}}});
        cloudTick();trace("job-result");
    };
    const auto cache=gaplessTestRoot()/L"binding-shared.wav";
    {std::ofstream file(cache);file<<"audio";}
    const auto lastData=ready(a,cache.u8string()).at("data");
    const auto firstJob=start(a);const auto middle=start(b);const auto last=start(a);
    require(middle==firstJob+1 && last==middle+1 && tokens.size()==3,"A-B-A operation ids");
    const auto beforeJobs=output.loads;
    deliver(std::stoi(tokens[1]),tokens[1],nullptr);
    require(libraryOperationStatus=="pending" && output.loads==beforeJobs && libraryOperationId==last,"late B failed new A");
    deliver(std::stoi(tokens[2]),tokens[2],lastData);
    deliver(std::stoi(tokens[0]),tokens[0],lastData);
    deliver(std::stoi(tokens[2]),tokens[2],lastData);
    collectAudioCaches();
    require(output.current==cache.wstring() && fs::exists(cache) && output.loads==beforeJobs+1 &&
        libraryOperationId==last && libraryOperationStatus=="completed","late A displaced final output or removed cache");
    start(b);deliver(cloudGeneration,tokens[0],lastData);
    require(output.current==cache.wstring() && output.loads==beforeJobs+1 && libraryOperationStatus!="pending","wrong token accepted");
    output.releasing=output.current;closeAudio();collectAudioCaches();require(fs::exists(cache),"worker reference ignored");
    output.releasing.clear();collectAudioCaches();require(!fs::exists(cache),"last reference leaked");trace("released");
    const auto removedJob=start(c);
    const auto cancelledToken=tokens.back();
    require(!invoke("library.queueRemove",{{"id","netease:13"}}).code,"job removal");
    cloudTick();
    require(cloudOperation=="audio_job_cancel" && tokens.back()==cancelledToken && libraryOperationId==removedJob &&
        libraryOperationStatus=="failed" && !dispatchedPlayback,"retired job kept polling");
    cloudTick();playbackQueue.enqueue(c);
    audioJob.disconnect();cloudRequestOverride=direct;
    output.holdLoading=true;play(a);cloudTick();cloudTick();const auto decoder=output.state.generation;
    output.rejectUnload=true;play(a);cloudTick();cloudTick();trace("unload-rejected");
    require(libraryOperationStatus=="failed" && output.state.generation==decoder && libraryPlayGeneration!=cloudGeneration,"rejected close completed a new request");
    output.rejectUnload=false;play(b);cloudTick();cloudTick();const auto pending=libraryOperationId;
    output.events={{musxi::AudioEventKind::Ended,decoder,{}},{musxi::AudioEventKind::Error,decoder,{}}};pollAudio();
    require(libraryOperationStatus=="pending" && libraryOperationId==pending && !unplayableSkipAt,"old events settled pending output");
    output.state.transitionToken=999;output.state.pending=false;pollAudio();
    require(libraryOperationStatus=="pending","wrong transition completed the decoder");
    output.state.transitionToken=0;output.state.pending=true;
    require(bool(seekMilliseconds(100)),"pending seek");output.holdLoading=false;output.state.pending=false;output.play();pollAudio();
    require(libraryOperationStatus=="completed" && libraryOperationId==pending,"seek lost pending output");
    play(a);cloudTick();require(!invoke("library.cancel",Json::object()).code,"in-flight cancel rejected");cloudTick();
    require(libraryOperationStatus=="cancelled" && audioTrackId=="netease:12","cancelled reply changed output");
    closeAudio();
    // A paused v1 restart and a delayed startup reply must yield to an explicit queue choice.
    const auto profile=gaplessTestRoot()/("binding-startup-"+std::to_string(GetCurrentProcessId()));
    fs::create_directories(profile/"cloud-cache");
    const auto cached=profile/"cloud-cache"/"saved.wav",history=profile/"playback-history.json";
    {std::ofstream file(cached);file<<"audio";}
    const Json saved={{"version",1},{"queue",rows},{"current",a},{"cache","cloud-cache/saved.wav"},
        {"positionMs",321},{"mode","sequential"},{"quality",""},{"volume",70}};
    for(bool queued:{true,false}) {
        auto record=saved;
        if(!queued)record["queue"]=Json::array({b,c});
        {std::ofstream file(history);file<<record.dump();}
        require(restorePlaybackHistory(history) && bool(setPlaying(true)),"resume saved output");
        require(queued?(ordinaryOutput && ordinaryOutput->matches(output.state) && ordinaryOutput->index()==0):
            (cloudCurrent==-1 && !ordinaryOutput),"restored row or seek generation mismatch");
        require(!invoke("library.setPlaybackOrder",{{"order","repeat-one"}}).code,"loop restored output");
        if(queued)require(!invoke("library.queueClear",Json::object()).code,"clear after restore");
        searchTracks=Json::array({a});
        require(!invoke("library.queueNext",{{"source","search"},{"id","netease:11"}}).code,"reinsert after restore");
        pollAudio();require(gapless.prepared && cloudCurrent==-1,"missing restored loop");
        output.transition();pollAudio();pollAudio();
        require(cloudCurrent==-1 && playingQueueId().empty() && audioTrackId=="netease:11",
            "restored loop rebound a new instance by ID");
        closeAudio();
    }
    {std::ofstream file(history);file<<saved.dump();}
    require(restorePlaybackHistory(history) && libraryPlayPaused && output.state.positionMs==321,"startup restore");
    std::promise<Json> startup;cloudFuture=startup.get_future();cloudOperation="startup_state";
    const auto choice=play(c);
    startup.set_value({{"ok",true},{"data",{{"profile",{{"name","fixture"}}},{"startupRevision",7}}}});
    cloudTick();cloudTick();trace("startup");
    require(libraryOperationId==choice && !libraryPlayPaused && audioTrackId=="netease:13" &&
        libraryOperationStatus=="completed" && startupRevision==7,"startup displaced explicit selection");
    closeAudio();retainedPlaybackCache.clear();collectAudioCaches();
    fs::remove(history);fs::remove(cached);fs::remove(cached.parent_path());fs::remove(profile);
    cloudInitialized=false;startupRevision=-1;playbackQueue.replace(rows);
    const Json ext={{"id","ext:org.example.synthetic:00000000000000000000000000000000:61"},{"name","Extension"}};
    hostHooks.musicSource=+[](const std::string&)->musxi::LibraryReply {throw std::runtime_error("fixture");};
    const auto revoke=+[]{return std::vector<std::string>{"org.example.synthetic"};};
    searchTracks=Json::array({ext});play(ext,"search");hostHooks.takeMusicSourceInvalidations=revoke;cloudTick();hostHooks.takeMusicSourceInvalidations=nullptr;
    require(!cloudBusy() && libraryNextPlay.is_null() && cloudQueue==rows && libraryOperationStatus=="failed","revoked selection requeued");
    playbackQueue.enqueue(ext);play(ext);cloudTick();cloudFuture.wait();const auto next=play(a);
    hostHooks.takeMusicSourceInvalidations=revoke;cloudTick();hostHooks.takeMusicSourceInvalidations=nullptr;cloudTick();trace("late-extension-exception");
    require(libraryOperationId==next && libraryOperationStatus=="completed" && audioTrackId=="netease:11","old extension failed a newer request");
    hostHooks.musicSource=+[](const std::string& params)->musxi::LibraryReply {
        return {0,{},Json{{"track",Json::parse(params).at("track")},{"path","binding-extension.wav"}}.dump()};
    };
    output.holdLoading=true;playbackQueue.enqueue(ext);play(ext);cloudTick();cloudFuture.wait();cloudTick();
    require(output.state.pending && libraryOperationStatus=="pending","extension pending fixture");
    hostHooks.takeMusicSourceInvalidations=revoke;cloudTick();hostHooks={};pollAudio();trace("pending-revocation");
    require(!opened && libraryOperationStatus=="failed" && !libraryOperationError.empty(),"revoked decoder did not settle");
    output.holdLoading=false;
    play(a);cloudTick();cloudTick();pollAudio();
    require(gapless.entry && gapless.requestedId=="netease:12","manual preparation fixture");
    const auto preparedLoads=output.loads;
    gapless.path=L"stale-prepared.wav";gapless.data=Json::object();
    playbackQueue.remove("netease:12");playbackQueue.enqueue(b);
    play(b);require(output.loads==preparedLoads && !libraryNextPlay.is_null(),"reused a retired preparation");
    cloudTick();cloudTick();
    require(output.loads==preparedLoads+1 && output.current!=L"stale-prepared.wav" && cloudCurrent==2,"prepared fallback selected wrong row");
    closeAudio();cloudRequestOverride={};
    std::cout<<"PASS playback binding matrix\n";
}
void preparedEntryMatrix() {
    const Json a={{"id","netease:1"}},b={{"id","qq:2"}},c={{"id","netease:3"}};
    const auto rows=Json::array({a,b,c});
    const auto play=[](const Json& track) {
        const Json params={{"source","queue"},{"id",track.at("id")}};
        require(!musxi::applicationLibrary("library.play",params.dump()).code,"queue selection failed");
    };
    auto backend=std::make_unique<GaplessAudio>();
    auto& output=*backend;
    audioBackendStorage()=std::move(backend);
    accountState.setConnected(true);cloudInitialized=false;audioJob.disconnect();
    playbackOrder="sequential";
    const auto selectionReply=[](const Json& request)->Json {
        return {{"ok",true},{"data",{{"path","selection.wav"},{"track",request.at("track")}}}};
    };
    cloudRequestOverride=selectionReply;
    const auto begin=[&] {
        closeAudio();playbackQueue.replace(rows);playbackQueue.select(-1);
        play(a);cloudTick();cloudTick(QueueResolution::PreserveEntry);pollAudio();
        require(gapless.entry==playbackQueue.entryAt(1) && gapless.currentEntry==playbackQueue.entryAt(0) &&
            !gapless.prepared && cloudCurrent==0,"missing prepared instance pair");
        gaplessCloudToken=gapless.token;
    };
    const auto reply=[&](const Json& track,const std::string& token,const std::string& requested) {
        const Json audio={{"track",track},{"path","prepared.wav"},{"requestedId",requested}};
        gaplessCloudReply("audio_prepared",{{"ok",true},{"data",{{"token",token},{"status","ready"},{"data",audio}}}});
    };
    const auto prepare=[&] {
        begin();reply(b,std::to_string(gapless.token),"qq:2");
        require(gapless.prepared && output.next==L"prepared.wav" && cloudCurrent==0,"preparation changed owner");
    };
    for(bool retired:{false,true})for(int delta:{-1,1}) {
        prepare();
        if(retired) {
            const auto token=gapless.token;
            cancelGapless();
            output.current=L"prepared.wav";output.state.transitionToken=token;
        } else output.transition();
        require(!musxi::applicationLibrary("library.skip",Json{{"delta",delta}}.dump()).code,"boundary skip");
        require(cloudCurrent==1 && pendingPlaybackIndex()==(delta>0?2:0),"skip used pre-transition cursor");
        const auto operation=libraryOperationId;
        pollAudio();cloudTick();cloudTick();pollAudio();
        require(libraryOperationId==operation && cloudCurrent==(delta>0?2:0) && libraryOperationStatus=="completed",
            "transition displaced or duplicated boundary skip");
    }
    for(bool wrongToken:{true,false}) {
        begin();
        reply(c,std::to_string(gapless.token+wrongToken),wrongToken?"qq:2":"netease:3");
        require(!gapless.prepared && gapless.failed && output.next.empty() && cloudCurrent==0 &&
            libraryOperationStatus=="completed","unrelated preparation reached output");
    }
    begin();
    const auto revision=playbackQueue.revision();
    reply(c,std::to_string(gapless.token),"qq:2");
    output.transition();pollAudio();
    require(ordinaryOutput && ordinaryOutput->index()==1 && cloudCurrent==1 && audioTrackId=="netease:3" &&
        cloudQueue==rows && playbackQueue.revision()==revision && gapless.entry==playbackQueue.entryAt(2),
        "prepared borrowing changed the queue or skipped its actual-source neighbor");
    prepare();
    ++output.state.generation;pollAudio();
    require(!gapless.token && !playbackOwnsAudio(output.state),"unbound output prepared a successor by ID");
    prepare();
    const auto boundary=gapless.token;
    cancelGapless();playbackQueue.remove("qq:2");playbackQueue.enqueue(b);
    output.current=L"prepared.wav";output.state.transitionToken=boundary;
    pollAudio();pollAudio();
    require(audioTrackId=="qq:2" && ordinaryOutput && ordinaryOutput->index()==-1 && cloudCurrent==-1 &&
        gapless.entry==playbackQueue.entryAt(1) && gapless.requestedId=="netease:3" && playbackQueue.find("qq:2")==2,
        "late handoff attached to same-ID replacement or skipped the successor");
    prepare();
    const auto retired=gapless.token;
    const auto loadsBefore=output.loads;
    play(c);cloudTick();
    const auto selection=libraryOperationId;
    output.current=L"prepared.wav";output.state.transitionToken=retired;
    pollAudio();
    require(audioTrackId=="qq:2" && cloudTempPath==output.current && libraryOperationId==selection &&
        libraryOperationStatus=="pending" && pendingPlaybackIndex()==2 && libraryPlayTrackId=="netease:3" &&
        !playbackOwnsAudio(output.state),"retired output took ownership of a newer selection");
    cloudTick();pollAudio();
    require(audioTrackId=="netease:3" && cloudCurrent==2 && libraryOperationId==selection &&
        libraryOperationStatus=="completed" && output.loads==loadsBefore+1,"late handoff displaced the next load");
    prepare();
    for(bool crossed:{false,true}) {
        const auto token=gapless.token;
        output.holdCancelledNext=true;
        cloudRequestOverride=[](const Json& request)->Json {
            require(request.at("op")=="logout","expected logout");
            return {{"ok",true},{"data",{{"platform","qq"},{"connected",true},
                {"accounts",Json::array({{{"platform","netease"},{"connected",true}},{{"platform","qq"},{"connected",false}}})},
                {"playlists",Json::array()},{"profile",Json::object()}}}};
        };
        require(!musxi::applicationLibrary("library.logout",R"({"platform":"qq"})").code,"logout rejected");
        cloudTick();
        require(!accountState.platformConnected("qq") && playbackQueue.find("qq:2")==-1 &&
            output.releasing==L"prepared.wav","logout did not retire the prepared source");
        if(crossed) {output.current=output.releasing;output.state.transitionToken=token;}
        output.releasing.clear();output.holdCancelledNext=false;
        pollAudio();pollAudio();
        require(crossed?!opened:(output.state.playing && audioTrackId=="netease:1"),"logout settled the wrong output");
        accountState.update(Json::array({{{"platform","netease"},{"connected",true}},{{"platform","qq"},{"connected",true}}}),true);
        cloudRequestOverride=selectionReply;
        prepare();
    }
    const auto before=output.loads;
    output.transition();play(b);pollAudio();
    require(output.loads==before && cloudCurrent==1 && libraryNextPlay.is_null() && ordinaryOutput &&
        ordinaryOutput->index()==1,"manual reuse reloaded a completed transition");
    begin();
    play(b);cloudTick();
    output.onLoad=[&]{play(c);};
    cloudTick();output.onLoad={};
    require(cloudTempPath.empty() && output.current.empty() && libraryPlayTrackId=="netease:3" &&
        libraryOperationStatus=="pending","superseded load retained cache ownership or completed the new request");
    cloudTick();pollAudio();
    require(audioTrackId=="netease:3" && libraryOperationStatus=="completed","ordinary replacement lost");
    for(bool duringLoad:{false,true}) {
        prepare();
        const auto loads=output.loads;
        auto& callback=duringLoad?output.onLoad:output.onUnload;
        callback=[&]{play(c);};
        play(b);callback={};
        const auto operation=libraryOperationId;
        require(output.loads==loads+int(duringLoad) && !libraryNextPlay.is_null() && libraryPlayTrackId=="netease:3" &&
            libraryOperationStatus=="pending","manual fallback displaced newer request");
        cloudTick();cloudTick();pollAudio();
        require(audioTrackId=="netease:3" && libraryOperationId==operation && libraryOperationStatus=="completed" &&
            output.loads==loads+int(duringLoad)+1 && cloudCurrent==2,"replacement did not settle exactly once");
    }
    closeAudio();cloudRequestOverride={};
}
void recoveryExperiment(const std::string& scenario) {
    const Json p={{"id","netease:9"}},a={{"id","netease:1"}},b={{"id","qq:2"}},c={{"id","netease:3"}};
    const auto rows=Json::array({p,a,b,c});
    auto backend=std::make_unique<GaplessAudio>();
    auto& output=*backend;
    audioBackendStorage()=std::move(backend);
    accountState.update(Json::array({{{"platform","qq"},{"connected",true}},{{"platform","netease"},{"connected",true}}}),true);
    cloudInitialized=false;audioJob.disconnect();
    playbackOrder="sequential";playbackQueue.replace(rows);playbackQueue.select(-1);
    cancelUnplayableSkip();libraryQualityChange=false;
    const auto original=*playbackQueue.entryAt(1);
    const auto invoke=[](const char* method,const Json& args){return musxi::applicationLibrary(method,args.dump()).code;};
    const auto play=[&](const Json& row){require(!invoke("library.play",{{"source","queue"},{"id",row.at("id")}}),"play rejected");};
    const auto remove=[&](const Json& row){require(!invoke("library.queueRemove",{{"id",row.at("id")}}),"remove rejected");};
    const auto trace=[&](const char* stage){
        std::cout<<Json{{"case",scenario},{"stage",stage},{"rows",cloudQueue},{"cursor",cloudCurrent},{"original",playbackQueue.findEntry(original)},
            {"revision",playbackQueue.revision()},{"operation",libraryOperationId},{"status",libraryOperationStatus},{"generation",cloudGeneration},
            {"service",requestGeneration},{"job",audioJob.owns(cloudGeneration)?cloudGeneration:-1},{"audio",audioTrackId},{"decoder",output.state.generation},
            {"transition",output.state.transitionToken},{"loads",output.loads},{"unloads",output.unloads},{"path",fs::path(cloudTempPath).filename().u8string()},
            {"next",nextQueueIndex(1)},{"failure",unplayableQueueIndex()}}.dump()<<std::endl;
    };
    const auto root=gaplessTestRoot()/"musxi-switch-tests";
    fs::create_directories(root/"cloud-cache");
    const auto oldPath=root/"original.wav",newPath=root/"cloud-cache"/"candidate.wav";
    {std::ofstream file(oldPath);file<<"original";}
    const bool borrowed=scenario=="anchor" || scenario=="edit" || scenario=="failure" || scenario=="retry" || scenario=="logout";
    const bool quality=scenario=="quality";
    cloudRequestOverride=[&](const Json& req)->Json {
        const bool change=req.contains("platform") || req.contains("quality");
        if(change && scenario=="fetch")return {{"ok",false},{"error","unavailable"}};
        const auto candidate=scenario=="wrong-platform"?c:quality?a:b;
        const auto track=change?candidate:(borrowed?b:req.at("track"));
        return {{"ok",true},{"data",{{"path",(change?newPath:oldPath).u8string()},{"track",track},
            {"quality",change?"128":"320"},{"requestedId",req.at("id")}}}};
    };
    play(a);cloudTick();cloudTick(QueueResolution::PreserveEntry);pollAudio();
    require(cloudCurrent==1 && output.loads==1 && ordinaryOutput && ordinaryOutput->entry()==original,"recovery setup");
    if(scenario=="tail") {
        remove(c);remove(b);remove(a);
        require(cloudCurrent==-1 && nextQueueIndex(1)==0 && nextQueueIndex(-1)==0,"removed tail did not wrap");
        remove(p);require(cloudQueue.empty() && nextQueueIndex(1)==-1,"last removal left a successor");
        playbackQueue.enqueue(a);pollAudio();
        require(cloudCurrent==-1 && ordinaryOutput->index()==-1 && gapless.entry==playbackQueue.entryAt(0),"reinserted only row acquired live output");
    } else if(scenario=="anchor") {
        remove(a);trace("removed");
        require(cloudCurrent==-1 && nextQueueIndex(1)==1 && nextQueueIndex(-1)==0,"removed row still selected or wrong predecessor");
        pollAudio();require(gapless.entry==playbackQueue.entryAt(1),"automatic successor lost predecessor");
        remove(p);playbackQueue.enqueue(a);pollAudio();
        require(cloudCurrent==-1 && nextQueueIndex(1)==0 && gapless.entry==playbackQueue.entryAt(0),"head removal or reentry");
        searchTracks=Json::array({c});
        require(!invoke("library.queueNext",{{"source","search"},{"id","netease:3"}}) && cloudQueue.front()==c,"detached insertion");
        require(!invoke("library.skip",{{"delta",1}}) && libraryPlayTrackId=="netease:3","explicit successor lost predecessor");
        invoke("library.cancel",Json::object());
        require(!invoke("library.queueClear",Json::object()) && nextQueueIndex(1)==-1 && nextQueueIndex(-1)==-1,"clear kept predecessor");
    } else if(scenario=="edit") {
        searchTracks=rows;
        const auto revision=playbackQueue.revision();
        require(invoke("library.queueNext",{{"source","search"},{"id","netease:1"}})==409 && playbackQueue.revision()==revision,"playing choice movable");
        require(!invoke("library.queueNext",{{"source","search"},{"id","qq:2"}}),"borrowed neighbor incorrectly locked");
        remove(b);require(cloudCurrent==1 && nextQueueIndex(1)==2 && audioTrackId=="qq:2","removing lender unselected original");
    } else if(scenario=="failure" || scenario=="retry") {
        output.state.playing=false;output.state.phase="failed";
        output.events.push_back({musxi::AudioEventKind::Error,output.state.generation,{}});
        pollAudio();trace("decode-error");
        if(scenario=="retry") {
            {std::ofstream file(oldPath.wstring()+L".failed");file<<"failed";}
            require(bool(setPlaying(true)) && libraryPlayTrackId=="netease:1" && !libraryNextPlay.is_null(),"retry selected actual-source neighbor");
            invoke("library.cancel",Json::object());
        } else {
            require(unplayableQueueIndex()==1 && nextUnplayedQueueIndex()==2,"failure skipped same-source neighbor");
            unplayableSkipAt=1;cloudTick();cloudTick();cloudTick();pollAudio();
            require(cloudCurrent==2 && output.loads==2 && !unplayableSkipAt,"recovery did not play neighbor once");
        }
    } else if(scenario=="pass") {
        scheduleFailedTrackSkip("netease:1",0);scheduleFailedTrackSkip("netease:9",0);
        remove(a);playbackQueue.enqueue(a);
        scheduleFailedTrackSkip("qq:2",0);scheduleFailedTrackSkip("netease:3",0);
        require(nextUnplayedQueueIndex()==3,"new instance inherited old failure");
        require(!invoke("library.setPlaybackOrder",{{"order","random"}}) && !unplayableSkipAt,"mode change left stale timer");
    } else if(scenario=="logout") {
        const auto logout=[&](const std::string& platform){
            std::promise<Json> reply;cloudFuture=reply.get_future();cloudOperation="logout";
            reply.set_value({{"ok",true},{"data",{{"platform",platform},{"playlists",Json::array()},{"profile",Json::object()}}}});
            cloudTick();
        };
        logout("netease");require(cloudCurrent==-1 && audioTrackId=="qq:2" && output.state.playing,"logout rebound another row");
        logout("qq");require(audioTrackId.empty() && !output.state.opened && cloudQueue.empty(),"revoked actual source survived");
    } else {
        const bool refuseRollback=scenario=="error-unload" || scenario=="cancel-unload";
        output.state.positionMs=42000;
        if(!refuseRollback)setPlaying(false);
        libraryQualities={{"id","netease:1"},{"options",Json::array({{{"id","128"}}})}};
        const auto result=quality?invoke("library.setQuality",{{"id","netease:1"},{"quality","128"}}):
            invoke("library.setPlatform",{{"id","netease:1"},{"platform","qq"}});
        require(!result,"switch rejected");
        const auto op=libraryOperationId;
        {std::ofstream file(newPath);file<<"candidate";}
        if(scenario=="cancel-fetch")require(!invoke("library.cancel",Json::object()),"fetch cancel");
        if(scenario=="target-revoked")accountState.update(Json::array({{{"platform","netease"},{"connected",true}}}),true);
        if(scenario=="early") {remove(a);playbackQueue.enqueue(a);}
        if(scenario=="reject")output.onLoad=[&]{output.rejectLoad=output.loads==2;};
        output.holdLoading=true;output.rejectUnload=scenario=="close";
        cloudTick((scenario=="collision" || scenario=="success")?QueueResolution::Merge:QueueResolution::PreserveEntry);
        output.onLoad={};output.rejectUnload=output.holdLoading=false;
        if(refuseRollback) {
            require(output.state.pending && output.state.requestedPlaying,"candidate must be allowed to play initially");
            output.rejectUnload=true;
            if(scenario=="cancel-unload") {
                output.rejectPause=true;
                require(!invoke("library.cancel",Json::object()),"cancel command rejected");
                output.state.pending=false;output.state.playing=output.state.requestedPlaying;
                output.state.phase=output.state.playing?"playing":"paused";
            } else {
                output.state.pending=false;output.state.phase="failed";output.state.playing=false;
                output.events.push_back({musxi::AudioEventKind::Error,output.state.generation,{}});
            }
            pollAudio();pollAudio();cloudTick();pollAudio();trace("discarded");
            require(libraryOperationId==op && libraryOperationStatus=="failed" && !libraryOperationError.empty() &&
                !output.state.requestedPlaying && !output.state.playing && !setPlaying(true) &&
                unplayableTrackId.empty() && libraryNextPlay.is_null() && cloudQueue==rows &&
                fs::exists(newPath) && output.current==newPath.wstring(),"discarded output played, skipped or lost cache");
            const auto history=root/"history.json";
            require(savePlaybackHistory(history),"save after rejected unload");
            const auto saved=historyStore::readRecord(history);
            require(saved.at("current").is_null() && saved.at("cache")=="" && fs::exists(newPath),
                "discarded switch candidate was saved for restart or released early");
            fs::remove(history);
            output.rejectPause=output.rejectUnload=false;
            play(c);cloudTick();cloudTick();pollAudio();
            require(audioTrackId=="netease:3" && output.state.playing && libraryOperationStatus=="completed" &&
                !fs::exists(newPath),"explicit playback did not release rejected output");
        } else if(scenario=="cancel-fetch") {
            require(output.loads==1 && libraryOperationStatus=="cancelled" && playbackOwnsAudio(output.state),"late switch survived cancel");
        } else if(scenario=="reject") {
            output.state.pending=false;output.state.phase="paused";pollAudio();
            require(output.loads==3 && output.current==oldPath.wstring() && libraryOperationStatus=="failed" &&
                !output.state.requestedPlaying && playbackOwnsAudio(output.state),"rejected load was not restored");
        } else if(scenario=="success") {
            require(cloudQueue==rows && libraryOperationStatus=="pending","merged before decoder acceptance");
            output.state.pending=false;output.state.phase="paused";pollAudio();pollAudio();
            require(cloudQueue.size()==3 && cloudCurrent==1 && playbackQueue.findEntry(original)<0 &&
                audioTrackId=="qq:2" && output.loads==2 && libraryOperationStatus=="completed","lost default collision merge");
        } else if(scenario=="cancel") {
            require(!invoke("library.cancel",Json::object()),"switch cancel");
            require(output.loads==3 && output.current==oldPath.wstring() && libraryOperationStatus=="cancelled" &&
                !output.state.requestedPlaying && playbackOwnsAudio(output.state),"cancel did not restore paused output");
        } else if(scenario=="fetch" || scenario=="close" || scenario=="target-revoked" || scenario=="wrong-platform") {
            require(output.loads==1 && output.current==oldPath.wstring() && platformRollback.path.empty() &&
                libraryOperationStatus=="failed" && playbackOwnsAudio(output.state),"rejected switch stranded original ownership");
        } else {
            require(output.loads==2,"candidate not loaded");
            if(scenario=="retire"){remove(a);playbackQueue.enqueue(a);}
            if(scenario=="order-during-switch") {
                musxi::takeApplicationChanges();
                const auto receipt=musxi::applicationLibrary("library.setPlaybackOrder",R"({"order":"random"})");
                require(!receipt.code && musxi::takeApplicationChanges().library && Json::parse(receipt.json).at("id")!=std::to_string(op) &&
                    libraryOperationId==op && libraryOperationStatus=="pending","order receipt replaced pending switch");
            }
            if(scenario=="missing")fs::remove(oldPath);
            if(scenario=="marker"){std::ofstream marker(oldPath.wstring()+L".failed");marker<<"bad";}
            if(scenario=="reenter")output.onLoad=[&]{play(c);};
            if(scenario=="late")output.onUnload=[&]{play(c);};
            if(scenario=="async")output.holdLoading=true;
            if(scenario=="revoked")accountState.update(Json::array({{{"platform","qq"},{"connected",true}}}),true);
            if(scenario=="replace")play(c);
            output.state.pending=false;output.state.phase="failed";output.state.playing=false;
            output.rejectLoad=scenario=="double";
            pollAudio();output.onLoad={};output.onUnload={};
            if(scenario=="async") {
                require(output.state.pending && output.loads==3,"rollback decoder not pending");
                output.state.pending=false;output.state.phase="failed";output.holdLoading=false;
            }
            pollAudio();trace("settled");
            if(scenario=="replace" || scenario=="reenter" || scenario=="late") {
                const int expected=scenario=="reenter"?3:2;
                require(output.loads==expected && libraryOperationId==op+1 && libraryOperationStatus=="pending","rollback displaced C");
                cloudTick();cloudTick();pollAudio();require(output.loads==expected+1 && audioTrackId=="netease:3" && cloudCurrent==3,"replacement missing");
            } else if(scenario=="missing" || scenario=="revoked" || scenario=="double" || scenario=="async" || scenario=="marker") {
                require(output.loads==((scenario=="double" || scenario=="async")?3:2) && platformRollback.path.empty() && libraryOperationStatus=="failed" &&
                    !output.state.opened && cloudTempPath.empty(),"rollback reused an invalid source or leaked the operation");
            } else {
                require(output.loads==3 && output.current==oldPath.wstring() && audioTrackId=="netease:1" && currentQuality=="320" &&
                    output.state.positionMs==42000 && !output.state.requestedPlaying && libraryOperationId==op &&
                    libraryOperationStatus=="failed" && ordinaryOutput && ordinaryOutput->entry()==original && playbackOwnsAudio(output.state),"source restoration lost identity or paused position");
                if(scenario=="retire" || scenario=="early")require(cloudCurrent==-1 && nextQueueIndex(1)==1,"rollback selected reinserted row");
                else require(cloudQueue==rows && cloudCurrent==1,"rollback changed queue");
            }
        }
    }
    trace("passed");closeAudio();cloudRequestOverride={};cancelUnplayableSkip();
    fs::remove(oldPath);fs::remove(newPath);fs::remove(oldPath.wstring()+L".failed");
    fs::remove(root/"cloud-cache");fs::remove(root);
}
const std::vector<std::string> recoveryCases={
    "anchor","edit","failure","retry","pass","logout","fetch","close","quality","collision","retire","missing",
    "revoked","double","replace","cancel","cancel-fetch","reject","async","reenter","marker","early","late","success",
    "tail","target-revoked","wrong-platform","order-during-switch","cancel-unload","error-unload"
};
int main(int argc,char** argv) try {
    cloud::testProfile=true;
    if(argc==2 && std::find(recoveryCases.begin(),recoveryCases.end(),argv[1])!=recoveryCases.end()) {
        recoveryExperiment(argv[1]);return 0;
    }
    if(argc==2 && std::string(argv[1])=="matrix") {playbackBindingMatrix();return 0;}
    if(argc==2 && std::string(argv[1])=="prepared") {preparedEntryMatrix();return 0;}
    if(argc==2)return playbackBindingExperiment(argv[1]);
    auto backend=std::make_unique<GaplessAudio>();auto* output=backend.get();audioBackendStorage()=std::move(backend);
    const Json a={{"id","local:a"},{"name","A"},{"path","a.wav"}},b={{"id","local:b"},{"name","B"},{"path","b.wav"}};
    playbackQueue.replace(Json::array({a,b}));localCatalog.replace(cloudQueue);currentPlaybackTrack=a;audioTrackId="local:a";localActive=true;
    playbackQueue.select(0);cloudGeneration=libraryPlayGeneration=10;playbackIntent.retarget(audioTrackId);libraryOperationStatus="completed";
    output->current=L"a.wav";output->state.opened=output->state.playing=output->state.requestedPlaying=true;output->state.phase="playing";output->state.generation=1;
    pollAudio();require(gapless.prepared && output->next==L"b.wav","local successor not prepared");
    require(audioTrackId=="local:a" && currentPlaybackTrack==a,"prepared metadata appeared before boundary");
    const auto prepared=gapless.token;
    playbackQueue.enqueue(b);pollAudio();
    require(gapless.token==prepared,"duplicate enqueue invalidated preparation");
    playbackQueue.replaceTrack("local:b",{{"id","local:b"},{"name","Updated"},{"path","b.wav"}});
    pollAudio();
    require(gapless.token!=prepared && gapless.prepared,"same-ID metadata change retained stale preparation");
    playbackQueue.select(1);
    require(!gaplessValid(output->state),"cursor change retained preparation");
    playbackQueue.select(0);
    playbackExclusive=!playbackExclusive;
    require(!gaplessValid(output->state),"exclusive mode change kept preparation");
    playbackExclusive=!playbackExclusive;
    output->state.transitionToken=gapless.token;
    ++output->state.generation;
    gaplessAdopt();
    require(gapless.prepared && audioTrackId=="local:a","obsolete output generation adopted successor");
    output->state.transitionToken=0;pollAudio();
    output->crossOnCancel=true;
    require(gaplessFallback(),"boundary during cancellation did not finish fallback");
    output->crossOnCancel=false;
    require(audioTrackId=="local:b" && localCurrent==1 && cloudCurrent==1 && output->loads==0,"boundary did not adopt local successor without reload");
    output->events={{musxi::AudioEventKind::Ended,output->state.generation,{}},
        {musxi::AudioEventKind::Error,output->state.generation,{}}};
    pollAudio();
    require(audioTrackId=="local:b" && output->loads==0 && toast.empty(),"pre-boundary events affected the adopted successor");
    cancelGapless();playbackOrder="repeat-one";pollAudio();
    require(gapless.prepared && output->next==L"b.wav","single-track loop did not reuse local path");
    const auto loop=gapless.token;output->transition();pollAudio();
    require(audioTrackId=="local:b" && gapless.token!=loop && output->loads==0,"loop did not prepare another uninterrupted pass");
    cancelGapless();playbackOrder="sequential";pollAudio();
    const auto old=gapless.token;playbackQueue.replace(Json::array({b}));pollAudio();
    require(gapless.token!=old && output->cancels>0,"queue edit retained an obsolete preparation");
    seekMilliseconds(100);require(!gapless.token,"seek retained a prepared successor");

    cancelGapless();playbackOrder="random";accountState.setConnected(cloudInitialized=true);localActive=false;
    const Json remote={{"id","netease:1"},{"name","One"}},second={{"id","netease:2"},{"name","Two"}},third={{"id","netease:3"},{"name","Three"}};
    currentPlaybackTrack=remote;audioTrackId="netease:1";playbackIntent.retarget(audioTrackId);playbackQueue.replace(Json::array({remote,second,third}));playbackQueue.select(0);
    ordinaryOutput.reset();output->state.generation++;output->state.transitionToken=0;output->state.playing=true;
    const fs::path inaccessible=LR"(\\?\GLOBALROOT\Device\Null)";
    std::error_code cacheError;(void)fs::exists(inaccessible,cacheError);
    require(bool(cacheError),"fixture must produce a real filesystem status error");
    require(!gaplessCacheReady(inaccessible) && output->state.playing && audioTrackId=="netease:1",
        "inaccessible cache escaped the preparation check or interrupted playback");
    pollAudio();
    require(gapless.remote,"missing remote session fixture");
    cloudConnectionLost();
    require(!gaplessValid(output->state),"lost session kept remote preparation");
    accountState.setConnected(cloudInitialized=true);
    cloudRequestOverride=[](const Json&){return Json{{"ok",true}};};
    cloudRequest({{"op","logout"}});
    gaplessTick();
    require(!gapless.token,"prepared a successor during logout");
    cloudFuture.get();cloudOperation.clear();cloudRequestOverride={};
    pollAudio();const auto candidate=gapless.requestedId;gapless.failed=true;
    require(candidate!="netease:1","random candidate repeated current song");
    require(gaplessFallback() && libraryNextPlay["id"]==candidate,"fallback redrew a random successor");
    playbackIntent.cancelPending();cancelGapless();gaplessCancelled.clear();
    libraryOperationStatus="completed";libraryOperationKind="audio";libraryPlayGeneration=cloudGeneration;
    currentPlaybackTrack=remote;audioTrackId="netease:1";playbackIntent.retarget(audioTrackId);playbackQueue.replace(Json::array({remote,second}));playbackQueue.select(0);playbackOrder="sequential";
    const auto directory=gaplessTestRoot()/L"musxi-application-gapless";
    fs::create_directories(directory);const auto file=directory/L"ready.wav";
    {std::ofstream stream(file);stream<<"fixture";}
    int preparedPolls=0;std::vector<std::string> operations;
    cloudRequestOverride=[&](const Json& request) {
        const auto op=request.at("op").get<std::string>();operations.push_back(op);
        if(op=="audio_prepare")return Json{{"ok",true},{"data",{{"status","pending"},{"token",request.at("token")}}}};
        if(op=="audio_prepared") {
            ++preparedPolls;
            return Json{{"ok",true},{"data",{{"status","ready"},{"token",request.at("token")},
                {"data",{{"path",file.u8string()},{"track",{{"id","netease:20"},{"name","Resolved Two"}}},{"quality","netease:hires"},{"requestedId","netease:2"}}}}}};
        }
        return Json{{"ok",true},{"data",{{"status","cancelled"}}}};
    };
    pollAudio();cloudTick();
    require(!Json::parse(musxi::applicationLibrary("library.getState","{}").json).at("busy").get<bool>(),"background request disabled foreground controls");
    cloudTick();cloudTick();
    require(gapless.prepared && preparedPolls==1 && output->next==file.wstring(),"background service result did not prepare the decoder");
    require(libraryOperationStatus=="completed" && audioTrackId=="netease:1" && toast.empty(),"background preparation changed foreground operation or notices");
    output->transition();pollAudio();
    require(audioTrackId=="netease:20" && cloudQueue[1]["id"]=="netease:20" && currentQuality=="netease:hires" && cloudTempPath==file.wstring(),"remote boundary lost resolved identity, quality or cache ownership");
    require(output->loads==0,"remote transition reloaded output");
    cancelGapless();playbackOrder="repeat-one";gaplessTick();
    const auto cachedLoop=gapless.token;
    cancelLocalPreparation();
    require(cachedLoop && gapless.token==cachedLoop,"local rescan cancelled cached remote loop");
    playbackOrder="sequential";
    cancelGapless();cloudRequestOverride={};playbackQueue.replace(Json::array());cloudTempPath.clear();output->current.clear();collectAudioCaches();
    currentPlaybackTrack=a;audioTrackId="local:a";playbackIntent.retarget(audioTrackId);localActive=true;playbackQueue.replace(Json::array({a,b}));playbackQueue.select(0);
    ordinaryOutput.reset();libraryPlayGeneration=cloudGeneration;output->current=L"a.wav";output->state.generation++;output->state.transitionToken=0;
    pollAudio();const auto cancelledBoundary=gapless.token;cancelGapless();
    // Cancellation is asynchronous: the hardware may already have crossed the boundary.
    output->current=L"b.wav";output->state.transitionToken=cancelledBoundary;pollAudio();
    require(audioTrackId=="local:b" && localCurrent==1,"late clock boundary after cancel left stale metadata");
    cancelGapless();ordinaryOutput.reset();currentPlaybackTrack=remote;audioTrackId="netease:1";playbackIntent.retarget(audioTrackId);localActive=false;
    playbackQueue.replace(Json::array({remote,second}));playbackQueue.select(0);output->state.generation++;output->state.transitionToken=0;
    pollAudio();gaplessCloudToken=gapless.token;gapless.started=true;
    cancelGapless();
    const auto stale=directory/L"stale.wav";{std::ofstream stream(stale);stream<<"late reply";}
    gaplessCloudReply("audio_prepared",{{"ok",true},{"data",{{"status","ready"},{"data",{{"path",stale.u8string()},{"track",second}}}}}});
    require(audioTrackId=="netease:1" && !gapless.token,"late cloud reply replaced current song");
    collectAudioCaches();require(!fs::exists(stale),"late cloud cache was not collected");
    currentPlaybackTrack=a;audioTrackId="local:a";playbackIntent.retarget(audioTrackId);localActive=true;playbackQueue.replace(Json::array({a,b}));playbackQueue.select(0);
    output->current=L"a.wav";output->state.generation++;output->state.transitionToken=0;
    pollAudio();const auto obsolete=gapless.token;cancelGapless();
    output->state.generation++;output->state.transitionToken=obsolete;pollAudio();
    require(audioTrackId=="local:a","old generation boundary replaced the newer source metadata");
    cancelGapless();
    currentPlaybackTrack=remote;audioTrackId="netease:1";playbackIntent.retarget(audioTrackId);localActive=false;
    playbackQueue.replace(Json::array({remote,second}));playbackQueue.select(0);output->state.generation++;output->state.transitionToken=0;
    pollAudio();gapless.path=file.wstring();gapless.data={{"quality","flac"}};gapless.track=second;
    const auto loadsBeforeManual=output->loads;
    schedulePlayback({{"source","queue"},{"id","netease:2"}});
    require(output->loads==loadsBeforeManual+1 && audioTrackId=="netease:2" && libraryNextPlay.is_null() && !cloudFuture.valid(),
        "manual next-song click downloaded an already prepared source again");
    require(currentQuality=="flac" && cloudTempPath==file.wstring(),"manual preparation reuse lost quality/cache ownership");
    closeAudio();collectAudioCaches();
    playbackQueue.replace(Json::array());gaplessCancelled.clear();
    fs::create_directories(gaplessCacheDir());
    const auto unfinished=gaplessCacheDir()/L"interrupted.mp3";
    {std::ofstream stream(unfinished);stream<<"partial download";}
    collectStoppedPreparations();require(!fs::exists(unfinished),"stopped service left an unclaimed partial cache");
    // Hold a library job, accept three direct choices and let only C reach the backend.
    for(const std::string operation:{"search","sync"}) {
        const auto loads=output->loads;
        startupRevision=3;
        cloudTracks=Json::array({remote,second,third});
        playbackQueue.clear();playbackOrder="sequential";
        std::string token,selected;
        bool release=false;
        cloudRequestOverride=[&](const Json& request)->Json {
            const auto op=request.at("op").get<std::string>();
            if(op==operation) {
                token=request.at("libraryToken").get<std::string>();
                return {{"ok",true},{"data",{{"libraryToken",token},{"status","pending"},{"audioJobs",true}}}};
            }
            if(op=="audio_start") {
                selected=request.at("id").get<std::string>();
                return {{"ok",true},{"data",{{"token",request.at("token")},{"status","pending"}}}};
            }
            if(op=="audio_result")return {{"ok",true},{"data",{{"token",request.at("token")},{"status","ready"},
                {"data",{{"track",third},{"path",file.u8string()}}}}}};
            if(op=="library_result") {
                require(request.at("libraryToken")==token,"library poll lost its identity");
                if(!release)return {{"ok",true},{"data",{{"libraryToken",token},{"status","pending"}}}};
                Json data={{"keywords","done"},{"tracks",Json::array({remote})},{"playlists",Json::array({second})}};
                return {{"ok",true},{"data",{{"libraryToken",token},{"status","ready"},{"data",data}}}};
            }
            require(op=="avatar","unexpected job");
            return {{"ok",true},{"data",Json::object()}};
        };
        const auto invoke=[](const std::string& method,const Json& params) {
            return musxi::applicationLibrary(method,params.dump()).code;
        };
        require(!invoke("library."+operation,operation=="sync"?Json::object():Json{{"keywords","test"},{"page",1}}),"library job rejected");
        cloudTick();
        require(cloudConnected && libraryJob.active() && !cloudBusy(),"job held the transport");
        require(!invoke("library.queueNext",{{"source","library"},{"id","netease:2"}}),"queue next rejected");
        require(!invoke("library.play",{{"source","library"},{"id","netease:1"}}),"first choice rejected");
        require(!invoke("library.play",{{"source","library"},{"id","netease:2"}}),"second choice rejected");
        require(!invoke("library.play",{{"source","library"},{"id","netease:3"}}),"last choice rejected");
        for(int n=0;n<8 && !opened;++n)cloudTick();
        require(selected=="netease:3" && output->loads==loads+1 && audioTrackId==selected && libraryJob.active(),
            "last song did not start ahead of background work");
        require(cloudQueue==Json::array({second,third}),"explicit queue entry displaced");
        const auto status=cloudStatus;
        release=true;
        // A slow build host can make the timed poll due before release.
        for(int n=0;n<4 && libraryBusy();++n) {
            if(!cloudBusy())cloudRequest(libraryJob.poll());
            cloudTick();
        }
        require(!libraryBusy() && audioTrackId==selected && cloudStatus==status && libraryOperationStatus=="completed",
            "background completion changed playback");
        require(operation=="sync"?cloudPlaylists==Json::array({second}):searchQuery=="done","background result lost");
        closeAudio();playbackQueue.clear();cloudRequestOverride=nullptr;audioJob.disconnect();startupRevision=-1;
    }
    const auto drain=[&]{
        const auto start=GetTickCount64();
        do {cloudTick();Sleep(1);} while((cloudBusy() || !libraryNextPlay.is_null()) && GetTickCount64()-start<3000);
        require(!cloudBusy() && libraryNextPlay.is_null(),"playback dispatch did not finish");
    };
    // The host restores a paused file before accepting clicks. A startup poll
    // can still be outstanding when the user chooses a different song.
    accountState.setConnected(cloudInitialized=true);
    const auto history=directory/L"history.json";
    const auto cached=directory/L"cloud-cache"/L"restored.wav";
    fs::create_directories(cached.parent_path());
    {std::ofstream stream(cached);stream<<"saved audio";}
    const Json saved={{"version",1},{"queue",Json::array({remote,second})},{"current",remote},
        {"cache","cloud-cache/restored.wav"},{"positionMs",321},{"mode","sequential"},{"quality",""},{"volume",70}};
    {std::ofstream stream(history);stream<<saved.dump();}
    require(restorePlaybackHistory(history) && libraryPlayPaused && audioTrackId=="netease:1" &&
        output->state.positionMs==321,"paused restore fixture");
    std::promise<Json> startup;
    cloudOperation="startup_state";cloudFuture=startup.get_future();requestGeneration=cloudGeneration;
    require(!musxi::applicationLibrary("library.play",R"({"source":"queue","id":"netease:2"})").code,
        "startup blocked the new choice");
    const auto choice=libraryOperationId;
    cloudRequestOverride=[&](const Json& request)->Json {
        require(request.at("op")=="audio" && request.at("id")=="netease:2","wrong startup selection");
        return {{"ok",true},{"data",{{"track",second},{"path",file.u8string()}}}};
    };
    startup.set_value({{"ok",true},{"data",{{"profile",{{"name","fixture"}}},{"startupRevision",7}}}});
    drain();pollAudio();
    require(startupRevision==7 && libraryOperationId==choice && libraryOperationStatus=="completed" &&
        audioTrackId=="netease:2" && output->state.playing && !libraryPlayPaused,"restored intent displaced new choice");
    cloudRequestOverride=nullptr;closeAudio();
    fs::remove(history);fs::remove(cached);fs::remove(cached.parent_path());
    playbackQueue.clear();startupRevision=-1;

    const std::string platform="ext:org.example.synthetic:00000000000000000000000000000000";
    const auto externalId=platform+":61";
    const auto externalFile=directory/L"external.audio";
    {std::ofstream stream(externalFile);stream<<"host-owned fixture";}
    accountState.setConnected(cloudInitialized=false);
    enum class ExternalResult { Success, Failure, Exception };
    static ExternalResult externalResult=ExternalResult::Success;
    static bool replayCache=false;
    hostHooks.musicSource=+[](const std::string& params)->musxi::LibraryReply {
        const auto request=Json::parse(params);
        const auto op=request.at("op").get<std::string>();
        const auto identity="ext:org.example.synthetic:00000000000000000000000000000000:61";
        const auto track=Json{{"id",identity},{"name","Synthetic"}};
        if(externalResult==ExternalResult::Exception)throw std::runtime_error("synthetic transport exception");
        // An extension cannot advertise the built-in service's audio protocol.
        if(op=="search")return {0,{},Json{{"tracks",Json::array({track})},{"keywords","tone"},{"page",1},{"audioJobs",true}}.dump()};
        const auto path=gaplessTestRoot()/L"musxi-application-gapless"/(replayCache?L"replay.audio":L"external.audio");
        if(op=="audio_prepare")return {0,{},Json{{"status","ready"},{"data",{{"path",path.u8string()},{"track",track}}}}.dump()};
        if(op=="audio" && externalResult==ExternalResult::Failure)return {503,"obsolete",{}};
        if(op=="audio" && request.at("id")==identity)return {0,{},Json{{"path",path.u8string()},{"track",track}}.dump()};
        return {503,"Unexpected external operation",{}};
    };
    require(!musxi::applicationLibrary("library.search",R"({"extensionId":"org.example.synthetic","keywords":"tone","page":1})").code,
        "external search required a built-in account");
    drain();
    require(searchTracks.size()==1 && searchTracks[0].at("id")==externalId,"external search did not reach results");
    Json legacyRequest={{"op","audio"}};
    audioJob.prepare(legacyRequest,cloudGeneration);
    require(legacyRequest["op"]=="audio","extension changed built-in audio capability");
    require(!musxi::applicationLibrary("library.play",Json{{"source","search"},{"id",externalId}}.dump()).code,
        "external playback required a built-in account");
    drain();
    require(audioTrackId==externalId,"external playback did not update the current track");
    require(fs::path(output->current)==externalFile,"external cache did not reach the audio backend");
    // A second click on the same row owns the request, but not the old decoder.
    playbackQueue.enqueue(second);
    for(const auto kind:{musxi::AudioEventKind::Error,musxi::AudioEventKind::Ended}) {
        const auto previousCache=output->current;
        replayCache=!replayCache;
        const auto nextCache=replayCache?directory/L"replay.audio":externalFile;
        {std::ofstream stream(nextCache);stream<<"replay";}
        const auto oldGeneration=output->state.generation;
        const auto oldLoads=output->loads;
        const auto oldToast=toast;
        require(!musxi::applicationLibrary("library.play",Json{{"source","queue"},{"id",externalId}}.dump()).code,
            "same-row replay rejected");
        const auto operation=libraryOperationId;
        cloudTick();
        require(cloudBusy() && libraryNextPlay.is_null() && output->state.generation==oldGeneration &&
            libraryPlayTrackId==externalId && output->loads==oldLoads,"replay did not leave the old decoder open");
        output->state.playing=false;
        output->state.phase=kind==musxi::AudioEventKind::Error?"failed":"ended";
        output->events={{kind,oldGeneration,{}}};
        pollAudio();
        require(libraryOperationStatus=="pending" && !unplayableSkipAt && !deferredAdvance && toast==oldToast,
            "old decoder settled or skipped a same-row replay");
        drain();pollAudio();
        require(libraryOperationId==operation && libraryOperationStatus=="completed" && audioTrackId==externalId &&
            playing && output->loads==oldLoads+1 && output->current==nextCache.wstring() && fs::exists(nextCache) &&
            !fs::exists(previousCache),"same-row replay lost its output or cache ownership");
    }
    require(playbackQueue.remove("netease:2"),"missing replay successor");
    hostHooks.takeMusicSourceInvalidations=+[]{return std::vector<std::string>{"org.example.synthetic"};};
    drain();
    collectAudioCaches();
    require(!opened && cloudQueue.empty() && !fs::exists(externalFile),"revocation retained playback, queue or cache");
    const Json extensionTrack={{"id",externalId},{"name","Synthetic"}};
    // Leave A's reply unconsumed until B owns the foreground operation.
    accountState.setConnected(cloudInitialized=true);
    cloudTracks=Json::array({second});
    const auto invalidate=hostHooks.takeMusicSourceInvalidations;
    const auto pickBuiltIn=[&]{
        require(!musxi::applicationLibrary("library.play",R"({"source":"library","id":"netease:2"})").code,
            "new selection blocked by previous extension");
    };
    const auto builtInAudio=[&](const Json& request)->Json {
        require(request.at("op")=="audio" && request.at("id")=="netease:2","unexpected playback request");
        return {{"ok",true},{"data",{{"track",second},{"path",file.u8string()}}}};
    };
    const auto selectExternal=[&] {
        searchTracks=Json::array({extensionTrack});
        require(!musxi::applicationLibrary("library.play",Json{{"source","search"},{"id",externalId}}.dump()).code,
            "queued extension selection rejected");
    };
    for(const auto response:{ExternalResult::Success,ExternalResult::Failure,ExternalResult::Exception}) {
        hostHooks.takeMusicSourceInvalidations=nullptr;
        externalResult=response;
        if(response==ExternalResult::Success) {std::ofstream stream(externalFile);stream<<"stale";}
        selectExternal();
        cloudTick();
        require(cloudBusy() && externalRequest.extensionId=="org.example.synthetic","missing external request");
        pickBuiltIn();
        const auto operation=libraryOperationId;
        hostHooks.takeMusicSourceInvalidations=invalidate;
        cloudRequestOverride=builtInAudio;
        require(setPlaying(false).error==musxi::PlayerError::None,"pause while selecting B");
        const auto loads=output->loads;
        cloudTick();
        require(libraryOperationStatus=="pending" && libraryOperationError.empty() && libraryPlayTrackId=="netease:2",
            "revoking A failed the pending B selection");
        hostHooks.takeMusicSourceInvalidations=nullptr;
        drain();collectAudioCaches();
        require(libraryOperationId==operation && libraryOperationStatus=="completed" && audioTrackId=="netease:2" &&
            output->loads==loads+1 && libraryPlayPaused && !output->state.playing && !fs::exists(externalFile),
            "old reply displaced B, resumed playback or retained A's cache");
        closeAudio();playbackQueue.clear();cloudRequestOverride=nullptr;
    }
    externalResult=ExternalResult::Success;
    selectExternal();cloudTick();
    hostHooks.takeMusicSourceInvalidations=invalidate;
    drain();
    require(!opened && libraryOperationStatus=="failed" && cloudQueue.empty(),"revoked active request reached output");
    const auto startPendingDecoder=[&]{
        hostHooks.takeMusicSourceInvalidations=nullptr;
        output->holdLoading=true;
        {std::ofstream stream(externalFile);stream<<"waiting for decoder";}
        selectExternal();drain();
        require(libraryOperationStatus=="pending" && externalRequest.extensionId.empty() && !cloudBusy() &&
            opened && output->state.pending && output->state.requestedPlaying && !output->state.playing,
            "pending decoder fixture was not reached");
        return libraryOperationId;
    };
    const auto pendingOperation=startPendingDecoder();
    const auto pendingOutputGeneration=output->state.generation;
    musxi::takeApplicationChanges();
    output->holdRelease=true;
    hostHooks.takeMusicSourceInvalidations=invalidate;
    cloudTick();
    const auto revocationChanges=musxi::takeApplicationChanges();
    require(revocationChanges.library && revocationChanges.extensions,"missing revocation notification");
    const auto revokedGeneration=cloudGeneration;
    cloudTick();
    require(cloudGeneration==revokedGeneration,"repeat revocation retired the operation twice");
    hostHooks.takeMusicSourceInvalidations=nullptr;
    for(int i=0;i<5;++i) {pollAudio();cloudTick();}
    require(!opened && !output->state.pending && cloudQueue.empty() && fs::exists(externalFile),
        "revocation retained state or deleted a referenced cache");
    require(libraryOperationId==pendingOperation && libraryOperationStatus=="failed" &&
        libraryOperationError=="外置音源已停用或版本已变更","revoked decoder operation failed to settle with its own error");
    output->holdRelease=false;output->releasing.clear();collectAudioCaches();
    require(!fs::exists(externalFile),"revoked decoder cache outlived its final reference");

    startPendingDecoder();
    output->rejectUnload=true;
    hostHooks.takeMusicSourceInvalidations=invalidate;
    cloudTick();
    require(libraryOperationStatus=="failed" && opened && !output->state.requestedPlaying &&
        fs::exists(externalFile) && !setPlaying(true),"rejected unload lost ownership or resumed revoked output");
    output->rejectUnload=false;
    cloudTick();
    require(!opened && !fs::exists(externalFile),"second invalidation did not release paused revoked output");

    const auto cancelled=startPendingDecoder();
    require(!musxi::applicationLibrary("library.cancel","{}").code,"cannot cancel decoder wait");
    hostHooks.takeMusicSourceInvalidations=invalidate;
    cloudTick();pollAudio();
    require(libraryOperationId==cancelled && libraryOperationStatus=="cancelled" && !opened && !fs::exists(externalFile),
        "revocation or audio polling displaced user cancellation");

    startPendingDecoder();
    const auto oldOutput=output->state.generation;
    output->rejectUnload=true; // A is still open when B takes foreground ownership.
    pickBuiltIn();
    const auto newerOperation=libraryOperationId;
    output->state.phase="failed";output->state.error="WASAPI 独占模式：fixture";
    output->events={{musxi::AudioEventKind::Ended,oldOutput,{}},{musxi::AudioEventKind::Error,oldOutput,{}}};
    const auto previousToast=toast;
    pollAudio();
    require(libraryOperationId==newerOperation && libraryOperationStatus=="pending" && toast==previousToast,
        "old output event changed the newer playback intent");
    output->rejectUnload=false;
    output->holdLoading=false;
    hostHooks.takeMusicSourceInvalidations=invalidate;
    cloudRequestOverride=builtInAudio;
    const auto loads=output->loads;
    drain();
    output->events={{musxi::AudioEventKind::Ended,pendingOutputGeneration,{}},{musxi::AudioEventKind::Error,oldOutput,{}}};
    pollAudio();
    require(libraryOperationId==newerOperation && libraryOperationStatus=="completed" && audioTrackId=="netease:2" &&
        output->loads==loads+1 && !fs::exists(externalFile),"old decoder or output events displaced B");
    closeAudio();playbackQueue.clear();cloudRequestOverride=nullptr;

    // A revoked search result must not be resurrected from the pending click's snapshot.
    selectExternal();
    cloudTick();
    require(!cloudBusy() && libraryNextPlay.is_null() && cloudQueue.empty() && libraryOperationStatus=="failed",
        "revoked queued selection was dispatched or restored to the queue");

    // An extension exception still belongs to the revoked search. It must
    // not publish an error onto the newer play selection.
    hostHooks.takeMusicSourceInvalidations=nullptr;
    externalResult=ExternalResult::Exception;
    require(!musxi::applicationLibrary("library.search",R"({"extensionId":"org.example.synthetic","keywords":"old","page":1})").code,
        "old extension search rejected");
    pickBuiltIn();
    const auto afterSearch=libraryOperationId;
    const auto beforeSearchToast=toast;
    hostHooks.takeMusicSourceInvalidations=invalidate;
    cloudRequestOverride=builtInAudio;
    drain();
    require(libraryOperationId==afterSearch && libraryOperationStatus=="completed" && audioTrackId=="netease:2" &&
        searchTracks.empty() && toast==beforeSearchToast,"revoked search exception surfaced on the newer play selection");

    externalResult=ExternalResult::Success;
    hostHooks.takeMusicSourceInvalidations=nullptr;
    playbackQueue.enqueue(extensionTrack);
    {std::ofstream stream(externalFile);stream<<"prepared source";}
    pollAudio();
    gaplessCloudTick();
    require(cloudBusy() && cloudOperation=="audio_prepare","extension successor was not requested");
    const auto beforePreparation=libraryOperationId;
    hostHooks.takeMusicSourceInvalidations=invalidate;
    drain();collectAudioCaches();
    require(libraryOperationId==beforePreparation && libraryOperationStatus=="completed" && audioTrackId=="netease:2" &&
        !gapless.token && !fs::exists(externalFile),"revoked preparation changed playback or retained its late cache");

    enum class Boundary { Released, DuringCancel, BeforePoll, BeforeSeek, NewSelection };
    for(const auto boundary:{Boundary::Released,Boundary::DuringCancel,Boundary::BeforePoll,
                             Boundary::BeforeSeek,Boundary::NewSelection}) {
        hostHooks.takeMusicSourceInvalidations=nullptr;
        playbackQueue.enqueue(extensionTrack);
        {std::ofstream stream(externalFile);stream<<"prepared source";}
        pollAudio();gaplessCloudTick();drain();
        const auto transition=gapless.token;
        require(transition && gapless.prepared,"extension output handoff fixture");
        if(boundary==Boundary::BeforePoll)playbackQueue.enqueue(third);
        output->crossOnCancel=boundary==Boundary::DuringCancel;
        output->holdCancelledNext=!output->crossOnCancel;
        hostHooks.takeMusicSourceInvalidations=invalidate;
        cloudTick();
        output->crossOnCancel=output->holdCancelledNext=false;
        if(boundary!=Boundary::DuringCancel) {
            require(opened && audioTrackId=="netease:2","cancelling an unused successor closed current output");
            if(boundary==Boundary::Released) {
                const auto generation=output->state.generation;
                require(seekMilliseconds(3000) && output->state.generation==generation,
                    "seek discarded a pending cancellation token");
                output->releasing.clear();pollAudio();
                require(opened && playing && audioTrackId=="netease:2" && output->state.positionMs==3000 &&
                    output->state.generation==generation+1 && !fs::exists(externalFile),
                    "release did not deliver seek to the valid predecessor");
                cancelGapless();continue;
            }
            if(boundary==Boundary::NewSelection) {
                hostHooks.takeMusicSourceInvalidations=nullptr;
                cloudTracks=Json::array({third});
                const auto replacementFile=directory/L"replacement.wav";
                {std::ofstream stream(replacementFile);stream<<"replacement";}
                cloudRequestOverride=[&](const Json& request)->Json {
                    require(request.at("op")=="audio" && request.at("id")=="netease:3","wrong replacement request");
                    return {{"ok",true},{"data",{{"track",third},{"path",replacementFile.u8string()}}}};
                };
                require(!musxi::applicationLibrary("library.play",R"({"source":"library","id":"netease:3"})").code,
                    "new selection blocked by cancelled preparation");
                const auto operation=libraryOperationId;
                const auto generation=output->state.generation;
                const auto replacementLoads=output->loads;
                cloudTick();
                require(cloudBusy() && !output->releasing.empty() && libraryOperationStatus=="pending",
                    "replacement did not overlap cancellation");
                require(seekMilliseconds(42000).error==musxi::PlayerError::NotReady && output->state.generation==generation,
                    "new selection let seek invalidate the revoked output token");
                output->current=std::exchange(output->releasing,{});output->state.transitionToken=transition;
                pollAudio();
                require(!opened && !fs::exists(externalFile) && libraryOperationId==operation && libraryOperationStatus=="pending",
                    "late revoked handoff displaced the new selection");
                drain();pollAudio();
                require(playing && audioTrackId=="netease:3" && output->current==replacementFile.wstring() &&
                    fs::exists(replacementFile) && output->loads==replacementLoads+1 && output->state.positionMs!=42000 &&
                    libraryOperationId==operation && libraryOperationStatus=="completed","replacement inherited obsolete seek");
                cloudTracks=Json::array({second});cloudRequestOverride=builtInAudio;
                closeAudio();playbackQueue.clear();continue;
            }
            output->current=std::exchange(output->releasing,{});output->state.transitionToken=transition;
            if(boundary==Boundary::BeforeSeek) {
                require(!seekMilliseconds(42000) && !opened,"seek reached a revoked successor");
            }
        }
        pollAudio();
        require(!opened && audioTrackId.empty() && playbackQueue.find(externalId)==-1 && !fs::exists(externalFile),
            "revoked source remained at output after a handoff");
        if(boundary==Boundary::BeforePoll) {
            require(nextQueueIndex(1)==playbackQueue.find("netease:3"),"late revoked successor reset the cursor");
            playbackQueue.remove("netease:3");
        }
        hostHooks.takeMusicSourceInvalidations=nullptr;
        pickBuiltIn();drain();
    }
    enum class Handoff { Synchronous, Delayed, Seek, DeferredSeek, Pause, Resume, Replaced, Released };
    for(const auto mode:{Handoff::Synchronous,Handoff::Delayed,Handoff::Seek,Handoff::DeferredSeek,
                         Handoff::Pause,Handoff::Resume,Handoff::Replaced,Handoff::Released}) {
        startPendingDecoder();
        const auto activeExtensionOperation=libraryOperationId;
        output->holdLoading=false;output->state.pending=false;output->play();
        playbackQueue.replace(Json::array({remote,extensionTrack,second}));
        commitPlaybackSelection({externalId,*playbackQueue.entryAt(1)},extensionTrack,false);
        pollAudio();
        require(gapless.requestedId=="netease:2","built-in successor missing before extension revocation");
        gapless.track=second;gapless.path=file.wstring();gapless.data=Json::object();gaplessPrepareOutput();
        const auto transition=gapless.token;
        output->crossOnCancel=mode==Handoff::Synchronous;
        output->holdCancelledNext=mode!=Handoff::Synchronous;
        hostHooks.takeMusicSourceInvalidations=invalidate;
        cloudTick();
        hostHooks.takeMusicSourceInvalidations=nullptr;
        output->crossOnCancel=output->holdCancelledNext=false;
        const auto loadsBeforeAck=output->loads;
        if(mode!=Handoff::Synchronous) {
            for(int n=0;n<5;++n)pollAudio();
            require(opened && !playing && !output->state.requestedPlaying && fs::exists(externalFile) &&
                libraryOperationId==activeExtensionOperation,"revoked output played or unloaded during handoff");
            if(mode==Handoff::DeferredSeek || mode==Handoff::Replaced) {
                const auto generation=output->state.generation;
                require(seekMilliseconds(1000) && seekMilliseconds(6000) && output->state.generation==generation,
                    "pending seek changed the predecessor generation");
            }
            if(mode==Handoff::Pause || mode==Handoff::Resume) {
                require(bool(setPlaying(false)),"pause during handoff rejected");
                if(mode==Handoff::Resume)require(setPlaying(true) && !output->state.requestedPlaying,
                    "resume during handoff reached the revoked predecessor");
            }
            if(mode==Handoff::Replaced) {
                cloudRequestOverride=builtInAudio;
                pickBuiltIn();
                const auto replacement=libraryOperationId;
                require(setPlaying(false) && setPlaying(true) && !output->state.requestedPlaying,
                    "replacement play intent restarted the revoked source");
                drain();
                output->releasing.clear();pollAudio();
                require(opened && playing && audioTrackId=="netease:2" && libraryOperationId==replacement &&
                    output->loads==loadsBeforeAck+1 && output->state.positionMs!=6000 &&
                    libraryOperationStatus=="completed" && !fs::exists(externalFile),
                    "retired handoff unloaded or reloaded an explicit replacement");
                cloudRequestOverride=nullptr;closeAudio();playbackQueue.clear();continue;
            }
            if(mode!=Handoff::Released) {
                output->current=output->releasing;output->state.transitionToken=transition;
            }
            output->releasing.clear();
            if(mode==Handoff::Seek)require(seekMilliseconds(42000) && output->state.positionMs==42000,
                "valid handoff lost seek");
            pollAudio();
            if(mode==Handoff::DeferredSeek)require(output->state.positionMs==6000,"successor missed the last seek");
        }
        collectAudioCaches();
        require(!fs::exists(externalFile) && playbackQueue.find(externalId)==-1,"revoked A retained its released cache or queue entry");
        if(mode==Handoff::Released) {
            require(!opened && audioTrackId.empty(),"revoked A kept playing after the successor released its reference");
            require(nextQueueIndex(1)==1,"released successor lost the removed row's predecessor");
        }
        else require(opened && playing==(mode!=Handoff::Pause) && output->loads==loadsBeforeAck &&
            audioTrackId=="netease:2" && libraryOperationId!=activeExtensionOperation &&
            libraryOperationStatus=="completed","revocation closed the already adopted built-in successor");
        if(mode==Handoff::Delayed) {
            playbackQueue.replace(Json::array({third,second,remote}));playbackQueue.select(1);
            require(!musxi::applicationLibrary("library.queueRemove",R"({"id":"netease:2"})").code && nextQueueIndex(1)==1,
                "missing predecessor anchor after removing the playing row");
            const auto revision=playbackQueue.revision();
            hostHooks.takeMusicSourceInvalidations=invalidate;
            cloudTick();
            require(playbackQueue.revision()==revision && nextQueueIndex(1)==1 && audioTrackId=="netease:2",
                "unrelated invalidation changed the successor of a removed row");
        }
        closeAudio();playbackQueue.clear();
    }
    cloudRequestOverride=nullptr;

    startPendingDecoder();
    output->holdLoading=false;output->state.pending=false;output->play();
    playbackQueue.replace(Json::array({remote,extensionTrack,second}));playbackQueue.select(1);
    hostHooks.takeMusicSourceInvalidations=invalidate;
    cloudTick();
    require(!opened && cloudQueue.size()==2 && !musxi::applicationLibrary("library.skip",R"({"delta":1})").code &&
        libraryPlayTrackId=="netease:2","skip restarted the queue after current source revocation");
    playbackIntent.cancelPending();
    hostHooks={};
    playbackOrder="sequential";libraryPlayPaused=false;
    for(bool rejectUnload:{true,false}) {
        playbackQueue.replace(Json::array({a,second}));playbackQueue.select(0);
        currentPlaybackTrack=a;audioTrackId="local:a";localActive=true;
        output->current=L"a.wav";output->state.opened=true;output->play();
        gaplessTick();
        const auto cache=directory/L"rejected.wav";
        {std::ofstream stream(cache);stream<<"fixture";}
        gapless.path=cache.wstring();gapless.data=Json::object();gapless.failed=false;
        gaplessPrepareOutput();
        output->rejectUnload=rejectUnload;output->rejectLoad=true;
        require(gapless.remote && gapless.prepared && gaplessFallback(),"rejected fallback fixture");
        require(currentPlaybackTrack==a && cloudCurrent==0 && audioTrackId==(rejectUnload?"local:a":""),
            "rejected fallback published the candidate metadata");
        collectAudioCaches();
        require(!fs::exists(cache),"failed fallback leaked prepared cache");
        cancelUnplayableSkip();
    }
    output->rejectLoad=false;
    playbackQueue.replace(Json::array({a,b}));localCatalog.replace(cloudQueue);
    playLocal(0);
    output->rejectUnload=true;
    playLocal(1);
    require(audioTrackId=="local:b" && output->current==L"b.wav" && cloudCurrent==1,
        "shared local replacement issued an intermediate unload");
    playbackExclusive=true;
    playLocal(0);
    require(audioTrackId=="local:b" && output->current==L"b.wav","exclusive replacement bypassed unload");
    playbackExclusive=false;
    output->rejectUnload=false;
    const auto activeCache=directory/L"active.wav";
    {std::ofstream stream(activeCache);stream<<"fixture";}
    cloudTempPath=output->current=activeCache.wstring();
    localActive=false;audioTrackId="netease:1";
    playLocal(0);
    collectAudioCaches();
    require(!fs::exists(activeCache) && cloudTempPath.empty() && audioTrackId=="local:a",
        "local replacement retained cloud cache");
    fs::remove(file);fs::remove(directory);closeAudio();audioBackendStorage().reset();
    for(const auto scenario:{"stale","legacy","borrow","borrow-reversed","borrow-tail","borrow-same","borrow-manual"})playbackBindingExperiment(scenario);
    playbackBindingMatrix();
    preparedEntryMatrix();
    for(const auto& scenario:recoveryCases)recoveryExperiment(scenario);
    std::cout<<"PASS application gapless preparation, boundary identity, loop, cancellation, random fallback and cloud handoff\n";
    return 0;
} catch(const std::exception& error) {std::cerr<<"FAIL "<<error.what()<<'\n';return 1;}
