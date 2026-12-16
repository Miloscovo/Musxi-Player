// Native-owned restart state. Only track metadata and a profile-relative cache reference
// are stored here; credentials remain in the existing protected session store.
Json playbackTrack(const Json& row,bool source=false) {
    if(!row.is_object())throw std::runtime_error("Invalid playback track");
    Json result=Json::object();
    for(const auto* key:{"id","name","artist","album","cover","hash","fileId","fileName","albumId","audioId","platform","serviceId","mediaMid"}) {
        const auto value=row.value(key,std::string{});
        if(value.size()>4096)throw std::runtime_error("Invalid playback metadata");
        result[key]=value;
    }
    const auto id=result["id"].get<std::string>();
    const auto platform=musicPlatformOf(id);
    if(id.empty() || platform.empty())throw std::runtime_error("Invalid playback ID");
    const bool external=platform.substr(0,4)=="ext:";
    if(external){
        result["platform"]=platform;
        const auto label=row.value("platformLabel",std::string{});
        if(label.size()>400)throw std::runtime_error("Invalid music source label");
        if(!label.empty())result["platformLabel"]=label;
    }
    const auto duration=row.value("duration",0.0);
    if(!std::isfinite(duration) || duration<0 || duration>UINT32_MAX)throw std::runtime_error("Invalid duration");
    result["duration"]=duration;
    if(row.contains("sources") && !external) {
        if(source || !row["sources"].is_array() || row["sources"].size()>3)throw std::runtime_error("Invalid playback sources");
        result["sources"]=Json::array();
        for(const auto& candidate:row["sources"])result["sources"].push_back(playbackTrack(candidate,true));
    }
    if(!source && external) result["platforms"]=Json::array({platform});
    else if(!source && platform!="local") {
        std::set<std::string> platforms{std::string(platform)};
        for(const auto& candidate:result.value("sources",Json::array()))
            platforms.emplace(musicPlatformOf(candidate.at("id").get_ref<const std::string&>()));
        result["platforms"]=Json::array();
        for(const auto* builtin:{"netease","kugou","qq"})if(platforms.count(builtin))result["platforms"].push_back(builtin);
    }
    return result;
}
fs::path playbackCachePath(const fs::path& profile,const std::string& relative) {
    if(relative.empty())return {};
    const auto suffix=fs::u8path(relative);
    if(suffix.is_absolute() || suffix.has_root_name())throw std::runtime_error("Invalid cache reference");
    const auto root=fs::weakly_canonical(profile/L"cloud-cache");
    const auto file=fs::weakly_canonical(profile/suffix);
    const auto key=localPathKey(root)+L"\\";
    if(localPathKey(file).rfind(key,0)!=0)throw std::runtime_error("Cache outside profile");
    return file;
}
bool sameRecentTrack(const Json& a,const Json& b) {
    const auto id=a.value("id","");
    if(id==b.value("id",""))return true;
    const auto other=b.value("id","");
    if(id.rfind("local:",0)==0 || other.rfind("local:",0)==0 || id.rfind("ext:",0)==0 || other.rfind("ext:",0)==0
        || a.value("name","").empty())return false;
    for(const auto* field:{"name","artist","album"}) {
        const auto trim=[](const std::string& value) {
            auto text=cloud::toWide(value);
            const auto first=text.find_first_not_of(L" \t\r\n\v\f"),last=text.find_last_not_of(L" \t\r\n\v\f");
            return first==std::wstring::npos?std::wstring{}:text.substr(first,last-first+1);
        };
        const auto left=trim(a.value(field,"")),right=trim(b.value(field,""));
        if(left.empty() && right.empty())continue;
        if(CompareStringOrdinal(left.data(),static_cast<int>(left.size()),right.data(),static_cast<int>(right.size()),TRUE)!=CSTR_EQUAL)return false;
    }
    return true;
}
void prependRecentTrack(Json& recent,const Json& row) {
    auto track=playbackTrack(row);
    const auto id=track.at("id").get<std::string>();
    const auto trackPlatform=musicPlatformOf(id);
    track["platform"]=trackPlatform=="local"?std::string_view{}:trackPlatform;
    for(const auto& item:recent)if(sameRecentTrack(track,item) && trackPlatform!="local" && id.rfind("ext:",0)!=0) {
        Json sources=Json::array();std::set<std::string> platforms;
        const auto add=[&](const Json& candidate) {
            const auto sourceId=candidate.value("id","");
            const auto platform=musicPlatformOf(sourceId);
            if(platforms.emplace(platform).second){auto source=candidate;source.erase("sources");sources.push_back(playbackTrack(source,true));}
        };
        add(track);for(const auto& source:track.value("sources",Json::array()))add(source);
        add(item);for(const auto& source:item.value("sources",Json::array()))add(source);
        track["sources"]=sources;track=playbackTrack(track);
    }
    recent.erase(std::remove_if(recent.begin(),recent.end(),[&](const Json& item){return sameRecentTrack(track,item);}),recent.end());
    recent.insert(recent.begin(),track);
    if(recent.size()>500)recent.erase(recent.begin()+500,recent.end());
}
void recordRecentTrack(const Json& row) {
    try {
        prependRecentTrack(recentTracks,row);
        playbackSaveAt=0;
    } catch(const std::exception&) {
        notice(L"歌曲资料异常，已跳过本次最近播放记录");
    }
}
#include "playback_store.inc"

