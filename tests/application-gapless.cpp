#include "../src/application/application.cpp"
#include <iostream>
#include <stdexcept>

void require(bool condition,const char* message){if(!condition)throw std::runtime_error(message);}
class GaplessAudio final:public musxi::IAudioBackend {
public:
    musxi::AudioState state;
    std::wstring current,next;
    std::uint64_t token=0;
    int loads=0,cancels=0;
    std::vector<musxi::AudioEvent> events;
    std::wstring releasing;
    bool holdLoading=false,holdRelease=false,holdCancelledNext=false;
    bool crossOnCancel=false,rejectLoad=false,rejectUnload=false;
    musxi::AudioResult load(const std::wstring& path) override {
        ++loads;
        if(rejectLoad)return {musxi::AudioError::BackendFailure};
        current=path;state.opened=true;state.pending=false;state.error.clear();++state.generation;state.transitionToken=0;return {};}
    musxi::AudioResult play() override {
        if(holdLoading) {
            state.requestedPlaying=true;
            state.playing=false;
            state.pending=true;
            state.phase="loading";
            return {};
        }
        state.playing=state.requestedPlaying=true;state.phase="playing";return {};}
    musxi::AudioResult pause() override {state.playing=state.requestedPlaying=false;return {};}
    musxi::AudioResult resume() override{return play();}
    musxi::AudioResult stop() override{return pause();}
    musxi::AudioResult seek(std::uint32_t ms) override {state.positionMs=ms;++state.generation;return {};}
    musxi::AudioResult setVolume(int volume) override {state.volumePercent=volume;return {};}
    musxi::AudioResult unload() override {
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
int main() try {
    cloud::testProfile=true;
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
    output->state.generation++;output->state.transitionToken=0;output->state.playing=true;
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
    const auto directory=fs::temp_directory_path()/L"musxi-application-gapless";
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
    libraryPlayGeneration=cloudGeneration;output->current=L"a.wav";output->state.generation++;output->state.transitionToken=0;
    pollAudio();const auto cancelledBoundary=gapless.token;cancelGapless();
    // Cancellation is asynchronous: the hardware may already have crossed the boundary.
    output->current=L"b.wav";output->state.transitionToken=cancelledBoundary;pollAudio();
    require(audioTrackId=="local:b" && localCurrent==1,"late clock boundary after cancel left stale metadata");
    cancelGapless();currentPlaybackTrack=remote;audioTrackId="netease:1";playbackIntent.retarget(audioTrackId);localActive=false;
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
        const auto path=fs::temp_directory_path()/L"musxi-application-gapless"/(replayCache?L"replay.audio":L"external.audio");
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
        require(libraryOperationStatus=="pending" && !unplayableSkipAt && !cloudAutoNext && toast==oldToast,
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
                const auto loads=output->loads;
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
                    fs::exists(replacementFile) && output->loads==loads+1 && output->state.positionMs!=42000 &&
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
        playbackQueue.select(1);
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
    fs::remove(file);fs::remove(directory);audioBackendStorage().reset();
    std::cout<<"PASS application gapless preparation, boundary identity, loop, cancellation, random fallback and cloud handoff\n";
    return 0;
} catch(const std::exception& error) {std::cerr<<"FAIL "<<error.what()<<'\n';return 1;}
