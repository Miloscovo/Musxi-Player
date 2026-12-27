#include "../src/application/application.cpp"
#include <iostream>
void require(bool ok,const char* message){if(!ok)throw std::runtime_error(message);}
int main() {
    const auto directory=fs::temp_directory_path()/(L"musxi-online-lyrics-"+std::to_wstring(GetCurrentProcessId()));
    try {
        const Json request={{"source","queue"},{"id","netease:123"},{"platform","netease"}};
        const std::string key="netease:123";
        auto result=readOnlineLyrics(request,directory,key,false);
        require(result.value("error",false),"unavailable service reported no lyrics");
        require(!musxi::lyrics::readCache(directory,key,lyricsNow()),"network failure created negative cache");
        musxi::lyrics::writeCache(directory,key,{"[00:01]Offline",false},lyricsNow()-31ll*86400);
        result=readOnlineLyrics(request,directory,key,false);
        require(result["origin"]=="cache" && result["lines"][0]["text"]=="Offline","stale cache not available offline");
        result=readOnlineLyrics(request,directory,key,false,true);
        require(result["lines"][0]["text"]=="Offline" && result.value("translationRefresh",false),
            "manual check fetched a new original instead of preserving stale displayed lyrics");
        musxi::lyrics::writeCache(directory,key,{"",true},lyricsNow()-86401);
        require(readOnlineLyrics(request,directory,key,false).value("error",false),"expired negative cache reused");
        musxi::lyrics::writeCache(directory,key,{"",true},lyricsNow());
        result=readOnlineLyrics(request,directory,key,false);
        require(result["kind"]=="none" && result["origin"]=="cache","fresh negative cache ignored");
        // A late first A must not be mistaken for a later A, even with the same ID.
        lyricsTrackId="netease:123";lyricsPlaybackId=audioTrackId;lyricsGeneration=3;
        std::promise<Json> old;
        lyricsFuture=old.get_future();
        auto stale=lyricsReply("queue","netease:123","netease","online",musxi::lyrics::parse("[00:01]OLD"));
        stale["generation"]=1;old.set_value(stale);lyricsTick();
        require(lyricsResult.is_null(),"A-B-A accepted old generation");
        lyricsTrackId="netease:123";lyricsPlaybackId=audioTrackId;
        std::promise<Json> blocked;lyricsFuture=blocked.get_future();
        const auto started=GetTickCount64();
        auto pending=requestLyrics("queue","qq:new");
        require(pending["status"]=="pending" && GetTickCount64()-started<100,"switch blocked Application thread");
        stale["generation"]=lyricsGeneration;blocked.set_value(stale);lyricsTick();
        require(lyricsResult.is_null(),"cancelled result delivered");
        // The actual playing record wins over a merged list row with stale metadata.
        currentPlaybackTrack={{"id","qq:actual"},{"name","Actual"}};
        playbackQueue.replace(Json::array({{{"id","qq:actual"},{"name","Old"}}}));
        require(findLyricsTrack("qq:actual")->at("name")=="Actual","lyrics used stale list record");
        auto malformed=lyricsEntry({{"outcome","found"},{"format","lrc"},{"text","[00:01]Original"},{"translationState",23}},std::nullopt);
        require(malformed.text=="[00:01]Original" && malformed.translationState==musxi::lyrics::Translation::Unknown,"malformed translation rejected original");
        // Independent KRC metadata failures and a same-time different original are not absence.
        auto damagedKrc=lyricsEntry({{"outcome","found"},{"format","lrc"},{"text","[00:01]Original"},{"krc","[language:bad]\n[1000,1000]Original"}},std::nullopt);
        require(damagedKrc.text=="[00:01]Original" && damagedKrc.translationState==musxi::lyrics::Translation::Unknown,"damaged KRC lost original");
        damagedKrc=lyricsEntry({{"outcome","found"},{"format","lrc"},{"text","[00:01]Original"},{"krc","[1000,1000]Different"}},std::nullopt);
        require(damagedKrc.translationState==musxi::lyrics::Translation::Unknown,"different KRC original cached as no translation");
        // P1-03: Valid YRC with missing/damaged ytlrc adopts aligned fallbackTranslation (tlyric).
        auto yrcFallbackTrans=lyricsEntry({
            {"outcome","found"},{"format","yrc"},
            {"text","[1000,1000](1000,500,0)Hel(1500,500,0)lo\n[2000,1000](2000,500,0)Wor(2500,500,0)ld"},
            {"translationState","none"},
            {"fallbackTranslationState","available"},
            {"fallbackTranslation","[00:01.000]你好\n[00:02.000]世界"},
        },std::nullopt);
        require(yrcFallbackTrans.wordFormat=="yrc" && yrcFallbackTrans.translationState==musxi::lyrics::Translation::Available &&
            yrcFallbackTrans.translation=="[00:01.000]你好\n[00:02.000]世界","YRC did not adopt aligned fallbackTranslation");
        Json paired={{"outcome","found"},{"format","yrc"},
            {"text","[1000,1000](1000,500,0)Hel(1500,500,0)lo\n[2000,1000](2000,500,0)Wor(2500,500,0)ld"},
            {"translationState","none"},{"fallbackText","[00:01]Goodbye\n[00:02]Moon"},
            {"fallbackTranslationState","available"},{"fallbackTranslation","[00:01]再见\n[00:02]月亮"}};
        const auto wrongVersion=lyricsEntry(paired,std::nullopt);
        require(wrongVersion.wordFormat=="yrc" && wrongVersion.translation.empty() &&
            wrongVersion.translationState!=musxi::lyrics::Translation::Available,"same-time legacy translation crossed versions");
        paired["fallbackText"]="[00:01]Hello\n[00:02]World";
        paired["fallbackTranslation"]="[00:01]你好\n[00:02]世界";
        require(lyricsEntry(paired,std::nullopt).translation==paired.at("fallbackTranslation").get<std::string>(),
            "matching legacy translation dropped");
        // A translation cannot survive actual playback changes or a later generation.
        lyricsCancelled=false;lyricsTrackId="netease:123";lyricsPlaybackId=audioTrackId;
        lyricsResult=lyricsReply("queue",lyricsTrackId,"netease","cache",musxi::lyrics::parse("[00:01]Shown"));
        translationTrackId=lyricsTrackId;translationGeneration=lyricsGeneration;
        translationAttempted.insert(translationTrackId);translationCancelled=false;
        std::promise<Json> lateTranslation;translationFuture=lateTranslation.get_future();
        audioTrackId="qq:switched";lyricsTick();
        require(translationCancelled.load() && translationTrackId.empty() && !translationAttempted.count("netease:123"),"playback switch did not cancel/retry translation");
        lateTranslation.set_value(lyricsReply("queue","netease:123","netease","online",musxi::lyrics::parse("[00:01]Late")));lyricsTick();
        require(lyricsResult.is_null(),"cancelled translation changed current lyrics");
        lyricsTrackId="netease:123";lyricsPlaybackId=audioTrackId;
        lyricsResult=lyricsReply("queue",lyricsTrackId,"netease","cache",musxi::lyrics::parse("[00:01]Current"));
        translationTrackId=lyricsTrackId;translationGeneration=lyricsGeneration-1;translationCancelled=false;
        std::promise<Json> previousGeneration;translationFuture=previousGeneration.get_future();
        previousGeneration.set_value(lyricsReply("queue",lyricsTrackId,"netease","online",musxi::lyrics::parse("[00:01]Old generation")));translationTick();
        require(lyricsResult["lines"][0]["text"]=="Current","old translation generation delivered");
        cancelLyrics();
#ifdef MUSXI_TEST_LYRICS_IPC
        lyricsCancelled=false;
        std::wstring error;cloud::Bridge playback;
        require(coverBridge.start(error,L"lyrics-bridge.cjs"),"cover fixture start");
        std::promise<Json> coverWork;coverFuture=coverWork.get_future();
        coverIdleAt=1;coverTick(100);
        require(coverBridge.running() && !coverBridge.exited(),"idle deadline killed an in-flight cover request");
        const std::string coverUrl="https://example.test/fixture";
        coverWork.set_value({{"ok",true},{"data",{{"size",300},{"images",Json::array({
            {{"url",coverUrl},{"image","data:image/png;base64,Zml4dHVyZQ=="}}
        })}}}});
        coverTick(100);
        coverTick(60099);
        require(coverBridge.running() && !coverBridge.exited(),"cover worker exited before idle deadline");
        coverTick(60100);
        const auto reapDeadline=GetTickCount64()+2000;
        while(coverBridge.running() && GetTickCount64()<reapDeadline){Sleep(10);coverTick(60100);}
        require(!coverBridge.running() && !coverCache.at({coverUrl,300})->data.empty(),"idle cover worker or cache was not preserved correctly");
        stopCovers();
        require(playback.start(error,L"lyrics-bridge.cjs") && lyricsBridge.start(error,L"lyrics-bridge.cjs"),"IPC fixture start");
        auto blockedNetwork=std::async(std::launch::async,[]{return lyricsBridge.call({{"op","hang"}},15000);});
        const auto before=GetTickCount64();
        require(playback.call({{"op","lyrics"}},2000).value("ok",false),"lyrics blocked independent playback bridge");
        require(GetTickCount64()-before<2000,"playback waited for lyrics");
        lyricsBridge.cancel();
        require(blockedNetwork.wait_for(std::chrono::seconds(2))==std::future_status::ready,"network cancellation did not finish");
        require(!blockedNetwork.get().value("ok",true),"cancelled IPC succeeded");
        lyricsBridge.stop();
        require(lyricsBridge.start(error,L"lyrics-bridge.cjs") &&
            lyricsBridge.call({{"op","pause_stdin"}},2000).value("ok",false),"paused stdin fixture did not start");
        auto blockedWrite=std::async(std::launch::async,[]{return lyricsBridge.call({{"body",std::string(1024*1024,'x')}},15000);});
        const bool writePending=blockedWrite.wait_for(std::chrono::milliseconds(100))==std::future_status::timeout;
        lyricsBridge.cancel();
        require(blockedWrite.wait_for(std::chrono::seconds(2))==std::future_status::ready,"blocked pipe write did not cancel");
        require(writePending && !blockedWrite.get().value("ok",true),"paused stdin did not block and cancel the write");
        lyricsBridge.stop();playback.stop();
        require(lyricsBridge.start(error,L"lyrics-bridge.cjs"),"IPC restart after cancel");
        require(!lyricsBridge.call({{"op","hang"}},100).value("ok",true),"lyrics deadline ignored");
        lyricsBridge.stop();
        require(lyricsBridge.start(error,L"lyrics-bridge.cjs"),"IPC restart after timeout");
        auto liveRequest=request;liveRequest["op"]="lyrics";
        result=readOnlineLyrics(liveRequest,directory,"netease:456",true);
        require(result["origin"]=="online" && result["lines"][0]["timeMs"]==1000,"IPC response did not reach parser");
        lyricsBridge.stop();
        result=readOnlineLyrics(liveRequest,directory,"netease:456",false);
        require(result["origin"]=="cache" && result["lines"][0]["text"]=="IPC fixture","IPC success not persisted");
        require(result["translation"]=="none" && !result.contains("translationRefresh"),"known absence refreshed again");
        // v0.4 cache entry: the original shows at once and the translation arrives afterwards.
        // Isolated test profile; only the records written here are removed afterwards.
        cloud::testProfile=true;translationService=L"lyrics-bridge.cjs";
        const auto profileCache=cloud::dataDir()/L"lyrics-cache";
        lyricsService=L"lyrics-bridge.cjs";
        const auto qqId="qq:warm"+std::to_string(GetCurrentProcessId());
        const auto qqLookup=[&](const std::string& id) {
            currentPlaybackTrack={{"id",id},{"name","Warm fixture"}};audioTrackId=id;
            Json value;const auto until=GetTickCount64()+3000;
            do {value=requestLyrics("queue",id);if(value["status"]=="ready")break;Sleep(10);}
            while(GetTickCount64()<until);
            require(value.value("origin","")=="online" && lyricsBridgeIdleAt,"QQ lyrics worker did not remain idle");
            musxi::lyrics::removeCache(profileCache,id);
            return value["lines"][0]["text"];
        };
        const auto firstWorker=qqLookup(qqId+"a");
        require(qqLookup(qqId+"b")==firstWorker,"consecutive QQ lyrics spawned another worker");
        lyricsTick(lyricsBridgeIdleAt);
        require(!lyricsBridge.running() && lyricsBridgeIdleAt==0,"idle QQ lyrics worker was not reaped");
        require(qqLookup(qqId+"c")!=firstWorker,"QQ lyric lookup did not restart after idle exit");
        const auto timeoutId=qqId+"timeout";
        currentPlaybackTrack={{"id",timeoutId},{"name","Fixture timeout"}};audioTrackId=timeoutId;
        (void)requestLyrics("queue",timeoutId);
        require(lyricsFuture.wait_for(std::chrono::seconds(3))==std::future_status::ready,"QQ timeout fixture did not return");
        lyricsTick();
        require(!lyricsBridge.running() && lyricsResult.value("error",false),"QQ timeout retained a possibly busy worker");
        (void)qqLookup(qqId+"d");
        cancelLyrics();
        require(!lyricsBridge.running(),"cancel retained the idle QQ worker");
        lyricsService=L"lyrics.cjs";
        {fs::create_directories(profileCache);musxi::lyrics::CacheEntry seeded;seeded.text="[00:01.00]IPC fixture\n[00:02.00]Second line";
         require(musxi::lyrics::writeCache(profileCache,"netease:789",seeded,lyricsNow()),"seed v0.4-like entry");}
        currentPlaybackTrack={{"id","netease:789"},{"name","Translated"}};audioTrackId="netease:789";
        const auto poll=[&](const std::function<bool(const Json&)>& done) {
            Json value;const auto until=GetTickCount64()+8000;
            do {Sleep(10);value=requestLyrics("queue","netease:789");} while(!done(value) && GetTickCount64()<until);
            return value;
        };
        auto first=poll([](const Json& v){return v["status"]=="ready";});
        require(first["origin"]=="cache" && first["translation"]=="unknown" && first.value("translationPending",false),"cached original waited for translation");
        auto filled=poll([](const Json& v){return v["translation"]!="unknown";});
        require(filled["translation"]=="available" && filled["lines"][0]["translation"]=="IPC 夹具" && !filled.contains("translationPending"),
            "background translation not delivered");
        require(musxi::lyrics::readCache(profileCache,"netease:789",lyricsNow())->translationState==musxi::lyrics::Translation::Available,
            "background translation not cached");
        // A failed automatic attempt leaves the original; explicit retry works without restart.
        cancelLyrics();
        musxi::lyrics::CacheEntry retrySeed;retrySeed.text="[00:01.00]IPC fixture\n[00:02.00]Second line";
        require(musxi::lyrics::writeCache(profileCache,"netease:789",retrySeed,lyricsNow()),"retry seed");
        translationAttempted.insert("netease:789");
        first=poll([](const Json& v){return v["status"]=="ready";});
        require(first["translation"]=="unknown" && !first.value("translationPending",false),"automatic attempts unbounded");
        requestLyrics("queue","netease:789",true);
        filled=poll([](const Json& v){return v.value("translation","")=="available";});
        require(filled["translation"]=="available","explicit translation retry required restart");
        cancelLyrics();
        // A v0.4 user snapshot gains the translation, but keeps the original the user chose.
        const auto root=fs::temp_directory_path()/(L"musxi-translation-snapshot-"+std::to_wstring(GetCurrentProcessId()));
        fs::create_directories(root);const auto audio=root/L"song.mp3";{std::ofstream out(audio);out<<"synthetic";}
        const auto identity=musxi::lyrics::fileIdentity(audio);const auto matches=cloud::dataDir()/L"lyrics-matches";
        const auto snapshot=[&](const char* recording) {
            return Json{{"text","[00:01.00]IPC fixture\n[00:02.00]Second line"},{"offsetMs",500},{"platform","netease"},
                {"track",{{"id",recording},{"name","Chosen"}}}};
        };
        localCatalog.replace(Json::array({{{"id","local:5"},{"path",audio.u8string()}}}));audioTrackId="local:5";
        const auto local=[&](const std::function<bool(const Json&)>& done) {
            Json value;const auto until=GetTickCount64()+8000;
            do {Sleep(10);value=requestLyrics("local","local:5");} while(!done(value) && GetTickCount64()<until);
            return value;
        };
        musxi::lyrics::saveMatch(matches,identity,snapshot("netease:789"));
        auto chosen=local([](const Json& v){return v["status"]=="ready" && v["translation"]!="unknown";});
        require(chosen["origin"]=="matched" && chosen["lines"][0]["timeMs"]==1500 && chosen["lines"][0]["translation"]=="IPC 夹具",
            "snapshot translation missing or offset not shared");
        require(musxi::lyrics::readMatch(matches,identity)->at("text")==snapshot("netease:789")["text"],"snapshot original replaced");
        cancelLyrics();translationAttempted.clear();
        musxi::lyrics::saveMatch(matches,identity,snapshot("netease:790"));
        local([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false) && !v.value("translationRefresh",false);});
        Sleep(300);local([](const Json&){return true;});
        const auto kept=musxi::lyrics::readMatch(matches,identity);
        require(kept && kept->value("translationState","unknown")=="unknown" && kept->at("text")==snapshot("netease:790")["text"],
            "newer server original silently replaced the user's choice");
        cancelLyrics();translationAttempted.clear();
        // KuGou now uses the same nonblocking refresh flow, including legacy snapshots.
        const std::string hash(32,'a'),kugouKey="kugou:"+hash;
        const std::string kugouOriginal="[00:01.00]IPC fixture\n[00:02.00]Second line";
        const auto kugouPoll=[&](const std::string& recording,const std::function<bool(const Json&)>& done) {
            Json value;const auto until=GetTickCount64()+8000;
            do {Sleep(10);value=requestLyrics("queue",recording);} while(!done(value) && GetTickCount64()<until);
            return value;
        };
        for(const auto* mode:{"fixture:kugou","fixture:kugou-different","fixture:kugou-none","fixture:kugou-damaged"}) {
            cancelLyrics();translationAttempted.clear();
            musxi::lyrics::CacheEntry original;original.text=kugouOriginal;
            require(musxi::lyrics::writeCache(profileCache,kugouKey,original,lyricsNow()),"seed Kugou cache");
            currentPlaybackTrack={{"id",mode},{"hash",hash},{"name","Kugou fixture"}};audioTrackId=mode;
            const auto firstKugou=kugouPoll(mode,[](const Json& v){return v["status"]=="ready";});
            require(firstKugou["origin"]=="cache" && firstKugou["translation"]=="unknown" && firstKugou.value("translationPending",false),"Kugou original waited for KRC");
            const auto completed=kugouPoll(mode,[](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
            const auto stored=musxi::lyrics::readCache(profileCache,kugouKey,lyricsNow());
            require(stored && stored->text==kugouOriginal,"KRC replaced cached original");
            const std::string expected=std::string(mode)=="fixture:kugou"?"available":std::string(mode)=="fixture:kugou-none"?"none":"unknown";
            require(completed["translation"]==expected && musxi::lyrics::translationName(stored->translationState)==expected,"Kugou refresh state incorrect");
            if(expected=="available")require(completed["lines"][0]["translation"]=="IPC 夹具","Kugou translation not displayed");
            // Persisted local bindings keep the selected text and offset, even on same-time mismatch.
            cancelLyrics();translationAttempted.clear();
            Json selected={{"text",kugouOriginal},{"offsetMs",500},{"platform","kugou"},
                {"track",{{"id",mode},{"hash",hash},{"name","Chosen"}}}};
            musxi::lyrics::saveMatch(matches,identity,selected);audioTrackId="local:5";
            const auto localFirst=local([](const Json& v){return v["status"]=="ready";});
            require(localFirst["translation"]=="unknown" && localFirst.value("translationPending",false) && localFirst.value("translationRetryable",false),"Kugou snapshot not refreshable");
            const auto localFilled=local([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
            const auto localStored=musxi::lyrics::readMatch(matches,identity);
            require(localFilled["translation"]==expected && localStored && localStored->at("text")==selected["text"] && localStored->at("offsetMs")==500,"Kugou snapshot replaced choice or wrong state");
            if(expected=="available")require(localFilled["lines"][0]["timeMs"]==1500 && localFilled["lines"][0]["translation"]=="IPC 夹具","Kugou snapshot translation offset wrong");
        }
        cancelLyrics();translationAttempted.clear();
        lyricsCancelled=false;
        require(lyricsBridge.start(error,L"lyrics-bridge.cjs"),"Kugou fresh IPC start");
        const Json kugouRequest={{"op","lyrics"},{"source","queue"},{"id","fixture:kugou"},{"platform","kugou"},{"track",{{"hash",hash}}}};
        musxi::lyrics::removeCache(profileCache,kugouKey);
        const auto freshKugou=readOnlineLyrics(kugouRequest,profileCache,kugouKey,true);
        require(freshKugou["origin"]=="online" && freshKugou.value("translationRefresh",false),"fresh Kugou LRC did not schedule background KRC");
        lyricsBridge.stop();musxi::lyrics::removeCache(profileCache,kugouKey);
        cancelLyrics();musxi::lyrics::removeMatch(matches,identity);fs::remove_all(root);
        musxi::lyrics::removeCache(profileCache,"netease:789");
        require(!musxi::lyrics::readCache(profileCache,"netease:789",lyricsNow()),"test cache entry left behind");
        // Manual checks bypass a fresh negative translation without clearing the original.
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        musxi::lyrics::CacheEntry negative;negative.text=kugouOriginal;negative.translationState=musxi::lyrics::Translation::None;
        const auto acquired=lyricsNow()-2*86400;
        require(musxi::lyrics::writeCache(profileCache,"netease:789",negative,acquired),"negative manual seed");
        currentPlaybackTrack={{"id","netease:789"},{"name","Fixture delayed"}};audioTrackId="netease:789";
        first=poll([](const Json& v){return v["status"]=="ready";});
        require(first["translation"]=="none" && !first.value("translationPending",false) &&
            first["translationLookup"]["canRefresh"]==true,"fresh none should be manually refreshable");
        const auto clicking=requestLyrics("queue","netease:789",true);
        const auto clickGeneration=lyricsGeneration;
        require(clicking["status"]=="ready" && clicking["lines"]==first["lines"] && clicking.value("translationPending",false),
            "manual translation check cleared shown original");
        for(int i=0;i<5;++i)requestLyrics("queue","netease:789",true);
        require(lyricsGeneration==clickGeneration,"repeated click restarted original lookup");
        filled=poll([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        auto saved=musxi::lyrics::readCache(profileCache,"netease:789",lyricsNow());
        require(filled["translation"]=="available" && filled["translationLookup"]["status"]=="succeeded" &&
            saved->savedAt==acquired,"manual check failed or renewed original cache");
        require(filled.dump().find("translationOriginal")==std::string::npos && filled.dump().find("translationSavedAt")==std::string::npos,
            "private translation context leaked");
        // Failed refresh, confirmed absence, and same-time wrong words keep old bilingual content.
        for(const auto* name:{"Fixture timeout","Fixture none","Fixture same-time different"}) {
            cancelLyrics();lyricsCancelled=false;
            currentPlaybackTrack["name"]=name;
            first=poll([](const Json& v){return v["status"]=="ready";});
            requestLyrics("queue","netease:789",true);
            filled=poll([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
            require(filled["translation"]=="available" && filled["lines"][0]["translation"]=="IPC 夹具","refresh lost saved translation");
            const std::string reason=std::string(name)=="Fixture timeout"?"timeout":std::string(name)=="Fixture none"?"not_provided":"version_mismatch";
            require(filled["translationLookup"]["reason"]==reason,"refresh reason lost");
        }
        // KuGou gets the same capability and force-refresh path despite fresh none.
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        require(musxi::lyrics::writeCache(profileCache,kugouKey,negative,acquired),"Kugou negative manual seed");
        currentPlaybackTrack={{"id","fixture:kugou"},{"hash",hash},{"name","Kugou"}};audioTrackId="fixture:kugou";
        first=kugouPoll("fixture:kugou",[](const Json& v){return v["status"]=="ready";});
        require(first["translationRetryable"]==true && first["translationLookup"]["canRefresh"]==true,"online Kugou retry capability missing");
        requestLyrics("queue","fixture:kugou",true);
        filled=kugouPoll("fixture:kugou",[](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        require(filled["translation"]=="available","manual Kugou negative refresh did not use KRC");
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        require(musxi::lyrics::writeCache(profileCache,"qq:fixture",negative,acquired),"QQ negative seed");
        currentPlaybackTrack={{"id","qq:fixture"},{"name","Fixture delayed"}};audioTrackId="qq:fixture";
        first=kugouPoll("qq:fixture",[](const Json& v){return v["status"]=="ready";});
        requestLyrics("queue","qq:fixture",true);
        filled=kugouPoll("qq:fixture",[](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        require(filled["translation"]=="available","QQ fresh negative manual check blocked by cache");
        musxi::lyrics::removeCache(profileCache,"qq:fixture");
        // Local snapshots have their own check time; stale/legacy none is checked once.
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        fs::create_directories(root);{std::ofstream out(audio);out<<"synthetic";}
        const auto newIdentity=musxi::lyrics::fileIdentity(audio);
        auto noTranslation=snapshot("netease:789");noTranslation["translationState"]="none";noTranslation["translation"]="";
        noTranslation["translationCheckedAt"]=lyricsNow();
        musxi::lyrics::saveMatch(matches,newIdentity,noTranslation);audioTrackId="local:5";
        chosen=local([](const Json& v){return v["status"]=="ready";});
        require(chosen["translation"]=="none" && !chosen.value("translationPending",false),"fresh local none auto-queried");
        requestLyrics("local","local:5",true);
        chosen=local([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        require(chosen["translation"]=="available" && chosen["lines"][0]["timeMs"]==1500 &&
            musxi::lyrics::readMatch(matches,newIdentity)->at("text")==noTranslation["text"],"manual local none check lost binding/offset");
        require(chosen.dump().find(audio.u8string())==std::string::npos && !chosen.contains("translationSelection"),"snapshot refresh context leaked");
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        noTranslation.erase("translationCheckedAt");musxi::lyrics::saveMatch(matches,newIdentity,noTranslation);
        chosen=local([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        require(chosen["translation"]=="available","legacy local none never rechecked");
        // Same-timestamp but changed original is rejected for NetEase too.
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        auto different=snapshot("netease:789");different["track"]["name"]="Fixture same-time different";
        musxi::lyrics::saveMatch(matches,newIdentity,different);
        chosen=local([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        require(chosen["translation"]=="unknown" && chosen["translationLookup"]["reason"]=="version_mismatch","local same-time wrong words accepted");
        // A delayed manual refresh cannot restore a binding deleted while it ran.
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        noTranslation["track"]["name"]="Fixture delayed";noTranslation["translationCheckedAt"]=lyricsNow();
        musxi::lyrics::saveMatch(matches,newIdentity,noTranslation);
        local([](const Json& v){return v["status"]=="ready";});
        const auto checking=requestLyrics("local","local:5",true);
        require(checking.value("translationPending",false),"local delayed refresh not started");
        musxi::lyrics::removeMatch(matches,newIdentity);
        chosen=local([](const Json& v){return v["status"]=="ready" && !v.value("translationPending",false);});
        require(!musxi::lyrics::readMatch(matches,newIdentity) && chosen["translation"]=="none", "late refresh recreated removed binding");
        cancelLyrics();musxi::lyrics::removeMatch(matches,newIdentity);
        lyricsCancelled=false;
        {std::ofstream out(root/L"song.lrc");out<<"[00:01]Local only";}
        const auto unbound=readLocalLyrics(audio,"local","local:5");
        require(unbound["translationLookup"]["reason"]=="not_bound" && unbound["translationLookup"]["canRefresh"]==false,"unbound local reported platform absence");
        const auto plain=lyricsReply("queue","qq:plain","qq","online",musxi::lyrics::parse("Plain lyrics"));
        require(plain["translationLookup"]["reason"]=="not_synced","plain original incorrectly refreshable");
        fs::remove_all(root);musxi::lyrics::removeCache(profileCache,"netease:789");musxi::lyrics::removeCache(profileCache,kugouKey);
#endif
        // R2 P1-02 + Section V #1: Actually run translationTick() on a resolved future writing new words + failed translation,
        // confirming translationTick() recomputes & persists the stable post-refresh basis so startTranslation() stays gated.
        cancelLyrics();lyricsCancelled=false;translationAttempted.clear();translationOutcomes.clear();
        lyricsResult=lyricsReply("queue","local:check","local","matched",musxi::lyrics::parse("[00:01]A"));
        lyricsResult["translationRefresh"]=true;
        lyricsResult["translationSelection"]={{"platform","qq"},{"track",{{"id","qq:1"}}},{"translationCheckedAt",100}};
        lyricsRefresh={{"translationSelection",lyricsResult["translationSelection"]}};
        const auto basisBefore=translationBasisToken(lyricsResult,lyricsRefresh);
        lyricsTrackId="local:check";translationTrackId="local:check";translationGeneration=lyricsGeneration;translationCancelled=false;
        translationBasis="stale-pre-refresh-basis";
        translationAttempted.insert("local:check");
        std::promise<Json> refreshedPromise;translationFuture=refreshedPromise.get_future();
        auto updatedReply=lyricsReply("queue","local:check","local","matched",
            musxi::lyrics::parseWithWords("[00:01]A","","qrc","[1000,500]A(1000,500)"));
        updatedReply["translationLookup"]={{"status","failed"},{"reason","invalid_data"},{"canRefresh",true}};
        updatedReply["translationSelection"]={{"platform","qq"},{"track",{{"id","qq:1"}}},{"wordFormat","qrc"},{"wordText","[1000,500]A(1000,500)"},{"translationCheckedAt",200}};
        refreshedPromise.set_value(std::move(updatedReply));
        translationTick();
        require(translationBasis==basisBefore && translationOutcomes.count("local:check") &&
            translationOutcomes["local:check"].first==basisBefore,"translationTick did not store stable post-refresh basis");
        lyricsResult["translationRefresh"]=true;
        startTranslation();
        require(translationAttempted.count("local:check") && lyricsResult["translationLookup"]["status"]=="failed",
            "word track update reset translationAttempted or hid failure");
        // R3 P2-01: Invalid YRC falling back to legacy fallbackText uses legacy-paired fallbackTranslation, not yrcFallbackTranslation.
        auto legacyPair=lyricsEntry({
            {"outcome","found"},{"format","yrc"},{"text","bad"},
            {"yrcFallbackTranslation","[00:04.00]newT"},
            {"fallbackText","[00:01.00]A"},
            {"fallbackTranslationState","available"},
            {"fallbackTranslation","[00:01.00]oldT"},
        },std::nullopt);
        require(legacyPair.wordFormat.empty() && legacyPair.text=="[00:01.00]A" &&
            legacyPair.translationState==musxi::lyrics::Translation::Available &&
            legacyPair.translation=="[00:01.00]oldT","YRC fallback did not use legacy-paired translation");
        // R2 P1-03 + Section V #2: Full three-way 1000 -> 1090 -> 1180ms non-transitivity check + exact 100ms/101ms bounds + broken KRC rejection.
        require(musxi::lyrics::sameOriginal("[00:01.000]A","[00:01.090]A"),"90ms original delta rejected");
        require(compatibleWordTrack("[00:01.090]A","qrc","[1180,500]A(1180,500)"),"90ms QRC delta rejected");
        require(compatibleWordTrack("[00:01.000]A","qrc","[1100,500]A(1100,500)"),"exact 100ms QRC delta rejected");
        require(!compatibleWordTrack("[00:01.000]A","qrc","[1101,500]A(1101,500)"),"101ms QRC delta accepted");
        require(!compatibleWordTrack("[00:01.000]A","qrc","[1180,500]A(1180,500)"),"180ms drifted QRC accepted");
        require(!compatibleWordTrack("[00:01.000]A","krc","[1000,500]A"),"wordless/broken KRC accepted");
        cancelLyrics();
        stopLyrics();fs::remove_all(directory);std::cout<<"Online lyrics lifecycle passed\n";return 0;
    }catch(const std::exception& e){stopLyrics();fs::remove_all(directory);std::cerr<<e.what()<<'\n';return 1;}
}
