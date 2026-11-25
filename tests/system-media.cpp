#include "../src/cef/system_media.hpp"
#include "../src/application/application.hpp"
#include <SystemMediaTransportControlsInterop.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Media.h>
#include <iostream>
#include <stdexcept>

namespace {
musxi::PlayerState player;
bool queued=false;
std::string skip;
musxi::PlayerCommand lastCommand=musxi::PlayerCommand::GetState;
void require(bool value,const char* message) {if(!value)throw std::runtime_error(message);}
}

namespace musxi {
PlayerState applicationPlayerState() {return player;}
bool applicationHasQueuedTracks() {return queued;}
SystemMediaTrack applicationSystemMediaTrack(const std::string& trackId) {
    return trackId=="first"?SystemMediaTrack{L"曲名",L"歌手",L"专辑","cover"}:SystemMediaTrack{L"Next",L"Artist",L"",{}};
}
std::string applicationSystemMediaCover(const std::string&) {
    return "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aEncAAAAASUVORK5CYII=";
}
PlayerResult applicationPlayerCommand(PlayerCommand command,std::uint32_t) {lastCommand=command;return {};}
LibraryReply applicationLibrary(const std::string& name,const std::string& params) {
    if(name=="library.skip")skip=params;
    return {};
}
}

int main() {
    using namespace musxi::cef_adapter;
    using namespace winrt::Windows::Media;
    int result=0;
    bool apartment=false;
    const auto window=CreateWindowExW(0,L"STATIC",L"Musxi SMTC test",WS_OVERLAPPEDWINDOW,
        0,0,320,200,nullptr,nullptr,GetModuleHandleW(nullptr),nullptr);
    try {
        require(window!=nullptr,"Create test window");
        winrt::init_apartment(winrt::apartment_type::single_threaded);
        apartment=true;
        startSystemMedia(window);
        const auto factory=winrt::get_activation_factory<SystemMediaTransportControls,ISystemMediaTransportControlsInterop>();
        SystemMediaTransportControls controls{nullptr};
        winrt::check_hresult(factory->GetForWindow(window,winrt::guid_of<SystemMediaTransportControls>(),winrt::put_abi(controls)));
        require(!controls.IsEnabled(),"Empty session was enabled");
        player.opened=true;player.playing=true;player.trackId="first";player.phase="playing";player.durationMs=60000;
        queued=true;updateSystemMedia();
        const auto updater=controls.DisplayUpdater();
        require(controls.IsEnabled() && controls.PlaybackStatus()==MediaPlaybackStatus::Playing,"Playing status was not published");
        require(controls.IsNextEnabled() && controls.IsPreviousEnabled(),"Queue actions were not published");
        require(updater.MusicProperties().Title()==L"曲名" && updater.MusicProperties().Artist()==L"歌手" &&
            updater.MusicProperties().AlbumTitle()==L"专辑" && updater.Thumbnail(),"Current metadata or artwork was not published");
        handleSystemMedia(static_cast<WPARAM>(SystemMediaTransportControlsButton::Pause),0);
        require(lastCommand==musxi::PlayerCommand::Pause,"Pause did not reach PlayerService entry");
        handleSystemMedia(static_cast<WPARAM>(SystemMediaTransportControlsButton::Next),0);
        require(skip==R"({"delta":1})","Next did not reach queue entry");
        player.trackId="second";player.playing=false;player.phase="paused";queued=false;updateSystemMedia();
        require(controls.PlaybackStatus()==MediaPlaybackStatus::Paused && !controls.IsNextEnabled() &&
            updater.MusicProperties().Title()==L"Next" && !updater.Thumbnail(),"Track change retained stale status or artwork");
        stopSystemMedia();
        require(!controls.IsEnabled(),"Session was not disabled on shutdown");
    }catch(const winrt::hresult_error& error) {std::wcerr<<error.message().c_str()<<L'\n';result=1;}
     catch(const std::exception& error) {std::cerr<<error.what()<<'\n';result=1;}
    stopSystemMedia();
    if(window)DestroyWindow(window);
    if(apartment)winrt::uninit_apartment();
    return result;
}
