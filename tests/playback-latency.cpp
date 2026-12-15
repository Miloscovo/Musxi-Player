#include "../src/application/application.cpp"
#include "playback-timing.hpp"
#include "../src/audio/wasapi_player.hpp"
#include <psapi.h>
#include <array>
#include <iostream>

namespace {
struct SampleError {const char* message;};
void checkSample(bool valid,const char* message) {
    if(!valid)throw SampleError{message};
}

void shutdownBackend() {
    checkSample(bool(closeAudio()),"Close failed");
    audioBackendStorage().reset();
    collectAudioCaches(true);
}

Json measure(const std::string& scenario,const std::string& format,int depth,int trial,
             const std::string& id,int index,const std::int64_t* ready=nullptr) {
    const auto params=Json{{"source",ready?"queue":"local"},{"id",id}}.dump();
    auto& backend=audioBackend();
    backend.setOutputDevicePreference(L"");
    backend.setExclusiveMode(false);
    checkSample(bool(backend.setVolume(10)),"Volume setup failed");
    const auto previous=backend.snapshot().generation;
    const auto begin=timing::now();
    const auto reply=musxi::applicationLibrary("library.play",params);
    const auto returned=timing::now();
    checkSample(!reply.code,"Play rejected");
    const auto ms=[begin](std::int64_t stamp){return (stamp-begin)/1000000.0;};
    Json row={{"scenario",scenario},{"trial",trial},{"format",format},{"queueDepth",depth},{"returnMs",ms(returned)}};
    if(ready) {
        while(timing::now()-begin<8000000000LL) {
            cloudTick();
            if(audioTrackId==id || libraryOperationStatus=="failed")break;
            Sleep(1);
        }
        checkSample(*ready>=begin,"Missing service response");
        row["serviceResponseMs"]=ms(*ready);
        row["serviceAppliedMs"]=ms(timing::now());
        if(scenario=="rejected") {
            checkSample(libraryOperationStatus=="failed" && !opened && backend.snapshot().generation==previous,
                "Rejected service request reached output");
            row["result"]="service_error";
            return row;
        }
    }
    checkSample(audioTrackId==id && cloudCurrent==index,"Wrong play target");
    const auto generation=backend.snapshot().generation;
    checkSample(generation>previous,"Missing new source");
    std::int64_t observed=0;
    while(timing::now()-begin<8000000000LL) {
        const auto state=backend.snapshot();
        checkSample(state.generation==generation,"Output superseded");
        if(state.phase=="failed") {
            const auto failed=timing::now();
            checkSample(scenario=="missing" && begin<=timing::deviceBegin &&
                timing::deviceBegin<=timing::deviceReady && timing::deviceReady<=timing::open &&
                timing::open<=failed && !timing::pcm && !timing::submit && !timing::start && !timing::clockAdvance,
                "Unexpected output failure");
            row.update(Json{{"result","open_error"},{"deviceBeginMs",ms(timing::deviceBegin)},
                {"deviceReadyMs",ms(timing::deviceReady)},{"decoderOpenMs",ms(timing::open)},{"failedMs",ms(failed)}});
            return row;
        }
        if(state.playing && state.positionMs>0 && !observed)observed=timing::now();
        if(observed && timing::clockAdvance.load()>=begin)break;
        Sleep(1);
    }
    checkSample(observed && scenario!="missing","Timeout or unexpected playback");
    if(ready)checkSample(*ready<=timing::deviceBegin,"Output before service response");
    checkSample(begin<=timing::deviceBegin && timing::deviceBegin<=timing::deviceReady &&
        timing::deviceReady<=timing::open && timing::open<=timing::read && timing::read<=timing::pcm &&
        timing::pcm<=timing::submit && timing::submit<=timing::start &&
        timing::start<=timing::clockAdvance && timing::clockAdvance<=observed,"Missing or unordered playback timings");
    row.update(Json{{"result","ok"},
        {"deviceBeginMs",ms(timing::deviceBegin)},{"deviceReadyMs",ms(timing::deviceReady)},
        {"decoderOpenMs",ms(timing::open)},{"firstReadMs",ms(timing::read)},{"firstPcmMs",ms(timing::pcm)},
        {"submitMs",ms(timing::submit)},{"startMs",ms(timing::start)},{"clockMs",ms(timing::clockAdvance)},
        {"observedMs",ms(observed)}});
    return row;
}

void checkSharedReset(const fs::path& folder) {
    timing::enableReuse=true;
    // Capture only the prefix, without allocating or waiting on the render thread.
    std::array<float,4096> prefix{};
    std::atomic_size_t captured{prefix.size()};
    musxi::WasapiPlayer player([&](const float* data,std::size_t count) {
        const auto offset=captured.load();
        if(offset==prefix.size())return;
        const auto n=std::min(count,prefix.size()-offset);
        std::copy_n(data,n,prefix.begin()+offset);
        captured=offset+n;
    });
    player.setVolume(10);
    const auto play=[&](const wchar_t* name,bool expectReuse,const std::wstring& device=L"") {
        const auto generation=player.snapshot().generation;
        player.load((folder/name).wstring(),device);
        const auto state=player.snapshot();
        checkSample(timing::reused==expectReuse && state.generation>generation &&
            state.positionMs==0 && !state.transitionToken && state.volumePercent==10 &&
            player.takeEvents().empty(),"Incorrect shared reset");
        if(expectReuse)captured=0;
        player.play();
        const auto begin=timing::now();
        while(timing::now()-begin<8000000000LL) {
            auto current=player.snapshot();
            checkSample(current.phase!=musxi::OutputPhase::Failed,"Replacement failed");
            if(current.phase==musxi::OutputPhase::Playing && current.positionMs>0 && captured==prefix.size()) {
                if(expectReuse) {
                    musxi::FfmpegDecoder reference;
                    reference.open((folder/name).wstring(),state.format);
                    std::size_t compared=0;
                    while(compared<prefix.size()) {
                        const auto block=reference.read(4096);
                        checkSample(!block.endOfStream,"Short reference PCM");
                        const auto n=std::min(block.samples.size(),prefix.size()-compared);
                        checkSample(std::equal(block.samples.begin(),block.samples.begin()+n,prefix.begin()+compared),
                            "Replacement PCM differs from new source");
                        compared+=n;
                    }
                }
                return;
            }
            Sleep(1);
        }
        throw SampleError{"Replacement timeout"};
    };
    play(L"source.wav",false);
    player.prepareNext((folder/"source.mp3").wstring(),42);
    play(L"gapless-mono.wav",true);
    const auto fallback=[&](timing::Fault fault,const char* reason) {
        timing::fault=fault;
        play(L"source.wav",false);
        timing::fault=timing::Fault::None;
        checkSample(std::string(timing::decision.load())==reason,"Wrong fallback reason");
    };
    fallback(timing::Fault::Changed,"changed");
    fallback(timing::Fault::Invalidated,"device_error");
    fallback(timing::Fault::Padding,"residual");
    player.pause();
    fallback(timing::Fault::None,"stopped");
    play(L"source.mp3",false,player.snapshot().outputDeviceId);
    play(L"source.wav",false);
    player.unload();
    play(L"source.flac",false);
    checkSample(std::string(timing::decision.load())=="no_client","Unload retained client");
    player.load((folder/"absent.wav").wstring());
    checkSample(timing::reused,"Missing-file test did not reuse");
    player.play();
    const auto begin=timing::now();
    while(player.snapshot().phase!=musxi::OutputPhase::Failed) {
        checkSample(timing::now()-begin<8000000000LL,"Decoder failure timeout");
        Sleep(1);
    }
    play(L"source.wav",false);
    player.unload();
    timing::enableReuse=false;
}

void recoverySamples(const fs::path& folder,Json& report) {
    const auto missing=folder/"absent.wav";
    checkSample(!fs::exists(missing),"Missing-file fixture exists");
    const Json tracks=Json::array({
        {{"id","local:missing"},{"name","Missing"},{"path",missing.u8string()}},
        {{"id","local:valid"},{"name","Valid"},{"path",(folder/"source.wav").u8string()}}
    });
    localCatalog.replace(tracks);
    playbackQueue.replace(tracks);
    for(int trial=0;trial<=5;++trial) {
        auto failure=measure("missing","wav",2,trial,"local:missing",0);
        auto recovery=measure("recovery","wav",2,trial,"local:valid",1);
        shutdownBackend();
        if(trial) {
            report.push_back(std::move(failure));
            report.push_back(std::move(recovery));
        }
    }
}

void serviceSamples(const fs::path& folder,Json& report) {
    accountState.setConnected(cloudInitialized=true);
    audioJob.observeCapabilities({{"ok",true},{"data",{{"audioJobs",true}}}});
    const Json track={{"id","netease:1"},{"name","Fixture"}};
    const auto path=folder/("benchmark-"+std::to_string(GetCurrentProcessId())+".flac");
    for(int trial=0;trial<=5;++trial)for(const std::string scenario:{"rejected","cached","delayed"}) {
        playbackQueue.replace(Json::array({track}));
        if(scenario!="rejected")fs::copy_file(folder/"source.flac",path);
        std::int64_t ready=0,requested=0;
        cloudRequestOverride=[&](const Json& request)->Json {
            const auto op=request.at("op").get<std::string>();
            if(op=="audio_start") {
                checkSample(request.at("id")==track.at("id"),"Wrong service target");
                requested=timing::now();
            } else checkSample(op=="audio_result" && requested,"Unexpected service operation");
            Json data={{"token",request.at("token")},{"status","pending"}};
            if(op=="audio_result" && (scenario!="delayed" || timing::now()-requested>=50000000)) {
                data["status"]=scenario=="rejected"?"failed":"ready";
                if(scenario!="rejected")data["data"]={{"track",track},{"path",path.u8string()}};
                ready=timing::now();
            }
            return {{"ok",true},{"data",data}};
        };
        auto sample=measure(scenario,"flac",1,trial,"netease:1",0,&ready);
        cloudRequestOverride={};
        shutdownBackend();
        checkSample(!fs::exists(path),"Cache not released");
        if(trial)report.push_back(std::move(sample));
    }
}
}

