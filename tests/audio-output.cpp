#include "../src/audio/wasapi_player.hpp"
#include "../src/audio/ffmpeg_backend.hpp"
#include <chrono>
#include <algorithm>
#include <atomic>
#include <cstring>
#include <filesystem>
#include <iostream>
#include <thread>
#include <vector>
using namespace std::chrono_literals;
using musxi::OutputPhase;
void require(bool value,const char* text){if(!value)throw std::runtime_error(text);}
template<class F> musxi::OutputSnapshot waitFor(musxi::WasapiPlayer& player,F condition) {
    const auto deadline=std::chrono::steady_clock::now()+8s;
    do {
        const auto state=player.snapshot();
        if(state.phase==OutputPhase::Failed)throw std::runtime_error(state.error+" code="+std::to_string(state.errorCode));
        require(state.bufferedFrames<=state.capacityFrames,"PCM capacity exceeded");
        if(condition(state))return state;
        std::this_thread::sleep_for(10ms);
    }while(std::chrono::steady_clock::now()<deadline);
    throw std::runtime_error("Output test timed out");
}
void measureMutedOnset(const std::filesystem::path& folder) {
    using Clock=std::chrono::steady_clock;
    std::vector<double> pcm,playing;
    for(int trial=0;trial<5;++trial) {
        std::atomic<std::int64_t> first{-1};
        Clock::time_point requested;
        musxi::WasapiPlayer player([&](const float*,std::size_t) {
            const auto elapsed=std::chrono::duration_cast<std::chrono::microseconds>(Clock::now()-requested).count();
            std::int64_t unset=-1;
            first.compare_exchange_strong(unset,elapsed);
        });
        player.setVolume(0);
        requested=Clock::now();
        player.load((folder/"source.flac").wstring());player.play();
        waitFor(player,[](auto state){return state.phase==OutputPhase::Playing;});
        playing.push_back(std::chrono::duration<double,std::milli>(Clock::now()-requested).count());
        require(first>=0,"The endpoint started without a PCM submission");
        pcm.push_back(first.load()/1000.);
        player.unload();
    }
    std::sort(pcm.begin(),pcm.end());std::sort(playing.begin(),playing.end());
    std::cout<<"Muted local FLAC, 5 trials: first PCM at render buffer median "<<pcm[2]<<" ms; "
        <<"WASAPI playing observed median "<<playing[2]<<" ms (10 ms observation interval)\n";
}
void checkExclusive(const std::filesystem::path& folder,const std::wstring& deviceName) {
    std::wstring deviceId;
    if(!deviceName.empty()) {
        const auto devices=musxi::audioOutputDevices();
        const auto target=std::find_if(devices.begin(),devices.end(),[&](const auto& row){return row.name.find(deviceName)!=std::wstring::npos;});
        require(target!=devices.end(),"Requested endpoint was not found");
        deviceId=target->id;
        std::wcout<<L"Exclusive test endpoint: "<<target->name<<L'\n';
    }
    std::atomic_bool audible=false;
    musxi::WasapiPlayer player([&](const float* samples,std::size_t count) {
        if(std::any_of(samples,samples+count,[](float sample){return sample!=0.f;}))audible=true;
    });
    const auto first=(folder/"source.wav").wstring(),second=(folder/"gapless.wav").wstring();
    player.setVolume(0);
    player.load((folder/"source.dsf").wstring(),deviceId,true);player.play();
    const auto dsd=waitFor(player,[](auto s){return s.positionMs>=150;});
    require(dsd.format.sampleRate>0 && dsd.format.sampleRate<=192000,"Exclusive DSF output requires a supported PCM rate");
    std::cout<<"PASS DSD512 exclusive PCM at "<<dsd.format.sampleRate<<" Hz\n";
    player.unload();
    player.load(first,deviceId,true);player.play();
    const auto initial=waitFor(player,[](auto s){return s.positionMs>=150;});
    require(initial.format.sampleRate==44100 && !audible,"Exclusive output resampled or ignored mute");
    musxi::WasapiPlayer competing;
    competing.load(first,initial.outputDeviceId,true);
    const auto deadline=std::chrono::steady_clock::now()+3s;
    while(competing.snapshot().phase!=OutputPhase::Failed && std::chrono::steady_clock::now()<deadline)std::this_thread::sleep_for(10ms);
    require(competing.snapshot().phase==OutputPhase::Failed && !competing.snapshot().error.empty(),"Busy exclusive device was silently shared");
    player.pause();player.seek(400);player.setVolume(5);
    player.prepareNext(first,21);player.play();
    const auto transitioned=waitFor(player,[](auto s){return s.transitionToken==21;});
    require(transitioned.underruns==0 && audible,"Same-rate exclusive transition or software volume failed");
    player.seek(2900);player.prepareNext(second,22);
    const auto ended=waitFor(player,[](auto s){return s.phase==OutputPhase::Ended;});
    require(ended.transitionToken!=22 && ended.format.sampleRate==44100,"Different-rate next source was converted to the old rate");
    competing.load(second,initial.outputDeviceId,true);competing.setVolume(5);competing.play();
    const auto switched=waitFor(competing,[](auto s){return s.phase==OutputPhase::Ended;});
    require(switched.format.sampleRate==48000,"Exclusive output did not negotiate 48 kHz after release");
    player.load(first,L"missing-output-device",true);
    const auto missingDeadline=std::chrono::steady_clock::now()+2s;
    while(player.snapshot().phase!=OutputPhase::Failed && std::chrono::steady_clock::now()<missingDeadline)std::this_thread::sleep_for(10ms);
    require(player.snapshot().phase==OutputPhase::Failed,"Missing exclusive device silently used default");
    player.load(first,L"",false);player.play();waitFor(player,[](auto s){return s.positionMs>=50;});player.unload();
    auto backend=musxi::makeFfmpegAudioBackend();
    backend->setOutputDevicePreference(initial.outputDeviceId);backend->setVolume(0);backend->load(first);backend->play();
    const auto waitBackend=[&](auto predicate) {
        const auto until=std::chrono::steady_clock::now()+4s;
        do {
            const auto state=backend->snapshot();require(state.phase!="failed",state.error.c_str());
            if(predicate(state))return;
            std::this_thread::sleep_for(10ms);
        }while(std::chrono::steady_clock::now()<until);
        throw std::runtime_error("Output mode switch timed out");
    };
    waitBackend([](auto state){return state.playing && state.positionMs>=400;});
    backend->setExclusiveMode(true);
    waitBackend([](auto state){return state.playing && state.positionMs>=450;});
    backend->pause();waitBackend([](auto state){return !state.pending && state.phase=="paused";});
    const auto paused=backend->snapshot().positionMs;
    backend->setExclusiveMode(false);
    waitBackend([&](auto state){return !state.pending && state.phase=="paused" &&
        std::abs(static_cast<std::int64_t>(state.positionMs)-paused)<=1;});
    backend->unload();
    std::cout<<"PASS WASAPI exclusive 44.1/48 kHz, mute, pause, seek, transitions, busy endpoint and explicit return to Shared\n";
}
int main(int argc,char** argv) {
    try {
        require(argc==2 || (argc==3 && std::strcmp(argv[2],"--onset")==0) ||
            ((argc==3 || argc==4) && std::strcmp(argv[2],"--exclusive")==0),
            "Usage: audio-output <audio-fixtures directory> [--onset | --exclusive [device-name-substring]]");
        const std::filesystem::path folder=argv[1];
        if(argc==3 && std::strcmp(argv[2],"--onset")==0){measureMutedOnset(folder);return 0;}
        if(argc>=3){checkExclusive(folder,argc==4?std::filesystem::u8path(argv[3]).wstring():L"");return 0;}
        musxi::WasapiPlayer player;player.setVolume(10);
        player.load((folder/"source.wav").wstring());
        const auto initial=waitFor(player,[](auto s){return s.durationMs>0 && s.bufferedFrames==s.capacityFrames;});
        require(initial.positionMs==0 && initial.phase==OutputPhase::Ready,"load autoplayed");
        const auto devices=musxi::audioOutputDevices();
        require(std::any_of(devices.begin(),devices.end(),[&](const auto& device){return device.id==initial.outputDeviceId && !device.name.empty();}),"default endpoint missing from enumeration");
        std::cout<<"Device: "<<initial.format.sampleRate<<" Hz, "<<initial.format.channels<<" channels\n";
        player.play();waitFor(player,[](auto s){return s.positionMs>=180;});
        player.pause();const auto paused=player.snapshot().positionMs;
        std::this_thread::sleep_for(120ms);
        require(player.snapshot().positionMs==paused,"pause clock moved");
        player.seek(900);require(player.snapshot().phase==OutputPhase::Paused,"seek lost pause state");
        player.play();waitFor(player,[](auto s){return s.positionMs>=1050;});
        player.setVolume(0);require(player.snapshot().volumePercent==0,"mute state");
        player.setVolume(10);
        player.stop();require(player.snapshot().positionMs==0 && player.snapshot().phase==OutputPhase::Ready,"stop did not rewind/retain");
        player.play();waitFor(player,[](auto s){return s.positionMs>=100;});
        player.seek(2850);waitFor(player,[](auto s){return s.phase==OutputPhase::Ended;});
        auto events=player.takeEvents();require(events.size()==1 && events[0].ended,"terminal event missing or duplicated");
        std::this_thread::sleep_for(100ms);require(player.takeEvents().empty(),"repeated ended event");
        player.play();waitFor(player,[](auto s){return s.phase==OutputPhase::Playing && s.positionMs<1000;});
        // Repeat resets while PCM is full: cancellation must wake producer waits.
        for(int n=0;n<8;++n){player.stop();player.play();}
        player.unload();require(player.snapshot().phase==OutputPhase::Empty && player.takeEvents().empty(),"unload/stale event");
        player.load((folder/"source.wav").wstring(),initial.outputDeviceId);
        require(waitFor(player,[](auto s){return s.metadataReady;}).outputDeviceId==initial.outputDeviceId,"explicit output device ignored");
        player.unload();
        player.load((folder/"source.wav").wstring(),L"missing-output-device");
        require(waitFor(player,[](auto s){return s.metadataReady;}).outputDeviceId==initial.outputDeviceId,"missing device did not fall back to default");
        player.unload();
        for(const auto ext:{"mp3","flac","m4a","aac","ogg","opus","wma","dsf"}) {
            player.load((folder/(std::string("source.")+ext)).wstring());
            waitFor(player,[](auto s){return s.durationMs>0;});
            player.seek(2800);player.play();
            waitFor(player,[](auto s){return s.phase==OutputPhase::Ended;});
            events=player.takeEvents();require(events.size()==1 && events[0].ended,"format failed to drain");
            std::cout<<"PASS "<<ext<<" real output/drain\n";
        }
        player.load((folder/"missing.wav").wstring());
        const auto deadline=std::chrono::steady_clock::now()+2s;
        while(player.snapshot().phase!=OutputPhase::Failed && std::chrono::steady_clock::now()<deadline)std::this_thread::sleep_for(10ms);
        require(player.snapshot().phase==OutputPhase::Failed,"decode error not propagated");
        events=player.takeEvents();require(events.size()==1 && !events[0].ended && !events[0].error.empty(),"error event missing");
        player.load((folder/"source.wav").wstring());player.play();
        waitFor(player,[](auto s){return s.positionMs>50;});
        const auto before=player.snapshot();
        player.prepareNext((folder/"source.mp3").wstring(),42);
        player.load((folder/"source.flac").wstring());
        const auto replacement=waitFor(player,[](auto s){return s.metadataReady;});
        require(replacement.phase==OutputPhase::Ready && replacement.positionMs==0 &&
            replacement.generation==before.generation+1 && replacement.outputDeviceId==before.outputDeviceId &&
            replacement.volumePercent==before.volumePercent && !replacement.transitionToken &&
            player.takeEvents().empty(),"shared replacement retained old track state");
        player.play();waitFor(player,[](auto s){return s.positionMs>50;});
        for(const auto& device:devices)if(device.id!=initial.outputDeviceId) {
            player.load((folder/"source.wav").wstring(),device.id);
            require(player.snapshot().outputDeviceId==device.id,"replacement ignored endpoint change");
            std::cout<<"PASS alternate shared endpoint selection without autoplay\n";
            break;
        }
        player.unload();
        player.load((folder/"long.wma").wstring());waitFor(player,[](auto s){return s.durationMs>0;});
        player.seek(170000);player.play();
        const auto cancelStart=std::chrono::steady_clock::now();player.unload();
        require(std::chrono::steady_clock::now()-cancelStart<1s,"long seek unload blocked");
        std::cout<<"PASS pause/resume, stop, seek, volume, bounded buffering, replacement, errors and lifecycle\n";
        return 0;
    }catch(const std::exception& e){std::cerr<<"FAIL "<<e.what()<<'\n';return 1;}
}
