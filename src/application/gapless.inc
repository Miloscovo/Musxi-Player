// One prepared successor; the output clock, not download completion, changes now-playing.
struct GaplessPreparation {
    std::uint64_t token=0,sourceGeneration=0,sourceTransition=0;
    int generation=0;
    std::string currentId,requestedId,order,quality,device;
    std::uint64_t queueRevision=0,sessionRevision=0;
    int cursor=-1;
    bool exclusive=false;
    std::optional<QueueEntry> currentEntry,entry;
    QueueResolution policy=QueueResolution::Merge;
    Json track=nullptr,data=nullptr;
    std::wstring path;
    bool remote=false,started=false,prepared=false,failed=false,revoked=false,stopRevokedCurrent=false;
    std::optional<std::uint32_t> deferredSeek;
    ULONGLONG pollAt=0;
} gapless;
std::uint64_t gaplessSequence=0,gaplessCloudToken=0;
std::set<std::uint64_t> gaplessCancelled;
std::vector<GaplessPreparation> gaplessRetired;
bool preparedCacheInUse(const std::wstring& path) {
    return gapless.token && sameAudioPath(path,gapless.path);
}
bool gaplessCacheReady(const fs::path& marker) {
    std::error_code error;
    const bool downloading=fs::exists(marker,error);
    return !downloading && !error;
}
fs::path gaplessCacheDir(){return cloud::dataDir()/L"cloud-cache"/std::to_wstring(GetCurrentProcessId())/L"prepared";}
void collectStoppedPreparations() {
    std::error_code error;
    for(fs::directory_iterator it(gaplessCacheDir(),error),end;!error && it!=end;it.increment(error))
        if(it->is_regular_file(error))retiredAudioCaches.push_back(it->path().wstring());
    collectAudioCaches();
}

