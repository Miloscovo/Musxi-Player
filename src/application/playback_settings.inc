std::string defaultAudioQuality="128",preferredOutputDevice;
bool playbackReplayGain=false,playbackExclusive=false;
musxi::EqualizerGains playbackEqualizer{0,0,0};
bool validAudioQuality(const std::string& quality) {return quality=="128" || quality=="320" || quality=="flac" || quality=="netease:hires" || quality=="netease:jyeffect" || quality=="kugou:high";}
bool validDefaultQuality(const std::string& quality) {return quality=="128" || quality=="320" || quality=="flac" || quality=="best";}
bool parseJsonIntInRange(const Json& value,int minVal,int maxVal,int& out) {
    if(value.is_number_unsigned()) {
        const auto u=value.get<std::uint64_t>();
        if((minVal>0 && u<static_cast<std::uint64_t>(minVal)) || maxVal<0 || u>static_cast<std::uint64_t>(maxVal))return false;
        out=static_cast<int>(u);
        return true;
    }
    if(value.is_number_integer()) {
        const auto s=value.get<std::int64_t>();
        if(s<minVal || s>maxVal)return false;
        out=static_cast<int>(s);
        return true;
    }
    return false;
}
bool parseEqualizerGains(const Json& value,musxi::EqualizerGains& out) {
    if(!value.is_array() || value.size()!=3)return false;
    musxi::EqualizerGains next{};
    for(size_t i=0;i<3;++i) {
        int db=0;
        if(!parseJsonIntInRange(value[i],-12,12,db))return false;
        next[i]=db;
    }
    out=next;return true;
}
void loadPlaybackSettings(const fs::path& file) {
    try {
        if(!fs::exists(file) || fs::file_size(file)>8192)return;
        std::ifstream stream(file,std::ios::binary);Json saved;stream>>saved;
        const auto quality=saved.at("defaultQuality").get<std::string>();
        const auto device=saved.at("outputDevice").get<std::string>();
        if(!validDefaultQuality(quality) || device.size()>1024 || device.find('\0')!=std::string::npos)return;
        defaultAudioQuality=quality;preferredOutputDevice=device;
        playbackReplayGain=saved.contains("replayGain") && saved["replayGain"].is_boolean() && saved["replayGain"].get<bool>();
        playbackExclusive=saved.contains("exclusiveMode") && saved["exclusiveMode"].is_boolean() && saved["exclusiveMode"].get<bool>();
        playbackEqualizer={0,0,0};
        if(saved.contains("equalizer"))parseEqualizerGains(saved["equalizer"],playbackEqualizer);
    } catch(...) { /* Invalid or older settings leave playback defaults intact. */ }
}
bool savePlaybackSettings(const fs::path& file,const std::string& quality,const std::string& device,bool replayGain,bool exclusiveMode,musxi::EqualizerGains equalizer=playbackEqualizer) {
    auto temporary=file;temporary+=L".tmp";
    try {
        fs::create_directories(file.parent_path());
        const Json eq=Json::array({std::clamp(equalizer[0],-12,12),std::clamp(equalizer[1],-12,12),std::clamp(equalizer[2],-12,12)});
        {std::ofstream stream(temporary,std::ios::binary);stream<<Json{{"defaultQuality",quality},{"outputDevice",device},{"replayGain",replayGain},{"exclusiveMode",exclusiveMode},{"equalizer",eq}}.dump();stream.close();if(!stream)throw std::runtime_error("Settings write failed");}
        if(!MoveFileExW(temporary.c_str(),file.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH))throw std::runtime_error("Settings replace failed");
        return true;
    } catch(...) {DeleteFileW(temporary.c_str());return false;}
}
Json playbackSettingsSnapshot() {
    Json devices=Json::array();
    for(const auto& device:musxi::audioOutputDevices())devices.push_back({{"id",utf8(device.id)},{"name",utf8(device.name)}});
    return {{"defaultQuality",defaultAudioQuality},{"outputDevice",preferredOutputDevice},{"devices",devices},{"replayGain",playbackReplayGain},{"exclusiveMode",playbackExclusive},{"equalizer",Json::array({playbackEqualizer[0],playbackEqualizer[1],playbackEqualizer[2]})}};
}
