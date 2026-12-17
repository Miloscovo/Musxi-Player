#include "../src/cef/music_source_runtime.hpp"
#include "../src/cef/extension_packages.hpp"
#include "../src/cef/extension_registry.hpp"
#include "../src/cef/extension_broker.hpp"
#include "../src/cef/extension_crypto.hpp"
#include <fstream>
#include <future>
#include <iostream>

namespace musxi::cef_adapter {
namespace {
std::future<nlohmann::json> pendingRead;
}

// Called with packageMutex held and any invalidation already applied.
void probePackageRead(std::string_view operation) {
    if(operation!="list" && operation!="remove")return;
    std::promise<void> started;
    auto ready=started.get_future();
    pendingRead=std::async(std::launch::async,[signal=std::move(started)]() mutable {
        signal.set_value();
        return installedMusicSources();
    });
    ready.wait();
    if(operation=="list" && pendingRead.wait_for(std::chrono::seconds(2))!=std::future_status::ready)
        throw std::runtime_error("cached read blocked behind package listing");
}

LibraryReply accessWallpaperExtension(std::optional<bool>,ExtensionState& state){
    state={0,{{"source","official"}}};
    return {};
}

ExtensionHttpResponse musicSourceFixtureTransport(const ExtensionHttpTarget& target,std::span<const unsigned char> token,ExtensionClock::time_point) {
    if(target.host==L"catalog.example.test" && target.path==L"/catalog"){
        if(token.size()!=1 || token[0]!='x')throw std::runtime_error("missing fixture credential");
        return {302,L"https://public.example.test/results",{}};
    }
    if(target.host==L"catalog.example.test" && target.path==L"/denied")
        return {302,L"https://denied.example.test/results",{}};
    if(target.host==L"public.example.test" && target.path==L"/results" && token.empty())
        return {200,L"",R"({"items":[{"id":"catalog","name":"Catalog tone"}]})"};
    if(target.host!=L"audio.example.test" || target.path!=L"/tone.wav" || !token.empty())
        throw std::runtime_error("unexpected fixture request");
    std::string wave("RIFF");
    const auto append=[&](unsigned value,unsigned count){
        while(count--){wave+=static_cast<char>(value&255);value>>=8;}
    };
    append(16036,4);wave+="WAVEfmt ";append(16,4);append(1,2);append(1,2);append(8000,4);
    append(16000,4);append(2,2);append(16,2);wave+="data";append(16000,4);wave.resize(16044);
    return {200,L"",wave};
}
}

namespace {
using namespace musxi::cef_adapter;
using Json=nlohmann::json;
namespace fs=std::filesystem;
void require(bool valid,const char* message){if(!valid)throw std::runtime_error(message);}
Json result(const musxi::LibraryReply& reply){
    if(reply.code)throw std::runtime_error(reply.message);
    return Json::parse(reply.json);
}
}

int wmain(int argc,wchar_t** argv){
    if(argc!=4)return 2;
    try{
        const fs::path profile=argv[1],app=argv[2],archive=argv[3];
        const std::string id="org.example.synthetic";
        initExtensionPackages(profile,app);initExtensionRegistry(profile);initMusicSourceRuntime(profile);
        const auto preview=result(extensionPackageCommand("extensions.packages.prepare","{}",archive));
        result(extensionPackageCommand("extensions.packages.install",Json{{"ticket",preview.at("ticket")}}.dump(),{}));
        Json search={{"op","search"},{"id",id},{"keywords","tone"},{"page",1}};
        require(musicSourceRequest(search.dump()).code==503,"ran without consent");
        const auto approval=installedMusicSources().at(0).at("approval");
        result(extensionPackageCommand("extensions.packages.list","{}",{}));
        require(pendingRead.get().at(0).at("approval")==approval,"cached approval changed during list");
        const auto enabled=Json{{"id",id},{"enabled",true},{"approval",approval}};
        result(extensionsCommand("extensions.setEnabled",enabled.dump()));
        const auto digest=extension_crypto::sha256({reinterpret_cast<const unsigned char*>(id.data()),id.size()});
        const ExtensionScope scope{id,extension_crypto::hex(std::span{digest}.first<16>()),"catalog.example.test"};
        ExtensionCredentials credentials(profile,id);
        credentials.store(scope,std::array<unsigned char,1>{'x'});
        search["keywords"]="broker";
        require(result(musicSourceRequest(search.dump())).at("tracks").at(0).at("name")=="Catalog tone",
            "credential injection or redirect stripping failed");
        search["keywords"]="denied";
        require(musicSourceRequest(search.dump()).code==503,"off-list host was accepted");
        search["keywords"]="tone";
        const auto track=result(musicSourceRequest(search.dump())).at("tracks").at(0);
        const auto list=result(musicSourceRequest(Json{{"op","collections"},{"id",id}}.dump())).at("playlists").at(0);
        const auto tracks=result(musicSourceRequest(Json{{"op","tracks"},{"id",list.at("id")},{"name",list.at("name")}}.dump()));
        require(tracks.at("tracks").at(0).at("id")==track.at("id"),"track identity drift");
        const Json playback={{"op","audio"},{"id",track.at("id")},{"track",track}};
        const auto local=result(musicSourceRequest(playback.dump())).at("path").get<std::string>();
        const fs::path pathname(std::u8string(local.begin(),local.end()));
        require(fs::file_size(pathname)==16044,"invalid cached waveform");
        fs::remove(pathname);
        search["keywords"]="stop";
        for(int i=0;i<3;++i)require(musicSourceRequest(search.dump()).code==503,"crash returned success");
        search["keywords"]="tone";
        require(musicSourceRequest(search.dump()).code==503,"breaker did not stop relaunch");
        result(extensionsCommand("extensions.retry",Json{{"id",id}}.dump()));
        result(musicSourceRequest(search.dump()));
        result(extensionPackageCommand("extensions.packages.remove",Json{{"id",id},{"keepData",false}}.dump(),{}));
        require(pendingRead.get().empty(),"concurrent reader retained a removed source");
        reconcileMusicSourceWorkers();
        eraseMusicSourceCredentials(id);
        require(fs::is_empty(profile/L"extension-credentials"/id),"retained credentials");
        require(musicSourceRequest(playback.dump()).code==503,"played removed provider");
        shutdownExtensionRegistry();
        return 0;
    }catch(const std::exception& error){
        std::cerr<<error.what()<<'\n';
        shutdownExtensionRegistry();
        return 1;
    }
}
