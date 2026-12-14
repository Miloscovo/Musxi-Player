// Optional Release benchmark using the existing library-interface fixture.
#include <chrono>

static int benchmarkLibrary() {
    cloud::testProfile=true;
    (void)playerService();
    const auto dir=fs::temp_directory_path()/("musxi-library-"+std::to_string(GetCurrentProcessId()));
    require(fs::create_directory(dir),"benchmark directory already exists");
    const auto file=dir/"catalog.json";
    Json report=Json::array();
    for(int count:{10000,50000,100000}) {
        Json result={{"tracks",count}};
        Json rows=Json::array();
        const Json folders=Json::array({{{"id","local-folder:1"},{"name","Fixture"},{"path","fixture"}}});
        for(int i=1;i<=count;++i) {
            const auto name=std::to_string(i)+".flac";
            rows.push_back({{"id","local:"+std::to_string(i)},{"name",name},
                {"path","fixture/"+name},{"artist","Artist"},{"album","Album"},{"duration",180000},
                {"folders",Json::array({"local-folder:1"})},{"cover",""},{"count",0},{"editable",false}});
        }
        auto measure=[&](const char* key,int iterations,auto action) {
            using Clock=std::chrono::steady_clock;
            for(int i=-1;i<iterations;++i) {
                const auto start=Clock::now();
                action();
                const double ms=std::chrono::duration<double,std::milli>(Clock::now()-start).count();
                if(i>=0)result[key].push_back(ms);
            }
        };
        localCatalog.replace(std::move(rows),folders);
        measure("saveMs",5,[&]{require(saveLocalCatalog(localTracks,file,folders),"save failed");});
        result["catalogBytes"]=fs::file_size(file);
        const auto last="local:"+std::to_string(count);
        measure("loadMs",5,[&]{
            localLoaded=false;
            localIdHighWater=0;
            loadLocalCatalog(file);
            require(localTracks.size()==size_t(count) && localFolders==folders && localIdHighWater==size_t(count) &&
                localTracks.back().at("id")==last,"catalog round trip failed");
        });
        for(int i=-1;i<5;++i) {
            localCatalog.replace(Json::array());localLoaded=false;localIdHighWater=0;
            using Clock=std::chrono::steady_clock;
            auto start=Clock::now();
            beginLocalRead(file);
            auto submitted=Clock::now();
            require(localRead.valid(),"catalog worker unavailable");
            localRead.wait();
            auto ready=Clock::now();
            loadLocalCatalog(file);
            auto published=Clock::now();
            require(localCatalog.indexOf(last)==count-1 && localCatalog.view("local-folder:1").size()==size_t(count)
                && localIdHighWater==size_t(count),"async index mismatch");
            if(i>=0) {
                result["submitMs"].push_back(std::chrono::duration<double,std::milli>(submitted-start).count());
                result["readyMs"].push_back(std::chrono::duration<double,std::milli>(ready-start).count());
                result["publishMs"].push_back(std::chrono::duration<double,std::milli>(published-ready).count());
            }
        }
        measure("stageAndCommitMs",5,[&]{
            require(stageLocalCatalog(localTracks,file,folders,localIdHighWater),"stage failed");
            const auto start=std::chrono::steady_clock::now();
            require(commitLocalCatalog(file),"commit failed");
            result["renameMs"].push_back(std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count());
        });
        result["renameMs"].erase(result["renameMs"].begin());
        for(int i=-1;i<3;++i) {
            using Clock=std::chrono::steady_clock;
            const auto highWater=localIdHighWater;
            const auto start=Clock::now();
            localScan.start([=]{return prepareRemoval(file,last,"musxi:local",true,highWater);});
            const auto submitted=Clock::now();
            auto update=localScan.take();
            const auto ready=Clock::now();
            require(update.summary.at("staged") && update.removed.size()==1 && update.removed.count(last)
                && update.catalog.tracks().size()==size_t(count-1) && localCatalog.indexOf(last)==count-1,
                "staged removal changed live catalog");
            if(i>=0) {
                result["removeSubmitMs"].push_back(std::chrono::duration<double,std::milli>(submitted-start).count());
                result["removeReadyMs"].push_back(std::chrono::duration<double,std::milli>(ready-start).count());
            }
        }
        fs::remove(fs::path(file.wstring()+L".tmp"));
        measure("localLookupMs",20,[&]{
            const auto* row=findLocalTrack(last);
            require(row && row->at("id")==last,"local lookup failed");
        });
        if(count==10000) {
            // Already catalogued files isolate rescan matching from decoder work.
            const auto root=dir/"scan";
            require(fs::create_directory(root),"scan fixture already exists");
            Json known=Json::array();
            for(int i=0;i<500;++i) {
                const auto path=root/(std::to_string(i)+".flac");
                std::ofstream(path,std::ios::binary).close();
                auto row=localTracks[i];row["path"]=path.u8string();
                known.push_back(std::move(row));
            }
            Json roots=folders;roots[0]["path"]=root.u8string();
            measure("rescan500Ms",5,[&]{
                const auto scan=scanLocalFolder(root,known,roots,500,true);
                require(scan.at("tracks")==known && scan.at("skipped")==0,"rescan changed known files");
            });
            for(const auto& row:known)fs::remove(fs::u8path(row.at("path").get<std::string>()));
            fs::remove(root);
        }
        localView=true;
        const auto params=Json{{"page",count/50}}.dump();
        std::string snapshot;
        const auto readPage=[&]{
            auto reply=musxi::applicationLibrary("library.getState",params);
            require(reply.code==0,"page read failed");
            snapshot=std::move(reply.json);
        };
        measure("lastPageMs",20,readPage);
        result["pageBytes"]=snapshot.size();
        const auto page=Json::parse(snapshot);
        const auto& version=page.at("trackSnapshot");
        const auto request=Json{{"page",count/50},{"playlistId",page.at("playlistId")},
            {"session",version.at("session")},{"revision",version.at("revision")}}.dump();
        measure("trackPageMs",20,[&]{
            auto reply=musxi::applicationLibrary("library.getTrackPage",request);
            require(reply.code==0,"lightweight page failed");
            snapshot=std::move(reply.json);
        });
        require(Json::parse(snapshot).at("tracks")==page.at("tracks"),"lightweight page changed");
        result["trackPageBytes"]=snapshot.size();
        require(page.at("localPlaylists").at(0).at("count")==count &&
            page.at("trackCount")==count && page.at("tracks").size()==50 &&
            page.at("tracks").back().at("id")==last && snapshot.find("fixture/")==std::string::npos,
            "page boundary or redaction failed");
        localCatalog.replace(localTracks);
        measure("withoutFolderCountsMs",20,readPage);
        require(Json::parse(snapshot).at("tracks")==page.at("tracks"),"control page changed");
        localView=false;
        accountState.setConnected(true);
        cloudTracks=Json::array();
        for(int i=1;i<=count;++i)cloudTracks.push_back({{"id",std::to_string(i)},{"name","Track"}});
        const auto unchanged=cloudTracks;
        measure("compareUnchangedMs",5,[&]{cloudTrackRevision.replace(cloudTracks,unchanged);});
        const auto play=Json{{"source","library"},{"id",std::to_string(count)}}.dump();
        measure("acceptLastPlayMs",20,[&]{
            const auto generation=cloudGeneration;
            const auto reply=musxi::applicationLibrary("library.play",play);
            require(reply.code==0 && cloudGeneration>generation && libraryNextPlay.at("id")==std::to_string(count),
                "selection not scheduled");
        });
        report.push_back(std::move(result));
    }
    fs::remove(file);
    fs::remove(dir);
    std::cout<<report.dump()<<'\n';
    return 0;
}
