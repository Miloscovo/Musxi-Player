// Included in namespace musxi after the legacy application implementation.
// A narrow adapter over existing business operations; no CEF dependencies.
namespace {
template<class Rows>
Json publicRows(const Rows& rows,size_t offset=0,size_t limit=100) {
    Json result=Json::array();
    for(size_t i=offset;i<rows.size() && i-offset<limit;++i) {
        const auto& row=rows[i];
        result.push_back({{"id",row.value("id","")},{"name",row.value("name","")},
            {"artist",row.value("artist","")},{"album",row.value("album","")},{"cover",row.value("cover","")},
            {"duration",row.value("duration",0.0)},{"count",row.value("count",0)},
            {"editable",row.value("editable",false)},{"platform",row.value("platform","")}});
        if(row.contains("platforms"))result.back()["platforms"]=row["platforms"];
        if(row.contains("favorite"))result.back()["favorite"]=row["favorite"];
        if(row.contains("platformLabel"))result.back()["platformLabel"]=row["platformLabel"];
    }
    return result;
}
std::string requiredText(const Json& p,const char* key,size_t limit=1024) {
    if(!p.contains(key) || !p[key].is_string()) throw std::invalid_argument("缺少字符串参数");
    auto s=p[key].get<std::string>();
    if(s.empty() || s.size()>limit) throw std::invalid_argument("参数长度无效");
    return s;
}
const Json* discoveryRow(const std::string& id,bool playlists) {
    for(auto entry=discoveryRows.begin();entry!=discoveryRows.end();++entry) {
        if((entry.key().find(":playlists")!=std::string::npos)!=playlists)continue;
        for(const auto& row:entry.value())if(row.value("id","")==id)return &row;
    }
    return nullptr;
}
bool platformConnected(const std::string& platform) {
    return accountState.platformConnected(platform);
}
bool knownTrack(const std::string& id) {
    if((opened && id==audioTrackId) || discoveryRow(id,false))return true;
    for(const auto* list:std::initializer_list<const Json*>{&searchTracks,&cloudTracks,&cloudQueue,&recentTracks})
        for(const auto& row:*list) if(row.value("id","")==id) return true;
    return false;
}
std::string visiblePlaylistId() {
    return localView?(localFolderId.empty()?"musxi:local":localFolderId):cloudPlaylistId;
}
std::string queueVersion() {
    static const auto session=std::to_string(GetCurrentProcessId())+"-"+std::to_string(GetTickCount64())+"-";
    return session+std::to_string(playbackQueue.revision());
}
Json trackSnapshot() {
    static const auto instance=std::to_string(GetCurrentProcessId())+"-"+std::to_string(GetTickCount64());
    return localView?localCatalog.version().snapshot(instance+"-local"):cloudTrackRevision.snapshot(instance+"-cloud");
}
bool playlistAccountReady(const std::string& id) {
    return accountState.playlistReady(id,playlistsRefreshing);
}
}
static LibraryReply runLibraryCommand(const std::string& name,const std::string& parameters,LibraryCallback* completion) {
    try {
        (void)applicationPlayerState(); // Assert Application thread affinity.
        const auto p=Json::parse(parameters);
        if(!p.is_object()) return {400,"参数必须为对象",{}};
        const auto reply=[](const Json& value)->LibraryReply {return {0,{},value.dump()};};
        if(name=="library.getPlaybackSettings") {
            if(!p.empty())return {400,"无效播放设置参数",{}};
            return reply(playbackSettingsSnapshot());
        }
        if(name=="library.setPlaybackSettings") {
            if(p.size()!=2)return {400,"无效播放设置参数",{}};
            if(!p.contains("outputDevice") || !p["outputDevice"].is_string())return {400,"无效输出设备",{}};
            const auto quality=requiredText(p,"defaultQuality"),device=p["outputDevice"].get<std::string>();
            if(!validDefaultQuality(quality) || device.size()>1024 || device.find('\0')!=std::string::npos)return {400,"无效播放设置",{}};
            const auto before=playbackSettingsSnapshot();
            if(!device.empty() && device!=preferredOutputDevice && std::none_of(before["devices"].begin(),before["devices"].end(),[&](const Json& row){return row["id"]==device;}))return {409,"输出设备已断开，请刷新设备列表",{}};
            cancelGapless();
            const auto result=audioBackend().setOutputDevicePreference(cloud::toWide(device));
            if(!result)return {503,"输出设备设置暂不可用",{}};
            if(!savePlaybackSettings(cloud::dataDir()/L"playback-settings.json",quality,device,playbackReplayGain,playbackExclusive)) {
                audioBackend().setOutputDevicePreference(cloud::toWide(preferredOutputDevice));return {500,"播放设置保存失败",{}};
            }
            defaultAudioQuality=quality;preferredOutputDevice=device;
            auto settings=before;settings["defaultQuality"]=quality;settings["outputDevice"]=device;return reply(settings);
        }
        if(name=="library.setReplayGain") {
            if(p.size()!=1 || !p.contains("enabled") || !p["enabled"].is_boolean())return {400,"无效响度均衡设置",{}};
            auto& backend=audioBackend();
            const auto enabled=p["enabled"].get<bool>();
            if(!savePlaybackSettings(cloud::dataDir()/L"playback-settings.json",defaultAudioQuality,preferredOutputDevice,enabled,playbackExclusive))
                return {500,"响度均衡设置保存失败",{}};
            playbackReplayGain=enabled;backend.setReplayGain(enabled);
            return reply(playbackSettingsSnapshot());
        }
        if(name=="library.setExclusiveMode") {
            if(p.size()!=1 || !p.contains("enabled") || !p["enabled"].is_boolean())return {400,"无效独占模式设置",{}};
            auto& backend=audioBackend();
            const auto enabled=p["enabled"].get<bool>();
            if(enabled!=playbackExclusive) {
                if(!savePlaybackSettings(cloud::dataDir()/L"playback-settings.json",defaultAudioQuality,preferredOutputDevice,playbackReplayGain,enabled))
                    return {500,"独占模式设置保存失败",{}};
                cancelGapless();cancelUnplayableSkip();
                playbackExclusive=enabled;backend.setExclusiveMode(enabled);
            }
            return reply(playbackSettingsSnapshot());
        }
        if(name=="library.setEqualizer") {
            if(p.size()!=1 || !p.contains("gains"))return {400,"无效均衡器参数",{}};
            musxi::EqualizerGains gains{};
            if(!parseEqualizerGains(p["gains"],gains))return {400,"均衡器频段增益须为 -12 至 +12 的整数",{}};
            if(!savePlaybackSettings(cloud::dataDir()/L"playback-settings.json",defaultAudioQuality,preferredOutputDevice,playbackReplayGain,playbackExclusive,gains))
                return {500,"均衡器设置保存失败",{}};
            playbackEqualizer=gains;
            audioBackend().setEqualizer(gains);
            return reply(playbackSettingsSnapshot());
        }
        if(name=="library.getAudioInfo") {
            if(!p.empty())return {400,"无效音频链路参数",{}};
            const auto info=audioBackend().outputInfo();
            std::string deviceName="系统默认";
            if(!info.outputDeviceId.empty()) {
                deviceName="不可用输出设备";
                for(const auto& device:musxi::audioOutputDevices()) {
                    if(device.id==info.outputDeviceId){deviceName=utf8(device.name);break;}
                }
            }
            const bool eqActive=playbackEqualizer[0]!=0 || playbackEqualizer[1]!=0 || playbackEqualizer[2]!=0;
            return reply({
                {"sampleRate",info.sampleRate},
                {"channels",info.channels},
                {"outputDeviceId",utf8(info.outputDeviceId)},
                {"outputDeviceName",deviceName},
                {"exclusiveMode",info.sampleRate>0?info.exclusive:false},
                {"replayGain",playbackReplayGain},
                {"equalizerActive",eqActive},
                {"equalizer",Json::array({playbackEqualizer[0],playbackEqualizer[1],playbackEqualizer[2]})},
                {"underruns",info.underruns}
            });
        }
        if(name=="library.getSleepTimer") {
            if(!p.empty())return {400,"无效定时关闭参数",{}};
            return reply(sleepTimerSnapshot());
        }
        if(name=="library.setSleepTimer") {
            if(!p.contains("mode") || !p["mode"].is_string())return {400,"无效定时关闭模式",{}};
            const auto mode=p["mode"].get<std::string>();
            if(mode=="off") {
                if(p.size()!=1)return {400,"无效定时关闭参数",{}};
                clearSleepTimer();
            } else if(mode=="end_of_track") {
                if(p.size()!=1)return {400,"无效定时关闭参数",{}};
                sleepTimerMode=SleepTimerMode::EndOfTrack;
                sleepTimerDeadlineMs=0;
                sleepTimerTargetEpochMs=0;
                sleepTimerArmedOpened=opened;
                sleepTimerTrackId=opened?audioTrackId:"";
                sleepTimerEntry=opened?playbackQueue.entryAt(cloudCurrent):std::nullopt;
                cancelGapless();
            } else if(mode=="minutes") {
                if(p.size()!=2 || !p.contains("minutes") || !p["minutes"].is_number_integer())return {400,"无效定时关闭时长",{}};
                int minutes=0;
                if(!parseJsonIntInRange(p["minutes"],1,480,minutes))return {400,"定时关闭时长须在 1 至 480 分钟之间",{}};
                const auto durationMs=static_cast<ULONGLONG>(minutes)*60000ULL;
                const auto epochMs=std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::system_clock::now().time_since_epoch()).count()+static_cast<std::int64_t>(durationMs);
                clearSleepTimer();
                sleepTimerMode=SleepTimerMode::Countdown;
                sleepTimerDeadlineMs=GetTickCount64()+durationMs;
                sleepTimerTargetEpochMs=epochMs;
            } else return {400,"无效定时关闭模式",{}};
            return reply(sleepTimerSnapshot());
        }
        if(name=="library.setPlaybackOrder") {
            if(p.size()!=1)return {400,"无效播放顺序参数",{}};
            const auto order=requiredText(p,"order");
            if(order!="sequential" && order!="random" && order!="repeat-one")return {400,"无效播放顺序",{}};
            if(playbackOrder!=order)cancelUnplayableSkip();
            playbackOrder=order;
            cancelGapless();
            return reply({{"id",libraryCommandReceipt()}});
        }
        if(name=="library.setPlatform") {
            if(p.size()!=2)return {400,"无效平台参数",{}};
            const auto id=requiredText(p,"id"),platform=requiredText(p,"platform");
            if(platform!="netease" && platform!="kugou" && platform!="qq")return {400,"无效播放平台",{}};
            if(!opened || id!=audioTrackId)return {409,"当前歌曲已切换",{}};
            if(id.rfind("local:",0)==0)return {409,"本地歌曲不支持切换平台",{}};
            if(externalTrack(id))return {409,"外置音源不支持切换内置播放平台",{}};
            if(libraryBusy() || cloudAudioInFlight() || !libraryNextPlay.is_null() || !platformRollback.path.empty())return {409,"正在处理请求，请稍后重试",{}};
            if(!platformConnected(platform))return {409,"请先登录目标平台",{}};
            if(!currentPlaybackTrack.is_object() || currentPlaybackTrack.value("id","")!=id)return {409,"当前歌曲信息不可用",{}};
            const auto dir=cloud::dataDir()/L"cloud-cache"/std::to_wstring(GetCurrentProcessId());
            if(!beginSourceSwitch(id,platform))return {409,"当前歌曲已切换",{}};
            cloudRequest({{"op","audio"},{"id",id},{"platform",platform},{"track",currentPlaybackTrack},{"cacheDir",dir.u8string()}});
            if(!cloudBusy()) {retainUnchangedSource();return {503,"无法请求播放源切换",{}};}
            libraryOperationId=++libraryReceiptSequence;libraryOperationKind="audio";libraryOperationStatus="pending";libraryOperationError.clear();
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.qualities" || name=="library.setQuality") {
            if(p.size()!=(name=="library.qualities"?1:2))return {400,"无效音质参数",{}};
            const auto id=requiredText(p,"id");
            if(!opened || id!=audioTrackId)return {409,"当前歌曲已切换",{}};
            if(id.rfind("local:",0)==0)return {409,"本地歌曲使用原始音质",{}};
            if(externalTrack(id))return {409,"外置音源使用扩展提供的音质",{}};
            if(!cloudConnected)return {409,"请先扫码登录",{}};
            if(libraryBusy() || cloudAudioInFlight() || !libraryNextPlay.is_null())return {409,"正在处理请求，请稍后重试",{}};
            Json request={{"op","qualities"},{"id",id}};
            if(name=="library.setQuality") {
                const auto quality=requiredText(p,"quality");
                if(!validAudioQuality(quality))return {400,"无效音质",{}};
                if(libraryQualities.value("id","")!=id || !libraryQualities.contains("options") ||
                    std::none_of(libraryQualities["options"].begin(),libraryQualities["options"].end(),[&](const Json& option){return option.value("id","")==quality;}))return {409,"请选择已确认可用的音质",{}};
                const auto dir=cloud::dataDir()/L"cloud-cache"/std::to_wstring(GetCurrentProcessId());
                if(!platformRollback.path.empty())return {409,"正在切换播放源，请稍后重试",{}};
                if(!beginSourceSwitch(id))return {409,"当前歌曲已切换",{}};
                request={{"op","audio"},{"id",id},{"quality",quality},{"cacheDir",dir.u8string()}};
            } else libraryQualities=Json::object();
            cloudRequest(request);
            if(!cloudBusy()) {
                if(name=="library.setQuality")retainUnchangedSource();
                return {503,"无法请求音质信息",{}};
            }
            libraryOperationId=++libraryReceiptSequence;libraryOperationKind=request.value("op","");libraryOperationStatus="pending";libraryOperationError.clear();
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.removeLocalFolder" || name=="library.removeLocalTrack") {
            const bool trackRemoval=name=="library.removeLocalTrack";
            if(p.size()!=(trackRemoval?2:1))return {400,"无效移除参数",{}};
            const auto id=requiredText(p,"id");
            const auto folderId=trackRemoval?requiredText(p,"playlistId"):id;
            const bool allFolders=trackRemoval && folderId=="musxi:local";
            if(localBusy() || !libraryNextPlay.is_null())return {409,"正在处理音乐，请稍后重试",{}};
            loadLocalCatalog(cloud::dataDir()/L"local-music.json");
            if(!allFolders && std::none_of(localFolders.begin(),localFolders.end(),[&](const Json& row){return row.at("id")==folderId;}))
                return {404,"本地文件夹不存在",{}};
            if(trackRemoval) {
                const auto* track=findLocalTrack(id);
                if(!track || (!allFolders && !inLocalFolder(*track,folderId)))return {404,"歌曲不在该本地歌单中",{}};
            }
            auto prepare=[file=cloud::dataDir()/L"local-music.json",id,folderId,trackRemoval,number=localIdHighWater] {
                return prepareRemoval(file,id,folderId,trackRemoval,number);
            };
            if(!completion)return publishLocalUpdate(prepare());
            localScan.start(std::move(prepare));
            removalReply=std::move(*completion);
            *completion={};
            return {};
        }
        if(name=="library.rescanLocal") {
            if(p.size()!=1)return {400,"无效扫描参数",{}};
            const auto id=requiredText(p,"id");
            if(localBusy() || !libraryNextPlay.is_null())return {409,"正在处理音乐，请稍后重试",{}};
            loadLocalCatalog(cloud::dataDir()/L"local-music.json");
            if(id!="musxi:local" && std::none_of(localFolders.begin(),localFolders.end(),[&](const Json& row){return row.at("id")==id;}))return {404,"本地文件夹不存在",{}};
            startLocalRescan(id);
            return reply({{"id",libraryCommandReceipt()}});
        }
        if(name=="library.importLocal") {
            if(!p.empty())return {400,"无效导入参数",{}};
            if(localBusy())return {409,"正在导入音乐，请稍后再试",{}};
            if(!applicationWindow)return {503,"文件夹选择器尚未就绪",{}};
            localImportPending=true;
            if(!PostMessageW(applicationWindow,ImportLocalFolder,0,0)) {localImportPending=false;return {500,"无法打开文件夹选择器",{}};}
            return reply({{"id",libraryCommandReceipt()}});
        }
        if(name=="library.open" && p.size()==1 && p.value("id","")=="musxi:local") {
            libraryNextOpen=nullptr;
            if(!localRead.valid())loadLocalCatalog(cloud::dataDir()/L"local-music.json");
            localView=true;
            localFolderId.clear();
            return reply({{"id",libraryCommandReceipt()}});
        }
        if(name=="library.open" && p.size()==1 && p.value("id","").rfind("local-folder:",0)==0) {
            loadLocalCatalog(cloud::dataDir()/L"local-music.json");
            const auto id=requiredText(p,"id");
            if(std::none_of(localFolders.begin(),localFolders.end(),[&](const Json& row){return row.at("id")==id;}))return {404,"本地歌单不存在",{}};
            libraryNextOpen=nullptr;
            localView=true;localFolderId=id;
            return reply({{"id",libraryCommandReceipt()}});
        }
        if(name=="library.playPlaylist") {
            if(p.size()!=1)return {400,"无效歌单播放参数",{}};
            const auto id=requiredText(p,"id");
            const auto currentId=visiblePlaylistId();
            if(id!=currentId)return {409,"歌单已切换，请重试",{}};
            if(!localView && !cloudConnected && !externalTrack(id))return {409,"请先扫码登录",{}};
            if(!localView && !playlistJob.complete())return {409,"请等待歌单完整加载后播放整个歌单",{}};
            if(!libraryNextPlay.is_null() || (cloudBusy() && cloudOperation!="audio" && !cloudPlaybackMessage()))return {409,"正在处理请求，请稍后重试",{}};
            const auto tracks=localView?localCatalog.view(localFolderId):TrackView(cloudTracks);
            if(!tracks.size())return {409,"歌单中暂无歌曲",{}};
            const auto previousSize=cloudQueue.size();
            playbackQueue.appendPlaylist(tracks);
            const auto result=applicationLibrary("library.play",Json{{"source","queue"},{"id",tracks[0].value("id","")}}.dump());
            if(result.code!=0)playbackQueue.truncate(previousSize);
            return result;
        }
        if(name=="library.discover") {
            if(p.size()!=3)return {400,"无效推荐参数",{}};
            const auto platform=requiredText(p,"platform",12),kind=requiredText(p,"kind",12),token=requiredText(p,"token",64);
            if((platform!="kugou" && platform!="netease" && platform!="qq") || (kind!="songs" && kind!="playlists") ||
               token.find_first_not_of("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-")!=std::string::npos)
                return {400,"无效推荐参数",{}};
            if(kind=="songs" && !platformConnected(platform))return {409,"请先登录音乐平台",{}};
            const auto key=platform+":"+kind;
            const auto cached=discoveryResponses.find(key);
            if(cached!=discoveryResponses.end() && cached->value("token","")==token && cached->value("status","")!="pending") {
                const auto status=cached->value("status","");
                return reply({{"status",status},{"rows",status=="completed"?publicRows(discoveryRows.at(key),0,1000):Json::array()}});
            }
            if(!libraryBusy() && libraryNextPlay.is_null() && libraryNextOpen.is_null() && libraryNextDiscoveryAction.is_null()) {
                discoveryRequestKey=key;discoveryRequestToken=token;
                cloudRequest({{"op","discovery"},{"platform",platform},{"kind",kind},{"token",token}});
                if(!cloudBusy())return {503,"推荐暂不可用",{}};
            }
            return reply({{"status","pending"},{"rows",Json::array()}});
        }
        if(name=="library.playDiscovery") {
            if(p.size()!=2)return {400,"无效推荐播放参数",{}};
            const auto platform=requiredText(p,"platform",12),id=requiredText(p,"id");
            if(!platformConnected(platform))return {409,"请先登录音乐平台",{}};
            const auto rows=discoveryRows.find(platform+":songs");
            if(rows==discoveryRows.end())return {404,"歌曲已不在当前推荐中",{}};
            const auto song=std::find_if(rows->begin(),rows->end(),[&](const Json& row){return row.value("id","")==id;});
            if(song==rows->end())return {404,"歌曲已不在当前推荐中",{}};
            enqueuePlayedTrack(*song);
            schedulePlayback({{"source","queue"},{"id",id}});
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.getTrackPage") {
            if(p.size()!=4 || !p.contains("page") || !p.at("page").is_number_integer() || p.at("page")<1 || p.at("page")>100000 ||
                !p.contains("playlistId") || !p.at("playlistId").is_string() || !p.contains("session") || !p.at("session").is_string() ||
                !p.contains("revision") || !p.at("revision").is_number_unsigned())return {400,"无效歌单分页参数",{}};
            const auto snapshot=trackSnapshot();
            if(p.at("playlistId")!=visiblePlaylistId() || p.at("session")!=snapshot.at("session") || p.at("revision")!=snapshot.at("revision"))
                return {409,"歌单已更新，请重新读取",{}};
            const auto tracks=localView?localCatalog.view(localFolderId):TrackView(cloudTracks);
            const auto page=p.at("page").get<size_t>();
            return reply({{"page",page},{"playlistId",visiblePlaylistId()},{"trackSnapshot",snapshot},{"tracks",publicRows(tracks,(page-1)*50,50)}});
        }
        if(name=="library.getQueuePage") {
            if(p.size()!=2 || !p.contains("page") || !p.at("page").is_number_unsigned() ||
               p.at("page")<1 || p.at("page")>100000 || !p.contains("version") || !p.at("version").is_string())
                return {400,"无效队列分页参数",{}};
            if(p.at("version")!=queueVersion())return {409,"播放队列已更新，请重新读取",{}};
            const auto page=p.at("page").get<size_t>();
            return reply({{"page",page},{"version",queueVersion()},{"queue",publicRows(cloudQueue,(page-1)*50,50)}});
        }
        if(name=="library.getState") {
            const bool paged=p.contains("pagedQueue");
            if(p.size()!=size_t(paged)+p.count("page") || (paged && p.at("pagedQueue")!=true))return {400,"无效参数",{}};
            const bool lazy=paged && cloudQueue.size()>50;
            if(p.contains("page") && !p["page"].is_number_integer()) return {400,"页码必须为整数",{}};
            const int page=p.value("page",1);if(page<1 || page>100000) return {400,"无效页码",{}};
            const auto tracks=localView?localCatalog.view(localFolderId):TrackView(cloudTracks);
            std::string localName="本地音乐";
            for(const auto& folder:localFolders)if(folder.at("id")==localFolderId)localName=folder.at("name").get<std::string>();
            Json platforms=Json::array();
            Json menuProviders=Json::array();
            for(const auto& provider:libraryMenu.value("providers",Json::array()))
                menuProviders.push_back({{"platform",provider.value("platform","")},{"liked",provider.value("liked",false)},
                    {"canFavorite",provider.value("canFavorite",false)},{"playlists",publicRows(provider.value("playlists",Json::array()))}});
            if(opened && audioTrackId.rfind("local:",0)!=0) {
                std::set<std::string> available{std::string(musicPlatformOf(audioTrackId))};
                if(currentPlaybackTrack.is_object() && currentPlaybackTrack.value("id","")==audioTrackId)
                    for(const auto& source:currentPlaybackTrack.value("sources",Json::array()))available.emplace(musicPlatformOf(source.value("id","")));
                for(const auto* platform:{"netease","kugou","qq"})if(available.count(platform))platforms.push_back(platform);
                const auto external=externalMusicPlatform(audioTrackId);
                if(!external.empty())platforms.push_back(external);
            }
            const bool foregroundBusy=libraryJob.active() || cloudAudioInFlight() || (cloudBusy() && !cloudPlaybackMessage() && cloudOperation!="audio_prepare" && cloudOperation!="audio_prepared" && cloudOperation!="audio_cancel" && !playlistJob.isMessage(cloudOperation) && cloudOperation!="startup" && cloudOperation!="startup_state" && cloudOperation!="discovery");
            auto playlists=publicRows(cloudPlaylists,0,10000);
            for(const auto& entry:externalCollections)
                for(auto& row:publicRows(entry.second,0,1000))playlists.push_back(std::move(row));
            Json state={{"connected",cloudConnected},{"busy",localView?localBusy():(foregroundBusy || !libraryNextPlay.is_null() || !libraryNextOpen.is_null())},
                {"user",utf8(cloudUser)},{"status",utf8(cloudStatus)},{"notice",utf8(toast)},
                {"accounts",cloudAccounts},{"loginPlatform",loginPlatform},{"qr",libraryQr},{"avatar",libraryAvatar},{"playlists",std::move(playlists)},{"localPlaylists",localCatalog.playlists()},
                {"pairing",{{"status",pairingState.status},{"mode",pairingState.mode},{"platforms",pairingState.platforms},
                    {"qr",pairingState.qr},{"code",pairingState.code},{"computerName",pairingState.computerName},
                    {"expiresAt",pairingState.expiresAt},{"results",pairingState.results},{"error",pairingState.error}}},
                {"tracks",publicRows(tracks,(page-1)*50,50)},{"trackCount",tracks.size()},{"favoritesCount",cloudFavoritesCount},
                {"playlistLoading",localView?localRead.valid():playlistJob.loading()},{"playlistIncomplete",!localView && playlistJob.incomplete()},
                {"playlistsRefreshing",playlistsRefreshing},{"favoritesCountKnown",favoritesCountKnown},
                {"playlistId",visiblePlaylistId()},{"trackSnapshot",trackSnapshot()},{"playlistName",localView?localName:utf8(cloudPlaylistName)},
                {"search",publicRows(searchTracks,0,searchTracks.size())},{"keywords",searchQuery},{"searchPage",searchPage},
                {"searchMore",searchMore},{"searchTotal",searchTotal},
                {"queue",publicRows(cloudQueue,0,lazy?0:cloudQueue.size())},{"queueCurrentId",opened?audioTrackId:""},{"queueVersion",queueVersion()},
                {"recent",publicRows(recentTracks,0,500)},
                {"playbackOrder",playbackOrder},
                {"qualities",{{"id",libraryQualities.value("id","")},{"current",opened?currentQuality:""},{"options",libraryQualities.value("options",Json::array())}}},
                {"now",{{"name",opened?utf8(cloudNowTitle):""},{"artist",opened?utf8(cloudNowArtist):""},{"cover",opened?cloudNowCover:""},
                    {"platform",opened?musicPlatformOf(audioTrackId):std::string_view{}},
                    {"platformLabel",opened && currentPlaybackTrack.is_object()?currentPlaybackTrack.value("platformLabel",""):""},
                    {"platforms",platforms},
                    {"liked",opened && libraryNowMenu.value("id","")==audioTrackId && libraryNowMenu.value("liked",false)},
                    {"canFavorite",opened && libraryNowMenu.value("id","")==audioTrackId && libraryNowMenu.value("canFavorite",false)}}},
                {"menu",{{"id",libraryMenu.value("id","")},{"liked",libraryMenu.value("liked",false)},
                    {"canFavorite",libraryMenu.value("canFavorite",false)},{"playlists",publicRows(libraryMenu.value("playlists",Json::array()))},
                    {"providers",menuProviders}}},
                {"operation",{{"id",std::to_string(libraryOperationId)},{"status",libraryOperationStatus},
                    {"kind",libraryOperationKind},{"error",libraryOperationError}}}};
            if(lazy) {
                const int index=opened && cloudCurrent>=0 && size_t(cloudCurrent)<cloudQueue.size() &&
                    cloudQueue[cloudCurrent].value("id","")==audioTrackId?cloudCurrent:-1;
                state["queueSnapshot"]={{"version",queueVersion()},{"count",cloudQueue.size()},{"currentIndex",index}};
            }
            return reply(state);
        }
        if(name=="library.image") {
            if(p.size()!=1 && !(p.size()==2 && p.contains("size"))) return {400,"无效图片参数",{}};
            if(p.contains("size") && (!p.at("size").is_number_integer() || (p.at("size")!=300 && p.at("size")!=1200))) return {400,"无效图片尺寸",{}};
            const auto url=requiredText(p,"url",2048);bool known=url==cloudNowCover;
            for(const auto* rows:std::initializer_list<const Json*>{&cloudTracks,&searchTracks,&cloudPlaylists,&cloudQueue,&recentTracks})
                for(const auto& row:*rows) if(row.value("cover","")==url) known=true;
            if(!known)for(const auto& rows:discoveryRows)for(const auto& row:rows)if(row.value("cover","")==url)known=true;
            if(!known) return {403,"只允许加载媒体库中的封面",{}};
            const CoverKey key{url,p.value("size",1200)};
            auto found=coverCache.find(key);
            if(found!=coverCache.end() && !found->second->data.empty()) return reply(found->second->data);
            if(webWantedCovers.size()<256 || webWantedCovers.count(key)) webWantedCovers[key]=GetTickCount64()+30000;
            return reply("");
        }
        if(name=="library.lyricsMatch")return reply(requestMatch(p));
        if(name=="library.lyrics") {
            if(p.size()!=2 && !(p.size()==3 && p.contains("retryTranslation") && p["retryTranslation"].is_boolean()))return {400,"无效歌词参数",{}};
            const auto source=requiredText(p,"source"),id=requiredText(p,"id");
            if(source!="search" && source!="library" && source!="queue" && source!="local" && source!="recent")return {400,"无效列表",{}};
            if(id.rfind("local:",0)==0) {if(!findLocalTrack(id))return {404,"本地歌曲不存在",{}};}
            else if(!knownTrack(id))return {404,"歌曲不存在",{}};
            return reply(requestLyrics(source,id,p.value("retryTranslation",false)));
        }
        if(name=="library.pairStart") {
            if(cloudBusy() && cloudOperation=="import_sessions") return {409,"正在导入账号，请等待完成",{}};
            if(p.size()<1 || p.size()>2 || !p.contains("mode") || !p["mode"].is_string()) return {400,"无效配对参数",{}};
            const auto mode=p["mode"].get<std::string>();
            if(mode!="multi" && mode!="single") return {400,"无效配对模式",{}};
            Json platforms=Json::array();
            if(mode=="single") {
                if(p.size()!=2) return {400,"单平台配对缺少平台参数",{}};
                const auto platform=requiredText(p,"platform");
                if(platform!="netease" && platform!="kugou" && platform!="qq")
                    return {400,"该平台暂未开放手机扫码导入",{}};
                platforms.push_back(platform);
            } else {
                if(p.size()!=1) return {400,"多平台配对参数无效",{}};
                platforms.push_back("netease");
                platforms.push_back("kugou");
                platforms.push_back("qq");
            }
            pairStart(mode,platforms);
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.pairStop") {
            if(!p.empty()) return {400,"无效取消配对参数",{}};
            if(cloudBusy() && cloudOperation=="import_sessions") return {409,"正在导入账号，请等待完成",{}};
            pairStop();
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.cancel") {
            if(!p.empty()) return {400,"无效取消参数",{}};
            cancelUnplayableSkip();
            if(libraryOperationStatus=="pending" && libraryOperationKind=="audio") {
                const auto generation=cloudGeneration;
                const bool switching=libraryQualityChange;
                const auto audio=audioBackend().snapshot();
                if(platformRollback.generation==generation) {
                    restorePlatformSource();
                    if(!opened || blockedAudioOpen)return reply({{"id",std::to_string(libraryOperationId)}});
                } else if(!switching && audio.pending && playbackOwnsAudio(audio) && !discardAudioOutput()) {
                    if(generation==cloudGeneration)failPlayback("无法释放已取消的音频，请重试");
                    return reply({{"id",std::to_string(libraryOperationId)}});
                }
                if(generation!=cloudGeneration)return reply({{"id",std::to_string(libraryOperationId)}});
                ++cloudGeneration;playbackIntent.cancelPending();libraryOperationStatus="cancelled";
                libraryOperationError.clear();
                if(platformRollback.restoring)platformRollback.generation=libraryPlayGeneration=cloudGeneration;
                else if(switching)retainUnchangedSource();
            }
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.recentRemove" || name=="library.recentClear") {
            if(name=="library.recentClear") {if(!p.empty())return {400,"无效清空参数",{}};recentTracks=Json::array();}
            else {
                if(p.size()!=1)return {400,"无效移除参数",{}};
                const auto id=requiredText(p,"id");
                recentTracks.erase(std::remove_if(recentTracks.begin(),recentTracks.end(),[&](const Json& row){return row.value("id","")==id;}),recentTracks.end());
            }
            requestPlaybackSave(cloud::dataDir()/L"playback-history.json");
            return reply({{"id",libraryCommandReceipt()}});
        }
        if(name=="library.play" && p.value("source","")=="recent") {
            if(p.size()!=2)return {400,"无效播放参数",{}};
            const auto id=requiredText(p,"id");
            const auto found=std::find_if(recentTracks.begin(),recentTracks.end(),[&](const Json& row){return row.value("id","")==id;});
            if(found==recentTracks.end())return {404,"歌曲不在最近播放中",{}};
            const auto previousSize=cloudQueue.size();enqueuePlayedTrack(*found);
            const auto result=applicationLibrary("library.play",Json{{"source","queue"},{"id",id}}.dump());
            if(result.code!=0)playbackQueue.truncate(previousSize);
            return result;
        }
        if(name=="library.queueMove") {
            gaplessAdopt();
            if(p.size()!=3 || !p.contains("fromIndex") || !p.contains("toIndex") || !p.contains("version") ||
               !p["fromIndex"].is_number_integer() || !p["toIndex"].is_number_integer() || !p["version"].is_string())
                return {400,"无效队列排序参数",{}};
            if(!libraryNextPlay.is_null())return {409,"正在准备播放，请稍后重试",{}};
            if(p["version"].get<std::string>()!=queueVersion())return {409,"播放队列已更新，请重试",{}};
            const int count=static_cast<int>(cloudQueue.size());
            int fromIndex=0,toIndex=0;
            if(count<=0 || !parseJsonIntInRange(p["fromIndex"],0,count-1,fromIndex) ||
               !parseJsonIntInRange(p["toIndex"],0,count-1,toIndex))return {400,"队列索引超出范围",{}};
            if(fromIndex==toIndex)
                return reply({{"id",std::to_string(libraryOperationId)},{"version",queueVersion()},{"currentIndex",cloudCurrent}});
            if(!playbackQueue.move(fromIndex,toIndex))return {400,"队列移动失败",{}};
            cancelGapless();
            requestPlaybackSave(cloud::dataDir()/L"playback-history.json");
            return reply({{"id",std::to_string(libraryOperationId)},{"version",queueVersion()},{"currentIndex",cloudCurrent}});
        }
        if(name=="library.queueNext" || name=="library.queueRemove" || name=="library.queueClear") {
            gaplessAdopt();
            if(name=="library.queueClear") {
                if(!p.empty())return {400,"无效清空参数",{}};
            } else if(p.size()!=(name=="library.queueNext"?2:1))return {400,"无效队列参数",{}};
            if(!libraryNextPlay.is_null())return {409,"正在准备播放，请稍后重试",{}};
            if(name=="library.queueClear") {
                if(sleepTimerArmedOpened)onSleepTimerTrackChanged({});
                playbackQueue.clear();deferredAdvance.reset();cancelUnplayableSkip();
            }
            else {
                const auto id=requiredText(p,"id");
                if(name=="library.queueRemove") {
                    if(!playbackQueue.remove(id))return {404,"歌曲不在播放列表中",{}};
                    if(id==unplayableTrackId)cancelUnplayableSkip();
                } else {
                    const auto source=requiredText(p,"source");
                    if(source!="search" && source!="library" && source!="local" && source!="recent" && source!="discovery")return {400,"无效列表",{}};
                    const Json* row=nullptr;
                    if(source=="local")row=findLocalTrack(id);
                    else if(source=="discovery")row=discoveryRow(id,false);
                    else {
                        const auto& list=source=="recent"?recentTracks:source=="search"?searchTracks:cloudTracks;
                        for(const auto& entry:list)if(entry.value("id","")==id){row=&entry;break;}
                    }
                    if(!row)return {404,"歌曲不在当前列表",{}};
                    if(!playbackQueue.insertNext(*row,opened?playingQueueId():""))
                        return {409,"这首歌曲正在播放",{}};
                    notice(L"已加入下一首播放");
                }
            }
            cancelGapless();
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.play" || name=="library.skip") {
            const auto source=p.value("source","");
            const int queued=source=="queue"?playbackQueue.find(p.value("id","")):-1;
            if(name=="library.play" && (source=="local" || (queued>=0 && cloudQueue[queued].value("id","").rfind("local:",0)==0))) {
                if(p.size()!=2)return {400,"无效播放参数",{}};
                const auto id=requiredText(p,"id");
                const int localIndex=localCatalog.indexOf(id);
                if(localIndex<0)return {404,"本地歌曲不存在",{}};
                if(source=="local")enqueuePlayedTrack(localTracks[localIndex]);
                playLocal(localIndex);
                return reply({{"id",std::to_string(libraryOperationId)}});
            }
            if(name=="library.play" && !cloudConnected &&
                (!p.contains("id") || !p.at("id").is_string() || !externalTrack(p.at("id").get<std::string>())))
                return {409,"请先扫码登录",{}};
            Json next;
            if(name=="library.skip") {
                if(p.size()!=1 || !p.contains("delta") || !p["delta"].is_number_integer()) return {400,"无效切歌参数",{}};
                const int delta=p["delta"].get<int>();if(delta!=1 && delta!=-1) return {400,"无效方向",{}};
                // A device transition can precede the next application poll.
                settleGaplessBoundary();
                if(cloudQueue.empty()) return {409,"播放队列为空",{}};
                // After an unplayable song, continue from it rather than retrying it.
                int base=unplayableQueueIndex();if(base<0)base=cloudCurrent;
                if(libraryOperationStatus=="pending" && libraryOperationKind=="audio") {
                    const int pending=pendingPlaybackIndex();
                    if(pending>=0)base=pending;
                }
                const int index=nextQueueIndex(delta,base);
                if(cloudQueue[index].value("id","").rfind("local:",0)==0) {
                    const auto id=cloudQueue[index].value("id","");
                    const int localIndex=localCatalog.indexOf(id);
                    if(localIndex<0)return {404,"本地歌曲不存在",{}};
                    playLocal(localIndex);return reply({{"id",std::to_string(libraryOperationId)}});
                }
                next={{"source","queue"},{"id",cloudQueue[index].value("id","")}};
            } else {
                if(p.size()!=2) return {400,"无效播放参数",{}};
                const auto id=requiredText(p,"id");
                if(source!="search" && source!="library" && source!="queue") return {400,"无效列表",{}};
                const auto& list=source=="search"?searchTracks:source=="queue"?cloudQueue:cloudTracks;
                const auto selected=source=="queue"?(queued<0?list.end():list.begin()+queued):std::find_if(list.begin(),list.end(),[&](const Json& row){return row.value("id","")==id;});
                if(selected==list.end())return {404,"歌曲不在当前列表",{}};
                next={{"source",source},{"id",id}};
                if(source!="queue")next["track"]=*selected;
            }
            if(!cloudConnected && !externalTrack(next.value("id",""))) return {409,"请先扫码登录",{}};
            if(cloudBusy() && (cloudOperation=="init" || cloudOperation=="logout")) return {409,"正在验证账号，请稍后重试",{}};
            schedulePlayback(std::move(next));
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.sourceCollections" ||
            (name=="library.search" && p.contains("extensionId")) ||
            (name=="library.open" && externalTrack(p.value("id","")))) {
            if(!hostHooks.musicSource)return {404,"外置音源运行期不可用",{}};
            if(libraryBusy() || cloudAudioInFlight() || !libraryNextPlay.is_null())return {409,"正在处理请求，请稍后重试",{}};
            if(name=="library.sourceCollections" && p.size()==1) {
                requestMusicSource({{"op","collections"},{"id",requiredText(p,"extensionId",95)}});
            } else if(name=="library.search" && p.size()==3 && p.contains("page") && p["page"].is_number_integer()) {
                const auto query=requiredText(p,"keywords",360);const auto page=p.at("page").get<int>();
                if(page<1 || page>10000 || query.find_first_not_of(" \t\r\n")==std::string::npos)return {400,"无效搜索内容",{}};
                requestMusicSource({{"op","search"},{"id",requiredText(p,"extensionId",95)},{"keywords",query},{"page",page}});
            } else if(name=="library.open" && p.size()==1) {
                const auto id=requiredText(p,"id");
                const Json* collection=nullptr;
                for(const auto& entry:externalCollections)for(const auto& row:entry.second)
                    if(row.at("id")==id)collection=&row;
                if(!collection)return {404,"找不到外置音源歌单，请重新加载",{}};
                localView=false;playlistJob.reset();
                requestMusicSource({{"op","tracks"},{"id",id},{"name",collection->at("name")}});
            } else return {400,"无效外置音源参数",{}};
            libraryOperationId=++libraryReceiptSequence;libraryOperationKind=cloudOperation;libraryOperationStatus="pending";libraryOperationError.clear();
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        if(name=="library.open" && cloudBusy() && (playlistJob.isMessage(cloudOperation) || cloudOperation=="startup" || cloudOperation=="startup_state" || cloudOperation=="discovery")) {
            if(p.size()!=1)return {400,"无效歌单参数",{}};
            const auto id=requiredText(p,"id");
            if(!discoveryRow(id,true)) {
                if(!cloudConnected)return {409,"请先扫码登录",{}};
                if(!playlistAccountReady(id))return {409,"此平台账号或歌单尚未验证完成",{}};
                if(id!="musxi:cloud-favorites" && std::none_of(cloudPlaylists.begin(),cloudPlaylists.end(),[&](const Json& row){return row.value("id","")==id;}))return {404,"歌单不存在",{}};
            }
            libraryNextOpen=p;libraryOperationId=++libraryReceiptSequence;libraryOperationKind="tracks";libraryOperationStatus="pending";libraryOperationError.clear();
            return reply({{"id",std::to_string(libraryOperationId)}});
        }
        const bool deferForDiscovery=(name=="library.search" || name=="library.login") && cloudBusy() && cloudOperation=="discovery";
        if(libraryJob.active() || (cloudBusy() && !deferForDiscovery) || cloudAudioInFlight() || !libraryNextPlay.is_null() || !libraryNextDiscoveryAction.is_null()) return {409,"正在处理请求，请稍后重试",{}};
        const auto deferAction=[&](Json next) {
            libraryOperationId=++libraryReceiptSequence;libraryOperationKind=next.value("op","");libraryOperationStatus="pending";libraryOperationError.clear();
            libraryNextDiscoveryAction=std::move(next);
            return reply({{"id",std::to_string(libraryOperationId)}});
        };
        Json request;
        if(name=="library.search") {
            if(p.size()!=2) return {400,"无效搜索参数",{}};
            if(!p.contains("page") || !p["page"].is_number_integer()) return {400,"页码必须为整数",{}};
            auto query=requiredText(p,"keywords",360);int page=p.value("page",1);
            if(page<1 || page>10000 || query.find_first_not_of(" \t\r\n")==std::string::npos) return {400,"无效搜索内容",{}};
            request={{"op","search"},{"keywords",query},{"page",page}};
            if(deferForDiscovery)return deferAction(std::move(request));
        } else if(name=="library.open") {
            if(p.size()!=1) return {400,"无效歌单参数",{}};
            const auto id=requiredText(p,"id");
            const auto* recommended=discoveryRow(id,true);
            if(!recommended) {
                if(!cloudConnected)return {409,"请先扫码登录",{}};
                if(!playlistAccountReady(id))return {409,"此平台账号或歌单尚未验证完成",{}};
                if(id!="musxi:cloud-favorites" && std::none_of(cloudPlaylists.begin(),cloudPlaylists.end(),[&](const Json& r){return r.value("id","")==id;}))return {404,"歌单不存在",{}};
            }
            libraryNextOpen=nullptr;
            localView=false;
            resetCloudPlaylist(id);cloudPlaylistName=recommended?cloudText(*recommended,"name"):L"云端收藏整合";
            for(const auto& row:cloudPlaylists)if(row.value("id","")==id)cloudPlaylistName=cloudText(row,"name");
            request=playlistJob.start(id);
        } else if(name=="library.menu" || name=="library.favorite" || name=="library.add") {
            auto id=requiredText(p,"id");if(!knownTrack(id)) return {404,"歌曲不存在",{}};
            if(externalTrack(id)) {
                Json operation={{"id",id}};
                if(name=="library.menu" && p.size()==1)operation["op"]="song_menu";
                else if(name=="library.favorite" && p.size()==2 && p.contains("enabled") && p.at("enabled").is_boolean() &&
                    libraryMenu.value("id","")==id && libraryMenu.value("canFavorite",false)){
                    operation.update(Json{{"op","favorite"},{"enabled",p.at("enabled")}});
                } else if(name=="library.add" && p.size()==2 && libraryMenu.value("id","")==id){
                    const auto collection=requiredText(p,"playlistId");
                    const auto& lists=libraryMenu.at("playlists");
                    if(std::none_of(lists.begin(),lists.end(),[&](const Json& row){return row.at("id")==collection;}))
                        return {409,"此外置音源歌单不可编辑",{}};
                    operation.update(Json{{"op","add"},{"playlistId",collection}});
                } else return {409,"此外置音源操作不可用",{}};
                requestMusicSource(std::move(operation));
                libraryOperationId=++libraryReceiptSequence;libraryOperationKind=cloudOperation;libraryOperationStatus="pending";libraryOperationError.clear();
                return reply({{"id",std::to_string(libraryOperationId)}});
            }
            auto sourceId=id;
            if(opened && currentPlaybackTrack.is_object())for(const auto& source:currentPlaybackTrack.value("sources",Json::array()))
                if(source.value("id","")==id)sourceId=audioTrackId;
            if(name=="library.menu") {
                if(p.size()!=1) return {400,"无效菜单参数",{}};
                Json track=currentPlaybackTrack.is_object() && currentPlaybackTrack.value("id","")==sourceId?currentPlaybackTrack:Json(nullptr);
                if(track.is_null())for(const auto* rows:std::initializer_list<const Json*>{&searchTracks,&cloudTracks,&cloudQueue,&recentTracks})for(const auto& row:*rows)if(row.value("id","")==id)track=row;
                if(track.is_null())if(const auto* found=discoveryRow(id,false))track=*found;
                request={{"op","song_menu"},{"id",sourceId},{"menuId",id}};
                if(track.is_object())request["track"]=track;
                libraryMenu=Json::object();libraryMenuRequested=true;
            } else {
                if(p.size()!=(p.contains("platform")?3:2)) return {400,"无效歌曲操作参数",{}};
                if(p.contains("platform")) {
                    const auto platform=requiredText(p,"platform");
                    if(platform!="netease" && platform!="kugou" && platform!="qq")return {400,"无效歌曲平台",{}};
                    if(libraryMenu.value("id","")!=id)return {409,"歌曲菜单已改变，请重新打开",{}};
                    const auto& providers=libraryMenu.value("providers",Json::array());
                    const auto provider=std::find_if(providers.begin(),providers.end(),[&](const Json& row){return row.value("platform","")==platform;});
                    if(provider==providers.end())return {409,"该平台没有可操作的歌曲",{}};
                    sourceId=provider->value("id","");
                    if(name=="library.favorite" && !provider->value("canFavorite",false))return {409,"该平台暂不支持收藏",{}};
                    if(name=="library.add") {
                        const auto playlistId=requiredText(p,"playlistId");const auto lists=provider->value("playlists",Json::array());
                        if(std::none_of(lists.begin(),lists.end(),[&](const Json& row){return row.value("id","")==playlistId && row.value("editable",false);}))return {409,"该平台歌单不可编辑",{}};
                    }
                }
                request={{"op","song_update"},{"id",sourceId}};
                if(cloudPlaylistId=="musxi:cloud-favorites")request["aggregate"]=true;
                if(name=="library.favorite") {
                    if(!p.contains("enabled") || !p["enabled"].is_boolean()) return {400,"无效收藏参数",{}};
                    request["kind"]="favorite";request["enabled"]=p["enabled"];
                } else {request["kind"]="add";request["playlistId"]=requiredText(p,"playlistId");}
            }
        } else if(name=="library.login" || name=="library.logout" || name=="library.sync") {
            if(p.size()>1 || (!p.empty() && !p.contains("platform")) || (name=="library.sync" && !p.empty())) return {400,"无效账号参数",{}};
            const auto platform=p.value("platform",std::string("kugou"));
            if(platform!="kugou" && platform!="netease" && platform!="qq")return {400,"未知账号平台",{}};
            if(name=="library.sync" && !cloudConnected && (startupRevision<0 || playlistSnapshots.empty())) return {409,"请先扫码登录",{}};
            if(deferForDiscovery)return deferAction({{"op","qr"},{"platform",platform}});
            if(name=="library.login") {loginPlatform=platform;accountLogin();}
            else if(name=="library.logout") {cloudPolling=false;clearQr();cloudRequest({{"op","logout"},{"platform",platform}});}
            else accountSync();
            libraryMenu=Json::object();
            libraryOperationId=++libraryReceiptSequence;libraryOperationKind=cloudOperation;
            libraryOperationStatus=cloudBusy()?"pending":name=="library.logout"?"completed":"failed";
            libraryOperationError=libraryOperationStatus=="failed"?utf8(cloudStatus):"";
            return reply({{"id",std::to_string(libraryOperationId)}});
        } else return {404,"未知媒体库命令",{}};
        if(name!="library.search" && name!="library.open" && !cloudConnected) {libraryMenuRequested=false;return {409,"请先扫码登录",{}};}
        cloudRequest(request);
        if(!cloudBusy()) {libraryMenuRequested=false;return {503,utf8(cloudStatus),{}};}
        libraryOperationId=++libraryReceiptSequence;libraryOperationKind=request.value("op","")=="tracks_start"?"tracks":request.value("op","");libraryOperationStatus="pending";libraryOperationError.clear();
        return reply({{"id",std::to_string(libraryOperationId)}});
    } catch(const std::exception& e) {return {400,e.what(),{}};}
}

LibraryReply applicationLibrary(const std::string& name,const std::string& parameters) {
    return runLibraryCommand(name,parameters,nullptr);
}
void dispatchLibrary(const std::string& name,const std::string& parameters,LibraryCallback callback) {
    auto reply=runLibraryCommand(name,parameters,&callback);
    if(callback)callback(std::move(reply));
}
