#include "ffmpeg_backend.hpp"
#include "wasapi_player.hpp"
#include "../cxx17_guard.hpp"
#include <algorithm>
#include <chrono>
#include <condition_variable>
#include <mutex>
#include <thread>

namespace musxi {
namespace {
class FfmpegBackend final:public IAudioBackend {
    struct Request {
        std::wstring path,device,nextPath;
        std::uint64_t nextToken=0,nextRevision=0;
        std::uint64_t revision=0,source=0,seek=0,intent=0;
        std::uint32_t position=0;
        bool play=false,exclusive=false;
        int volume=75;
    } desired_;
    mutable std::mutex mutex_;
    std::condition_variable wake_;
    bool exiting_=false;
    AudioState state_;
    AudioOutputInfo outputInfo_;
    EqualizerGains equalizer_{0,0,0};
    std::vector<AudioEvent> events_;
    std::wstring activePath_,inflightPath_,preferredDevice_,preparedPath_,inflightNextPath_;
    WasapiPlayer player_;
    std::thread worker_;
    void clearNext() {desired_.nextPath.clear();desired_.nextToken=0;++desired_.nextRevision;}
    void changed(bool cancel=false) {
        ++desired_.revision;state_.pending=true;state_.error.clear();
        state_.requestedPlaying=desired_.play;
        if(cancel)player_.requestDecodeCancel();
        wake_.notify_one();
    }
    void restartOutput() {
        if(desired_.path.empty())return;
        clearNext();
        if(state_.phase!="loading" && state_.phase!="seeking")desired_.position=state_.positionMs;
        ++desired_.source;++desired_.seek;++desired_.intent;
        state_.phase="seeking";events_.clear();changed(true);
    }
    void run() {
        std::uint64_t source=0,seek=0,preparedSeek=0,intent=0,revision=0,nextRevision=0;
        int volume=-1;
        for(;;) {
            Request request;
            {std::unique_lock<std::mutex> lock(mutex_);
                wake_.wait_for(lock,std::chrono::milliseconds(15),[&]{return exiting_ || revision!=desired_.revision;});
                if(exiting_)break;request=desired_;revision=request.revision;
                if(request.source!=source || request.seek!=preparedSeek)inflightPath_=request.path;
                // cancelNext can clear desired_ while this copy is still waiting to reach WASAPI.
                if(request.nextRevision!=nextRevision)inflightNextPath_=request.nextPath;}
            try {
                if(request.source!=source || request.seek!=preparedSeek) {
                    if(request.path.empty())player_.unload();else player_.load(request.path,request.device,request.exclusive);
                    {std::lock_guard<std::mutex> lock(mutex_);activePath_=request.path;inflightPath_.clear();}
                    source=request.source;preparedSeek=request.seek;seek=0;intent=0;
                }
                if(request.volume!=volume){player_.setVolume(request.volume);volume=request.volume;}
                auto output=player_.snapshot();
                if(!request.path.empty() && output.phase!=OutputPhase::Failed) {
                    if(request.seek!=seek && output.metadataReady) {
                        player_.seek(request.position);seek=request.seek;output=player_.snapshot();
                    }
                    // Do not briefly resume the old position while a new seek is waiting.
                    if(request.intent!=intent && (request.seek==seek || !request.play)) {
                        if(request.play)player_.play();else player_.pause();intent=request.intent;
                    }
                    output=player_.snapshot();
                }
                if(request.nextRevision!=nextRevision) {
                    if(request.nextToken && !request.path.empty()) {
                        try {player_.prepareNext(request.nextPath,request.nextToken);}
                        catch(...) {std::lock_guard<std::mutex> lock(mutex_);if(desired_.nextToken==request.nextToken)clearNext();}
                    } else player_.cancelNext();
                    nextRevision=request.nextRevision;output=player_.snapshot();
                }
                player_.takeEvents(); // Terminal state is observed below, never on a CEF thread.
                std::lock_guard<std::mutex> lock(mutex_);
                // Transfer references even when a newer command superseded the state publication.
                const bool crossed=output.transitionToken && output.transitionToken!=state_.transitionToken;
                if(crossed)activePath_=output.sourcePath;
                preparedPath_=request.nextPath;
                inflightNextPath_.clear();
                if(request.revision!=desired_.revision)continue;
                if(crossed) {
                    desired_.path=request.path=output.sourcePath;
                    if(output.transitionToken==desired_.nextToken)clearNext();
                }
                const auto previous=state_.phase;
                state_.opened=!request.path.empty();state_.playing=output.phase==OutputPhase::Playing;
                state_.positionMs=request.seek!=seek?request.position:
                    static_cast<std::uint32_t>(std::clamp<std::int64_t>(output.positionMs,0,UINT32_MAX));
                state_.durationMs=static_cast<std::uint32_t>(std::clamp<std::int64_t>(output.durationMs,0,UINT32_MAX));
                state_.volumePercent=output.volumePercent;state_.requestedPlaying=request.play;
                const bool failed=output.phase==OutputPhase::Failed;
                state_.pending=!failed && !request.path.empty() && (!output.metadataReady || request.seek!=seek || request.intent!=intent || output.phase==OutputPhase::Buffering);
                state_.phase=request.path.empty()?"empty":failed?"failed":state_.pending?(request.seek!=seek?"seeking":"buffering"):
                    output.phase==OutputPhase::Playing?"playing":output.phase==OutputPhase::Ended?"ended":"paused";
                state_.error=output.error;
                if(request.path.empty()) {
                    outputInfo_={};
                } else {
                    // A default PCM format or a completed track does not imply a live stream.
                    outputInfo_.sampleRate=output.capacityFrames?output.format.sampleRate:0;
                    outputInfo_.channels=output.capacityFrames?output.format.channels:0;
                    outputInfo_.outputDeviceId=output.outputDeviceId;
                    outputInfo_.exclusive=output.exclusive;
                    outputInfo_.underruns=output.underruns;
                }
                // Seek and device restarts reopen the decoder for the same adopted source.
                // Only an explicit load/unload resets its identity.
                if(crossed)state_.transitionToken=output.transitionToken;
                if(failed && previous!="failed")events_.push_back({AudioEventKind::Error,state_.generation,{AudioError::BackendFailure,static_cast<std::uint32_t>(output.errorCode)}});
                if(state_.phase=="ended" && previous!="ended")events_.push_back({AudioEventKind::Ended,state_.generation,{}});
            } catch(const std::exception& e) {
                bool released=false;
                try{if(player_.snapshot().phase!=OutputPhase::Failed)player_.unload();released=true;}catch(...){}
                std::lock_guard<std::mutex> lock(mutex_);
                // Mark the request handled; another explicit command may retry it.
                source=request.source;preparedSeek=seek=request.seek;intent=request.intent;
                if(released){activePath_.clear();inflightPath_.clear();preparedPath_.clear();inflightNextPath_.clear();}
                if(request.revision==desired_.revision) {
                    if(released)outputInfo_={};
                    state_.playing=false;state_.pending=false;state_.phase="failed";state_.error=e.what();
                    events_.push_back({AudioEventKind::Error,state_.generation,{AudioError::BackendFailure,0}});
                }
            }
        }
        try{player_.unload();}catch(...){} // WasapiPlayer destructor still releases all resources.
    }
public:
    FfmpegBackend():worker_([this]{run();}){}
    ~FfmpegBackend() override {
        {std::lock_guard<std::mutex> lock(mutex_);exiting_=true;player_.requestDecodeCancel();}
        wake_.notify_one();worker_.join();
    }
    AudioResult load(const std::wstring& path) override {
        if(path.empty())return {AudioError::InvalidArgument,0};
        std::lock_guard<std::mutex> lock(mutex_);clearNext();desired_.path=path;desired_.device=preferredDevice_;++desired_.source;desired_.seek=0;desired_.position=0;++desired_.intent;desired_.play=false;
        state_.transitionToken=0;
        state_.opened=true;state_.playing=false;state_.positionMs=state_.durationMs=0;++state_.generation;state_.phase="loading";events_.clear();changed(true);return {};
    }
    AudioResult play() override {return resume();}
    AudioResult setOutputDevicePreference(const std::wstring& id) override {
        std::lock_guard<std::mutex> lock(mutex_);
        preferredDevice_=id;
        if(desired_.device==id)return {};
        desired_.device=id;
        restartOutput();
        return {};
    }
    void setExclusiveMode(bool enabled) override {
        std::lock_guard<std::mutex> lock(mutex_);
        if(desired_.exclusive==enabled)return;
        desired_.exclusive=enabled;restartOutput();
    }
    AudioResult resume() override {
        std::lock_guard<std::mutex> lock(mutex_);if(desired_.path.empty())return {AudioError::NotReady,0};
        if(state_.phase=="failed"){++desired_.source;state_.phase="loading";}
        desired_.play=true;++desired_.intent;changed();return {};
    }
    AudioResult pause() override {
        std::lock_guard<std::mutex> lock(mutex_);if(desired_.path.empty())return {AudioError::NotReady,0};
        desired_.play=false;++desired_.intent;changed();return {};
    }
    AudioResult seek(std::uint32_t position) override {
        std::lock_guard<std::mutex> lock(mutex_);if(desired_.path.empty())return {AudioError::NotReady,0};
        clearNext();desired_.position=position;++desired_.seek;++desired_.intent;++state_.generation;events_.clear();state_.phase="seeking";changed(true);return {};
    }
    AudioResult stop() override {
        std::lock_guard<std::mutex> lock(mutex_);if(desired_.path.empty())return {AudioError::NotReady,0};
        clearNext();desired_.play=false;desired_.position=0;++desired_.seek;++desired_.intent;++state_.generation;events_.clear();state_.phase="seeking";changed(true);return {};
    }
    AudioResult setVolume(int value) override {
        if(value<0 || value>100)return {AudioError::InvalidArgument,0};
        std::lock_guard<std::mutex> lock(mutex_);desired_.volume=value;changed();return {};
    }
    void setReplayGain(bool enabled) override {player_.setReplayGain(enabled);}
    void setEqualizer(EqualizerGains gains) override {
        for(auto& db:gains)db=std::clamp(db,-12,12);
        {std::lock_guard<std::mutex> lock(mutex_);equalizer_=gains;}
        player_.setEqualizer(gains);
    }
    AudioOutputInfo outputInfo() const override {std::lock_guard<std::mutex> lock(mutex_);return outputInfo_;}
    AudioResult unload() override {
        std::lock_guard<std::mutex> lock(mutex_);clearNext();desired_.path.clear();++desired_.source;++desired_.intent;desired_.seek=0;desired_.play=false;
        state_.transitionToken=0;
        state_.opened=state_.playing=false;state_.positionMs=state_.durationMs=0;++state_.generation;state_.phase="empty";events_.clear();changed(true);return {};
    }
    AudioState snapshot() const override {std::lock_guard<std::mutex> lock(mutex_);return state_;}
    AudioResult prepareNext(const std::wstring& path,std::uint64_t token) override {
        if(path.empty() || !token)return {AudioError::InvalidArgument,0};
        std::lock_guard<std::mutex> lock(mutex_);if(desired_.path.empty())return {AudioError::NotReady,0};
        desired_.nextPath=path;desired_.nextToken=token;++desired_.nextRevision;++desired_.revision;wake_.notify_one();return {};
    }
    AudioResult cancelNext() override {
        std::lock_guard<std::mutex> lock(mutex_);clearNext();++desired_.revision;wake_.notify_one();return {};
    }
    void poll() override {}
    std::vector<AudioEvent> takeEvents() override {std::lock_guard<std::mutex> lock(mutex_);std::vector<AudioEvent> result;result.swap(events_);return result;}
    bool sourceReleased(const std::wstring& path) const override {
        std::lock_guard<std::mutex> lock(mutex_);
        return desired_.path!=path && activePath_!=path && inflightPath_!=path &&
            desired_.nextPath!=path && preparedPath_!=path && inflightNextPath_!=path;
    }
};
}
std::unique_ptr<IAudioBackend> makeFfmpegAudioBackend(){return std::make_unique<FfmpegBackend>();}
}
