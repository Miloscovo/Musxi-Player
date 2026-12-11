#pragma once
#include <algorithm>
#include <string_view>

namespace musxi {
// The source identity includes the connection, so two accounts for the same
// extension cannot share track, playlist, lyrics or cache keys.
inline std::string_view externalMusicPlatform(std::string_view id) {
    if(id.substr(0,4)!="ext:")return {};
    const auto extensionEnd=id.find(':',4);
    if(extensionEnd==id.npos || extensionEnd==4 || extensionEnd-4>95)return {};
    auto extension=id.substr(4,extensionEnd-4);
    if(extension.substr(0,6)=="musxi." || extension.find('.')==extension.npos)return {};
    while(!extension.empty()){
        const auto dot=extension.find('.');
        const auto label=extension.substr(0,dot);
        if(label.empty() || label.size()>32 || label[0]<'a' || label[0]>'z' ||
           !std::all_of(label.begin(),label.end(),[](char ch){return (ch>='a' && ch<='z') ||
               (ch>='0' && ch<='9') || ch=='-';}))return {};
        if(dot==extension.npos)break;
        if(dot+1==extension.size())return {};
        extension.remove_prefix(dot+1);
    }
    const auto connectionEnd=id.find(':',extensionEnd+1);
    const auto connection=id.substr(extensionEnd+1,connectionEnd==id.npos?id.npos:connectionEnd-extensionEnd-1);
    const auto hex=[](char ch){return (ch>='0' && ch<='9') || (ch>='a' && ch<='f');};
    if(connection.size()!=32 || !std::all_of(connection.begin(),connection.end(),hex))return {};
    if(connectionEnd!=id.npos){
        const auto opaque=id.substr(connectionEnd+1);
        if(opaque.empty() || opaque.size()>768 || opaque.size()%2 ||
           !std::all_of(opaque.begin(),opaque.end(),hex))return {};
    }
    return id.substr(0,connectionEnd);
}

inline std::string_view musicPlatformOf(std::string_view id) {
    if(id.substr(0,4)=="ext:"){
        const auto platform=externalMusicPlatform(id);
        return platform.size()<id.size()?platform:std::string_view{};
    }
    if(id.substr(0,6)=="local:")return "local";
    if(id.substr(0,8)=="netease:")return "netease";
    if(id.substr(0,3)=="qq:")return "qq";
    return "kugou"; // The original source used opaque IDs without a prefix.
}
}
