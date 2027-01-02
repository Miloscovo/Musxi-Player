// Application-owned local catalog; UI receives public rows, never filesystem paths.
constexpr UINT ImportLocalFolder=WM_APP+47;
bool localView=false,localActive=false,localLoaded=false,localImportPending=false;
int localCurrent=-1;
musxi::LibraryCatalog localCatalog;
const auto& localTracks=localCatalog.tracks();
const auto& localFolders=localCatalog.folders();
size_t localIdHighWater=0;
std::string localFolderId;
struct CatalogUpdate {
    musxi::LibraryCatalog catalog;
    std::set<std::string> removed;
    Json summary;
};
musxi::ScanTask<CatalogUpdate> localScan;
musxi::LibraryCallback removalReply;
std::future<void> retiredCatalog;
void requestPlaybackSave(const fs::path& file);
const Json* findLocalTrack(const std::string& id) {
    const auto index=localCatalog.indexOf(id);
    return index<0?nullptr:&localTracks[index];
}
bool localFormat(const fs::path& path) {
    auto extension=path.extension().wstring();CharLowerBuffW(extension.data(),static_cast<DWORD>(extension.size()));
    for(const auto* supported:{L".mp3",L".wav",L".flac",L".aac",L".m4a",L".mp4",L".ogg",L".oga",L".opus",L".wma",L".dsf"})
        if(extension==supported)return true;
    return false;
}
std::wstring localPathKey(const fs::path& path) {
    auto value=path.lexically_normal().wstring();CharLowerBuffW(value.data(),static_cast<DWORD>(value.size()));return value;
}
size_t localIdMaximum(const Json& tracks,const Json& folders,size_t number=0) {
    for(const auto* rows:{&tracks,&folders})for(const auto& row:*rows) {
        const auto id=row.value("id","");const auto colon=id.find(':');
        const auto digits=colon==std::string::npos?std::string{}:id.substr(colon+1);
        if(!digits.empty() && digits.find_first_not_of("0123456789")==std::string::npos)
            number=std::max(number,static_cast<size_t>(std::stoull(digits)));
    }
    return number;
}
struct CatalogRead {
    musxi::LibraryCatalog catalog;
    size_t highWater=0;
    bool found=false;
};
std::future<CatalogRead> localRead;
bool localBusy(){return localImportPending || localRead.valid() || localScan.valid();}