void gaplessApply(const GaplessPreparation& next,bool pending=false) {
    const bool ownsIntent=next.generation==cloudGeneration && libraryNextPlay.is_null();
    if(!cloudTempPath.empty() && cloudTempPath!=next.path)retiredAudioCaches.push_back(cloudTempPath);
    const bool local=next.track.value("id","").rfind("local:",0)==0;
    cloudTempPath=local?L"":next.path;
    currentPlaybackTrack=next.track;
    audioTrackId=next.track.value("id","");
    ordinaryOutput.reset();blockedAudioOpen=false;
    // The device may cross after the target was removed. Publish the audio, never reselect by ID.
    if(next.entry) {
        const auto index=playbackQueue.findEntry(*next.entry);
        // If a deleted successor crossed late, keep the predecessor as a navigation anchor.
        if(index<0 && next.order=="sequential" && next.currentEntry && cloudCurrent>=0 &&
           playbackQueue.findEntry(*next.currentEntry)==cloudCurrent)playbackQueue.detachSelection();
        const bool repeat=next.order=="repeat-one";
        const auto id=repeat && index>=0?cloudQueue[index].at("id").get<std::string>():next.requestedId;
        commitPlaybackSelection({id,*next.entry},next.track,ownsIntent && !repeat && id!=audioTrackId,next.policy);
    }
    else playbackQueue.select(-1);
    localActive=local;localCurrent=local?localCatalog.indexOf(audioTrackId):-1;
    currentQuality=local?"":next.data.value("quality",currentQuality);
    cloudNowTitle=cloud::toWide(next.track.value("name",""));cloudNowArtist=cloud::toWide(next.track.value("artist",""));
    cloudNowCover=next.track.value("cover","");
    // A later click can already own the in-flight service request while this boundary reaches the device.
    if(!ownsIntent)return;
    libraryNowMenu=libraryMenu=Json::object();libraryQualities=Json::object();libraryMenuRequested=false;
    libraryQualityChange=libraryPlatformChange=false;
    ++cloudGeneration;libraryOperationId=++libraryReceiptSequence;libraryPlayGeneration=cloudGeneration;playbackIntent.retarget(audioTrackId);
    libraryOperationKind="audio";libraryOperationStatus=pending?"pending":"completed";libraryOperationError.clear();
    playbackIntent.cancelPending();deferredAdvance.reset();cancelUnplayableSkip();
    libraryPlayPaused=!audioBackend().snapshot().requestedPlaying;
    cloudStatus=(libraryPlayPaused?L"已暂停 · ":L"正在播放 · ")+cloudNowTitle;
}
void gaplessAdopt() {
    if(!gapless.token || !gapless.prepared)return;
    const auto audio=audioBackend().snapshot();
    if(audio.transitionToken!=gapless.token || audio.generation!=gapless.sourceGeneration)return;
    const auto next=std::exchange(gapless,{});
    gaplessApply(next);
}
void cancelGapless() {
    gaplessAdopt();
    if(!gapless.token)return;
    audioBackend().cancelNext();
    gaplessAdopt();
    if(!gapless.token)return;
    if(gapless.prepared)gaplessRetired.push_back(gapless);
    if(gapless.remote && gapless.started && gapless.data.is_null() && !externalTrack(gapless.requestedId))
        gaplessCancelled.insert(gapless.token);
    if(gapless.remote && !gapless.path.empty() && gapless.path!=cloudTempPath)retiredAudioCaches.push_back(gapless.path);
    gapless={};
}
GaplessPreparation* revocationHandoff() {
    // FFmpeg publishes the output token asynchronously. While the cancelled
    // candidate is still referenced, it can be the actual source at the device.
    const auto audio=audioBackend().snapshot();
    const auto candidate=std::find_if(gaplessRetired.rbegin(),gaplessRetired.rend(),[&](const auto& retired){
        return !retired.revoked && retired.generation==cloudGeneration && retired.sourceGeneration==audio.generation &&
            retired.currentId==audioTrackId && retired.path!=cloudTempPath && !audioBackend().sourceReleased(retired.path);
    });
    if(candidate==gaplessRetired.rend())return nullptr;
    if(!blockedAudioOpen) {
        libraryPlayPaused=!audio.requestedPlaying;
        if(!audioBackend().pause())return nullptr;
        syncAudioView();
    }
    candidate->stopRevokedCurrent=true;
    blockedAudioOpen=true;
    return &*candidate;
}
bool waitingForRevocationHandoff() {
    return std::any_of(gaplessRetired.begin(),gaplessRetired.end(),[](const auto& next){
        return next.stopRevokedCurrent && !next.revoked && next.generation==cloudGeneration;
    });
}
bool gaplessValid(const musxi::AudioState& audio) {
    // The revision covers all row mutations. A stable poll only compares the bound output.
    if(ordinaryOutput && ordinaryOutput->matches(audio) &&
       (!gapless.currentEntry || !(ordinaryOutput->entry()==*gapless.currentEntry)))return false;
    return gapless.generation==cloudGeneration && gapless.sourceGeneration==audio.generation &&
        gapless.sourceTransition==audio.transitionToken &&
        gapless.currentId==audioTrackId && gapless.queueRevision==playbackQueue.revision() &&
        gapless.order==playbackOrder && gapless.quality==defaultAudioQuality && gapless.device==preferredOutputDevice &&
        gapless.cursor==cloudCurrent && gapless.exclusive==playbackExclusive &&
        (gapless.sessionRevision==preparationSessionRevision || gapless.requestedId.rfind("local:",0)==0);
}
void gaplessPrepareOutput() {
    if(gapless.path.empty() || gapless.prepared || gapless.failed)return;
    const auto result=audioBackend().prepareNext(gapless.path,gapless.token);
    if(result)gapless.prepared=true;else gapless.failed=true;
}
void settleRetiredOutputs() {
    if(gaplessRetired.empty())return;
    const auto audio=audioBackend().snapshot();
    for(auto it=gaplessRetired.begin();it!=gaplessRetired.end();) {
        const bool crossed=audio.transitionToken==it->token && audio.generation==it->sourceGeneration;
        const bool canAdopt=cloudGeneration==it->generation && libraryNextPlay.is_null();
        if(crossed && (it->revoked || (it->stopRevokedCurrent && !canAdopt))) {
            gaplessRetired.erase(it);
            cancelGapless();
            const auto current=audioBackend().snapshot();
            if(current.generation!=audio.generation || current.transitionToken!=audio.transitionToken)return;
            discardAudioOutput();
            return;
        }
        if(crossed) {
            if(canAdopt && it->deferredSeek)seekOutput(*it->deferredSeek);
            // The temporary pause belongs to the revoked predecessor. Only a user pause survives.
            if(it->stopRevokedCurrent && !libraryPlayPaused && !audio.requestedPlaying) {
                if(!audioBackend().resume())notice(L"无法恢复播放，请重试");
                syncAudioView();
            }
            gaplessApply(*it);gaplessRetired.erase(it);
            return;
        } else if((it->stopRevokedCurrent && it->revoked) || audio.generation!=it->sourceGeneration ||
                  audio.transitionToken>it->token || audioBackend().sourceReleased(it->path)) {
            const bool stop=it->stopRevokedCurrent && blockedAudioOpen && audioTrackId==it->currentId;
            if(!stop && it->deferredSeek && canAdopt && audio.generation==it->sourceGeneration &&
               audio.transitionToken<it->token && audioTrackId==it->currentId)seekOutput(*it->deferredSeek);
            it=gaplessRetired.erase(it);
            if(stop) {
                discardAudioOutput();
                return;
            }
        }
        else ++it;
    }
}
musxi::PlayerResult seekMilliseconds(std::uint32_t milliseconds) {
    cancelGapless();
    cancelUnplayableSkip();
    // Seek changes the output generation. Settle the old token before that evidence is lost.
    settleRetiredOutputs();
    const auto audio=audioBackend().snapshot();
    if(!audio.opened)return {musxi::PlayerError::NotReady};
    for(auto& next:gaplessRetired) {
        if((next.revoked || next.stopRevokedCurrent) && next.sourceGeneration==audio.generation &&
           next.currentId==audioTrackId) {
            // A new request can supersede the intent before it replaces this output.
            if(next.generation!=cloudGeneration)return {musxi::PlayerError::NotReady};
            deferredAdvance.reset();
            next.deferredSeek=milliseconds;
            return {};
        }
    }
    if(blockedAudioOpen)return {musxi::PlayerError::NotReady};
    return seekOutput(milliseconds);
}
void settleGaplessBoundary() {
    gaplessAdopt();
    settleRetiredOutputs();
}
void gaplessTick() {
    settleGaplessBoundary();
    const auto audio=audioBackend().snapshot();
    if(gapless.token && !gaplessValid(audio)) {
        cancelGapless();
        if(audioBackend().snapshot().transitionToken!=audio.transitionToken)return;
    }
    if(gapless.token) {gaplessPrepareOutput();return;}
    if(sleepTimerMode==SleepTimerMode::EndOfTrack)return;
    if(cloudBusy() && changesPlaybackSession(cloudOperation))return;
    if(applicationClosing || blockedAudioOpen || !audio.opened || !audio.playing || audio.pending || audio.phase=="failed" ||
       !libraryNextPlay.is_null() || cloudAudioInFlight() || !platformRollback.path.empty() || unplayableSkipAt ||
       !currentPlaybackTrack.is_object() || currentPlaybackTrack.value("id","")!=audioTrackId)return;
    if(!cloudTempPath.empty()) {
        // A cache can become inaccessible while the current decoder still has
        // it open. Defer speculative preloading, preserving current playback.
        if(!gaplessCacheReady(cloudTempPath+L".download"))return;
    }
    if(ordinaryOutput && !ordinaryOutput->matches(audio))return;
    const int current=ordinaryOutput?ordinaryOutput->index():cloudCurrent;
    const bool repeat=playbackOrder=="repeat-one";
    if(current<0 && !repeat && !playbackQueue.detached())return;
    const int nextIndex=repeat?current:nextQueueIndex(1,current);
    const auto currentEntry=ordinaryOutput?std::optional<QueueEntry>(ordinaryOutput->entry()):playbackQueue.entryAt(current);
    const auto target=repeat?currentEntry:playbackQueue.entryAt(nextIndex);
    if(!repeat && !target)return;
    const auto& next=repeat?currentPlaybackTrack:cloudQueue[nextIndex];
    gapless.token=++gaplessSequence;gapless.sourceGeneration=audio.generation;gapless.generation=cloudGeneration;
    gapless.sourceTransition=audio.transitionToken;
    gapless.currentId=audioTrackId;gapless.track=next;gapless.requestedId=next.value("id","");
    gapless.currentEntry=currentEntry;gapless.entry=target;
    if(ordinaryOutput)gapless.policy=ordinaryOutput->policy;
    gapless.queueRevision=playbackQueue.revision();gapless.cursor=cloudCurrent;
    gapless.sessionRevision=preparationSessionRevision;gapless.exclusive=playbackExclusive;
    gapless.order=playbackOrder;gapless.quality=defaultAudioQuality;gapless.device=preferredOutputDevice;
    if(next.value("id","").rfind("local:",0)==0) {
        if(const auto* found=findLocalTrack(gapless.requestedId))gapless.path=fs::u8path(found->value("path","")).wstring();
        else gapless.failed=true;
        gapless.data=Json::object();
    } else if(gapless.requestedId==audioTrackId && !cloudTempPath.empty()) {
        gapless.track=currentPlaybackTrack;
        gapless.path=cloudTempPath;gapless.data={{"quality",currentQuality}};
    } else {
        gapless.remote=true;
        if(cloudInitialized && !cloudConnected && !externalTrack(gapless.requestedId))gapless.failed=true;
    }
    gaplessPrepareOutput();
}
void gaplessCloudReply(const std::string& op,const Json& result,bool external=false) {
    const auto token=gaplessCloudToken;
    if(result.value("fatal",false))cloudConnectionLost();
    try {
        const auto data=result.value("data",Json::object());
        const bool active=token && gapless.token==token && !gapless.failed && gapless.data.is_null() &&
            gaplessValid(audioBackend().snapshot());
        const bool validToken=external || (data.contains("token") && data.at("token")==std::to_string(token));
        if(!active || !validToken || !result.value("ok",false) || !data.contains("status")) {
            retireAudioReply(data);
            if(active)gapless.failed=true;
            return;
        }
        if(data.at("status")=="pending" && !external)return;
        if((op!="audio_prepared" && !external) || data.at("status")!="ready" || !data.contains("data") ||
           !matchesAudioRequest(data.at("data"),gapless.requestedId) || !validAudioMetadata(data.at("data"))) {
            retireAudioReply(data);gapless.failed=true;return;
        }
        const auto& audio=data.at("data");
        gapless.path=cloud::toWide(audio.at("path").get_ref<const std::string&>());
        gapless.data=audio;gapless.track=audio.at("track");gaplessPrepareOutput();
    } catch(...) {if(gapless.token==token)gapless.failed=true;}
}
void gaplessCloudTick() {
    if(applicationClosing || cloudBusy() || !libraryNextPlay.is_null() || deferredAdvance || unplayableSkipAt)return;
    if(!gaplessCancelled.empty()) {
        gaplessCloudToken=*gaplessCancelled.begin();gaplessCancelled.erase(gaplessCancelled.begin());
        cloudRequest({{"op","audio_cancel"},{"token",std::to_string(gaplessCloudToken)}});return;
    }
    if(!gapless.token || !gapless.remote || gapless.failed || !gapless.data.is_null() ||
       !gaplessValid(audioBackend().snapshot()))return;
    const bool external=externalTrack(gapless.requestedId);
    if(!external && !cloudInitialized)return;
    gaplessCloudToken=gapless.token;
    if(!gapless.started) {
        gapless.started=true;
        if(external){
            requestMusicSource({{"op","audio_prepare"},{"id",gapless.requestedId},{"track",gapless.track}});
            return;
        }
        auto dir=gaplessCacheDir();
        cloudRequest({{"op","audio_prepare"},{"token",std::to_string(gapless.token)},{"id",gapless.requestedId},
            {"track",playbackTrack(gapless.track)},{"sources",gapless.track.value("sources",Json::array())},
            {"cacheDir",dir.u8string()},{"defaultQuality",defaultAudioQuality}});
    } else if(!external && GetTickCount64()>=gapless.pollAt) {
        gapless.pollAt=GetTickCount64()+500;
        cloudRequest({{"op","audio_prepared"},{"token",std::to_string(gapless.token)}});
    }
}
bool gaplessFallback(bool manual=false) {
    if(!gapless.token)return false;
    // A click or EOF may arrive after the device crossed but before the next poll.
    gaplessAdopt();
    if(!gapless.token)return true;
    if(!gaplessValid(audioBackend().snapshot()))return false;
    const auto next=gapless;cancelGapless();
    // cancelNext may have observed a transition and already adopted the successor.
    if(cloudGeneration!=next.generation)return true;
    if(playbackOrder=="repeat-one")return false;
    if(!next.entry || playbackQueue.findEntry(*next.entry)<0)return false;
    if(!next.path.empty() && next.data.is_object()) {
        // Keep the claimed file alive while the normal load path takes ownership.
        retiredAudioCaches.erase(std::remove(retiredAudioCaches.begin(),retiredAudioCaches.end(),next.path),retiredAudioCaches.end());
        if(!closeAudio(next.path)) {
            if(next.remote)retiredAudioCaches.push_back(next.path);
            return cloudGeneration!=next.generation || !manual;
        }
        if(cloudGeneration!=next.generation || playbackQueue.findEntry(*next.entry)<0) {
            if(next.remote)retiredAudioCaches.push_back(next.path);
            return cloudGeneration!=next.generation;
        }
        const auto loaded=loadAudioSource(next.path,next.track.value("id",""));
        if(cloudGeneration!=next.generation) {
            if(next.remote)retiredAudioCaches.push_back(next.path);
            return true;
        }
        if(loaded)gaplessApply(next,true);
        else {
            if(next.remote)retiredAudioCaches.push_back(next.path);
            if(manual)return false;
            if(playbackQueue.findEntry(*next.entry)<0 || !scheduleFailedTrackSkip(next.requestedId,0))notice(L"音频播放失败，请重试");
        }
        return true;
    }
    if(next.requestedId.rfind("local:",0)==0) {
        if(const auto i=localCatalog.indexOf(next.requestedId);i>=0){playLocal(i);return true;}
    } else if(cloudConnected || externalTrack(next.requestedId)) {schedulePlayback({{"source","queue"},{"id",next.requestedId}});return true;}
    return false;
}
bool playPreparedTrack(const QueueEntry& entry) {
    if(playbackOrder=="repeat-one" || !gapless.token || !gapless.entry || !(*gapless.entry==entry) ||
       playbackQueue.findEntry(entry)<0 || gapless.path.empty() || !gapless.data.is_object() ||
       !gapless.track.contains("id") || !gapless.track.at("id").is_string() || gapless.track.at("id")=="")return false;
    const auto& identity=gapless.data.contains("requestedId")?gapless.data.at("requestedId"):gapless.track.at("id");
    return identity==gapless.requestedId && gaplessFallback(true);
}