bool savePlaybackHistory(const fs::path& file,bool shutdown=false) {
    try {
        auto candidate=historyStore::staging.finish(file);
        if(historyStore::committed.matches(file) && historyStore::committed.oversized)return false;
        const auto audio=audioBackend().snapshot();
        Json current=nullptr;std::string cache;
        // The backend can still hold a discarded output after a rejected unload.
        if(!blockedAudioOpen && audio.opened && currentPlaybackTrack.is_object() && currentPlaybackTrack.value("id","")==audioTrackId) {
            current=playbackTrack(currentPlaybackTrack);
            if(audioTrackId.rfind("ext:",0)!=0 && !cloudTempPath.empty() &&
                !fs::exists(cloudTempPath+L".download") && !fs::exists(cloudTempPath+L".failed")) {
                cache=fs::relative(fs::path(cloudTempPath),file.parent_path()).u8string();
                (void)playbackCachePath(file.parent_path(),cache);
            }
        }
        historyStore::save(file,{{"recent",recentTracks},{"current",current},{"cache",cache},
            {"positionMs",audio.positionMs},{"mode",playbackOrder},{"quality",currentQuality},{"volume",audio.volumePercent}},shutdown,std::move(candidate));
        retainedPlaybackCache=cache.empty()?L"":cloudTempPath;
        collectAudioCaches();return true;
    } catch(const historyStore::QueueLimit&) {
        historyStore::committed={file,playbackQueue.revision(),nullptr,true};
        notice(L"播放队列超过 20 万首或 128 MiB，已保留上次记录，请缩小队列");return false;
    } catch(const Json::exception&) {
        notice(L"播放记录格式异常，保存失败");return false;
    } catch(...) {
        notice(L"播放记录保存失败，请检查歌曲资料和本机存储空间");return false;
    }
}
void requestPlaybackSave(const fs::path& file) {
    auto& job=historyStore::staging;
    if(job.task.valid()) {
        if(!job.ready())return;
        if(job.current(file)) {
            savePlaybackHistory(file);
            return;
        }
        job.finish(file); // A queue edit invalidated the staged rows.
    }
    const auto& saved=historyStore::committed;
    if(cloudQueue.size()<=64 || (saved.matches(file) &&
       (saved.oversized || (saved.reference.is_object() && historyStore::available(file,saved.reference))))) {
        savePlaybackHistory(file);
        return;
    }
    try {job.start(file);}
    catch(...) {notice(L"无法启动播放队列保存任务，将稍后重试");}
}
bool restorePlaybackHistory(const fs::path& file) {
    try {
        if(!fs::exists(file))return false;
        const auto saved=historyStore::readRecord(file);
        auto queue=historyStore::readQueue(file,saved);
        const auto savedRecent=saved.value("recent",Json::array());
        if(!savedRecent.is_array() || savedRecent.size()>500)throw std::runtime_error("Invalid recent playback record");
        Json recent=Json::array();std::set<std::string> ids;
        for(auto row=savedRecent.rbegin();row!=savedRecent.rend();++row) {auto track=playbackTrack(*row);if(!ids.insert(track.at("id").get<std::string>()).second)throw std::runtime_error("Duplicate recent ID");prependRecentTrack(recent,track);}
        const auto mode=saved.at("mode").get<std::string>();
        auto quality=saved.at("quality").get<std::string>();
        // Removed tiers must not discard the saved queue, progress or recent history.
        if(quality=="netease:jymaster" || quality=="qq:master" || quality=="qq:atmos2" || quality=="kugou:viper_clear" || quality=="kugou:viper_tape")quality.clear();
        if(mode!="sequential" && mode!="random" && mode!="repeat-one")throw std::runtime_error("Invalid playback mode");
        if(!quality.empty() && !validAudioQuality(quality))throw std::runtime_error("Invalid playback quality");
        const auto position=saved.at("positionMs").get<std::int64_t>();
        const auto volume=saved.at("volume").get<int>();
        if(position<0 || position>UINT32_MAX || volume<0 || volume>100)throw std::runtime_error("Invalid playback position");
        const auto current=saved.at("current").is_null()?Json(nullptr):playbackTrack(saved.at("current"));
        auto path=playbackCachePath(file.parent_path(),saved.at("cache").get<std::string>());
        // Restored local queue entries must be playable before the first command.
        if(localRead.valid() && ((current.is_object() && current.value("id","").rfind("local:",0)==0) ||
            std::any_of(queue.begin(),queue.end(),[](const Json& row){return row.value("id","").rfind("local:",0)==0;})))
            loadLocalCatalog(file.parent_path()/L"local-music.json");
        int localIndex=-1;
        if(current.is_object() && current.value("id","").rfind("local:",0)==0) {
            path.clear();localIndex=localCatalog.indexOf(current.at("id").get<std::string>());
            if(localIndex>=0)path=fs::u8path(localTracks[localIndex].at("path").get<std::string>());
        }
        recentTracks=std::move(recent);playbackQueue.replace(std::move(queue));playbackOrder=mode;currentQuality=quality;currentPlaybackTrack=current;
        historyStore::committed={file,playbackQueue.revision(),saved.at("version")==2?saved.at("snapshot"):Json(nullptr)};
        ordinaryOutput.reset();playbackQueue.select(-1);audioBackend().setVolume(volume);
        if(current.is_null())return true;
        cloudNowTitle=cloud::toWide(current.value("name",""));cloudNowArtist=cloud::toWide(current.value("artist",""));cloudNowCover=current.value("cover","");
        if(current.value("id","").rfind("ext:",0)==0)return true;
        if(path.empty() || !fs::is_regular_file(path) || fs::exists(path.wstring()+L".download") || fs::exists(path.wstring()+L".failed")) {notice(L"上次播放的音频已丢失或未完成下载，请从播放列表重新播放");return true;}
        localActive=localIndex>=0;localCurrent=localIndex;
        audioTrackId=current.at("id").get<std::string>();
        if(!localActive)retainedPlaybackCache=cloudTempPath=path.wstring();
        const auto entry=playbackQueue.entryAt(playbackQueue.find(audioTrackId));
        const auto generation=++cloudGeneration;
        playbackIntent.retarget(audioTrackId);libraryPlayGeneration=generation;libraryPlayPaused=true;
        libraryOperationKind="audio";libraryOperationStatus="pending";libraryOperationError.clear();
        const auto loaded=audioBackend().load(path.wstring());
        if(generation!=cloudGeneration)return true;
        if(loaded) {
            audioBackend().seek(static_cast<std::uint32_t>(position));
            // Seek can advance the output generation. Bind the row captured before load.
            if(generation==cloudGeneration && entry)commitPlaybackSelection({audioTrackId,*entry},current,false);
        } else {libraryOperationStatus="failed";libraryOperationError="无法恢复上次播放的音频";}
        syncAudioView();return true;
    } catch(...) {notice(L"播放记录读取失败，已跳过损坏的记录");return false;}
}
