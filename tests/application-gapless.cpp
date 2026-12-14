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
    bool crossOnCancel=false,rejectLoad=false,rejectUnload=false;
    musxi::AudioResult load(const std::wstring& path) override {
        ++loads;
        if(rejectLoad)return {musxi::AudioError::BackendFailure};
        current=path;state.opened=true;++state.generation;state.transitionToken=0;return {};}
    musxi::AudioResult play() override {state.playing=state.requestedPlaying=true;state.phase="playing";return {};}
    musxi::AudioResult pause() override {state.playing=state.requestedPlaying=false;return {};}
    musxi::AudioResult resume() override{return play();}
    musxi::AudioResult stop() override{return pause();}
    musxi::AudioResult seek(std::uint32_t ms) override {state.positionMs=ms;++state.generation;return {};}
    musxi::AudioResult setVolume(int volume) override {state.volumePercent=volume;return {};}
    musxi::AudioResult unload() override {
        if(rejectUnload)return {musxi::AudioError::BackendFailure};
        current.clear();next.clear();state={};return {};}
    musxi::AudioResult prepareNext(const std::wstring& path,std::uint64_t value) override {next=path;token=value;return {};}
    musxi::AudioResult cancelNext() override {
        ++cancels;
        if(crossOnCancel)transition();
        next.clear();token=0;return {};
    }
    musxi::AudioState snapshot() const override {return state;}
    void poll() override {}
    std::vector<musxi::AudioEvent> takeEvents() override {return {};}
    bool sourceReleased(const std::wstring& path) const override {return path!=current && path!=next;}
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
        if(!cloudBusy())cloudRequest(libraryJob.poll());
        cloudTick();cloudTick();
        require(!libraryBusy() && audioTrackId==selected && cloudStatus==status && libraryOperationStatus=="completed",
            "background completion changed playback");
        require(operation=="sync"?cloudPlaylists==Json::array({second}):searchQuery=="done","background result lost");
        closeAudio();playbackQueue.clear();cloudRequestOverride=nullptr;cloudAudioJobsSupported=false;startupRevision=-1;
    }
    const std::string platform="ext:org.example.synthetic:00000000000000000000000000000000";
    const auto externalId=platform+":61";
    const auto externalFile=directory/L"external.audio";
    {std::ofstream stream(externalFile);stream<<"host-owned fixture";}
    accountState.setConnected(cloudInitialized=false);
    hostHooks.musicSource=+[](const std::string& params)->musxi::LibraryReply {
        const auto request=Json::parse(params);
        const auto op=request.at("op").get<std::string>();
        const auto identity="ext:org.example.synthetic:00000000000000000000000000000000:61";
        const auto track=Json{{"id",identity},{"name","Synthetic"}};
        if(op=="search")return {0,{},Json{{"tracks",Json::array({track})},{"keywords","tone"},{"page",1}}.dump()};
        const auto path=fs::temp_directory_path()/L"musxi-application-gapless"/L"external.audio";
        if(op=="audio" && request.at("id")==identity)return {0,{},Json{{"path",path.u8string()},{"track",track}}.dump()};
        return {503,"Unexpected external operation",{}};
    };
    const auto drain=[&]{
        const auto start=GetTickCount64();
        do {cloudTick();Sleep(1);} while((cloudBusy() || !libraryNextPlay.is_null()) && GetTickCount64()-start<3000);
        require(!cloudBusy(),"music source request did not finish");
    };
    require(!musxi::applicationLibrary("library.search",R"({"extensionId":"org.example.synthetic","keywords":"tone","page":1})").code,
        "external search required a built-in account");
    drain();
    require(searchTracks.size()==1 && searchTracks[0].at("id")==externalId,"external search did not reach results");
    require(!musxi::applicationLibrary("library.play",Json{{"source","search"},{"id",externalId}}.dump()).code,
        "external playback required a built-in account");
    drain();
    require(audioTrackId==externalId,"external playback did not update the current track");
    require(fs::path(output->current)==externalFile,"external cache did not reach the audio backend");
    hostHooks.takeMusicSourceInvalidations=+[]{return std::vector<std::string>{"org.example.synthetic"};};
    drain();
    collectAudioCaches();
    require(!opened && cloudQueue.empty() && !fs::exists(externalFile),"revocation retained playback, queue or cache");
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
