#ifndef UNICODE
#define UNICODE
#endif
#ifndef _UNICODE
#define _UNICODE
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include "../updates/fixture.hpp"
#include <shellapi.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <algorithm>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iomanip>
#include <map>
#include <memory>
#include <optional>
#include <set>
#include <random>
#include <sstream>
#include <string>
#include <vector>
#include "application.hpp"
#include "../reentrancy_guard.hpp"
#include "playlist_snapshot.hpp"
#include "library_catalog.hpp"
#include "playback_queue.hpp"
#include "account_state.hpp"
#include "request_scheduler.hpp"
#include "music_source_id.hpp"
#include "../audio/ffmpeg_backend.hpp"
#include "../audio/ffmpeg_decoder.hpp"
#include "../audio/wasapi_player.hpp"
#include "../cloud_bridge.hpp"
#include "../lyrics/lyrics.hpp"
#include "../lyrics/word_formats.hpp"
#include "../lyrics/krc.hpp"
#include "../lyrics/cache.hpp"
#include "../lyrics/match.hpp"
#include "../updates/updates.hpp"
#include "../updates/download.hpp"
#include "../cxx17_guard.hpp"
namespace fs=std::filesystem;
namespace {
using musxi::musicPlatformOf;
musxi::HostHooks hostHooks;
bool applicationClosing=false;
bool timerDispatchActive=false;
bool applicationClosePending=false;
struct DeferredApplicationClose {
    HWND window;
    ~DeferredApplicationClose() {
        if(applicationClosePending && !applicationClosing) {
            applicationClosePending=false;
            PostMessageW(window,WM_CLOSE,0,0);
        }
    }
};
std::unique_ptr<musxi::updates::Manager> appUpdates;
constexpr UINT_PTR HostTick=0xCEF, Tick=1, PlaybackTick=2;
constexpr UINT PlaybackWake=WM_APP+91;
HWND applicationWindow=nullptr;
bool opened=false,playing=false,cloudPolling=false,cloudInitialized=false;
bool cloudLoginAfterInit=false;
struct DeferredAdvance {
    int intent;
    std::uint64_t generation,transition;
};
std::optional<DeferredAdvance> deferredAdvance;
musxi::PlaybackQueue playbackQueue;
using QueueEntry = musxi::PlaybackQueue::EntryHandle;
ULONGLONG unplayableSkipAt=0;
int unplayableGeneration=-1;
std::string unplayableTrackId;
std::map<std::string,QueueEntry> unplayableTracks;
void cancelUnplayableSkip(){unplayableSkipAt=0;unplayableGeneration=-1;unplayableTrackId.clear();unplayableTracks.clear();}
musxi::PlaybackIntent playbackIntent;
struct PlaybackSelection {
    std::string requestedId;
    QueueEntry entry;
    int index() const {return playbackQueue.findEntry(entry);}
};
struct DispatchedPlayback {
    PlaybackSelection selection;
    int generation;
};
std::optional<DispatchedPlayback> dispatchedPlayback;
musxi::AccountState accountState;
// Read-only views for the legacy adapters. Only the owning modules mutate these values.
const auto& cloudCurrent=playbackQueue.selection();
const auto& cloudQueue=playbackQueue.rows();
const auto& libraryNextPlay=playbackIntent.pending();
const auto& libraryPlayTrackId=playbackIntent.target();
const auto& cloudAccounts=accountState.rows();
const auto& cloudConnected=accountState.connected();
int cloudGeneration=0,requestGeneration=0,searchPage=1,searchTotal=0;
ULONGLONG toastUntil=0,cloudNextPoll=0,cloudPollDeadline=0;
std::wstring toast,cloudStatus=L"登录后，把收藏带到这里。",cloudUser,cloudPlaylistName;
std::wstring cloudNowTitle,cloudNowArtist,cloudTempPath;
std::string cloudNowCover,libraryQr,libraryAvatar,searchQuery,cloudPlaylistId,cloudOperation;
std::string libraryOperationStatus="idle",libraryOperationError,libraryOperationKind;
bool libraryMenuRequested=false,libraryPlayPaused=false,searchMore=false;
int libraryPlayGeneration=-1;
// A synchronous command can issue a receipt while an audio operation is still pending.
std::uint64_t libraryReceiptSequence=0;
std::uint64_t libraryOperationId=0;
musxi::ApplicationChanges pendingChanges;
std::string libraryCommandReceipt() {
    pendingChanges.library=true;
    return std::to_string(++libraryReceiptSequence);
}
Json libraryMenu=Json::object();
Json libraryNextOpen=nullptr,libraryNextDiscoveryAction=nullptr;
Json libraryNowMenu=Json::object();
Json libraryQualities=Json::object();
std::string currentQuality;
std::string loginPlatform="kugou";
bool libraryQualityChange=false;
bool libraryPlatformChange=false;
enum class QueueResolution { Merge, PreserveEntry };
struct PlatformRollback {
    Json track=nullptr,menu=Json::object();
    std::wstring path;
    std::string quality;
    std::uint32_t position=0;
    int generation=-1;
    std::optional<PlaybackSelection> selection;
    QueueResolution policy=QueueResolution::Merge;
    bool restoring=false;
    std::string targetPlatform;
};
PlatformRollback platformRollback;
std::string playbackOrder="sequential";
enum class SleepTimerMode { Off, Countdown, EndOfTrack };
SleepTimerMode sleepTimerMode=SleepTimerMode::Off;
ULONGLONG sleepTimerDeadlineMs=0;
std::int64_t sleepTimerTargetEpochMs=0;
bool sleepTimerArmedOpened=false;
std::string sleepTimerTrackId;
std::optional<QueueEntry> sleepTimerEntry;
void clearSleepTimer() {
    sleepTimerMode=SleepTimerMode::Off;
    sleepTimerDeadlineMs=0;
    sleepTimerTargetEpochMs=0;
    sleepTimerArmedOpened=false;
    sleepTimerTrackId.clear();
    sleepTimerEntry.reset();
}
void bindSleepTimerTrack(const std::string& trackId) {
    sleepTimerArmedOpened=true;
    sleepTimerTrackId=trackId;
    sleepTimerEntry=playbackQueue.entryAt(cloudCurrent);
}
void onSleepTimerTrackChanged(const std::string& nextTrackId) {
    if(sleepTimerMode!=SleepTimerMode::EndOfTrack)return;
    if(sleepTimerArmedOpened) {
        clearSleepTimer();
        pendingChanges.library=true;
    } else if(!nextTrackId.empty())bindSleepTimerTrack(nextTrackId);
}
Json sleepTimerSnapshot() {
    if(sleepTimerMode==SleepTimerMode::Countdown) {
        const auto now=GetTickCount64();
        const auto remaining=sleepTimerDeadlineMs>now?sleepTimerDeadlineMs-now:0;
        return {{"mode","minutes"},{"remainingMs",remaining},{"targetEpochMs",sleepTimerTargetEpochMs}};
    }
    if(sleepTimerMode==SleepTimerMode::EndOfTrack) {
        return {{"mode","end_of_track"},{"remainingMs",0},{"targetEpochMs",0}};
    }
    return {{"mode","off"},{"remainingMs",0},{"targetEpochMs",0}};
}
Json currentPlaybackTrack=nullptr;
std::wstring retainedPlaybackCache;
ULONGLONG playbackSaveAt=0;
Json cloudPlaylists=Json::array(),cloudTracks=Json::array(),searchTracks=Json::array();
musxi::TrackRevision cloudTrackRevision;
void resetCloudPlaylist(std::string id={}) {
    cloudTrackRevision.reset();
    cloudPlaylistId=std::move(id);
    cloudTracks=Json::array();
    cloudPlaylistName.clear();
}
Json discoveryResponses=Json::object(), discoveryRows=Json::object();
std::string discoveryRequestKey,discoveryRequestToken;
musxi::PlaylistJob playlistJob;
bool startupPending=false,playlistsRefreshing=false,favoritesCountKnown=true,startupVipNotified=false;
int startupRevision=-1;
ULONGLONG startupPollAt=0;
Json recentTracks=Json::array();
std::uint64_t recentRecordedGeneration=0;
std::string recentLastPlayedId;
std::size_t cloudFavoritesCount=0;
struct CoverImage {std::string data;ULONGLONG retryAt=0;};
using CoverKey=std::pair<std::string,int>;
std::map<CoverKey,std::unique_ptr<CoverImage>> coverCache;
std::vector<CoverKey> wantedCovers;
std::map<CoverKey,ULONGLONG> webWantedCovers;
cloud::Bridge coverBridge,cloudBridge,pairingBridge;
std::future<Json> coverFuture,cloudFuture,pairingFuture;
ULONGLONG coverIdleAt=0;
musxi::LibraryJob libraryJob;
musxi::AudioJob audioJob;
bool cloudBusy(){return cloudFuture.valid();}
bool libraryBusy(){return libraryJob.active() || cloudBusy();}
bool cloudPlaybackMessage(){return cloudBusy() && audioJob.isMessage(cloudOperation);}
bool cloudAudioInFlight(){return audioJob.owns(cloudGeneration) || (cloudBusy() && cloudOperation=="audio");}
void stopAudioJobTimer() {
    if(applicationWindow)KillTimer(applicationWindow,PlaybackTick);
}
std::uint64_t preparationSessionRevision=0;
bool changesPlaybackSession(const std::string& op) {
    return op=="init" || op=="startup" || op=="logout" || op=="import_sessions";
}
void cloudConnectionLost() {
    ++preparationSessionRevision;
    cloudTrackRevision.reset();
    playlistJob.interrupt();libraryJob.reset();cloudBridge.stop();audioJob.disconnect();stopAudioJobTimer();
    cloudInitialized=false;accountState.setConnected(false);startupPending=playlistsRefreshing=false;
}
void notice(const std::wstring& value){toast=value;toastUntil=GetTickCount64()+6000;}
std::string utf8(const std::wstring& str){
    int n=WideCharToMultiByte(CP_UTF8,0,str.data(),(int)str.size(),nullptr,0,nullptr,nullptr);
    std::string out(n,'\0');WideCharToMultiByte(CP_UTF8,0,str.data(),(int)str.size(),out.data(),n,nullptr,nullptr);return out;
}
struct PairingState {
    std::string status="idle";
    std::string mode;
    Json platforms=Json::array();
    std::string qr,code,computerName,error;
    std::uint64_t expiresAt=0;
    Json results=Json::array();
};
PairingState pairingState;
std::string pairingOperation;
ULONGLONG pairingNextPoll=0;
Json pendingPairingImport=nullptr;
std::string pairingPlatformDisplayName(const std::string& p) {
    if(p=="netease")return "网易云音乐";
    if(p=="kugou")return "酷狗概念版";
    if(p=="qq")return "QQ 音乐";
    return p;
}
void stopPairingBridgeOnly() {
    pairingBridge.cancel();
    if(pairingFuture.valid()) {try{pairingFuture.get();}catch(...){}}
    pairingBridge.stop();
    pairingOperation.clear();
}
void pairStop() {
    stopPairingBridgeOnly();
    pairingState=PairingState{};
    pendingPairingImport=nullptr;
    pairingNextPoll=0;
}
void clearQr();
void pairStart(const std::string& mode,const Json& platforms) {
    pairStop();
    cloudPolling=false;
    cloudLoginAfterInit=false;
    clearQr();
    pairingState.status="starting";
    pairingState.mode=mode;
    pairingState.platforms=platforms;
    std::wstring error;
    if(!pairingBridge.start(error,L"lan-pairing-server.cjs")) {
        pairingState.status="failed";
        pairingState.error=error.empty()?"无法启动局域网配对服务":utf8(error);
        return;
    }
    pairingOperation="start";
    Json req={{"op","start"},{"mode",mode},{"platforms",platforms},{"profileDir",cloud::dataDir().u8string()}};
    pairingFuture=std::async(std::launch::async,[req=std::move(req)] {return pairingBridge.call(req,30000);});
}
void cloudRequest(Json request);
bool externalTrack(const std::string& id);
void requestMusicSource(Json request);
void cancelGapless();
#include "playback_settings.inc"
void enqueuePlayedTrack(const Json& track) { playbackQueue.enqueue(track); }
std::unique_ptr<musxi::IAudioBackend>& audioBackendStorage() {
    static std::unique_ptr<musxi::IAudioBackend> backend;
    if(!backend) {
        loadPlaybackSettings(cloud::dataDir()/L"playback-settings.json");
        backend=musxi::makeFfmpegAudioBackend();
        backend->setOutputDevicePreference(cloud::toWide(preferredOutputDevice));
        backend->setReplayGain(playbackReplayGain);
        backend->setEqualizer(playbackEqualizer);
        backend->setExclusiveMode(playbackExclusive);
    }
    return backend;
}
musxi::IAudioBackend& audioBackend() {return *audioBackendStorage();}
std::vector<std::wstring> retiredAudioCaches;
bool preparedCacheInUse(const std::wstring& path);
bool sameAudioPath(const std::wstring& left,const std::wstring& right) {
    if(right.empty())return false;
    return left==right || _wcsicmp(fs::path(left).lexically_normal().generic_wstring().c_str(),
        fs::path(right).lexically_normal().generic_wstring().c_str())==0;
}
void collectAudioCaches(bool shutdown=false,const std::wstring& incomingPath={}) {
    retiredAudioCaches.erase(std::remove_if(retiredAudioCaches.begin(),retiredAudioCaches.end(),[&](const std::wstring& path){
        if(sameAudioPath(path,platformRollback.path) || sameAudioPath(path,retainedPlaybackCache) ||
           (!shutdown && (sameAudioPath(path,cloudTempPath) || sameAudioPath(path,incomingPath))))return false;
        if(!shutdown && (preparedCacheInUse(path) || !audioBackend().sourceReleased(path)))return false;
        DeleteFileW((path+L".download").c_str());
        if(DeleteFileW(path.c_str()) || GetLastError()==ERROR_FILE_NOT_FOUND) {
            DeleteFileW((path+L".failed").c_str());return true;
        }
        return false;
    }),retiredAudioCaches.end());
}
std::string audioTrackId;
// The application thread alone moves a choice from PlaybackIntent through dispatch to output.
// A legacy merge can retire the original handle. Keep its identity separate from the surviving row.
struct AcceptedPlayback {
    PlaybackSelection selection;
    std::optional<QueueEntry> mergedEntry;
    std::uint64_t generation,transition;
    QueueResolution policy;
    const QueueEntry& entry() const {return mergedEntry?*mergedEntry:selection.entry;}
    int index() const {return playbackQueue.findEntry(entry());}
    bool matches(const musxi::AudioState& audio) const {
        return generation==audio.generation && transition==audio.transitionToken;
    }
};
std::optional<AcceptedPlayback> ordinaryOutput;
// A revoked source or discarded switch candidate can remain open if unload fails.
// Its cache stays owned until a successful replacement or unload.
bool blockedAudioOpen=false;
bool playbackOwnsAudio(const musxi::AudioState& audio) {
    return !blockedAudioOpen && libraryPlayGeneration==cloudGeneration && !audioTrackId.empty() && audioTrackId==libraryPlayTrackId &&
        (!ordinaryOutput || ordinaryOutput->matches(audio));
}
void commitPlaybackSelection(PlaybackSelection selection,const Json& actual,bool resolve,
                             QueueResolution policy=QueueResolution::Merge) {
    auto index=selection.index();
    std::optional<QueueEntry> merged;
    // Once the decoder accepts an output, a retired choice must stay unselected.
    if(index>=0 && resolve && policy==QueueResolution::Merge) {
        playbackQueue.resolve(selection.requestedId,actual);
        if(actual.at("id")!=selection.requestedId) {
            index=playbackQueue.find(actual.at("id").get_ref<const std::string&>());
            merged=playbackQueue.entryAt(index);
        }
    }
    if(index>=0 || !playbackQueue.detached())playbackQueue.select(index);
    const auto audio=audioBackend().snapshot();
    ordinaryOutput=AcceptedPlayback{std::move(selection),std::move(merged),audio.generation,audio.transitionToken,policy};
    if(sleepTimerMode==SleepTimerMode::EndOfTrack && !sleepTimerArmedOpened && !audioTrackId.empty())
        bindSleepTimerTrack(audioTrackId);
}
// An empty ID represents a retired choice. The actual source can belong to another row.
std::string playingQueueId() {
    if(!ordinaryOutput)return cloudCurrent>=0?audioTrackId:std::string{};
    const int index=ordinaryOutput->index();
    return index<0?std::string{}:cloudQueue[index].at("id").get<std::string>();
}
int pendingPlaybackIndex() {
    if(!libraryNextPlay.is_null()) {
        const auto& entry=playbackIntent.pendingEntry();
        return entry?playbackQueue.findEntry(*entry):-1;
    }
    if(dispatchedPlayback && dispatchedPlayback->generation==cloudGeneration)return dispatchedPlayback->selection.index();
    if(ordinaryOutput && playbackOwnsAudio(audioBackend().snapshot()))return ordinaryOutput->index();
    return libraryQualityChange || libraryPlayGeneration==cloudGeneration?cloudCurrent:-1;
}
void syncAudioView() {
    const auto state=audioBackend().snapshot();
    opened=state.opened;playing=state.playing;
}
musxi::PlayerResult playerResult(musxi::AudioResult result) {
    switch(result.error) {
    case musxi::AudioError::None:return {};
    case musxi::AudioError::NotReady:return {musxi::PlayerError::NotReady};
    case musxi::AudioError::InvalidArgument:return {musxi::PlayerError::InvalidArgument};
    default:return {musxi::PlayerError::BackendFailure};
    }
}
musxi::PlayerService& playerService();
musxi::PlayerResult setVolumeNative(int value) {
    auto result=audioBackend().setVolume(value);syncAudioView();
    if(!result) {notice(L"此音频暂不支持音量调节");return playerResult(result);}
    return {};
}
bool closeAudio(const std::wstring& incomingPath={}) {
    cancelGapless();
    const auto result=audioBackend().unload();syncAudioView();
    if(!result) {notice(L"无法释放音频，请重试");return false;}
    if(!libraryQualityChange && !libraryPlatformChange && incomingPath.empty() && sleepTimerArmedOpened)
        onSleepTimerTrackChanged({});
    audioTrackId.clear();ordinaryOutput.reset();blockedAudioOpen=false;
    if (!cloudTempPath.empty()) {retiredAudioCaches.push_back(cloudTempPath);cloudTempPath.clear();collectAudioCaches(false,incomingPath);}
    return true;
}
bool discardAudioOutput() {
    deferredAdvance.reset();
    if(closeAudio())return true;
    blockedAudioOpen=true;
    if(!audioBackend().pause())audioBackend().stop();
    syncAudioView();
    return false;
}
musxi::AudioResult loadAudioSource(const std::wstring& path,const std::string& trackId) {
    const auto generation=cloudGeneration;
    auto result=audioBackend().load(path);
    const bool paused=libraryPlayPaused && (platformRollback.restoring ||
        (libraryOperationStatus=="pending" && libraryOperationKind=="audio"));
    if(result && generation==cloudGeneration && !paused)result=audioBackend().play();
    if(generation!=cloudGeneration) {
        // A synchronous callback scheduled another choice. Do not give it this decoder.
        if(libraryPlayGeneration!=cloudGeneration && audioBackend().unload()) {
            audioTrackId.clear();ordinaryOutput.reset();
        }
        if(audioTrackId.empty() && cloudTempPath==path)
            retiredAudioCaches.push_back(std::exchange(cloudTempPath,{}));
        syncAudioView();
        return {musxi::AudioError::NotReady};
    }
    if(result) {
        audioTrackId=trackId;
        libraryPlayGeneration=generation;
        ordinaryOutput.reset();blockedAudioOpen=false;
    }
    else if(audioBackend().unload()) {audioTrackId.clear();ordinaryOutput.reset();blockedAudioOpen=false;}
    syncAudioView();return result;
}
musxi::AudioResult loadAndPlayAudio(const std::wstring& path,const std::string& trackId) {
    cancelGapless();
    return loadAudioSource(path,trackId);
}
void discardPlatformRollback() {
    if(!platformRollback.path.empty() && !sameAudioPath(platformRollback.path,cloudTempPath))
        retiredAudioCaches.push_back(platformRollback.path);
    platformRollback={};libraryPlatformChange=libraryQualityChange=false;
}
void retainUnchangedSource() {
    // A failed fetch or rejected unload left the old decoder in place.
    discardPlatformRollback();
    if(!audioTrackId.empty() && !blockedAudioOpen && audioBackend().snapshot().opened) {
        libraryPlayGeneration=cloudGeneration;
        playbackIntent.retarget(audioTrackId);
    }
}
bool sourceAuthorized(const std::string& id) {
    return cloudConnected && (cloudAccounts.empty() || accountState.platformConnected(std::string(musicPlatformOf(id))));
}
bool beginSourceSwitch(const std::string& id,const std::string& platform={}) {
    const auto generation=cloudGeneration;
    cancelGapless();
    const auto audio=audioBackend().snapshot();
    if(generation!=cloudGeneration || id!=audioTrackId || !audio.opened || blockedAudioOpen ||
       (ordinaryOutput && !ordinaryOutput->matches(audio)))return false;
    cancelUnplayableSkip();
    if(ordinaryOutput) {
        platformRollback.selection=ordinaryOutput->mergedEntry?PlaybackSelection{id,*ordinaryOutput->mergedEntry}:ordinaryOutput->selection;
    } else if(const auto entry=playbackQueue.entryAt(cloudCurrent)) {
        platformRollback.selection=PlaybackSelection{id,*entry};
    }
    platformRollback.targetPlatform=platform;
    ++cloudGeneration;playbackIntent.retarget(id);
    libraryPlayPaused=!audio.requestedPlaying;libraryQualityChange=true;libraryPlatformChange=!platform.empty();deferredAdvance.reset();
    return true;
}
void finishRestoration(bool restored) {
    discardPlatformRollback();
    if(!restored && !opened && !playbackQueue.detached())playbackQueue.select(-1);
    cloudStatus=restored?L"切换失败，已恢复原播放源":L"切换失败，原播放源也无法恢复，请重新播放";
    notice(cloudStatus);
    if(libraryOperationKind=="audio" && libraryOperationStatus!="cancelled") {
        libraryOperationStatus="failed";libraryOperationError=utf8(cloudStatus);
    }
}
void acceptSourceSwitch() {
    // Merge only once the decoder has accepted the candidate. A collision can retire two entries.
    if(platformRollback.selection && libraryPlatformChange)
        commitPlaybackSelection(*platformRollback.selection,currentPlaybackTrack,true,platformRollback.policy);
    if(sleepTimerMode==SleepTimerMode::EndOfTrack && sleepTimerArmedOpened)bindSleepTimerTrack(audioTrackId);
    discardPlatformRollback();
}
void restorePlatformSource() {
    if(platformRollback.generation!=cloudGeneration || platformRollback.restoring)return;
    const auto previous=platformRollback;
    platformRollback.restoring=true;
    const auto generation=cloudGeneration;
    if(!discardAudioOutput()) {
        if(generation==cloudGeneration)finishRestoration(false);
        return;
    }
    if(generation!=cloudGeneration)return;
    const auto id=previous.track.is_object()?previous.track.value("id",""):std::string{};
    std::error_code error;
    if(id.empty() || !sourceAuthorized(id) || !fs::is_regular_file(previous.path,error) ||
       fs::exists(previous.path+L".failed",error) || error || fs::exists(previous.path+L".download",error) || error) {
        finishRestoration(false);return;
    }
    cloudTempPath=previous.path;
    const bool loaded=bool(loadAudioSource(previous.path,id));
    if(generation!=cloudGeneration)return;
    if(!loaded || !audioBackend().seek(previous.position)) {
        if(generation==cloudGeneration)discardAudioOutput();
        if(generation==cloudGeneration)finishRestoration(false);
        return;
    }
    if(generation!=cloudGeneration)return;
    currentPlaybackTrack=previous.track;currentQuality=previous.quality;libraryNowMenu=previous.menu;libraryQualities=Json::object();
    cloudNowTitle=cloud::toWide(previous.track.value("name",""));cloudNowArtist=cloud::toWide(previous.track.value("artist",""));cloudNowCover=previous.track.value("cover","");
    if(previous.selection)commitPlaybackSelection(*previous.selection,previous.track,false,previous.policy);
    playbackIntent.retarget(id);
    const auto audio=audioBackend().snapshot();
    if(!audio.pending) {
        const bool restored=audio.opened && audio.phase!="failed";
        if(!restored)discardAudioOutput();
        if(generation==cloudGeneration)finishRestoration(restored);
    } else if(libraryOperationKind=="audio") {
        libraryOperationStatus="failed";libraryOperationError="切换失败，正在恢复原播放源";
    }
}
bool waitingForRevocationHandoff();
musxi::PlayerResult setPlaying(bool requested) {
    if(requested && blockedAudioOpen && !waitingForRevocationHandoff() && !(libraryOperationKind=="audio" && libraryOperationStatus=="pending"))return {musxi::PlayerError::NotReady};
    cancelUnplayableSkip();
    if(!requested)deferredAdvance.reset();
    libraryPlayPaused=!requested;
    if(requested && blockedAudioOpen)return {};
    const auto audio=audioBackend().snapshot();
    const bool retry=requested && audio.phase=="failed" && libraryOperationKind=="audio" &&
        !libraryQualityChange && playbackOwnsAudio(audio);
    if(retry && !cloudTempPath.empty() && (fs::exists(cloudTempPath+L".failed") || fs::exists(cloudTempPath+L".download"))) {
        const auto id=playingQueueId();
        if(id.empty())return {musxi::PlayerError::NotReady};
        const auto reply=musxi::applicationLibrary("library.play",Json{{"source","queue"},{"id",id}}.dump());
        return reply.code?musxi::PlayerResult{musxi::PlayerError::BackendFailure}:musxi::PlayerResult{};
    }
    auto result=requested?audioBackend().resume():audioBackend().pause();syncAudioView();
    if(result && retry){libraryOperationStatus="pending";libraryOperationError.clear();}
    if(!result && result.error!=musxi::AudioError::NotReady)notice(L"播放状态切换失败，请重新打开这首歌曲");
    return playerResult(result);
}
musxi::PlayerService& playerService();
int nextQueueIndex(int delta,int current=-2) {
    if(current==-2)current=cloudCurrent;
    const int size=static_cast<int>(cloudQueue.size());
    if(!size)return -1;
    if(playbackOrder=="random" && size>1) {
        static std::mt19937 random{std::random_device{}()};
        if(current<0 || current>=size)return std::uniform_int_distribution<int>(0,size-1)(random);
        const int choice=std::uniform_int_distribution<int>(0,size-2)(random);
        return choice>=current?choice+1:choice;
    }
    if(current<0 && playbackQueue.detached()) {
        const int previous=playbackQueue.cursor();
        return delta>0?(previous+1)%size:(previous+size)%size;
    }
    return current<0?(delta>0?0:size-1):(current+delta+size)%size;
}
int unplayableQueueIndex() {
    const auto failed=unplayableTracks.find(unplayableTrackId);
    return failed==unplayableTracks.end()?-1:playbackQueue.findEntry(failed->second);
}
int nextUnplayedQueueIndex() {
    const int base=unplayableQueueIndex(),size=static_cast<int>(cloudQueue.size());
    if(base<0 || playbackOrder=="repeat-one")return -1;
    std::vector<int> candidates;
    for(int step=1;step<=size;++step) {
        const int index=(base+step)%size;
        const auto failed=unplayableTracks.find(cloudQueue[index].at("id").get_ref<const std::string&>());
        if(failed!=unplayableTracks.end() && playbackQueue.findEntry(failed->second)==index)continue;
        if(playbackOrder!="random")return index;
        candidates.push_back(index);
    }
    if(candidates.empty())return -1;
    static std::mt19937 random{std::random_device{}()};
    return candidates[std::uniform_int_distribution<std::size_t>(0,candidates.size()-1)(random)];
}
void skip(int delta) {
    const auto result=musxi::applicationLibrary("library.skip",Json{{"delta",delta}}.dump());
    if(result.code!=0 && !cloudQueue.empty())notice(cloud::toWide(result.message));
}
bool playPreparedTrack(const QueueEntry& entry);
void failPlayback(const std::string& error) {
    if(libraryOperationKind=="audio" && libraryOperationStatus=="pending") {
        libraryOperationStatus="failed";libraryOperationError=error;cloudStatus=cloud::toWide(error);
    }
}
void schedulePlayback(Json next,bool resetFailures=true) {
    auto entry=playbackQueue.entryAt(playbackQueue.find(next.value("id","")));
    if(entry && playPreparedTrack(*entry)) {
        onSleepTimerTrackChanged(audioTrackId);
        return;
    }
    cancelGapless();
    discardPlatformRollback();
    const auto audio=audioBackend().snapshot();
    if(libraryOperationStatus=="pending" && libraryOperationKind=="audio" && audio.pending && playbackOwnsAudio(audio))closeAudio();
    if(!libraryQualityChange && !libraryPlatformChange) {
        onSleepTimerTrackChanged(next.value("id",""));
        // The cursor still points to the previous output until the request is accepted.
        if(sleepTimerArmedOpened)sleepTimerEntry=entry;
    }
    ++cloudGeneration;libraryOperationId=++libraryReceiptSequence;libraryOperationKind="audio";
    libraryPlayPaused=false;libraryOperationStatus="pending";libraryOperationError.clear();
    playbackIntent.schedule(std::move(next),std::move(entry));deferredAdvance.reset();
    if(resetFailures)cancelUnplayableSkip();
    if(applicationWindow)PostMessageW(applicationWindow,PlaybackWake,0,0);
}
bool scheduleFailedTrackSkip(const std::string& id,ULONGLONG delay) {
    if(libraryQualityChange || libraryPlatformChange || libraryPlayPaused || id.empty())return false;
    const auto entry=playbackQueue.entryAt(playbackQueue.find(id));
    if(!entry)return false;
    unplayableTrackId=id;unplayableTracks.insert_or_assign(id,*entry);
    unplayableGeneration=cloudGeneration;
    if(nextUnplayedQueueIndex()<0) {
        const bool exhausted=playbackOrder!="repeat-one" && unplayableQueueIndex()>=0;
        cancelUnplayableSkip();
        if(exhausted && audioBackend().snapshot().requestedPlaying){audioBackend().pause();syncAudioView();}
        return false;
    }
    unplayableSkipAt=GetTickCount64()+delay;
    if(libraryOperationStatus=="pending" && libraryOperationKind=="audio")libraryOperationStatus="cancelled";
    return true;
}
musxi::PlayerResult seekMilliseconds(std::uint32_t milliseconds);
musxi::PlayerResult seekOutput(std::uint32_t milliseconds) {
    const bool owns=ordinaryOutput && ordinaryOutput->matches(audioBackend().snapshot());
    auto result=audioBackend().seek(milliseconds);syncAudioView();
    if(result) {
        deferredAdvance.reset();
        if(owns && ordinaryOutput)ordinaryOutput->generation=audioBackend().snapshot().generation;
    }
    if(!result && result.error!=musxi::AudioError::NotReady)notice(L"此音频暂不支持跳转到该位置");
    return playerResult(result);
}
musxi::PlayerService& playerService() {
    static musxi::PlayerService service([] {
        const auto audio=audioBackend().snapshot();
        musxi::PlayerState state{audio.opened,audio.playing,audio.positionMs,audio.durationMs,audio.volumePercent,{}};
        if(audio.opened)state.trackId=audioTrackId;
        state.phase=audio.phase.empty()?(audio.opened?(audio.playing?"playing":"paused"):"empty"):audio.phase;
        state.error=audio.error;state.pending=audio.pending;
        state.requestedPlaying=audio.phase.empty()?audio.playing:audio.requestedPlaying;
        return state;
    },[](musxi::PlayerCommand cmd,std::uint32_t value)->musxi::PlayerResult {
        switch(cmd) {
        case musxi::PlayerCommand::Pause:return setPlaying(false);
        case musxi::PlayerCommand::Resume:return setPlaying(true);
        case musxi::PlayerCommand::Seek:return seekMilliseconds(value);
        case musxi::PlayerCommand::SetVolume:
            return setVolumeNative((int)value);
        case musxi::PlayerCommand::GetState:return {};
        }
        return {musxi::PlayerError::InvalidArgument};
    });
    return service;
}
void cancelLocalPreparation();
#include "local_music.inc"
#include "playback_history.inc"
#include "lyrics.inc"
#include "lyrics_match.inc"
bool matchesAudioRequest(const Json& data,const std::string& requestedId);
bool validAudioMetadata(const Json& data);
void retireAudioReply(const Json& result);
#include "gapless.inc"
void cancelLocalPreparation() {
    if(gapless.token && gapless.requestedId.rfind("local:",0)==0)cancelGapless();
}
void advancePlayback() {
    if(gaplessFallback())return;
    if(playbackOrder=="repeat-one" && opened && !cloudQueue.empty()) {
        const auto result=seekMilliseconds(0);
        if(!result || !audioBackend().resume())notice(L"单曲循环失败，请重新播放这首歌曲");
        syncAudioView();
    } else skip(1);
}
bool pauseForEndOfTrackTimer() {
    if(sleepTimerMode!=SleepTimerMode::EndOfTrack)return false;
    const bool matchesArmedTrack=!sleepTimerArmedOpened ||
        ((sleepTimerTrackId.empty() || sleepTimerTrackId==audioTrackId) &&
         (!sleepTimerEntry || playbackQueue.entryAt(cloudCurrent)==sleepTimerEntry));
    clearSleepTimer();
    pendingChanges.library=true;
    if(!matchesArmedTrack)return false;
    libraryPlayPaused=true;
    audioBackend().pause();
    syncAudioView();
    notice(L"本曲播放结束，已暂停播放");
    return true;
}
void pollAudio() {
    audioBackend().poll();syncAudioView();
    if(sleepTimerMode==SleepTimerMode::Countdown && GetTickCount64()>=sleepTimerDeadlineMs) {
        clearSleepTimer();
        pendingChanges.library=true;
        if(opened) {
            libraryPlayPaused=true;
            audioBackend().pause();
            syncAudioView();
            notice(L"定时关闭时间已到，已暂停播放");
        } else notice(L"定时关闭时间已到");
    }
    gaplessTick();
    collectAudioCaches();
    const auto audio=audioBackend().snapshot();
    if(!blockedAudioOpen && audio.opened && audio.playing && !audio.pending && audio.phase!="failed" && playbackOwnsAudio(audio) &&
       libraryNextPlay.is_null() && !cloudAudioInFlight() &&
       currentPlaybackTrack.is_object() && currentPlaybackTrack.value("id","")==audioTrackId) {
        cancelUnplayableSkip();
        if(recentRecordedGeneration!=cloudGeneration) {
            if(!libraryQualityChange || audioTrackId!=recentLastPlayedId) {
                auto track=currentPlaybackTrack;track["duration"]=audio.durationMs;recordRecentTrack(track);
            }
            recentLastPlayedId=audioTrackId;
            recentRecordedGeneration=cloudGeneration;
        }
    }
    if(platformRollback.generation==cloudGeneration && playbackOwnsAudio(audio) && !audio.pending) {
        if(platformRollback.restoring) {
            const bool restored=audio.opened && audio.phase!="failed" && sourceAuthorized(audioTrackId);
            const auto generation=cloudGeneration;
            if(!restored)discardAudioOutput();
            if(generation==cloudGeneration)finishRestoration(restored);
            return;
        }
        if(audio.phase=="failed" || !audio.opened || !sourceAuthorized(audioTrackId)) {restorePlatformSource();return;}
        acceptSourceSwitch();
    }
    if(libraryOperationStatus=="pending" && libraryOperationKind=="audio" && libraryNextPlay.is_null() && !cloudBusy() && !cloudAudioInFlight() &&
       playbackOwnsAudio(audio) && audio.opened && !audio.pending) {
        libraryOperationStatus=audio.phase=="failed"?"failed":"completed";
        libraryOperationError=audio.error;
        cloudStatus=audio.phase=="failed"?L"音频播放失败，请重试":audio.playing?L"正在播放 · "+cloudNowTitle:L"已暂停 · "+cloudNowTitle;
    }
    for(const auto& event:audioBackend().takeEvents()) {
        const auto eventAudio=audioBackend().snapshot();
        if(!eventAudio.opened || blockedAudioOpen || event.generation!=eventAudio.generation ||
           (ordinaryOutput && !ordinaryOutput->matches(eventAudio)))continue;
        if(event.kind==musxi::AudioEventKind::Ended) {
            if(eventAudio.phase!="ended" || !libraryNextPlay.is_null() || (cloudAudioInFlight() && !libraryQualityChange))continue;
            if(libraryPlayPaused)continue;
            if(pauseForEndOfTrackTimer())continue;
            if(!cloudQueue.empty() && cloudBusy())
                deferredAdvance=DeferredAdvance{cloudGeneration,eventAudio.generation,eventAudio.transitionToken};
            else advancePlayback();
        } else {
            if(eventAudio.phase!="failed" || (libraryOperationKind=="audio" && libraryOperationStatus=="pending" && !playbackOwnsAudio(eventAudio)))continue;
            if(eventAudio.error.rfind("WASAPI 独占模式：",0)==0) {
                cancelUnplayableSkip();notice(cloud::toWide(eventAudio.error));continue;
            }
            const bool skipFailed=eventAudio.requestedPlaying && playbackOwnsAudio(eventAudio) &&
                scheduleFailedTrackSkip(playingQueueId(),0);
            notice(skipFailed?L"该歌曲播放失败，正在尝试下一首":L"音频播放中断，请重新播放或选择其他歌曲");
        }
    }
    syncAudioView();
}
std::wstring cloudText(const Json& value, const char* key, const char* fallback = "") {
    auto found=value.find(key);
    return cloud::toWide(found!=value.end() && found->is_string()?found->get<std::string>():fallback);
}
bool imageDataUri(const std::string& data) {
    return data.size()<4*1024*1024 &&
        (data.rfind("data:image/png;base64,",0)==0 || data.rfind("data:image/jpeg;base64,",0)==0 ||
         data.rfind("data:image/webp;base64,",0)==0 || data.rfind("data:image/gif;base64,",0)==0);
}
void clearQr() {libraryQr.clear();}
void loadQr(const std::string& data) {libraryQr=imageDataUri(data)?data:"";}
void stopCovers() {
    coverBridge.cancel();if(coverFuture.valid()) {try {coverFuture.get();} catch(...) {}}
    coverBridge.stop();coverIdleAt=0;coverCache.clear();wantedCovers.clear();webWantedCovers.clear();cloudNowCover.clear();
}
void coverTick(ULONGLONG now=GetTickCount64()) {
    wantedCovers.clear();
    for(auto it=webWantedCovers.begin();it!=webWantedCovers.end();) {
        if(now>it->second) it=webWantedCovers.erase(it);
        else {if(std::find(wantedCovers.begin(),wantedCovers.end(),it->first)==wantedCovers.end()) wantedCovers.push_back(it->first);++it;}
    }
    if(coverFuture.valid()) {
        if(coverFuture.wait_for(std::chrono::milliseconds(0))!=std::future_status::ready) return;
        coverIdleAt=now+60000;
        try {
            auto result=coverFuture.get();
            if(result.value("fatal",false)) {coverBridge.cancel();coverIdleAt=0;}
            if(result.value("ok",false)) for(const auto& item:result.at("data").at("images")) {
                auto entry=std::make_unique<CoverImage>();entry->retryAt=now+60000;
                auto image=item.value("image","");if(imageDataUri(image))entry->data=std::move(image);
                coverCache[{item.value("url",""),result.at("data").value("size",1200)}]=std::move(entry);
            }
        } catch(...) {}
        while(coverCache.size()>256) {
            auto old=std::find_if(coverCache.begin(),coverCache.end(),[](const auto& pair) {
                return pair.first.first!=cloudNowCover && std::find(wantedCovers.begin(),wantedCovers.end(),pair.first)==wantedCovers.end();
            });
            if(old==coverCache.end()) break;
            coverCache.erase(old);
        }
    }
    if(coverBridge.exited()) {coverBridge.stop();coverIdleAt=0;}
    if(coverBridge.running() && coverIdleAt && now>=coverIdleAt) {
        coverIdleAt=0;
        coverBridge.cancel();
    }
    if(coverBridge.running() && !coverIdleAt)return;
    Json urls=Json::array();int size=0;
    for(const auto& url:wantedCovers) {
        if(size && url.second!=size)continue;
        auto found=coverCache.find(url);
        if(found==coverCache.end() || (found->second->data.empty() && now>=found->second->retryAt)) {
            auto& entry=coverCache[url];if(!entry) entry=std::make_unique<CoverImage>();entry->retryAt=now+60000;
            size=url.second;urls.push_back(url.first);if(urls.size()==8) break;
        }
    }
    if(urls.empty()) return;
    std::wstring error;if(!coverBridge.start(error)) return;
    coverFuture=std::async(std::launch::async,[urls=std::move(urls),size] {return coverBridge.call({{"op","covers"},{"urls",urls},{"size",size}});});
}
// Tests replace the service process; production leaves this empty.
std::function<Json(const Json&)> cloudRequestOverride;
musxi::PlaylistSnapshots playlistSnapshots;
std::map<std::string,Json> externalCollections;
struct ExternalRequest {
    std::string extensionId;
    bool revoked=false;
} externalRequest;
bool externalTrack(const std::string& id) {
    return hostHooks.musicSource && id.rfind("ext:",0)==0 && !musicPlatformOf(id).empty();
}
void requestMusicSource(Json request) {
    if(cloudBusy() || !hostHooks.musicSource)return;
    cloudOperation=request.at("op").get<std::string>();
    const auto id=request.at("id").get<std::string>();
    const auto platform=musxi::externalMusicPlatform(id);
    const auto call=hostHooks.musicSource;
    cloudFuture=std::async(std::launch::async,[call,params=request.dump(),wake=applicationWindow] {
        Json result;
        try {
            const auto reply=call(params);
            result=reply.code?Json{{"ok",false},{"error",reply.message}}:Json{{"ok",true},{"data",Json::parse(reply.json)}};
        } catch(...) {result={{"ok",false},{"error","外置音源请求失败"}};}
        if(wake)PostMessageW(wake,PlaybackWake,0,0);
        return result;
    });
    externalRequest={platform.empty()?id:std::string(platform.substr(4,platform.rfind(':')-4))};
    requestGeneration=cloudGeneration;
}
void cloudRequest(Json request) {
    if(cloudBusy()) return;
    auto requestOp=request.value("op","");
    if(!request.contains("profileDir"))request["profileDir"]=cloud::dataDir().u8string();
    if(requestOp=="startup" || requestOp=="init") {discoveryResponses.clear();discoveryRows.clear();}
    if(requestOp=="logout") {
        const auto platform=request.value("platform","");
        for(const auto* kind:{"songs","playlists"}) {
            discoveryResponses.erase(platform+":"+kind);discoveryRows.erase(platform+":"+kind);
        }
    }
    const bool sessionChange=changesPlaybackSession(requestOp);
    if(sessionChange || requestOp=="sync" || requestOp=="song_update") {
        playlistJob.interrupt();
    }
    if(sessionChange)++preparationSessionRevision;
    if(requestOp=="audio" || requestOp=="audio_start" || sessionChange)cancelGapless();
    if(requestOp=="audio") {
        audioJob.prepare(request,cloudGeneration);
        requestOp=request.at("op").get<std::string>();
    }
    if(libraryJob.supports(requestOp))libraryJob.prepare(request);
    if(cloudRequestOverride) {
        cloudOperation=request.value("op","");requestGeneration=cloudGeneration;
        std::promise<Json> reply;cloudFuture=reply.get_future();reply.set_value(cloudRequestOverride(request));return;
    }
    std::wstring error;
    if(!cloudBridge.start(error)) {
        const auto op=request.value("op","");
        if(op=="import_sessions") {pairingState.status="failed";pairingState.error=utf8(error);}
        if(op=="audio_prepare" || op=="audio_prepared" || op=="audio_cancel") {gapless.failed=true;return;}
        if(op=="audio_start" || op=="audio_result") {
            audioJob.finish();stopAudioJobTimer();
            if(libraryOperationKind=="audio" && libraryOperationStatus=="pending") {
                libraryOperationStatus="failed";libraryOperationError=utf8(error);
            }
        }
        if(op=="library_result") {
            libraryJob.reset();
            if(libraryOperationKind!="audio" && libraryOperationStatus=="pending") {
                libraryOperationStatus="failed";libraryOperationError=utf8(error);
            }
        }
        if(playlistJob.isMessage(op)) {
            playlistJob.fail();
            if(libraryOperationKind=="tracks" && libraryOperationStatus=="pending") {
                libraryOperationStatus="failed";libraryOperationError=utf8(error);
            }
        }
        cloudStatus=error;notice(error);return;
    }
    cloudOperation=request.value("op","");requestGeneration=cloudGeneration;
    const bool playbackMessage=requestOp=="library_result" || libraryJob.supports(requestOp) || audioJob.isMessage(requestOp);
    if(requestOp=="audio_start" && applicationWindow)SetTimer(applicationWindow,PlaybackTick,musxi::AudioJob::pollIntervalMs,nullptr);
    cloudFuture=std::async(std::launch::async,[request=std::move(request),wake=playbackMessage?applicationWindow:nullptr] {
        auto result=cloudBridge.call(request,120000,wake?5:30);
        if(wake)PostMessageW(wake,PlaybackWake,0,0);
        return result;
    });
}
void accountLogin();
bool hasCloudCredentials(const Json& session,const std::string& platform) {
    if(!session.is_object())return false;
    const Json* account=&session;
    if(session.contains("platform") && session["platform"]=="multi") {
        const auto accounts=session.find("accounts");
        if(accounts==session.end() || !accounts->is_object() || !accounts->contains(platform))return false;
        account=&accounts->at(platform);
    } else if(platform!="kugou")return false;
    if(!account->is_object())return false;
    if(platform=="qq")return account->contains("credential") && (*account)["credential"].is_object() && !(*account)["credential"].empty();
    const auto cookie=account->find("cookie");
    if(cookie==account->end())return false;
    if(platform=="netease")return cookie->is_string() && !cookie->get_ref<const std::string&>().empty();
    const auto present=[](const Json& value) {
        return (value.is_string() && !value.get_ref<const std::string&>().empty()) || (value.is_number() && value!=0);
    };
    return account->contains("platform") && (*account)["platform"]=="lite" && cookie->is_object() &&
        cookie->contains("token") && present((*cookie)["token"]) && cookie->contains("userid") && present((*cookie)["userid"]);
}
bool hasCloudCredentials(const Json& session) {
    return hasCloudCredentials(session,"kugou") || hasCloudCredentials(session,"netease") || hasCloudCredentials(session,"qq");
}
void cloudConnect(const Json& session) {
    if(cloudBusy()) return;
    cloudTrackRevision.reset();
    const bool connecting=hasCloudCredentials(session);
    if(connecting)cloudPlaylists=playlistSnapshots.load(cloud::dataDir()/L"online-playlists.json",session);
    else {playlistSnapshots.clear();cloudPlaylists=Json::array();}
    Json accounts=Json::array();
    const std::pair<const char*,const char*> platforms[]={{"kugou","酷狗概念版"},{"netease","网易云音乐"},{"qq","QQ 音乐"}};
    for(const auto& [platform,name]:platforms)
        accounts.push_back({{"platform",platform},{"name",name},{"connected",false},{"user",""},{"error",""},
            {"verifying",hasCloudCredentials(session,platform)},{"playlistsReady",false}});
    accountState.update(std::move(accounts),false);
    startupPending=playlistsRefreshing=connecting;favoritesCountKnown=!connecting;startupRevision=-1;startupPollAt=0;startupVipNotified=false;
    if(!connecting){cloudStatus=L"登录后，把收藏带到这里。";return;}
    cloudStatus=L"正在连接本机接口…";
    // Queue rows are supplied on demand. Keep startup IPC independent of queue length.
    auto tracks=Json::array();
    if(currentPlaybackTrack.is_object() && currentPlaybackTrack.value("id","").rfind("local:",0)!=0)tracks.push_back(playbackTrack(currentPlaybackTrack));
    for(const auto& row:recentTracks)if(row.value("id","").rfind("local:",0)!=0)tracks.push_back(playbackTrack(row));
    cloudRequest({{"op","startup"},{"profileDir",cloud::dataDir().u8string()},{"session",session},{"tracks",tracks},{"cachedPlaylists",cloudPlaylists}});
}
void cloudStop() {
    pairStop();
    startupPending=playlistsRefreshing=false;
    playlistJob.reset();
    cancelGapless();
    discardPlatformRollback();
    playbackIntent.cancelPending();
    dispatchedPlayback.reset();
    libraryNextOpen=nullptr;libraryNextDiscoveryAction=nullptr;
    if(libraryOperationStatus=="pending") libraryOperationStatus="cancelled";
    stopCovers();
    libraryJob.reset();cloudPolling=false;cloudBridge.cancel();
    if(cloudFuture.valid()) {
        try {
            auto result=cloudFuture.get();
            if(cloudOperation=="audio" && result.value("ok",false)) {
                auto path=cloudText(result.at("data"),"path");if(!path.empty())retiredAudioCaches.push_back(path);
            } else if((cloudOperation=="audio_prepared" || cloudOperation=="audio_result" ||
                (cloudOperation=="audio_prepare" && !externalRequest.extensionId.empty())) &&
                result.value("ok",false) && result.at("data").value("status","")=="ready") {
                const auto path=cloudText(result.at("data").at("data"),"path");if(!path.empty())retiredAudioCaches.push_back(path);
            }
        } catch(...) {}
    }
    cloudBridge.stop();collectStoppedPreparations();clearQr();libraryAvatar.clear();
    externalRequest={};
    audioJob.disconnect();stopAudioJobTimer();
    gaplessCancelled.clear();
}
void cloudSaveSnapshot(const Json& data) {
    if(!playlistJob.complete())return;
    try {
        auto file=cloud::dataDir()/L"kugou-library.json";auto temp=file;temp+=L".tmp";
        Json value={{"user",utf8(cloudUser)},{"playlists",cloudPlaylists},{"playlistId",cloudPlaylistId},{"tracks",cloudTracks},{"syncedAt",data.value("syncedAt","")}};
        std::ofstream stream(temp,std::ios::binary);stream<<value.dump(2);stream.close();
        if(!stream.fail()) MoveFileExW(temp.c_str(),file.c_str(),MOVEFILE_REPLACE_EXISTING);
    } catch(...) {notice(L"已同步，但暂时无法保存本机歌单快照");}
}
void dispatchPlayback() {
    auto [next,entry]=playbackIntent.take();
    const auto id=next.at("id").get<std::string>();
    if(!cloudConnected && !externalTrack(id)) {failPlayback("请先扫码登录");return;}
    discardPlatformRollback();
    libraryQualityChange=false;
    cloudStatus=L"正在获取歌曲并准备播放…";
    try {
        // Only an unqueued search/library choice may create a row. A concurrent add wins deduplication.
        if(!entry && next.contains("track")) {
            enqueuePlayedTrack(next.at("track"));
            entry=playbackQueue.entryAt(playbackQueue.find(id));
        }
        const auto index=entry?playbackQueue.findEntry(*entry):-1;
        if(index<0) {failPlayback("歌曲已不在当前列表中，请刷新后重试");return;}
        const Json* row=&cloudQueue[index];
        auto serviceIndex=index;
        if(next.contains("track")) {
            const auto& list=next.value("source","")=="search"?searchTracks:cloudTracks;
            const auto visible=std::find_if(list.begin(),list.end(),[&](const Json& item){return item.value("id","")==id;});
            if(visible!=list.end()) {row=&*visible;serviceIndex=static_cast<int>(visible-list.begin());}
            else row=&next.at("track");
        }
        dispatchedPlayback=DispatchedPlayback{{id,*entry},cloudGeneration};
        if(externalTrack(id))requestMusicSource({{"op","audio"},{"id",id},{"track",*row}});
        else {
            const auto dir=cloud::dataDir()/L"cloud-cache"/std::to_wstring(GetCurrentProcessId());
            cloudRequest({{"op","audio"},{"id",id},{"index",serviceIndex},{"track",playbackTrack(*row)},
                {"cacheDir",dir.u8string()},{"stream",true},{"sources",row->value("sources",Json::array())},{"defaultQuality",defaultAudioQuality}});
        }
        if(cloudBusy())return;
    } catch(...) {cloudStatus=L"无法发出本机播放请求";notice(cloudStatus);}
    if(audioJob.owns(cloudGeneration)) {audioJob.finish();stopAudioJobTimer();}
    dispatchedPlayback.reset();
    failPlayback(utf8(cloudStatus));
}
void retireAudioReply(const Json& result) {
    const auto data=result.find("data");
    if(data==result.end() || !data->is_object())return;
    const auto path=cloudText(*data,"path");
    if(!path.empty())retiredAudioCaches.push_back(path);
}
bool matchesAudioRequest(const Json& data,const std::string& requestedId) {
    if(!data.contains("track"))return false;
    const auto& track=data.at("track");
    const auto id=track.find("id");
    return id!=track.end() && id->is_string() && *id!="" &&
        (data.contains("requestedId")?data.at("requestedId"):*id)==requestedId;
}
bool validAudioMetadata(const Json& data) {
    const auto& track=data.at("track");
    return data.contains("path") && data.at("path").is_string() && data.at("path")!="" &&
        (!data.contains("quality") || data.at("quality").is_string()) &&
        (!track.contains("name") || track.at("name").is_string()) &&
        (!track.contains("artist") || track.at("artist").is_string()) &&
        (!track.contains("cover") || track.at("cover").is_string());
}
void applyAudioReply(const Json& data,std::optional<DispatchedPlayback> request,int generation,QueueResolution policy) {
    const auto& track=data.at("track");
    const auto id=track.at("id").get<std::string>();
    const auto requestedId=data.value("requestedId",std::string{});
    const auto path=cloudText(data,"path");
    const auto quality=data.value("quality","");
    const auto cover=track.value("cover","");
    const auto previousAudio=audioBackend().snapshot();
    const bool restorePosition=libraryQualityChange && (audioTrackId==id || audioTrackId==requestedId);
    const auto expired=[&] {
        if(generation==cloudGeneration && (!request || request->selection.index()>=0))return false;
        if(!path.empty())retiredAudioCaches.push_back(path);
        if(generation==cloudGeneration)cloudStatus=L"歌曲已不在当前列表中，请刷新后重试";
        return true;
    };
    if(expired())return;
    const bool changedOutput=ordinaryOutput && (!ordinaryOutput->matches(previousAudio) ||
        (platformRollback.selection && !(platformRollback.selection->entry==ordinaryOutput->entry())));
    const auto& target=platformRollback.targetPlatform;
    const bool wrongPlatform=!target.empty() && musicPlatformOf(id)!=target;
    if(libraryQualityChange && (!restorePosition || wrongPlatform || !sourceAuthorized(id) || blockedAudioOpen || changedOutput)) {
        retiredAudioCaches.push_back(path);
        failPlayback("切换目标已失效，请重新选择播放源");
        return;
    }
    if(restorePosition) {
        platformRollback={currentPlaybackTrack,libraryNowMenu,cloudTempPath,currentQuality,previousAudio.positionMs,
            generation,platformRollback.selection,policy};
    }
    if(!closeAudio(path)) {
        if(!path.empty())retiredAudioCaches.push_back(path);
        if(generation!=cloudGeneration)return;
        cloudStatus=L"无法释放上一首音频，请重试";notice(cloudStatus);
        return;
    }
    if(expired())return;
    if(!restorePosition)playbackQueue.select(-1);
    cloudTempPath=path;
    if(!loadAudioSource(path,id)) {
        if(generation!=cloudGeneration)return;
        if(restorePosition) {restorePlatformSource();return;}
        closeAudio();cloudStatus=L"Windows 无法播放该音频编码，请尝试其他歌曲";
        if(request && request->selection.index()>=0 && scheduleFailedTrackSkip(request->selection.requestedId,0))
            cloudStatus=L"该歌曲播放失败，正在尝试下一首";
        notice(cloudStatus);
        return;
    }
    localActive=false;localCurrent=-1;
    currentQuality=quality;
    if(libraryPlatformChange) {libraryNowMenu=Json::object();libraryQualities=Json::object();}
    const auto sources=restorePosition && currentPlaybackTrack.is_object()?currentPlaybackTrack.value("sources",Json::array()):Json::array();
    currentPlaybackTrack=track;
    if(!sources.empty() && !currentPlaybackTrack.contains("sources"))currentPlaybackTrack["sources"]=sources;
    cloudNowTitle=cloudText(track,"name");cloudNowArtist=cloudText(track,"artist");cloudNowCover=cover;
    if(generation!=cloudGeneration)return;
    if(restorePosition && !audioBackend().seek(previousAudio.positionMs))notice(L"已切换，但无法恢复播放位置");
    if(generation!=cloudGeneration)return;
    if(restorePosition) {
        if(platformRollback.selection)commitPlaybackSelection(*platformRollback.selection,track,false,policy);
    } else if(request)commitPlaybackSelection(std::move(request->selection),track,!requestedId.empty(),policy);
    else {
        if(!requestedId.empty())playbackQueue.resolve(requestedId,track);
        playbackQueue.select(playbackQueue.find(id));
    }
    playbackIntent.retarget(id);
    deferredAdvance.reset();unplayableSkipAt=0;
    if(restorePosition) {
        const auto audio=audioBackend().snapshot();
        if(!audio.pending && audio.opened && audio.phase!="failed" && sourceAuthorized(id))acceptSourceSwitch();
    }
    cloudStatus=(audioBackend().snapshot().pending?L"正在加载 · ":playing?L"正在播放 · ":L"已暂停 · ")+cloudNowTitle;
}
void cloudTick(QueueResolution policy=QueueResolution::Merge) {
    if(hostHooks.takeMusicSourceInvalidations)for(const auto& id:hostHooks.takeMusicSourceInvalidations()){
        pendingChanges.library=pendingChanges.extensions=true;
        const auto prefix="ext:"+id+":";
        const auto belongs=[&](const std::string& value){return value.rfind(prefix,0)==0;};
        const auto prune=[&](Json& rows){rows.erase(std::remove_if(rows.begin(),rows.end(),[&](const Json& row){
            return belongs(row.value("id",""));}),rows.end());};
        if(belongs(gapless.requestedId) || belongs(audioTrackId))cancelGapless();
        const bool revokedOutput=belongs(audioTrackId);
        for(auto& retired:gaplessRetired)if(belongs(retired.requestedId))retired.revoked=true;
        const bool queued=!libraryNextPlay.is_null() && belongs(libraryPlayTrackId);
        const bool inFlight=externalRequest.extensionId==id && !externalRequest.revoked;
        const bool currentAudio=inFlight && cloudOperation=="audio" && requestGeneration==cloudGeneration;
        const bool currentLibrary=inFlight && cloudOperation!="audio" && cloudOperation==libraryOperationKind;
        const bool pendingPlayback=libraryOperationStatus=="pending" && libraryOperationKind=="audio";
        const bool waitingForOutput=pendingPlayback && revokedOutput && playbackOwnsAudio(audioBackend().snapshot());
        auto* handoff=revokedOutput && !queued && !currentAudio?revocationHandoff():nullptr;
        if(inFlight)externalRequest.revoked=true;
        if(queued)playbackIntent.cancelPending();
        if(queued || currentAudio || waitingForOutput)++cloudGeneration;
        if(handoff)handoff->generation=cloudGeneration;
        if(libraryOperationStatus=="pending" && (currentLibrary || (pendingPlayback && (queued || currentAudio || waitingForOutput)))) {
            libraryOperationStatus="failed";
            libraryOperationError="外置音源已停用或版本已变更";
        }

        externalCollections.erase(id);
        prune(searchTracks);playbackQueue.removeMatching(belongs);
        if(belongs(unplayableTrackId))cancelUnplayableSkip();
        if(belongs(cloudPlaylistId)){resetCloudPlaylist();}
        if(belongs(libraryMenu.value("id","")))libraryMenu=Json::object();
        if(belongs(libraryNowMenu.value("id","")))libraryNowMenu=Json::object();
        if(belongs(lyricsTrackId))cancelLyrics();
        // removeMatching already adjusted the cursor, including a removed row's predecessor.
        if(revokedOutput && !handoff)discardAudioOutput();
    }
    if(cloudFuture.valid() && cloudFuture.wait_for(std::chrono::milliseconds(0))==std::future_status::ready) {
        const auto replyGeneration=requestGeneration;
        auto op=cloudOperation;const bool progressive=playlistJob.isMessage(op);
        if(progressive)op="tracks";
        Json result;bool applied=false;
        try {result=cloudFuture.get();} catch(...) {result={{"ok",false},{"error","本机接口请求失败"}};}
        const auto source=std::exchange(externalRequest,{});
        const bool external=!source.extensionId.empty();
        const bool revoked=source.revoked;
        if(!result.is_object() || !result.contains("ok") || !result["ok"].is_boolean() ||
           (result.contains("fatal") && !result["fatal"].is_boolean()))
            result={{"ok",false},{"error","接口数据格式不兼容，请重新同步"}};
        if(external)result["external"]=true;
        // Reject superseded batches before applying account, count or snapshot fields.
        if(progressive) {
            if(!libraryNextOpen.is_null())playlistJob.interrupt();
            if(!playlistJob.loading())op.clear();
            else if(result.value("ok",false)) {
                const auto batch=result.contains("data")?playlistJob.consume(result.at("data")):musxi::PlaylistJob::Result::Invalid;
                if(batch==musxi::PlaylistJob::Result::Stale)op.clear();
                else if(batch==musxi::PlaylistJob::Result::Invalid)
                    result={{"ok",false},{"error","歌单响应无效，请重新加载"}};
            }
        }
        const bool jobReply=op=="audio_start" || op=="audio_result";
        const bool retiredJob=jobReply && !audioJob.owns(replyGeneration);
        if(!external && !op.empty()) {
            if(!retiredJob && ((op!="audio" && !jobReply) || replyGeneration==cloudGeneration))
                audioJob.observeCapabilities(result);
            if(jobReply && result.contains("data")) {
                const auto& payload=result.at("data");
                if(payload.contains("status") && payload.at("status")=="ready" &&
                   (!payload.contains("token") || payload.at("token")!=std::to_string(replyGeneration)))
                    retireAudioReply(payload);
            }
            libraryJob.consume(op,result,GetTickCount64());
            if(audioJob.consume(op,result,replyGeneration))stopAudioJobTimer();
        } else if(external)pendingChanges.extensions=true;
        // Empty operations are pending job polls, not committed library results.
        if(!op.empty() || result.value("fatal",false))pendingChanges.library=true;
        std::optional<DispatchedPlayback> request;
        if(op=="audio" && dispatchedPlayback && dispatchedPlayback->generation==replyGeneration)
            request=std::exchange(dispatchedPlayback,std::nullopt);
        const bool staleAudio=op=="audio" && (revoked || retiredJob || replyGeneration!=cloudGeneration);
        const bool expired=request && !staleAudio && request->selection.index()<0;
        const auto& requestedId=request?request->selection.requestedId:libraryPlayTrackId;
        if(op=="audio" && !staleAudio && !expired && result.value("ok",false) &&
           (!result.contains("data") || !matchesAudioRequest(result.at("data"),requestedId))) {
            retireAudioReply(result);
            result={{"ok",false},{"error","播放响应与所选歌曲不匹配"}};
        }
        if(staleAudio || expired) {
            retireAudioReply(result);
            if(expired)failPlayback("歌曲已不在当前列表中，请刷新后重试");
            if(!external && result.value("fatal",false))cloudConnectionLost();
        } else if(op=="audio" && result.value("ok",false) && !validAudioMetadata(result.at("data"))) {
            retireAudioReply(result);
            failPlayback("接口数据格式不兼容，请重新同步");
        } else if(revoked) {
            if(op=="audio_prepare" && result.value("ok",false) && result.contains("data") && result["data"].is_object())
                retireAudioReply(result["data"]);
            // The application already cleared the revoked source's rows and status.
        } else if(op.empty() || op=="audio_job_cancel") {
            if(result.value("fatal",false))cloudConnectionLost();
        } else if(op=="discovery") {
            auto& response=discoveryResponses[discoveryRequestKey];
            response={{"token",discoveryRequestToken},{"status","failed"}};
            if(result.value("ok",false) && result.contains("data") && result["data"].is_object()) {
                const auto& data=result["data"];
                const auto status=data.contains("status") && data["status"].is_string()?data["status"].get<std::string>():"";
                if(status=="pending")response["status"]=status;
                else if(status=="completed" && data.contains("rows") && data["rows"].is_array()) {
                    discoveryRows[discoveryRequestKey]=data["rows"];response["status"]=status;
                }
            }
            if(result.value("fatal",false))cloudConnectionLost();
        }
        else if(op=="audio_prepare" || op=="audio_prepared" || op=="audio_cancel")gaplessCloudReply(op,result,external);
        else {
        const bool preservePlayback=libraryJob.supports(op) && libraryOperationKind=="audio";
        const auto playbackStatus=preservePlayback?cloudStatus:std::wstring{};
        if(!result.value("ok",false)) {
            if(op=="audio")retireAudioReply(result);
            if(progressive) {playlistJob.fail();}
            const bool platformChange=libraryPlatformChange;
            if(op=="audio")libraryPlatformChange=false;
            cloudStatus=cloudText(result,"error","请求失败");
            if(op=="import_sessions") {pairingState.status="failed";pairingState.error=utf8(cloudStatus);}
            // An unplayable queue song (rights, membership, removed) moves on after a
            // short notice instead of leaving playback stuck; one lap of the queue at most.
            if(op=="audio" && replyGeneration==cloudGeneration && !libraryQualityChange && !platformChange && !libraryPlayPaused && !cloudQueue.empty()) {
                if(scheduleFailedTrackSkip(requestedId,3000))cloudStatus+=L"，3 秒后播放下一首";
            }
            if(op!="avatar" && op!="vip_auto") {cloudPolling=false;notice(cloudStatus);}
            if(result.value("fatal",false)) {
                if(audioJob.owns(cloudGeneration) && libraryOperationKind=="audio" && libraryOperationStatus=="pending") {
                    libraryOperationStatus="failed";libraryOperationError=utf8(cloudStatus);
                }
                cloudConnectionLost();
            }
            else if(op=="startup" || op=="startup_state")startupPending=playlistsRefreshing=false;
            else if(op=="sync" && cloudConnected) cloudRequest({{"op","avatar"}});
            else if(op=="vip_auto" && cloudConnected) cloudRequest({{"op","sync"}});
        } else try {
            const auto& data=result.at("data");
            if(data.contains("favoritesCount") && data["favoritesCount"].is_number_unsigned())cloudFavoritesCount=data["favoritesCount"].get<std::size_t>();
            if(data.contains("favoritesCountKnown"))favoritesCountKnown=data.at("favoritesCountKnown").get<bool>();
            if(data.contains("playlistsRefreshing"))playlistsRefreshing=data.at("playlistsRefreshing").get<bool>();
            if(data.contains("accounts"))accountState.update(data["accounts"],data.value("connected",false));
            if(data.contains("verifiedAccounts") && !playlistSnapshots.save(cloud::dataDir()/L"online-playlists.json",data))notice(L"歌单已加载，但缓存暂时无法保存");
            bool sessionSaved=false;
            if(!progressive && (op!="startup_state" || data.contains("playlists")) && data.contains("session") && (data["session"].value("platform","")=="multi" || (data["session"].contains("cookie") && data["session"]["cookie"].contains("token")))) {
                sessionSaved=cloud::saveSession(data["session"]);
                if(!sessionSaved) notice(L"登录成功，但凭证未能加密保存，下次需要重新扫码");
            }
            if(op=="startup" || op=="startup_state") {
                cloudInitialized=true;startupPending=data.value("startupPending",false);playlistsRefreshing=data.value("playlistsRefreshing",false);startupRevision=data.value("startupRevision",-1);
                if(data.contains("playlists"))cloudPlaylists=data.at("playlists");
                cloudUser=cloudText(data.at("profile"),"name");
                if(data.contains("image")){const auto image=data.value("image","");libraryAvatar=imageDataUri(image)?image:"";}
                if(data.value("vipClaimed",false) && !startupVipNotified){startupVipNotified=true;notice(L"VIP 领取成功，今日概念版 VIP 已到账");}
                if(libraryOperationKind!="audio")cloudStatus=playlistsRefreshing?L"正在同步收藏歌单…":cloudConnected?L"歌单已就绪":L"暂时无法验证账号，缓存歌单仅供查看";
                if(cloudLoginAfterInit && !playlistsRefreshing){cloudLoginAfterInit=false;cloudRequest({{"op","qr"},{"platform",loginPlatform}});}
            } else if(op=="init") {
                cloudInitialized=true;accountState.setConnected(data.value("connected",false));
                if(cloudLoginAfterInit) {cloudUser=cloudText(data["profile"],"name");cloudRequest({{"op","qr"},{"platform",loginPlatform}});}
                else if(cloudConnected) {cloudUser=cloudText(data["profile"],"name");cloudStatus=L"正在检查概念版 VIP 权益…";cloudRequest({{"op","vip_auto"}});}
                else {
                    cloudStatus=data.value("verificationFailed",false)?L"暂时无法验证已有登录，请检查网络或重新扫码。":L"使用手机酷狗概念版扫码登录。";
                    if(cloudLoginAfterInit) cloudRequest({{"op","qr"},{"platform",loginPlatform}});
                }
                cloudLoginAfterInit=false;
            } else if(op=="logout") {
                playlistSnapshots.save(cloud::dataDir()/L"online-playlists.json",{{"verifiedAccounts",{{data.value("platform",""),""}}}});
                playlistJob.reset();
                cancelMatch();
                cancelLyrics();
                cloudPolling=false;clearQr();cloudPlaylists=data.at("playlists");
                cloudUser=cloudText(data["profile"],"name");
                const auto platform=data.value("platform","");
                const auto belongs=[&](const std::string& id) {return musicPlatformOf(id)==platform;};
                // The device may acknowledge a cancelled preparation after logout completes.
                for(auto& retired:gaplessRetired) {
                    if(belongs(retired.track.value("id","")))retired.revoked=true;
                }
                const bool revokeOutput=opened && belongs(audioTrackId);
                if(belongs(unplayableTrackId))cancelUnplayableSkip();
                if(revokeOutput) {
                    if(platformRollback.generation==cloudGeneration && !platformRollback.restoring &&
                       platformRollback.track.is_object() && !belongs(platformRollback.track.value("id",""))) {
                        restorePlatformSource();
                        if(opened && belongs(audioTrackId))discardAudioOutput();
                    } else {
                        discardPlatformRollback();discardAudioOutput();
                    }
                    if(audioTrackId.empty() || blockedAudioOpen)libraryNowMenu=Json::object();
                } else if(platformRollback.track.is_object() && belongs(platformRollback.track.value("id",""))) {
                    discardPlatformRollback();
                }
                if(cloudPlaylistId=="musxi:cloud-favorites" || belongs(cloudPlaylistId)) {resetCloudPlaylist();}
                playbackQueue.removeMatching(belongs);
                libraryMenu=Json::object();cloudStatus=L"已退出所选平台，其他账号保持登录。";
            } else if(op=="qr") {
                loadQr(data.value("image",""));cloudPolling=!libraryQr.empty();
                cloudNextPoll=GetTickCount64()+2000;cloudPollDeadline=GetTickCount64()+180000;
                cloudStatus=cloudPolling?L"请使用所选平台的手机应用扫描二维码。":L"二维码加载失败，请重新生成。";
            } else if(op=="poll") {
                auto state=data.value("status","");cloudNextPoll=GetTickCount64()+2000;
                if(state=="connected") {
                    cloudPolling=false;accountState.setConnected(true);clearQr();
                    resetCloudPlaylist();cloudUser=cloudText(data["profile"],"name");cloudConnect(data.contains("session")?data["session"]:cloud::readSession());
                } else if(state=="expired") {cloudPolling=false;clearQr();cloudStatus=L"二维码已过期，请点击扫码登录重新生成。";}
                else cloudStatus=state=="confirm"?L"已扫描，请在手机上确认登录。":L"等待扫码，请使用所选平台的手机应用。";
            } else if(op=="vip_auto") {
                if(data.value("outcome","")=="claimed" && data.value("notify",false)) notice(L"VIP 领取成功，今日概念版 VIP 已到账");
                cloudStatus=L"正在同步收藏歌单…";cloudRequest({{"op","sync"}});
            } else if(op=="import_sessions") {
                cloudInitialized=true;
                cloudPolling=false;clearQr();
                playlistJob.reset();
                cloudPlaylists=data.at("playlists");
                cloudUser=cloudText(data.at("profile"),"name");
                const auto results=data.at("results");
                for(const auto& row:results) {
                    for(auto& verified:pairingState.results) {
                        if(row.at("platform")==verified.at("platform")) verified=row;
                    }
                }
                std::wstring names;
                const auto imported=data.at("importedPlatforms");
                for(const auto& p:imported) {
                    if(!p.is_string())continue;
                    if(!names.empty())names+=L"、";
                    const auto platform=p.get<std::string>();
                    names+=cloud::toWide(pairingPlatformDisplayName(platform));
                    for(const auto* kind:{"songs","playlists"}) {
                        discoveryResponses.erase(platform+":"+kind);discoveryRows.erase(platform+":"+kind);
                    }
                }
                pairingState.status=names.empty() || !sessionSaved?"failed":"completed";
                if(names.empty()) pairingState.error="账号未能导入电脑，原登录已保留";
                else {
                    resetCloudPlaylist();
                    libraryMenu=Json::object();
                    if(!sessionSaved) pairingState.error="账号已登录，但凭证未能加密保存，下次需要重新扫码";
                }
                cloudStatus=pairingState.status=="failed"?cloud::toWide(pairingState.error):(L"已从手机登录"+names);
                notice(cloudStatus);
                if(!imported.empty())cloudRequest({{"op","sync"},{"platforms",imported},{"light",true}});
            } else if(op=="sync") {
                cloudPlaylists=data.at("playlists");
                if(playlistJob.incomplete() || startupRevision<0 || (!cloudPlaylistId.empty() && cloudPlaylistId!="musxi:cloud-favorites" &&
                    std::none_of(cloudPlaylists.begin(),cloudPlaylists.end(),[](const Json& row){return row.value("id","")==cloudPlaylistId;}))) {
                    resetCloudPlaylist();
                }
                playlistJob.reset();
                cloudStatus=L"已同步 "+std::to_wstring(cloudPlaylists.size())+L" 个歌单 · 点击歌单查看歌曲";
                cloudSaveSnapshot(data);cloudRequest({{"op","avatar"}});
            } else if(op=="avatar") {
                auto image=data.value("image","");libraryAvatar=imageDataUri(image)?image:"";
            } else if(op=="collections") {
                externalCollections[data.at("extensionId").get<std::string>()]=data.at("playlists");
            } else if(op=="search") {
                searchTracks=data.at("tracks");searchQuery=data.value("keywords","");searchPage=data.value("page",1);searchTotal=data.value("total",0);searchMore=data.value("hasMore",false);
            } else if(op=="tracks") {
                if(data.contains("playlists"))cloudPlaylists=data["playlists"];
                if(data.contains("tracks")) {
                    const auto id=data.at("playlist").value("id",std::string{});
                    const auto name=cloudText(data.at("playlist"),"name");
                    if(!data.at("tracks").is_array())throw std::runtime_error("Invalid playlist tracks");
                    if(id!=cloudPlaylistId)resetCloudPlaylist(id);
                    cloudTrackRevision.replace(cloudTracks,data.at("tracks"));
                    cloudPlaylistName=name;
                } else if(!progressive)throw std::runtime_error("Missing tracks");
                if(!progressive)playlistJob.reset();
                if(!libraryNextPlay.is_null() || libraryOperationKind!="audio") {
                    cloudStatus=playlistJob.incomplete()?L"歌单未完整加载，请重试":playlistJob.loading()?L"已显示 "+std::to_wstring(cloudTracks.size())+L" 首，正在更新歌单…":L"已加载 "+std::to_wstring(cloudTracks.size())+L" 首歌曲 · 双击播放";
                }
                if(!external && playlistJob.complete())cloudSaveSnapshot(data);
            } else if(op=="song_menu" || (external && (op=="favorite" || op=="add"))) {
                libraryMenu=data;libraryMenuRequested=false;
                if(data.value("sourceId",data.value("id",std::string{}))==audioTrackId) {libraryNowMenu=data;libraryNowMenu["id"]=audioTrackId;}
            } else if(op=="qualities") {
                libraryQualities=data;
            } else if(op=="song_update") {
                cloudPlaylists=data.at("playlists");
                if(cloudPlaylistId==data.at("playlist").value("id","")) {
                    cloudTrackRevision.replace(cloudTracks,data.at("tracks"));
                }
                cloudStatus=cloudText(data,"message");notice(cloudStatus);cloudSaveSnapshot(data);
                libraryMenu=Json::object();
                if(opened && currentPlaybackTrack.is_object() && audioTrackId.rfind("local:",0)!=0)
                    cloudRequest({{"op","song_menu"},{"id",audioTrackId},{"menuId",audioTrackId},{"track",currentPlaybackTrack}});
            } else if(op=="audio") {
                applyAudioReply(data,std::move(request),replyGeneration,policy);
            }
            if(data.contains("warnings"))for(const auto& warning:data["warnings"])if(warning.is_string())notice(cloudText(Json{{"warning",warning}},"warning"));
            applied=true;
        } catch(...) {if(op=="startup" || op=="startup_state")startupPending=playlistsRefreshing=false;if(progressive){playlistJob.fail();}cloudStatus=L"接口数据格式不兼容，请重新同步";if(op=="import_sessions"){pairingState.status="failed";pairingState.error=utf8(cloudStatus);}cloudPolling=false;notice(cloudStatus);}
        if(libraryOperationStatus=="pending" && op==libraryOperationKind &&
           (op!="audio" || replyGeneration==cloudGeneration)) {
            bool success=result.value("ok",false) && applied;
            bool audioPending=false;
            if(op=="audio") {
                const auto audio=audioBackend().snapshot();
                success=success && playbackOwnsAudio(audio);
                audioPending=success && (audio.pending || platformRollback.generation==cloudGeneration);
                success=success && audio.opened && (audio.playing || libraryPlayPaused) && audio.phase!="failed";
            }
            if(progressive)success=success && !playlistJob.incomplete();
            libraryOperationStatus=(audioPending || (progressive && playlistJob.loading()))?"pending":success?"completed":"failed";
            libraryOperationError=(success || audioPending)?"":utf8(cloudStatus);
        }
        if(preservePlayback && !result.value("fatal",false))cloudStatus=playbackStatus;
        if(op=="song_menu") libraryMenuRequested=false;
        }
        if(op=="audio" && replyGeneration==cloudGeneration && libraryQualityChange &&
           libraryOperationStatus=="failed" && !platformRollback.restoring)retainUnchangedSource();
    }
    if(!libraryNextPlay.is_null() && !cloudBusy())dispatchPlayback();
    // A pending job may survive several polls. Retire it before requesting another result.
    if(!cloudBusy() && audioJob.owns(cloudGeneration) && dispatchedPlayback &&
       dispatchedPlayback->generation==cloudGeneration && dispatchedPlayback->selection.index()<0) {
        ++cloudGeneration;
        failPlayback("歌曲已不在当前列表中，请刷新后重试");
    }
    if(!cloudBusy()) {
        if(auto cancel=audioJob.cancelSuperseded(cloudGeneration)) {
            dispatchedPlayback.reset();
            stopAudioJobTimer();
            cloudRequest(std::move(*cancel));
        }
    }
    // Direct selections go first. A due library poll gets a turn between audio polls.
    if(!cloudBusy() && libraryJob.due(GetTickCount64()))cloudRequest(libraryJob.poll());
    if(!cloudBusy()) {
        if(auto poll=audioJob.poll(GetTickCount64()))cloudRequest(std::move(*poll));
    }
    if(cloudPolling && !libraryBusy() && GetTickCount64()>=cloudNextPoll) {
        if(GetTickCount64()>cloudPollDeadline) {cloudPolling=false;clearQr();cloudStatus=L"二维码已过期，请重新生成。";}
        else cloudRequest({{"op","poll"}});
    }
    if(!libraryNextOpen.is_null() && !libraryBusy() && libraryNextPlay.is_null()) {
        auto next=std::move(libraryNextOpen);libraryNextOpen=nullptr;
        const auto reply=musxi::applicationLibrary("library.open",next.dump());
        if(reply.code) {
            if(libraryOperationKind=="tracks" && libraryOperationStatus=="pending") {
                libraryOperationStatus="failed";libraryOperationError=reply.message;
            }
            notice(cloud::toWide(reply.message));
        }
    }
    if(!libraryNextDiscoveryAction.is_null() && !libraryBusy() && libraryNextPlay.is_null() && libraryNextOpen.is_null()) {
        auto next=std::move(libraryNextDiscoveryAction);libraryNextDiscoveryAction=nullptr;
        const auto operation=next.value("op","");
        if(operation=="qr") {
            loginPlatform=next.value("platform","");
            accountLogin();
            if(cloudBusy() && libraryOperationKind=="qr")libraryOperationKind=cloudOperation;
        } else cloudRequest(std::move(next));
        if(!cloudBusy() && libraryOperationKind==operation) {
            libraryOperationStatus="failed";libraryOperationError=utf8(cloudStatus);
        }
    }
    if(!libraryBusy() && libraryNextPlay.is_null() && libraryNextOpen.is_null()) {
        if(auto poll=playlistJob.poll(GetTickCount64()))cloudRequest(std::move(*poll));
    }
    if(startupPending && !libraryBusy() && libraryNextPlay.is_null() && libraryNextOpen.is_null() && GetTickCount64()>=startupPollAt) {
        startupPollAt=GetTickCount64()+200;
        cloudRequest({{"op","startup_state"},{"revision",startupRevision}});
    }
    if(deferredAdvance && !cloudBusy() && !cloudAudioInFlight()) {
        const auto ended=*deferredAdvance;
        deferredAdvance.reset();
        const auto audio=audioBackend().snapshot();
        if(ended.intent==cloudGeneration && ended.generation==audio.generation && ended.transition==audio.transitionToken &&
           audio.opened && audio.phase=="ended" && !libraryPlayPaused && !blockedAudioOpen && libraryNextPlay.is_null()) {
            if(!pauseForEndOfTrackTimer())advancePlayback();
        }
    }
    if(unplayableSkipAt && unplayableGeneration!=cloudGeneration)cancelUnplayableSkip();
    if(unplayableSkipAt && GetTickCount64()>=unplayableSkipAt && !cloudBusy() && libraryNextPlay.is_null()) {
        unplayableSkipAt=0;
        const int index=nextUnplayedQueueIndex();
        if(index>=0 && cloudQueue[index].value("id","").rfind("local:",0)==0) {
            const auto id=cloudQueue[index].value("id","");
            const int localIndex=localCatalog.indexOf(id);
            if(localIndex>=0)playLocal(localIndex,false);
            else if(scheduleFailedTrackSkip(id,0))notice(L"本地歌曲不存在，正在尝试下一首");
        } else if(index>=0 && (cloudConnected || externalTrack(cloudQueue[index].value("id","")))) {
            schedulePlayback({{"source","queue"},{"id",cloudQueue[index].value("id","")}},false);
        } else cancelUnplayableSkip();
    }
    gaplessCloudTick();
    if(pairingFuture.valid() && pairingFuture.wait_for(std::chrono::milliseconds(0))==std::future_status::ready) {
        Json reply;
        pendingChanges.library=true;
        try {reply=pairingFuture.get();} catch(...) {reply={{"ok",false},{"error","配对服务连接已中断"}};}
        const auto op=pairingOperation;
        pairingOperation.clear();
        if(!reply.is_object() || !reply.value("ok",false) || !reply.contains("data") || !reply["data"].is_object()) {
            if(op=="start" || pairingState.status=="starting" || pairingState.status=="waiting" || pairingState.status=="verifying") {
                pairingState.status="failed";
                pairingState.qr.clear();
                pairingState.error=reply.is_object()?reply.value("error",std::string("配对失败，请重试")):std::string("配对失败，请重试");
            }
            stopPairingBridgeOnly();
        } else {
            const auto& data=reply["data"];
            const auto st=data.value("status",std::string("idle"));
            pairingState.status=st;
            if(data.contains("mode") && data["mode"].is_string())pairingState.mode=data["mode"];
            if(data.contains("platforms") && data["platforms"].is_array())pairingState.platforms=data["platforms"];
            if(data.contains("code") && data["code"].is_string())pairingState.code=data["code"];
            if(data.contains("computerName") && data["computerName"].is_string())pairingState.computerName=data["computerName"];
            if(data.contains("expiresAt") && data["expiresAt"].is_number_unsigned())pairingState.expiresAt=data["expiresAt"].get<std::uint64_t>();
            if(data.contains("results") && data["results"].is_array())pairingState.results=data["results"];
            if(data.contains("error") && data["error"].is_string())pairingState.error=data["error"];
            if(op=="start") {
                const auto qr=data.value("qr",std::string{});
                pairingState.qr=imageDataUri(qr)?qr:std::string{};
                if(pairingState.qr.empty()) {
                    pairingState.status="failed";
                    pairingState.error="配对二维码生成失败";
                    stopPairingBridgeOnly();
                } else {
                    pairingNextPoll=GetTickCount64()+500;
                }
            } else if(st=="waiting" || st=="verifying") {
                pairingNextPoll=GetTickCount64()+500;
            } else if(st=="completed") {
                pairingState.qr.clear();
                if(data.contains("verifiedSessions") && data["verifiedSessions"].is_object() && !data["verifiedSessions"].empty()) {
                    pendingPairingImport=data["verifiedSessions"];
                    pairingState.status="importing";
                } else {
                    pairingState.status="failed";
                    pairingState.error="没有可导入的账号，请重新扫码";
                }
                stopPairingBridgeOnly();
            } else {
                pairingState.qr.clear();
                stopPairingBridgeOnly();
            }
        }
    }
    if((pairingState.status=="waiting" || pairingState.status=="verifying") && !pairingFuture.valid() && pairingBridge.running() && GetTickCount64()>=pairingNextPoll) {
        pairingOperation="poll";
        pairingFuture=std::async(std::launch::async,[] {return pairingBridge.call({{"op","poll"}},15000);});
    }
    if(pendingPairingImport.is_object() && !pendingPairingImport.empty() && !libraryBusy()) {
        auto sessions=std::move(pendingPairingImport);
        pendingPairingImport=nullptr;
        Json request={{"op","import_sessions"},{"sessions",std::move(sessions)}};
        if(!cloudInitialized) {
            auto saved=cloud::readSession();
            if(hasCloudCredentials(saved)) {
                request["savedSession"]=std::move(saved);
                request["cachedPlaylists"]=cloudPlaylists;
            }
        }
        cloudRequest(std::move(request));
    }
}
void accountLogout() {
    cancelUnplayableSkip();
    libraryNowMenu=Json::object();
    libraryQualities=Json::object();currentQuality.clear();
    cloudStop();cloudInitialized=false;accountState.setConnected(false);deferredAdvance.reset();++cloudGeneration;
        if(!localActive && opened) {
            if(sleepTimerArmedOpened)onSleepTimerTrackChanged({});
            closeAudio();playbackQueue.select(-1);
        }
    searchTracks=Json::array();
    cloudPlaylists=Json::array();resetCloudPlaylist();playbackQueue.clear();cloudUser.clear();cloudFavoritesCount=0;
    discoveryResponses.clear();discoveryRows.clear();
    try {cloud::forgetSession();std::error_code ec;fs::remove(cloud::dataDir()/L"kugou-library.json",ec);fs::remove(cloud::dataDir()/L"online-playlists.json",ec);playlistSnapshots.clear();} catch(...) {}
    cloudStatus=L"已退出账号并清除本机登录信息。";
}
void accountLogin() {
    if(cloudBusy()) return;
    cloudPolling=false;clearQr();
    if(!cloudInitialized) {
        const auto session=cloud::readSession();
        if(hasCloudCredentials(session)) {cloudLoginAfterInit=true;cloudConnect(session);return;}
    }
    cloudStatus=L"正在生成登录二维码…";cloudRequest({{"op","qr"},{"platform",loginPlatform}});
}
void accountSync() {
    if(libraryBusy())return;
    if(!cloudConnected && startupRevision>=0) {cloudConnect(cloud::readSession());return;}
    cloudStatus=L"正在同步收藏歌单…";
    cloudRequest({{"op","sync"}});
}
} // namespace
namespace musxi {
ApplicationChanges takeApplicationChanges() {
    static std::uint64_t operation=0,queueRevision=0;
    static std::string status="idle",track;
    static bool importing=false;
    if(queueRevision!=playbackQueue.revision() || operation!=libraryOperationId ||
       status!=libraryOperationStatus || track!=audioTrackId || importing!=localImportPending) {
        queueRevision=playbackQueue.revision();
        operation=libraryOperationId;status=libraryOperationStatus;track=audioTrackId;importing=localImportPending;
        pendingChanges.library=true;
    }
    const auto changes=pendingChanges;
    pendingChanges={};
    return changes;
}
void prefetchLocalCatalog(const std::wstring& file,bool synchronous) {
    if(synchronous)loadLocalCatalog(fs::path(file));
    else beginLocalRead(fs::path(file));
}
void setHostHooks(HostHooks hooks){hostHooks=hooks;}
PlayerState applicationPlayerState(){return playerService().state();}
bool applicationHasQueuedTracks(){return !cloudQueue.empty();}
SystemMediaTrack applicationSystemMediaTrack(const std::string& trackId) {
    if(!opened || trackId!=audioTrackId)return {};
    const auto album=currentPlaybackTrack.is_object() && currentPlaybackTrack.value("id","")==trackId
        ?cloud::toWide(currentPlaybackTrack.value("album","")):std::wstring{};
    return {cloudNowTitle,cloudNowArtist,album,cloudNowCover};
}
std::string applicationSystemMediaCover(const std::string& url) {
    if(!opened || url.empty() || url!=cloudNowCover)return {};
    for(const auto size:{300,1200}) {
        const auto cached=coverCache.find({url,size});
        if(cached!=coverCache.end() && !cached->second->data.empty())return cached->second->data;
    }
    webWantedCovers[{url,300}]=GetTickCount64()+30000;
    return {};
}
PlayerResult applicationPlayerCommand(PlayerCommand command,std::uint32_t value){return playerService().invoke(command,value);}
void setApplicationPlayerEvents(PlayerService::Events sink){playerService().setEventSink(std::move(sink));}
#include "library_adapter.inc"
LibraryReply applicationUpdates(const std::string& command,const std::string& params) {
    if(!appUpdates)return {409,"updates_unavailable",{}};
    try {
        if(command=="updates.fixtureDiagnostics" && hostHooks.updateFixture) {
            const auto input=Json::parse(params);
            if(!input.is_object() || !input.empty())return {400,"invalid_params",{}};
            return {0,{},hostHooks.updateFixture->diagnostics().dump()};
        }
        const auto reply=appUpdates->command(command,Json::parse(params));
        if(!reply.code && command=="updates.install" && appUpdates->installRequested() && applicationWindow && !hostHooks.updateFixture)
            PostMessageW(applicationWindow,WM_CLOSE,0,0);
        return {reply.code,reply.reason,reply.state.dump()};
    }catch(const Json::exception&){return {400,"invalid_params",{}};}
    catch(...){return {500,"internal_error",{}};}
}
namespace {
LRESULT CALLBACK wndProc(HWND hwnd,UINT message,WPARAM wp,LPARAM lp){
    switch(message){
    case WM_CREATE: SetTimer(hwnd,Tick,50,nullptr);return 0;
    case PlaybackWake:
    case WM_TIMER: {
        musxi::ReentrancyGuard dispatch(timerDispatchActive);
        if(!dispatch || applicationClosing)return 0;
        DeferredApplicationClose deferredClose{hwnd};
        try {
            if(message==PlaybackWake || wp==PlaybackTick){cloudTick();return 0;}
            if(wp==HostTick){if(hostHooks.tick)hostHooks.tick();return 0;}
            if(appUpdates)appUpdates->tick();
            localTick();lyricsTick();matchTick();cloudTick();coverTick();pollAudio();playerService().publish();
            if(hostHooks.connectCloud && (historyStore::staging.ready() || GetTickCount64()>=playbackSaveAt)) {
                requestPlaybackSave(cloud::dataDir()/L"playback-history.json");playbackSaveAt=GetTickCount64()+5000;
            }
            if(!toast.empty() && GetTickCount64()>=toastUntil)toast.clear();
        } catch(const std::exception&) {
            // Win32 must never receive a C++ exception from a timer callback.
            // Keep the audio backend alive so a failed library/host task can be retried.
            notice(L"后台操作暂时失败，请重试");
            OutputDebugStringW(L"Musxi: background timer task failed.\n");
        }
        return 0;
    }
    case WM_CLOSE:
        // A CEF/COM nested pump must not tear down state still used by a timer.
        // Repost once after the outer callback returns, never inside that pump.
        if(timerDispatchActive){applicationClosePending=true;return 0;}
        if(hostHooks.canClose && !hostHooks.canClose())return 0;
        break;
    case ImportLocalFolder: chooseLocalFolder();return 0;
    case WM_DESTROY:
        applicationClosing=true;
        appUpdates.reset();
        if(hostHooks.connectCloud)savePlaybackHistory(cloud::dataDir()/L"playback-history.json",true);
        if(localRead.valid())localRead={};
        localScan.stop();removalReply={};retiredCatalog={};
        stopMatch();stopLyrics();applicationWindow=nullptr;
        KillTimer(hwnd,HostTick);KillTimer(hwnd,Tick);KillTimer(hwnd,PlaybackTick);
        if(hostHooks.stopMusicSources)hostHooks.stopMusicSources();
        cloudStop();closeAudio();
        audioBackendStorage().reset();collectAudioCaches(true);PostQuitMessage(0);return 0;
    }
    return DefWindowProcW(hwnd,message,wp,lp);
}
}
int runApplication(void* nativeInstance){
    applicationClosing=false;
    applicationClosePending=false;
    cloud::testProfile=hostHooks.testProfile;
    if(hostHooks.connectCloud && !hostHooks.testProfile && !cloud::migrateTestProfile())
        notice(L"测试版账号数据暂时无法迁入，请检查本机存储空间");
    (void)playerService();
    CoInitializeEx(nullptr,COINIT_APARTMENTTHREADED);
    auto instance=static_cast<HINSTANCE>(nativeInstance);
    WNDCLASSW wc{};wc.lpfnWndProc=wndProc;wc.hInstance=instance;wc.lpszClassName=L"MusxiApplicationHost";
    RegisterClassW(&wc);
    HWND hwnd=CreateWindowExW(0,wc.lpszClassName,L"Musxi Application",0,0,0,0,0,HWND_MESSAGE,nullptr,instance,nullptr);
    if(!hwnd){CoUninitialize();return 1;}
    applicationWindow=hwnd;
    if(hostHooks.updateFixture)appUpdates=hostHooks.updateFixture->createManager();
    else if(hostHooks.connectCloud)appUpdates=std::make_unique<updates::Manager>(updates::buildInfo(),cloud::dataDir(),true);
    else appUpdates=std::make_unique<updates::Manager>(updates::buildInfo(),fs::path{},false,
        [](const std::atomic_bool&){return updates::FetchResult{{},"network_disabled",0};},
        [](const std::string&){return false;});
    if(hostHooks.connectCloud && !hostHooks.updateFixture && updates::buildInfo().release)
        appUpdates->setDownloader(std::make_unique<updates::Downloader>(cloud::dataDir()/L"update-downloads"));
    const auto session=hostHooks.connectCloud?cloud::readSession():Json(nullptr);
    if(hostHooks.connectCloud) {
        beginLocalRead(cloud::dataDir()/L"local-music.json");
        restorePlaybackHistory(cloud::dataDir()/L"playback-history.json");playbackSaveAt=GetTickCount64()+5000;
        if(hasCloudCredentials(session))cloudPlaylists=playlistSnapshots.load(cloud::dataDir()/L"online-playlists.json",session);
    }
    if(!hostHooks.connectCloud && hostHooks.testProfile && !hostHooks.catalogSmokeHistory.empty())
        restorePlaybackHistory(fs::path(hostHooks.catalogSmokeHistory));
    if(hostHooks.ready)hostHooks.ready(hwnd);
    if(hostHooks.tick)SetTimer(hwnd,HostTick,10,nullptr);
    if(hostHooks.connectCloud)cloudConnect(session);
    // CEF's nested message pump can consume WM_QUIT during a timer callback.
    // Window destruction must also stop the outer application message loop.
    MSG msg{};while(!applicationClosing && GetMessageW(&msg,nullptr,0,0)>0){TranslateMessage(&msg);DispatchMessageW(&msg);}
    CoUninitialize();return applicationClosing?0:(int)msg.wParam;
}
}
