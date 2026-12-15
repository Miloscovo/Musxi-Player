#include "../src/application/application.cpp"
#include <iostream>
void require(bool value,const char* text){if(!value)throw std::runtime_error(text);}
template<class F> musxi::PlayerState waitState(F predicate) {
    const auto until=GetTickCount64()+8000;
    while(GetTickCount64()<until) {
        pollAudio();playerService().publish();const auto s=musxi::applicationPlayerState();
        if(s.phase=="failed")throw std::runtime_error(s.error);
        if(predicate(s))return s;Sleep(5);
    }
    throw std::runtime_error("Application audio wait timed out");
}
int main(int argc,char** argv) {
    try {
        require(argc==2 || argc==3,"fixture directory and optional cached audio file required");const fs::path folder=argv[1];
        hostHooks.connectCloud=false;
        audioBackend().setVolume(10);
        int events=0;musxi::setApplicationPlayerEvents([&](const char*,const musxi::PlayerState&){++events;});
        const auto before=GetTickCount64();
        require(bool(loadAndPlayAudio((folder/"source.wav").wstring(),"first")),"load accepted");
        require(GetTickCount64()-before<100,"load blocked Application thread");
        auto s=waitState([](auto s){return s.playing && s.positionMs>50;});
        require(s.trackId=="first" && events>0,"native state/event identity");
        const auto preferenceBefore=audioBackend().snapshot();
        require(bool(audioBackend().setOutputDevicePreference(L"missing-device")),"output preference rejected");
        require(audioBackend().snapshot().pending,"device change did not schedule immediate output reload");
        s=waitState([](auto s){return !s.pending && s.playing;});
        require(audioBackend().snapshot().generation==preferenceBefore.generation && s.positionMs>=preferenceBefore.positionMs && s.positionMs<preferenceBefore.positionMs+500
            && s.trackId=="first" && s.volumePercent==10,"device change lost track, position, volume or playing intent");
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Pause);
        waitState([](auto s){return !s.pending && !s.playing;});
        for(unsigned target:{400,1800,250,1100})musxi::applicationPlayerCommand(musxi::PlayerCommand::Seek,target);
        s=waitState([](auto s){return !s.pending && s.positionMs==1100;});
        require(!s.playing && !s.requestedPlaying,"latest seek lost paused intent");
        require(bool(audioBackend().setOutputDevicePreference(L"")),"default output switch rejected");
        s=waitState([](auto s){return !s.pending && s.positionMs==1100;});
        require(!s.playing && !s.requestedPlaying && s.volumePercent==10,"device switch lost paused state or volume");
        // A pending seek must win over the old output clock during device reload.
        audioBackend().seek(1800);audioBackend().setOutputDevicePreference(L"missing-device");
        s=waitState([](auto s){return !s.pending && s.positionMs==1800;});
        require(!s.playing,"device switch autoplayed a pending paused seek");
        audioBackend().setOutputDevicePreference(L"");
        s=waitState([](auto s){return !s.pending && s.positionMs==1800;});
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Resume);
        waitState([](auto s){return s.playing;});
        require(bool(loadAndPlayAudio((folder/"long.wma").wstring(),"old")),"long load");
        audioBackend().seek(170000);
        require(bool(loadAndPlayAudio((folder/"source.flac").wstring(),"latest")),"replacement load");
        audioBackend().setOutputDevicePreference(L"missing-device");
        audioBackend().pause();
        s=waitState([](auto s){return !s.pending && s.trackId=="latest";});
        require(!s.playing && s.positionMs<500,"device switch during load retained old position or lost latest pause");
        closeAudio();
        // Exercise cloud download completion, with no login or network request.
        const auto cache=folder/"application-cache.wav";fs::copy_file(folder/"source.wav",cache,fs::copy_options::overwrite_existing);
        playbackQueue.replace(Json::array({{{"id","cloud-test"},{"name","Fixture"}}}));
        playbackIntent.retarget("cloud-test");libraryPlayGeneration=requestGeneration=++cloudGeneration;
        libraryOperationKind=cloudOperation="audio";libraryOperationStatus="pending";
        std::promise<Json> downloaded;cloudFuture=downloaded.get_future();
        downloaded.set_value({{"ok",true},{"data",{{"path",utf8(cache.wstring())},{"track",{{"id","cloud-test"},{"name","Fixture"},{"artist","Test"},{"cover",""}}}}}});
        cloudTick();require(libraryOperationStatus=="pending" || musxi::applicationPlayerState().playing,"cloud accepted request reported as playback completion");
        waitState([](auto s){return s.playing && libraryOperationStatus=="completed";});
        const auto queueGeneration=audioBackend().snapshot().generation;
        require(musxi::applicationLibrary("library.queueRemove","{\"id\":\"cloud-test\"}").code==0,"cloud queue removal failed");
        require(audioBackend().snapshot().generation==queueGeneration && musxi::applicationPlayerState().playing,"cloud queue removal interrupted playback");
        require(!Json::parse(musxi::applicationLibrary("library.getState","{}").json)["now"]["name"].get<std::string>().empty(),"removing current cloud song cleared now-playing information");
        closeAudio();const auto deadline=GetTickCount64()+2000;
        while(fs::exists(cache) && GetTickCount64()<deadline){pollAudio();Sleep(5);}
        require(!fs::exists(cache),"released cloud cache was not collected");
        playbackQueue.select(-1);playbackQueue.replace(Json::array());libraryOperationStatus="idle";
        const auto brokenCache=folder/"application-broken-cache.wav";
        {std::ofstream broken(brokenCache,std::ios::binary);broken<<"not audio";}
        playbackQueue.replace(Json::array({{{"id","cloud-broken"},{"name","Broken fixture"}}}));
        playbackIntent.retarget("cloud-broken");libraryPlayGeneration=requestGeneration=++cloudGeneration;
        libraryOperationKind=cloudOperation="audio";libraryOperationStatus="pending";
        std::promise<Json> failedDownload;cloudFuture=failedDownload.get_future();
        failedDownload.set_value({{"ok",true},{"data",{{"path",utf8(brokenCache.wstring())},
            {"track",{{"id","cloud-broken"},{"name","Broken fixture"},{"artist","Test"},{"cover",""}}}}}});
        cloudTick();require(libraryOperationStatus=="pending","accepted corrupt cloud audio marked successful");
        const auto failureDeadline=GetTickCount64()+2000;
        while(libraryOperationStatus=="pending" && GetTickCount64()<failureDeadline){pollAudio();Sleep(5);}
        require(libraryOperationStatus=="failed" && !libraryOperationError.empty(),"cloud decode failure not reported");
        fs::copy_file(folder/"source.wav",brokenCache,fs::copy_options::overwrite_existing);
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Resume);
        waitState([](auto s){return s.playing && libraryOperationStatus=="completed";});
        closeAudio();
        const auto releaseDeadline=GetTickCount64()+2000;
        while(fs::exists(brokenCache) && GetTickCount64()<releaseDeadline){pollAudio();Sleep(5);}
        require(!fs::exists(brokenCache),"failed cloud cache was not released");
        playbackQueue.select(-1);playbackQueue.replace(Json::array());libraryOperationStatus="idle";
        const auto missing=folder/"missing.wav";fs::remove(missing);
        loadAndPlayAudio(missing.wstring(),"missing");
        const auto failedUntil=GetTickCount64()+2000;
        while(musxi::applicationPlayerState().phase!="failed" && GetTickCount64()<failedUntil){pollAudio();Sleep(5);}
        require(musxi::applicationPlayerState().phase=="failed","async failure missing");
        fs::copy_file(folder/"source.wav",missing);
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Resume);
        waitState([](auto s){return s.playing && s.trackId=="missing";});
        closeAudio();
        const auto unloadDeadline=GetTickCount64()+2000;
        while(!audioBackend().sourceReleased(missing.wstring()) && GetTickCount64()<unloadDeadline)Sleep(5);
        require(audioBackend().sourceReleased(missing.wstring()),"retry source still held after close");
        fs::remove(missing);
        loadAndPlayAudio((folder/"source.wav").wstring(),"recovered");waitState([](auto s){return s.playing;});
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Pause);
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Seek,200);
        waitState([](auto s){return !s.pending && !s.playing && s.positionMs>=190;});
        accountState.setConnected(true);localActive=false;
        require(musxi::applicationLibrary("library.setQuality","{\"id\":\"stale\",\"quality\":\"320\"}").code==409,"stale quality selection accepted");
        require(musxi::applicationLibrary("library.setQuality","{\"id\":\"recovered\",\"quality\":\"invalid\"}").code==400,"invalid quality accepted");
        require(musxi::applicationLibrary("library.setQuality","{\"id\":\"recovered\",\"quality\":\"320\"}").code==409,"unconfirmed quality accepted");
        const auto qualityCache=folder/"quality-cache.wav";fs::copy_file(folder/"source.wav",qualityCache,fs::copy_options::overwrite_existing);
        libraryQualityChange=true;libraryPlayPaused=true;playbackIntent.retarget("recovered");
        libraryPlayGeneration=requestGeneration=++cloudGeneration;libraryOperationStatus="pending";libraryOperationKind=cloudOperation="audio";
        std::promise<Json> qualityDownload;cloudFuture=qualityDownload.get_future();
        pollAudio();require(libraryOperationStatus=="pending","quality download falsely marked complete before its response");
        qualityDownload.set_value({{"ok",true},{"data",{{"path",utf8(qualityCache.wstring())},{"quality","320"},
            {"track",{{"id","recovered"},{"name","Fixture"},{"artist","Test"},{"cover",""}}}}}});
        cloudTick();
        waitState([](auto s){return !s.pending && !s.playing && s.positionMs>=190 && s.positionMs<=220 && libraryOperationStatus=="completed";});
        require(currentQuality=="320" && audioTrackId=="recovered","quality switch lost song identity or quality");
        accountState.setConnected(true);localView=false;cloudPlaylistId="queue-playlist";
        cloudTracks=Json::array({{{"id","playlist-first"},{"name","First"}},{{"id","playlist-second"},{"name","Second"}}});
        playbackQueue.replace(Json::array({cloudTracks[1]}));playbackIntent.cancelPending();
        require(musxi::applicationLibrary("library.playPlaylist","{\"id\":\"queue-playlist\"}").code==0,"cloud play-all rejected");
        require(cloudQueue.size()==2 && cloudQueue[0]["id"]=="playlist-second" && cloudQueue[1]["id"]=="playlist-first" && libraryNextPlay["id"]=="playlist-first" && libraryNextPlay["source"]=="queue","cloud play-all did not preserve/deduplicate the queue or schedule its first song");
        playbackIntent.cancelPending();
        // Real EOF -> corrupt downloaded audio -> immediate next, without a user command.
        closeAudio();cancelUnplayableSkip();libraryQualityChange=libraryPlatformChange=libraryPlayPaused=false;
        accountState.setConnected(true);localActive=false;playbackOrder="sequential";playbackQueue.select(-1);
        playbackQueue.replace(Json::array({{{"id","auto-start"},{"name","Start"}},{{"id","auto-broken"},{"name","Broken"}},{{"id","auto-good"},{"name","Good"}}}));
        std::vector<std::string> autoRequests;
        cloudRequestOverride=[&](const Json& request) {
            const auto id=request.value("id","");autoRequests.push_back(id);
            const auto path=folder/(id+"-"+std::to_string(GetCurrentProcessId())+".wav");
            if(id=="auto-broken"){std::ofstream broken(path,std::ios::binary);broken<<"not an audio file";}
            else fs::copy_file(folder/"source.wav",path,fs::copy_options::overwrite_existing);
            return Json{{"ok",true},{"data",{{"path",utf8(path.wstring())},{"track",{{"id",id},{"name",id},{"artist","Test"},{"album","Test"}}}}}};
        };
        require(musxi::applicationLibrary("library.play","{\"source\":\"queue\",\"id\":\"auto-start\"}").code==0,"automatic next fixture rejected");
        cloudTick();cloudTick();s=waitState([](auto state){return state.playing && !state.pending;});
        musxi::applicationPlayerCommand(musxi::PlayerCommand::Seek,s.durationMs>80?s.durationMs-80:0);
        const auto autoDeadline=GetTickCount64()+6000;
        do{cloudTick();pollAudio();s=musxi::applicationPlayerState();if(s.trackId=="auto-good" && s.playing && !s.pending)break;Sleep(5);}while(GetTickCount64()<autoDeadline);
        require(s.trackId=="auto-good" && s.playing && !s.pending && autoRequests==std::vector<std::string>({"auto-start","auto-broken","auto-good"}),
            "real EOF/decode failure did not advance immediately to playable audio");
        require(libraryPlayTrackId=="auto-good" && libraryPlayGeneration==cloudGeneration && libraryOperationStatus=="completed","real auto-next request state was not synchronized");
        cloudRequestOverride=nullptr;closeAudio();
        const auto loopFlac=folder/"repeat-footer.flac";
        fs::copy_file(folder/"source.flac",loopFlac,fs::copy_options::overwrite_existing);
        {std::ofstream out(loopFlac,std::ios::binary|std::ios::app);out<<std::string(50,'X');}
        std::vector<fs::path> repeatFiles={folder/"source.wav",loopFlac,folder/"source.mp3"};
        if(argc==3)repeatFiles.push_back(fs::u8path(argv[2]));
        int repeatRequests=0;
        cloudRequestOverride=[&](const Json&){++repeatRequests;return Json{{"ok",false},{"error","Unexpected repeat download"}};};
        for(const auto& file:repeatFiles) {
            closeAudio();playbackOrder="repeat-one";playbackQueue.select(0);
            currentPlaybackTrack={{"id","repeat-test"},{"name","Repeat fixture"}};
            playbackQueue.replace(Json::array({currentPlaybackTrack}));playbackIntent.retarget("repeat-test");
            libraryPlayGeneration=++cloudGeneration;libraryOperationStatus="completed";
            require(bool(loadAndPlayAudio(file.wstring(),"repeat-test")),"repeat fixture load rejected");
            s=waitState([](auto state){return state.playing && !state.pending;});
            const auto tail=s.durationMs-350;
            for(int cycle=0;cycle<3;++cycle) {
                musxi::applicationPlayerCommand(musxi::PlayerCommand::Seek,tail);
                waitState([&](auto state){return state.playing && !state.pending && state.positionMs>=tail;});
                s=waitState([](auto state){return state.playing && !state.pending && state.positionMs<500;});
                require(s.trackId=="repeat-test" && s.volumePercent==10,"repeat changed song identity or volume");
            }
            musxi::applicationPlayerCommand(musxi::PlayerCommand::Pause);
            waitState([](auto state){return !state.playing && !state.pending;});
            musxi::applicationPlayerCommand(musxi::PlayerCommand::Seek,0);
            waitState([](auto state){return !state.playing && !state.pending && state.positionMs==0;});
            musxi::applicationPlayerCommand(musxi::PlayerCommand::Resume);
            waitState([](auto state){return state.playing && !state.pending;});
            std::cout<<"PASS three real repeat cycles and pause/replay "<<file.extension().string()<<'\n';
        }
        require(repeatRequests==0,"single repeat unexpectedly requested another download");
        cloudRequestOverride=nullptr;closeAudio();
        const auto originalLocalTracks=localTracks;
        localCatalog.replace(Json::array({{{"id","local:gapless-a"},{"name","A"},{"path",(folder/"gapless.wav").u8string()}},
            {{"id","local:gapless-b"},{"name","B"},{"path",(folder/"gapless-mono.wav").u8string()}}}));
        Json largeQueue=Json::array();
        for(int i=0;i<99998;++i)largeQueue.push_back({{"id","local:padding-"+std::to_string(i)}});
        largeQueue.push_back(localTracks[0]);largeQueue.push_back(localTracks[1]);
        playbackQueue.replace(std::move(largeQueue));playbackOrder="sequential";playLocal(0);
        waitState([](auto state){return state.playing && !state.pending;});
        const auto continuousGeneration=audioBackend().snapshot().generation;
        waitState([](auto state){return state.trackId=="local:gapless-b" && state.playing;});
        require(audioBackend().snapshot().generation==continuousGeneration && localCurrent==1 && cloudCurrent==99999,"Application gapless transition reloaded output or lost identity");
        require(musxi::applicationLibrary("library.setPlaybackOrder","{\"order\":\"repeat-one\"}").code==0,"repeat mode rejected");
        for(int cycle=0;cycle<3;++cycle) {
            const auto token=audioBackend().snapshot().transitionToken;
            waitState([&](auto state){return state.playing && audioBackend().snapshot().transitionToken!=token;});
            require(audioTrackId=="local:gapless-b" && audioBackend().snapshot().generation==continuousGeneration,"Application seamless loop changed source generation");
        }
        closeAudio();localCatalog.replace(originalLocalTracks);playbackQueue.replace(Json::array());
        std::cout<<"PASS real Application continuous queue and repeated gapless loop\n";
        // Leave repeat-one before playback so a second decoder cannot race the history marker.
        playbackOrder="random";
        const auto profile=folder/("history-check-"+std::to_string(GetCurrentProcessId()));
        fs::create_directories(profile/"cloud-cache");
        const auto retained=profile/"cloud-cache"/"saved.wav";
        fs::copy_file(folder/"source.wav",retained,fs::copy_options::overwrite_existing);
        closeAudio();cloudTempPath=retained.wstring();currentPlaybackTrack={{"id","saved"},{"name","Saved"},{"hash",std::string(32,'a')}};
        libraryOperationStatus="idle";loadAndPlayAudio(cloudTempPath,"saved");
        waitState([](auto s){return s.playing;});audioBackend().pause();audioBackend().seek(400);
        waitState([](auto s){return !s.pending && !s.playing && s.positionMs==400;});
        audioBackend().resume();waitState([](auto s){return s.playing && s.positionMs>410;});
        playbackQueue.replace(Json::array({currentPlaybackTrack}));currentQuality="flac";
        const auto history=profile/"playback-history.json";
        {std::ofstream marker(retained.wstring()+L".download");marker<<fs::file_size(retained);}
        require(savePlaybackHistory(history),"partial history save failed");
        Json partialHistory;{std::ifstream stream(history);stream>>partialHistory;}
        require(partialHistory["cache"]=="" && retainedPlaybackCache.empty(),"incomplete download was persisted as restorable audio");
        fs::remove(retained.wstring()+L".download");
        require(savePlaybackHistory(history),"online history save failed");
        Json savedHistory;{std::ifstream stream(history);stream>>savedHistory;}
        const auto savedPosition=savedHistory.at("positionMs").get<std::uint32_t>();
        closeAudio();audioBackendStorage().reset();collectAudioCaches(true);
        require(fs::exists(retained),"shutdown deleted persisted online audio");
        playbackQueue.replace(Json::array());currentPlaybackTrack=nullptr;currentQuality.clear();
        require(restorePlaybackHistory(history),"online history restore failed");
        s=waitState([&](auto s){return !s.pending && s.positionMs==savedPosition;});
        require(s.trackId=="saved" && !s.playing && !s.requestedPlaying && currentQuality=="flac" && playbackOrder=="random" && cloudQueue.size()==1,"online restart lost identity/quality/queue/pause");
        Json unsafe;{std::ifstream stream(history);stream>>unsafe;}
        unsafe["cache"]="../source.wav";{std::ofstream stream(history);stream<<unsafe;}
        require(!restorePlaybackHistory(history) && audioTrackId=="saved","profile escape accepted or mutated playback");
        closeAudio();audioBackendStorage().reset();currentPlaybackTrack=nullptr;
        require(savePlaybackHistory(history),"cleared playback history save failed");collectAudioCaches(true);
        require(!fs::exists(retained),"replaced history leaked old online cache");fs::remove_all(profile);
        std::cout<<"PASS asynchronous Application commands, latest seek/track, pause intent, native events and cache release\n";
        return 0;
    }catch(const std::exception& e){std::cerr<<"FAIL "<<e.what()<<'\n';closeAudio();audioBackendStorage().reset();collectAudioCaches(true);return 1;}
}