static Json resources(int switches) {
    DWORD handles=0;
    PROCESS_MEMORY_COUNTERS_EX memory{};
    const auto process=GetCurrentProcess();
    checkSample(GetProcessHandleCount(process,&handles) &&
        GetProcessMemoryInfo(process,reinterpret_cast<PROCESS_MEMORY_COUNTERS*>(&memory),sizeof(memory)),
        "Resource counters unavailable");
    return {{"switches",switches},{"handles",handles},{"privateBytes",memory.PrivateUsage}};
}

int main(int argc,char** argv) try {
    const bool soak=argc==3 && std::string(argv[2])=="--soak";
    const bool experiment=soak || (argc==3 && std::string(argv[2])=="--reuse");
    checkSample(argc==2 || experiment,"Expected fixture directory and optional --reuse or --soak");
    hostHooks.connectCloud=false;cloud::testProfile=true;
    (void)playerService();
    Json report=Json::array();
    const fs::path folder=argv[1];
    if(experiment)checkSharedReset(folder);
    for(const bool switching:{false,true})for(const int depth:{switching?3:1,100000}) {
        if((experiment && !switching) || (soak && depth!=100000))continue;
        Json counts=Json::object(),samples=Json::array();
        auto queue=Json::array(),catalog=Json::array();
        for(int i=1;i<=depth;++i)queue.push_back({{"id","local:"+std::to_string(i)}});
        playbackQueue.replace(std::move(queue));
        const std::string formats[]={"wav","flac","mp3"};
        for(const auto& format:formats) {
            const auto path=folder/("source."+format);
            checkSample(fs::is_regular_file(path),"Missing audio fixture");
            const int index=depth-1-(switching?static_cast<int>(catalog.size()):0);
            catalog.push_back({{"id","local:"+std::to_string(index+1)},{"name","Fixture"},{"path",path.u8string()}});
        }
        if(switching)localCatalog.replace(catalog);
        const auto run=[&](int trial,bool reuse) {
            timing::enableReuse=reuse;
            for(int i=0;i<3;++i) {
                if(!switching)localCatalog.replace(Json::array({catalog[i]}));
                else if(trial || i)checkSample(audioBackend().snapshot().playing,"Previous track stopped");
                auto sample=measure(switching?"switch":"fresh",formats[i],depth,trial,
                    catalog[i].at("id").get<std::string>(),depth-1-(switching?i:0));
                if(experiment) {
                    sample["scenario"]=reuse?"reuse":"control";
                    sample["reused"]=timing::reused.load();
                    const std::string decision=timing::decision.load();
                    sample["decision"]=decision;
                    if(soak && trial)counts[decision]=counts.value(decision,0)+1;
                    checkSample(reuse || !timing::reused,"Control unexpectedly reused output");
                }
                if(!switching)shutdownBackend();
                if(trial && !soak)report.push_back(std::move(sample));
            }
        };
        if(soak) {
            run(0,true);
            samples.push_back(resources(0));
            for(int trial=1;trial<=400;++trial) {
                run(trial,true);
                if(trial%40==0)samples.push_back(resources(3*trial));
            }
            shutdownBackend();
            report={{"decisions",counts},{"samples",samples},{"afterShutdown",resources(1200)}};
            continue;
        }
        run(0,false);
        for(int trial=1;trial<=5;++trial) {
            run(trial,experiment && trial%2==0);
            if(experiment)run(trial,trial%2!=0);
        }
        if(switching)shutdownBackend();
    }
    if(!experiment) {recoverySamples(folder,report);serviceSamples(folder,report);}
    std::cout<<report.dump()<<'\n';
    return 0;
} catch(const SampleError& e) {
    std::cerr<<"Playback timing failed: "<<e.message<<'\n';
    return 1;
} catch(...) {
    std::cerr<<"Playback timing failed\n";
    return 1;
}
