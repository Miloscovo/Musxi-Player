#include "../src/application/application.cpp"
#include <iostream>
void requireLocal(bool value,const char* message){if(!value)throw std::runtime_error(message);}
struct LocalProfileFiles {
    std::map<fs::path,std::pair<bool,std::string>> saved;
    LocalProfileFiles() {
        cloud::testProfile=true;
        for(const auto* name:{L"local-music.json",L"playback-history.json",L"local-music.json.tmp",L"playback-history.json.tmp"}) {
            const auto path=cloud::dataDir()/name;std::ifstream file(path,std::ios::binary);
            saved[path]={fs::exists(path),std::string(std::istreambuf_iterator<char>(file),{})};
        }
    }
    ~LocalProfileFiles() {
        for(const auto& [path,original]:saved)try {
            std::error_code error;fs::remove(path,error);
            if(original.first){std::ofstream file(path,std::ios::binary);file<<original.second;}
        }catch(...){}
    }
};
int main(int argc,char** argv) {
    if(argc!=2)return 1;
    const auto folder=fs::path(argv[1]).parent_path()/(L"local-music-check-"+std::to_wstring(GetCurrentProcessId()));
    LocalProfileFiles profileFiles;
    try {
        const auto nested=folder/L"歌曲 子文件夹";fs::create_directories(nested);
        fs::copy_file(fs::path(argv[1])/L"source.wav",folder/L"测试音乐.WAV");
        fs::copy_file(fs::path(argv[1])/L"source.dsf",nested/L"另一首歌.DSF");
        {std::ofstream bad(folder/L"broken.mp3");bad<<"not audio";}
        {std::ofstream other(folder/L"readme.txt");other<<"ignored";}
        auto scan=std::async(std::launch::async,[&]{return scanLocalFolder(folder,Json::array());}).get();
        requireLocal(scan["added"]==2 && scan["skipped"]==1,"recursive filtering/probing failed");
        for(const auto& row:scan["tracks"])requireLocal(row["name"]==fs::u8path(row["path"].get<std::string>()).filename().u8string(),"imported filename lost its extension");
        requireLocal(scan["folders"].size()==1 && scan["folders"][0]["name"]==folder.filename().u8string(),"import root did not become a named playlist");
        auto repeat=scanLocalFolder(folder,scan["tracks"],scan["folders"]);
        requireLocal(repeat["added"]==0 && repeat["tracks"].size()==2,"duplicate import changed catalog");
        requireLocal(repeat["folders"].size()==1,"duplicate folder created a second playlist");
        auto overlap=scanLocalFolder(nested,repeat["tracks"],repeat["folders"]);
        requireLocal(overlap["folders"].size()==2 && overlap["tracks"].size()==2,"overlapping import duplicated songs or lost folder");
        const auto sharedRow=std::find_if(overlap["tracks"].begin(),overlap["tracks"].end(),[&](const Json& row){return fs::u8path(row.at("path").get<std::string>())==nested/L"另一首歌.DSF";});
        requireLocal(sharedRow!=overlap["tracks"].end(),"shared fixture missing");
        const auto sharedId=sharedRow->at("id").get<std::string>();
        fs::remove(nested/L"另一首歌.DSF");
        fs::copy_file(fs::path(argv[1])/L"source.wav",folder/L"new.wav");
        auto rescanned=scanLocalFolder(folder,overlap["tracks"],overlap["folders"],0,true);
        requireLocal(rescanned["added"]==1 && rescanned["removed"]==1 && rescanned["tracks"].size()==3,"rescan did not add and remove folder memberships");
        auto shared=std::find_if(rescanned["tracks"].begin(),rescanned["tracks"].end(),[&](const Json& row){return row.at("id")==sharedId;});
        requireLocal(shared!=rescanned["tracks"].end() && shared->at("folders").size()==1 && shared->at("folders")[0]==overlap["folders"][1]["id"],"rescan lost shared song");
        auto nestedScan=scanLocalFolder(nested,rescanned["tracks"],rescanned["folders"],rescanned["idHighWater"].get<size_t>(),true);
        requireLocal(nestedScan["tracks"].size()==2,"rescan retained song missing from all folders");
        bool missingFailed=false;try {scanLocalFolder(folder/L"missing",overlap["tracks"],overlap["folders"],0,true);}catch(...) {missingFailed=true;}
        requireLocal(missingFailed,"missing folder rescan did not fail safely");
        fs::remove(folder/L"new.wav");fs::copy_file(fs::path(argv[1])/L"source.dsf",nested/L"另一首歌.DSF");
        const auto catalog=folder/L"local-music.json";
        requireLocal(saveLocalCatalog(overlap["tracks"],catalog,overlap["folders"]),"catalog save failed");
        localLoaded=false;localCatalog.replace(Json::array());
        beginLocalRead(catalog);
        requireLocal(localRead.valid() && !localLoaded,"startup joined catalog read");
        requireLocal(!musxi::applicationLibrary("library.open",R"({"id":"musxi:local"})").code,"open during read failed");
        auto loading=Json::parse(musxi::applicationLibrary("library.getState","{}").json);
        requireLocal(loading.at("busy") && loading.at("playlistLoading") && localRead.valid(),"opening joined catalog read");
        requireLocal(musxi::applicationLibrary("library.rescanLocal",R"({"id":"musxi:local"})").code==409,
            "rescan raced startup");
        localRead.wait();localTick();
        requireLocal(localLoaded && !localRead.valid(),"catalog not published");
        auto loaded=Json::parse(musxi::applicationLibrary("library.getState","{}").json);
        requireLocal(!loaded.at("playlistLoading") && loaded.at("trackSnapshot")!=loading.at("trackSnapshot"),
            "startup left stale pages");
        localView=false;
        auto staged=stageLocalScan(scan,catalog);
        requireLocal(staged.summary.at("staged") && readLocalCatalog(catalog).catalog.tracks()==overlap["tracks"],
            "unaccepted scan changed live file");
        const auto blocked=folder/L"missing"/L"catalog.json";
        requireLocal(!stageLocalScan(scan,blocked).summary.at("staged").get<bool>() && !fs::exists(blocked),
            "unwritable scan appeared committed");
        const auto legacy=folder/L"v1.json";
        {std::ofstream out(legacy);out<<Json{{"version",1},{"tracks",scan["tracks"]}};}
        auto migrated=std::async(std::launch::async,readLocalCatalog,legacy).get();
        requireLocal(migrated.catalog.folders().size()==2 && migrated.catalog.tracks().size()==2,"legacy roots lost");
        requireLocal(localTracks==overlap["tracks"] && localFolders==overlap["folders"],"catalog did not survive reload");
        requireLocal(findLocalTrack(sharedId) && *findLocalTrack(sharedId)==*sharedRow,"indexed lookup failed");
        auto reordered=localTracks;
        std::reverse(reordered.begin(),reordered.end());
        localCatalog.replace(reordered,localFolders);
        requireLocal(localCatalog.indexOf(reordered.front().at("id"))==0 && *findLocalTrack(sharedId)==*sharedRow,
            "reorder left stale positions");
        localCatalog.replace(Json::array());
        requireLocal(!findLocalTrack(sharedId) && localCatalog.indexOf("local:missing")==-1,"removed ID remained indexed");
        localLoaded=false;loadLocalCatalog(catalog);
        auto olderTracks=localTracks;
        for(auto& row:olderTracks)row["name"]=fs::u8path(row["path"].get<std::string>()).stem().u8string();
        requireLocal(saveLocalCatalog(olderTracks,catalog,localFolders),"older catalog save failed");
        localLoaded=false;loadLocalCatalog(catalog);
        requireLocal(localTracks==overlap["tracks"],"older catalog filenames did not regain extensions");
        localView=true;accountState.setConnected(false);
        auto snapshot=musxi::applicationLibrary("library.getState","{\"page\":1}");
        requireLocal(snapshot.code==0,"local catalog requires login");
        auto dto=Json::parse(snapshot.json);
        requireLocal(dto["playlistId"]=="musxi:local" && dto["trackCount"]==2 && !dto["tracks"][0].contains("path"),"public catalog/path boundary failed");
        requireLocal(dto["localPlaylists"].size()==2 && !dto["localPlaylists"][0].contains("path"),"public folder/path boundary failed");
        const auto nestedId=localFolders[1]["id"].get<std::string>();
        requireLocal(musxi::applicationLibrary("library.rescanLocal","{}").code==400,"rescan accepted missing id");
        requireLocal(musxi::applicationLibrary("library.rescanLocal","{\"id\":\"local-folder:missing\"}").code==404,"rescan accepted unknown folder");
        fs::copy_file(fs::path(argv[1])/L"source.wav",nested/L"rescan.wav");
        requireLocal(musxi::applicationLibrary("library.rescanLocal",Json{{"id",nestedId}}.dump()).code==0,"folder rescan rejected");
        requireLocal(localScan.valid(),"folder rescan did not start asynchronously");
        setVolumeNative(10);
        const auto firstId=localTracks[0].at("id").get<std::string>();
        for(int index:{0,1,0}) {
            const auto params=Json{{"source","local"},{"id",localTracks[index].at("id")}};
            requireLocal(!musxi::applicationLibrary("library.play",params.dump()).code,"rescan blocked playback");
        }
        gapless.token=++gaplessSequence;gapless.requestedId=firstId;gapless.remote=false;
        while(localScan.valid()){localTick();Sleep(1);}
        requireLocal(!gapless.token,"rescan kept same-path preparation");
        requireLocal(audioTrackId==firstId && libraryPlayTrackId==firstId,"scan commit displaced latest selection");
        closeAudio();playbackQueue.clear();
        requireLocal(localTracks.size()==3 && localCatalog.playlists()[1]["count"]==2,"rescan did not publish added track");
        fs::remove(nested/L"rescan.wav");
        requireLocal(musxi::applicationLibrary("library.rescanLocal","{\"id\":\"musxi:local\"}").code==0,"all-folder rescan rejected");
        while(localScan.valid()){localTick();Sleep(1);}
        requireLocal(localTracks.size()==2 && localCatalog.playlists()[1]["count"]==1,"all-folder rescan did not remove missing track");
        requireLocal(musxi::applicationLibrary("library.open",Json{{"id",nestedId}}.dump()).code==0,"local folder open failed");
        dto=Json::parse(musxi::applicationLibrary("library.getState","{}").json);
        requireLocal(dto["trackCount"]==1 && dto["playlistName"]==nested.filename().u8string(),"folder tracks were not filtered");
        requireLocal(musxi::applicationLibrary("library.open","{\"id\":\"local-folder:999\"}").code==404,"unknown folder accepted");
        musxi::applicationLibrary("library.open","{\"id\":\"musxi:local\"}");
        requireLocal(musxi::applicationLibrary("library.play","{\"source\":\"local\",\"id\":\"not-imported\"}").code==404,"unknown local file accepted");
        setVolumeNative(10);
        const auto id=localTracks[0]["id"].get<std::string>();
        requireLocal(musxi::applicationLibrary("library.play",Json{{"source","local"},{"id",id}}.dump()).code==0,"offline local play rejected");
        const auto until=GetTickCount64()+8000;
        while(GetTickCount64()<until){pollAudio();auto state=musxi::applicationPlayerState();if(state.playing && state.positionMs>50)break;Sleep(5);}
        auto state=musxi::applicationPlayerState();
        requireLocal(state.playing && state.positionMs>50 && state.trackId==id,"local FFmpeg/WASAPI playback failed");
        requireLocal(!recentTracks.empty() && recentTracks[0]["id"]==id,"successful local playback missing from recent history");
        requireLocal(!Json::parse(musxi::applicationLibrary("library.getState","{}").json)["now"]["name"].get<std::string>().empty(),"local now-playing title missing");
        dto=Json::parse(musxi::applicationLibrary("library.getState","{}").json);
        requireLocal(dto["queue"].size()==1 && dto["queueCurrentId"]==id && !dto["queue"][0].contains("path"),"local play enqueued the entire playlist or exposed a private path");
        requireLocal(musxi::applicationLibrary("library.qualities",Json{{"id",id}}.dump()).code==409,"local file offered converted quality");
        requireLocal(musxi::applicationLibrary("library.play",Json{{"source","local"},{"id",id}}.dump()).code==0 && cloudQueue.size()==1,"replaying a playlist song duplicated the queue entry");
        const auto secondId=localTracks[1]["id"].get<std::string>();
        requireLocal(musxi::applicationLibrary("library.queueNext",Json{{"source","local"},{"id",secondId}}.dump()).code==0 && cloudQueue.size()==2,"next-play duplicated local song");
        requireLocal(musxi::applicationLibrary("library.skip","{\"delta\":1}").code==0 && localCurrent==1,"offline next-track failed");
        requireLocal(musxi::applicationLibrary("library.skip","{\"delta\":-1}").code==0 && localCurrent==0,"offline previous-track failed");
        const auto generation=audioBackend().snapshot().generation;
        requireLocal(musxi::applicationLibrary("library.queueRemove",Json{{"id",id}}.dump()).code==0 && cloudQueue.size()==1,"current queue removal failed");
        requireLocal(audioTrackId==id && audioBackend().snapshot().generation==generation && opened,"removing current song interrupted playback");
        requireLocal(musxi::applicationLibrary("library.skip","{\"delta\":1}").code==0 && localCurrent==1,"next after current removal skipped the successor");
        requireLocal(musxi::applicationLibrary("library.queueClear","{}").code==0 && cloudQueue.empty() && opened && audioTrackId==secondId,"clearing queue interrupted playback");
        requireLocal(musxi::applicationLibrary("library.skip","{\"delta\":1}").code==409,"empty queue unexpectedly played a song");
        requireLocal(musxi::applicationLibrary("library.queueNext",Json{{"source","local"},{"id",id}}.dump()).code==0 && cloudQueue.size()==1 && audioTrackId==secondId,"enqueue into empty queue interrupted current song");
        requireLocal(musxi::applicationLibrary("library.play",Json{{"source","queue"},{"id",id}}.dump()).code==0 && localCurrent==0 && cloudQueue.size()==1,"queue play rebuilt the original playlist");
        cloudTracks=Json::array({{{"id","cloud-queue-fixture"},{"name","Cloud fixture"}}});
        requireLocal(musxi::applicationLibrary("library.queueNext","{\"source\":\"library\",\"id\":\"cloud-queue-fixture\"}").code==0 && cloudQueue.size()==2 && cloudQueue[1]["id"]=="cloud-queue-fixture","mixed queue insertion failed");
        requireLocal(musxi::applicationLibrary("library.skip","{\"delta\":1}").code==409 && audioTrackId==id,"offline cloud queue play was not rejected safely");
        requireLocal(musxi::applicationLibrary("library.queueRemove","{\"id\":\"missing\"}").code==404,"unknown queue row accepted");
        requireLocal(musxi::applicationLibrary("library.play",Json{{"source","local"},{"id",secondId}}.dump()).code==0 && cloudQueue.size()==3 && cloudQueue[0]["id"]==id && cloudQueue[1]["id"]=="cloud-queue-fixture" && cloudQueue[2]["id"]==secondId,"playing another playlist song replaced existing queue entries");
        requireLocal(musxi::applicationLibrary("library.playPlaylist","{\"id\":\"musxi:local\"}").code==0 && cloudQueue.size()==3 && localCurrent==0,"play-all did not preserve/deduplicate the queue or start from the first song");
        requireLocal(musxi::applicationLibrary("library.playPlaylist","{\"id\":\"stale-playlist\"}").code==409 && cloudQueue.size()==3,"stale playlist play changed the queue");
        requireLocal(musxi::applicationLibrary("library.open",Json{{"id",nestedId}}.dump()).code==0,"folder reopen failed");
        const auto folderFirst=localCatalog.view(localFolderId)[0].value("id","");
        requireLocal(musxi::applicationLibrary("library.playPlaylist",Json{{"id",nestedId}}.dump()).code==0 && cloudQueue.size()==3 && audioTrackId==folderFirst,"folder play-all did not honor the selected folder");
        requireLocal(musxi::applicationLibrary("library.setPlaybackOrder","{\"order\":\"invalid\"}").code==400,"invalid playback order accepted");
        requireLocal(musxi::applicationLibrary("library.setPlaybackOrder","{\"order\":\"repeat-one\"}").code==0,"repeat mode rejected");
        const auto repeatedId=audioTrackId;
        advancePlayback();
        requireLocal(audioTrackId==repeatedId && opened,"repeat mode switched songs");
        requireLocal(musxi::applicationLibrary("library.setPlaybackOrder","{\"order\":\"random\"}").code==0,"random mode rejected");
        playbackQueue.select(0);
        for(int attempt=0;attempt<20;++attempt)requireLocal(nextQueueIndex(1)>0 && nextQueueIndex(1)<static_cast<int>(cloudQueue.size()),"shuffle repeated current song or left queue bounds");
        requireLocal(musxi::applicationLibrary("library.setPlaybackOrder","{\"order\":\"sequential\"}").code==0 && nextQueueIndex(1)==1,"sequential order not restored");
        const auto orderState=Json::parse(musxi::applicationLibrary("library.getState","{}").json);
        requireLocal(orderState.at("playbackOrder")=="sequential","playback order missing from state");
        // Exercise real output at the far end of a large queue while staging a snapshot.
        playbackQueue.clear();
        for(int i=0;i<99998;++i)playbackQueue.enqueue({{"id","local:fixture-"+std::to_string(i)}});
        playbackQueue.appendPlaylist(localTracks);
        playbackQueue.select(99998+localCurrent);
        const auto largeHistory=folder/L"large-history.json";
        requestPlaybackSave(largeHistory);
        for(int step=0;step<6;++step) {
            const int target=1-localCurrent;
            const auto before=GetTickCount64();
            requireLocal(musxi::applicationLibrary("library.skip",Json{{"delta",target?1:-1}}.dump()).code==0,"large skip failed");
            const auto targetId=localTracks[target].at("id").get<std::string>();
            while(GetTickCount64()-before<4000) {
                pollAudio();
                const auto observed=musxi::applicationPlayerState();
                if(observed.playing && observed.trackId==targetId && observed.positionMs>0)break;
                Sleep(5);
            }
            const auto after=musxi::applicationPlayerState();
            requireLocal(after.playing && after.trackId==targetId && after.positionMs>0 && cloudCurrent==99998+target,"large skip lost current");
            const auto summary=Json::parse(musxi::applicationLibrary("library.getState",R"({"pagedQueue":true})").json);
            requireLocal(summary.at("queueSnapshot").at("currentIndex")==cloudCurrent,"wrong current page");
            std::cout<<"large_skip_to_progress_ms="<<GetTickCount64()-before<<std::endl;
        }
        requireLocal(savePlaybackHistory(largeHistory,true),"large shutdown save failed");
        // A restart restores native queue/current identity and seek, without resuming sound.
        audioBackend().pause();audioBackend().seek(400);
        const auto seekDeadline=GetTickCount64()+8000;
        while(audioBackend().snapshot().pending && GetTickCount64()<seekDeadline){pollAudio();Sleep(5);}
        const auto restoredId=audioTrackId;
        playbackQueue.replace(Json::array({localTracks[0],localTracks[1]}));playbackOrder="repeat-one";
        for(int i=0;i<70;++i)playbackQueue.enqueue({{"id","local:missing-"+std::to_string(i)}});
        const auto history=folder/L"playback-history.json";
        requireLocal(savePlaybackHistory(history),"playback history save failed");
        closeAudio();audioBackendStorage().reset();playbackQueue.replace(Json::array());playbackOrder="sequential";currentPlaybackTrack=nullptr;
        requireLocal(saveLocalCatalog(localTracks,catalog,localFolders),"restart catalog save failed");
        localCatalog.replace(Json::array());localLoaded=false;
        beginLocalRead(catalog);
        requireLocal(restorePlaybackHistory(history),"playback history reload failed");
        requireLocal(localLoaded && !localRead.valid() && localCatalog.indexOf(restoredId)>=0,
            "local history raced startup read");
        const auto restoreDeadline=GetTickCount64()+8000;
        while(audioBackend().snapshot().pending && GetTickCount64()<restoreDeadline){pollAudio();Sleep(5);}
        const auto restored=audioBackend().snapshot();
        requireLocal(restored.opened && !restored.pending && !restored.playing && !restored.requestedPlaying && restored.positionMs==400 && audioTrackId==restoredId,"restart lost paused seek/current song");
        requireLocal(cloudQueue.size()==72 && playbackOrder=="repeat-one","restart lost queue/order");
        requireLocal(!cloudQueue[0].contains("path"),"history leaked local paths into queue metadata");
        playbackQueue.replace(Json::array());requireLocal(savePlaybackHistory(history),"empty queue history save failed");
        closeAudio();audioBackendStorage().reset();requireLocal(restorePlaybackHistory(history),"removed current song restore failed");
        requireLocal(cloudQueue.empty() && audioTrackId==restoredId,"empty queue lost independently playing song");
        {std::ofstream bad(history);bad<<"{broken";}
        requireLocal(!restorePlaybackHistory(history) && audioTrackId==restoredId,"corrupt history changed current song");
        const auto removeTrack=[](const Json& params){return musxi::applicationLibrary("library.removeLocalTrack",params.dump());};
        const auto trackRows=localTracks,trackFolders=localFolders;
        const auto rootId=localFolders[0].at("id").get<std::string>();
        requireLocal(removeTrack({{"id",restoredId}}).code==400,"track removal accepted missing scope");
        requireLocal(removeTrack({{"id",restoredId},{"playlistId",42}}).code==400,"track removal accepted invalid scope");
        requireLocal(removeTrack({{"id","local:missing"},{"playlistId","musxi:local"}}).code==404,"track removal accepted missing song");
        const auto sharedIndex=static_cast<size_t>(std::distance(localTracks.begin(),std::find_if(localTracks.begin(),localTracks.end(),[&](const Json& row){return row.at("id")==restoredId;})));
        playbackQueue.replace(localTracks);playbackQueue.select((int)sharedIndex);localView=true;localFolderId=rootId;
        const auto trackGeneration=audioBackend().snapshot().generation;
        const auto removal=Json{{"id",restoredId},{"playlistId",rootId}};
        int callbacks=0,code=-1;
        musxi::dispatchLibrary("library.removeLocalTrack",removal.dump(),[&](musxi::LibraryReply reply){
            ++callbacks;code=reply.code;
        });
        requireLocal(!callbacks && localScan.valid() && inLocalFolder(localTracks[sharedIndex],rootId),
            "removal published before storage commit");
        requireLocal(removeTrack(removal).code==409,"concurrent catalog mutation accepted");
        while(localScan.valid()){localTick();Sleep(1);}
        requireLocal(callbacks==1 && code==0,"scoped track removal failed");
        requireLocal(localTracks.size()==2 && !inLocalFolder(localTracks[sharedIndex],rootId) && inLocalFolder(localTracks[sharedIndex],nestedId) && cloudQueue.size()==2,"scoped removal lost shared song or queue entry");
        requireLocal(localCatalog.view(localFolderId).size()==1 && localCatalog.playlists()[0]["count"]==1 && localCatalog.playlists()[1]["count"]==1,"scoped removal did not refresh folder counts");
        requireLocal(removeTrack({{"id",restoredId},{"playlistId",rootId}}).code==404,"scoped removal accepted a song outside that playlist");
        localFolderId=nestedId;
        requireLocal(removeTrack({{"id",restoredId},{"playlistId","musxi:local"}}).code==0,"all-local track removal failed");
        requireLocal(localTracks.size()==1 && localFolders.size()==2 && localCatalog.view(localFolderId).size()==0 && localCatalog.playlists()[1]["count"]==0 && cloudQueue.size()==1,"all-local removal retained a song or removed its empty folder");
        requireLocal(opened && audioTrackId==restoredId && localActive && audioBackend().snapshot().generation==trackGeneration,"track removal interrupted current playback");
        localLoaded=false;loadLocalCatalog(cloud::dataDir()/L"local-music.json");
        requireLocal(localTracks.size()==1 && fs::exists(nested/L"另一首歌.DSF"),"track removal did not persist or deleted the music file");
        localCatalog.replace(trackRows,trackFolders);
        requireLocal(saveLocalCatalog(localTracks,cloud::dataDir()/L"local-music.json",localFolders),"test catalog restore failed");
        const auto removeFolder=[](const Json& params){return musxi::applicationLibrary("library.removeLocalFolder",params.dump());};
        const auto parentId=localFolders[0].at("id").get<std::string>();
        requireLocal(removeFolder({{"id",parentId},{"extra",true}}).code==400,"extra folder removal parameters accepted");
        requireLocal(removeFolder({{"id",42}}).code==400,"non-string folder removal accepted");
        requireLocal(removeFolder({{"id","local-folder:missing"}}).code==404,"unknown folder removal accepted");
        localImportPending=true;
        requireLocal(removeFolder({{"id",parentId}}).code==409,"folder removed during pending import");localImportPending=false;
        const auto oldTracks=localTracks,oldFolders=localFolders;const auto highWater=localIdHighWater;
        const auto nativeCatalog=cloud::dataDir()/L"local-music.json";
        std::error_code removeError;fs::remove(nativeCatalog,removeError);fs::create_directory(nativeCatalog);
        requireLocal(removeFolder({{"id",parentId}}).code==503 && localTracks==oldTracks && localFolders==oldFolders,"failed save changed the local catalog");
        callbacks=0;code=-1;
        musxi::dispatchLibrary("library.removeLocalFolder",Json{{"id",parentId}}.dump(),[&](musxi::LibraryReply reply){
            ++callbacks;code=reply.code;
        });
        while(localScan.valid()){localTick();Sleep(1);}
        requireLocal(callbacks==1 && code==503 && localTracks==oldTracks && localFolders==oldFolders,
            "failed background removal changed catalog or lost callback");
        fs::remove(nativeCatalog);
        playbackQueue.replace(localTracks);playbackQueue.select(1);localFolderId=parentId;localView=true;
        const auto selectedBeforeRemoval=playbackQueue.entryAt(cloudCurrent).value();
        const auto removalGeneration=audioBackend().snapshot().generation;
        requireLocal(removeFolder({{"id",parentId}}).code==0,"parent import removal failed");
        requireLocal(localFolders.size()==1 && localTracks.size()==1 && inLocalFolder(localTracks[0],nestedId),"shared nested song was removed");
        requireLocal(cloudQueue.size()==1 && playbackQueue.cursor()==0 && localFolderId.empty(),"folder removal did not update queue/current view");
        const bool selectionSurvived=playbackQueue.entryAt(0)==selectedBeforeRemoval;
        requireLocal(cloudCurrent==(selectionSurvived?0:-1) && playbackQueue.detached()==!selectionSurvived,
            "folder removal confused the surviving row with a detached playback cursor");
        requireLocal(removeFolder({{"id",nestedId}}).code==0 && localFolders.empty() && localTracks.empty() && cloudQueue.empty(),"last folder retained orphan catalog/queue entries");
        requireLocal(opened && audioTrackId==restoredId && localActive && localCurrent==-1 && audioBackend().snapshot().generation==removalGeneration,"folder removal interrupted current playback");
        requireLocal(fs::exists(folder/L"测试音乐.WAV") && fs::exists(nested/L"另一首歌.DSF"),"folder removal deleted disk files");
        localLoaded=false;localIdHighWater=0;loadLocalCatalog(nativeCatalog);
        requireLocal(localTracks.empty() && localFolders.empty() && localIdHighWater==highWater,"removed catalog/high-water mark did not survive reload");
        const auto importedAgain=scanLocalFolder(folder,localTracks,localFolders,localIdHighWater);
        for(const auto& track:importedAgain["tracks"])for(const auto& old:oldTracks)requireLocal(track.at("id")!=old.at("id"),"reimport reused a removed track ID");
        for(const auto& old:oldFolders)requireLocal(importedAgain["folders"][0].at("id")!=old.at("id"),"reimport reused a removed folder ID");
        closeAudio();audioBackendStorage().reset();fs::remove_all(folder);
        std::cout<<"PASS: recursive import, Unicode, corrupt-file filtering, deduplication, persistence, path boundary and offline WASAPI playback/skip\n";return 0;
    } catch(const std::exception& e) {
        closeAudio();audioBackendStorage().reset();std::error_code error;fs::remove_all(folder,error);
        std::cerr<<e.what()<<"\n";return 1;
    }
}