CatalogRead readLocalCatalog(const fs::path& file) {
    CatalogRead result;
    if(!fs::exists(file))return result;
    std::ifstream stream(file,std::ios::binary);Json saved;stream>>saved;
    if((saved.value("version",0)!=1 && saved.value("version",0)!=2) || !saved.at("tracks").is_array())throw std::runtime_error("Invalid catalog");
    for(const auto& row:saved.at("tracks")) {
        if(!row.at("id").is_string() || !row.at("path").is_string() || !row.at("name").is_string()
            || !row.at("duration").is_number() || !localFormat(fs::u8path(row.at("path").get<std::string>())))
            throw std::runtime_error("Invalid local track");
        const auto id=row.at("id").get<std::string>();
        if(id.rfind("local:",0)!=0 || id.size()<=6 || id.substr(6).find_first_not_of("0123456789")!=std::string::npos)
            throw std::runtime_error("Invalid local track ID");
        (void)std::stoull(id.substr(6));
    }
    auto rows=std::move(saved.at("tracks"));
    for(auto& row:rows)row["name"]=fs::u8path(row.at("path").get<std::string>()).filename().u8string();
    auto folders=saved.value("folders",Json::array());
    if(!folders.is_array())throw std::runtime_error("Invalid folders");
    for(const auto& folder:folders)
        if(!folder.at("id").is_string() || !folder.at("path").is_string() || !folder.at("name").is_string())throw std::runtime_error("Invalid folder");
    // Older catalogs did not record import roots; retain songs under their containing folders.
    if(saved.value("version",0)==1)for(auto& row:rows) {
        const auto folder=fs::u8path(row.at("path").get<std::string>()).parent_path();
        auto found=std::find_if(folders.begin(),folders.end(),[&](const Json& item){return localPathKey(fs::u8path(item.at("path").get<std::string>()))==localPathKey(folder);});
        if(found==folders.end()) {
            folders.push_back({{"id","local-folder:"+std::to_string(folders.size()+1)},{"path",folder.u8string()},{"name",folder.filename().u8string()}});
            found=std::prev(folders.end());
        }
        row["folders"]=Json::array({found->at("id")});
    }
    result.highWater=localIdMaximum(rows,folders,saved.value("idHighWater",size_t{}));
    result.catalog.replace(std::move(rows),std::move(folders));
    result.found=true;
    return result;
}
void loadLocalCatalog(const fs::path& file) {
    if(localLoaded)return;
    localLoaded=true;
    try {
        auto result=localRead.valid()?localRead.get():readLocalCatalog(file);
        if(!result.found)return;
        localIdHighWater=std::max(localIdHighWater,result.highWater);
        localCatalog.publish(result.catalog);
    } catch(...) {notice(L"本地音乐记录读取失败，请重新导入文件夹");}
}
void beginLocalRead(const fs::path& file) {
    if(localLoaded || localRead.valid())return;
    try {localRead=std::async(std::launch::async,readLocalCatalog,file);}
    catch(...) {loadLocalCatalog(file);}
}
bool stageLocalCatalog(const Json& rows,const fs::path& file,const Json& folders,size_t highWater) {
    auto temporary=file;temporary+=L".tmp";
    const auto maximum=localIdMaximum(rows,folders,highWater);
    // Serialize the existing array directly, without copying it into a second catalog.
    std::ofstream stream(temporary,std::ios::binary);
    stream<<R"({"version":2,"idHighWater":)"<<maximum<<R"(,"folders":)"<<folders.dump()
          <<R"(,"tracks":)"<<rows.dump()<<'}';
    stream.close();
    return !stream.fail();
}
bool commitLocalCatalog(const fs::path& file) {
    auto temporary=file;temporary+=L".tmp";
    return MoveFileExW(temporary.c_str(),file.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH);
}
bool saveLocalCatalog(const Json& rows,const fs::path& file,const Json& folders=Json::array(),size_t highWater=0) {
    return stageLocalCatalog(rows,file,folders,std::max(localIdHighWater,highWater)) && commitLocalCatalog(file);
}
// Only the application thread may replace the live file after accepting a scan.
CatalogUpdate stageLocalScan(Json result,const fs::path& file) {
    CatalogUpdate update;
    update.catalog.replace(std::move(result.at("tracks")),std::move(result.at("folders")));
    // All writers are excluded until the application thread consumes the future.
    if(result.value("rescan",false) || result.contains("removeId")) {
        for(const auto& row:localTracks) {
            const auto& id=row.at("id").get_ref<const std::string&>();
            if(update.catalog.indexOf(id)<0)update.removed.insert(id);
        }
    }
    result["staged"]=!localScan.cancelled.load() &&
        stageLocalCatalog(update.catalog.tracks(),file,update.catalog.folders(),result.at("idHighWater").get<size_t>());
    update.summary=std::move(result);
    return update;
}
Json scanLocalFolder(const fs::path& folder,Json existing,Json folders=Json::array(),size_t number=0,bool rescan=false) {
    number=localIdMaximum(existing,folders,number);
    const auto nextId=[&] {if(number==SIZE_MAX)throw std::overflow_error("Local ID limit");return std::to_string(++number);};
    const auto folderKey=localPathKey(folder);
    auto found=std::find_if(folders.begin(),folders.end(),[&](const Json& item){return localPathKey(fs::u8path(item.at("path").get<std::string>()))==folderKey;});
    if(found==folders.end()) {
        const auto name=folder.filename().empty()?folder.root_name():folder.filename();
        folders.push_back({{"id","local-folder:"+nextId()},{"path",folder.u8string()},{"name",name.u8string()}});
        found=std::prev(folders.end());
    }
    const auto folderId=found->at("id").get<std::string>();
    // Store positions, not references: adding tracks can reallocate the array.
    std::map<std::wstring,size_t> seen;
    for(size_t i=0;i<existing.size();++i)
        seen.emplace(localPathKey(fs::u8path(existing[i].at("path").get<std::string>())),i);
    std::set<std::wstring> foundPaths;
    size_t added=0,skipped=0,removed=0;std::error_code error;
    fs::recursive_directory_iterator it(folder,rescan?fs::directory_options::none:fs::directory_options::skip_permission_denied,error),end;
    if(error)throw std::runtime_error("无法读取所选文件夹");
    while(it!=end && !localScan.cancelled.load()) {
        const auto entry=*it;
        if(entry.is_symlink(error))it.disable_recursion_pending();
        if(!error && entry.is_regular_file(error) && !error && localFormat(entry.path())) {
            const auto key=localPathKey(entry.path());
            foundPaths.insert(key);
            const auto known=seen.find(key);
            if(known==seen.end())try {
                musxi::FfmpegDecoder decoder(&localScan.cancelled);decoder.open(entry.path().wstring());
                existing.push_back({{"id","local:"+nextId()},{"path",entry.path().u8string()},{"folders",Json::array({folderId})},
                    {"name",entry.path().filename().u8string()},{"artist","未知歌手"},{"album",""},{"cover",""},
                    {"duration",std::max<std::int64_t>(0,decoder.info().durationMs)},{"count",0},{"editable",false}});
                seen.emplace(key,existing.size()-1);++added;
            } catch(...) {++skipped;}
            else {
                auto& memberships=existing.at(known->second)["folders"];if(!memberships.is_array())memberships=Json::array();
                if(std::find(memberships.begin(),memberships.end(),folderId)==memberships.end())memberships.push_back(folderId);
            }
        }
        if(error && rescan)throw std::runtime_error("无法读取文件夹内容");
        error.clear();it.increment(error);
        if(error){if(rescan)throw std::runtime_error("无法读取文件夹内容");++skipped;error.clear();}
    }
    if(rescan) {
        if(localScan.cancelled.load())throw std::runtime_error("扫描已取消");
        for(auto& row:existing)if(!foundPaths.count(localPathKey(fs::u8path(row.at("path").get<std::string>())))) {
            auto& memberships=row["folders"];
            if(!memberships.is_array())continue;
            auto before=memberships.size();
            memberships.erase(std::remove(memberships.begin(),memberships.end(),Json(folderId)),memberships.end());
            removed+=before-memberships.size();
        }
        existing.erase(std::remove_if(existing.begin(),existing.end(),[](const Json& row){return row.value("folders",Json::array()).empty();}),existing.end());
    }
    return {{"tracks",existing},{"folders",folders},{"added",added},{"skipped",skipped},{"removed",removed},{"idHighWater",number}};
}
void startLocalScan(const fs::path& folder) {
    if(localScan.valid())throw std::runtime_error("正在导入音乐，请稍后再试");
    loadLocalCatalog(cloud::dataDir()/L"local-music.json");
    localScan.start([folder,file=cloud::dataDir()/L"local-music.json",number=localIdHighWater] {
        return stageLocalScan(scanLocalFolder(folder,localTracks,localFolders,number),file);
    });
}
void startLocalRescan(const std::string& id) {
    loadLocalCatalog(cloud::dataDir()/L"local-music.json");
    localScan.start([id,file=cloud::dataDir()/L"local-music.json",number=localIdHighWater]() mutable {
        auto rows=localTracks;
        const auto& folders=localFolders;
        size_t added=0,removed=0,skipped=0;
        for(const auto& folder:folders) {
            if(id!="musxi:local" && folder.at("id")!=id)continue;
            auto result=scanLocalFolder(fs::u8path(folder.at("path").get<std::string>()),std::move(rows),folders,number,true);
            rows=std::move(result["tracks"]);number=result.at("idHighWater").get<size_t>();
            added+=result.value("added",size_t{});removed+=result.value("removed",size_t{});skipped+=result.value("skipped",size_t{});
        }
        return stageLocalScan(Json{{"tracks",std::move(rows)},{"folders",folders},{"idHighWater",number},{"added",added},{"removed",removed},{"skipped",skipped},{"rescan",true}},file);
    });
}
void chooseLocalFolder() {
    IFileOpenDialog* dialog=nullptr;
    auto result=CoCreateInstance(CLSID_FileOpenDialog,nullptr,CLSCTX_INPROC_SERVER,IID_PPV_ARGS(&dialog));
    if(SUCCEEDED(result)) {
        FILEOPENDIALOGOPTIONS options{};result=dialog->GetOptions(&options);
        if(SUCCEEDED(result))result=dialog->SetOptions(options|FOS_PICKFOLDERS|FOS_FORCEFILESYSTEM|FOS_PATHMUSTEXIST);
        if(SUCCEEDED(result))result=dialog->SetTitle(L"导入音乐文件夹");
        if(SUCCEEDED(result))result=dialog->Show(GetActiveWindow());
        if(SUCCEEDED(result)) {
            IShellItem* item=nullptr;result=dialog->GetResult(&item);
            if(SUCCEEDED(result)) {
                PWSTR path=nullptr;result=item->GetDisplayName(SIGDN_FILESYSPATH,&path);
                if(SUCCEEDED(result))try {startLocalScan(fs::path(path));} catch(...) {result=E_FAIL;}
                CoTaskMemFree(path);item->Release();
            }
        }
        dialog->Release();
    }
    localImportPending=false;
    if(FAILED(result) && result!=HRESULT_FROM_WIN32(ERROR_CANCELLED))notice(L"无法导入音乐文件夹，请检查文件夹权限后重试");
}
bool inLocalFolder(const Json& row,const std::string& id) {
    const auto folders=row.value("folders",Json::array());
    return std::find(folders.begin(),folders.end(),id)!=folders.end();
}
CatalogUpdate prepareRemoval(const fs::path& file,const std::string& id,const std::string& folderId,
                             bool trackRemoval,size_t highWater) {
    auto tracks=localTracks,folders=localFolders;
    if(!trackRemoval)folders.erase(std::remove_if(folders.begin(),folders.end(),
        [&](const Json& row){return row.at("id")==folderId;}),folders.end());
    const bool allFolders=trackRemoval && folderId=="musxi:local";
    auto keep=tracks.begin();
    for(auto row=tracks.begin();row!=tracks.end();++row) {
        if(!trackRemoval || row->at("id")==id) {
            if(allFolders)continue;
            if(inLocalFolder(*row,folderId)) {
                auto& memberships=row->at("folders");
                memberships.erase(std::remove(memberships.begin(),memberships.end(),Json(folderId)),memberships.end());
                if(memberships.empty())continue;
            }
        }
        if(keep!=row)*keep=std::move(*row);
        ++keep;
    }
    tracks.erase(keep,tracks.end());
    Json result={{"removeId",id},{"trackRemoval",trackRemoval},{"idHighWater",highWater}};
    result["tracks"]=std::move(tracks);result["folders"]=std::move(folders);
    return stageLocalScan(std::move(result),file);
}
musxi::LibraryReply publishLocalUpdate(CatalogUpdate update) {
    const auto& result=update.summary;
    const bool removal=result.contains("removeId"),rescan=result.value("rescan",false);
    const bool saved=result.at("staged").get<bool>() && commitLocalCatalog(cloud::dataDir()/L"local-music.json");
    if(!saved && removal)return {503,"移除记录保存失败，请检查存储空间后重试",{}};
    if(!saved && rescan)throw std::runtime_error("保存失败");
    localIdHighWater=result.at("idHighWater").get<size_t>();
    localCatalog.publish(update.catalog);
    // Release large JSON trees outside the UI thread. Keep at most one outstanding release.
    if(update.catalog.tracks().size()>=1000) {
        try {retiredCatalog=std::async(std::launch::async,[](musxi::LibraryCatalog){},std::move(update.catalog));}
        catch(...) {} // Synchronous destruction is safe if a worker cannot be started.
    }
    if(removal || rescan) {
        if(removal)cancelGapless();else cancelLocalPreparation();
        if(!update.removed.empty())playbackQueue.removeMatching([&](const std::string& id){return update.removed.count(id);});
        if(update.removed.count(unplayableTrackId))cancelUnplayableSkip();
        localCurrent=localCatalog.indexOf(audioTrackId);
        requestPlaybackSave(cloud::dataDir()/L"playback-history.json");
    }
    if(removal) {
        const bool track=result.at("trackRemoval").get<bool>();
        if(!track && localFolderId==result.at("removeId"))localFolderId.clear();
        notice(track?L"已从歌单移除歌曲，磁盘文件未删除":L"已移除音乐文件夹，磁盘文件未删除");
        return {0,{},Json{{"id",libraryCommandReceipt()}}.dump()};
    }
    if(rescan) {
        notice(L"重新扫描完成：新增 "+std::to_wstring(result.value("added",size_t{}))+L" 首，移除 "+std::to_wstring(result.value("removed",size_t{}))+L" 首，跳过 "+std::to_wstring(result.value("skipped",size_t{}))+L" 个文件");
    } else notice(L"已导入 "+std::to_wstring(result.value("added",size_t{}))+L" 首歌曲，跳过 "+std::to_wstring(result.value("skipped",size_t{}))+
            L" 个无法读取的文件"+(saved?L"":L"；本机记录保存失败，请检查存储空间"));
    return {};
}
void localTick() {
    if(localRead.valid() && localRead.wait_for(std::chrono::milliseconds(0))==std::future_status::ready) {
        loadLocalCatalog(cloud::dataDir()/L"local-music.json");
        pendingChanges.library=true;
    }
    if(!localScan.ready())return;
    pendingChanges.library=true;
    auto callback=std::move(removalReply);
    removalReply={};
    musxi::LibraryReply reply;
    try {reply=publishLocalUpdate(localScan.take());}
    catch(...) {
        if(callback)reply={503,"移除记录保存失败，请检查存储空间后重试",{}};
        else notice(L"音乐文件夹扫描失败，请检查文件夹权限后重试");
    }
    if(callback)callback(std::move(reply));
}
void playLocal(int index,bool resetFailures=true) {
    if(index<0 || index>=static_cast<int>(localTracks.size()))return;
    const auto row=localTracks[index];
    const auto id=row.at("id").get<std::string>();
    const auto entry=playbackQueue.entryAt(playbackQueue.find(id));
    const auto path=fs::u8path(row.at("path").get<std::string>()).wstring();
    // A prepared boundary may have just changed the active track and cache owner.
    const auto beforeCancel=cloudGeneration;
    cancelGapless();
    if(beforeCancel!=cloudGeneration && entry && ordinaryOutput && ordinaryOutput->entry()==*entry &&
       ordinaryOutput->matches(audioBackend().snapshot()))return;
    // load() replaces the source. A separate unload can race ahead and destroy
    // the shared client before the new local request reaches the output thread.
    const bool replace=localActive && cloudTempPath.empty() && !playbackExclusive &&
        preferredOutputDevice.empty() && audioBackend().snapshot().playing;
    const auto generation=++cloudGeneration;
    libraryOperationId=++libraryReceiptSequence;playbackIntent.cancelPending();deferredAdvance.reset();
    if(resetFailures)cancelUnplayableSkip();else unplayableSkipAt=0;
    libraryQualityChange=false;discardPlatformRollback();
    libraryPlayPaused=false;libraryOperationKind="audio";libraryOperationStatus="pending";libraryOperationError.clear();
    if(!replace && !closeAudio()) {if(generation==cloudGeneration)failPlayback("无法释放上一首歌曲，请重试");return;}
    if(generation!=cloudGeneration)return;
    if(entry && playbackQueue.findEntry(*entry)<0) {failPlayback("歌曲已不在当前列表中，请刷新后重试");return;}
    onSleepTimerTrackChanged(id);
    if(sleepTimerArmedOpened)sleepTimerEntry=entry;
    playbackQueue.select(-1);
    playbackIntent.retarget(id);
    if(!loadAudioSource(path,id)) {
        if(generation==cloudGeneration) {
            failPlayback("无法打开本地歌曲，文件可能已移动或删除");
            if(entry && playbackQueue.findEntry(*entry)>=0 && scheduleFailedTrackSkip(id,0))notice(L"本地歌曲播放失败，正在尝试下一首");
        }
        return;
    }
    if(generation!=cloudGeneration)return;
    if(entry)commitPlaybackSelection({id,*entry},row,false);
    localActive=true;localCurrent=localCatalog.indexOf(id);currentQuality.clear();currentPlaybackTrack=row;
    cloudNowTitle=cloud::toWide(row.value("name",""));cloudNowArtist=cloud::toWide(row.value("artist",""));cloudNowCover.clear();
}
