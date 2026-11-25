#include "system_media.hpp"
#include "../application/application.hpp"
#include <SystemMediaTransportControlsInterop.h>
#include <roapi.h>
#include <shlwapi.h>
#include <shcore.h>
#include <wincrypt.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Media.h>
#include <winrt/Windows.Storage.Streams.h>
#include <algorithm>
#include <vector>

namespace musxi::cef_adapter {
namespace {
using namespace winrt::Windows::Media;
using namespace winrt::Windows::Storage::Streams;
constexpr WPARAM Seek=0x100;
struct Session {
    SystemMediaTransportControls controls{nullptr};
    winrt::event_token buttons{},seek{};
    SystemMediaTrack metadata;
    std::string trackId;
    PlayerState last;
    ULONGLONG nextTimeline=0,nextCover=0;
    bool apartment=false,artwork=false,hasButtons=false,hasSeek=false,enabled=false,queue=false;
} session;

RandomAccessStreamReference thumbnail(const std::string& uri) {
    const auto split=uri.find(',');
    if(split==std::string::npos || uri.size()>8*1024*1024)return nullptr;
    const auto* data=uri.data()+split+1;
    const auto length=static_cast<DWORD>(uri.size()-split-1);
    DWORD bytes=0;
    if(!CryptStringToBinaryA(data,length,CRYPT_STRING_BASE64,nullptr,&bytes,nullptr,nullptr) || !bytes)return nullptr;
    std::vector<BYTE> body(bytes);
    if(!CryptStringToBinaryA(data,length,CRYPT_STRING_BASE64,body.data(),&bytes,nullptr,nullptr))return nullptr;
    winrt::com_ptr<IStream> stream;
    stream.attach(SHCreateMemStream(body.data(),bytes));
    if(!stream)return nullptr;
    IRandomAccessStream random{nullptr};
    winrt::check_hresult(CreateRandomAccessStreamOverStream(stream.get(),BSOS_DEFAULT,
        winrt::guid_of<IRandomAccessStream>(),winrt::put_abi(random)));
    return RandomAccessStreamReference::CreateFromStream(random);
}
}

void startSystemMedia(HWND window) noexcept {
    try {
        winrt::check_hresult(RoInitialize(RO_INIT_SINGLETHREADED));
        session.apartment=true;
        const auto factory=winrt::get_activation_factory<SystemMediaTransportControls,ISystemMediaTransportControlsInterop>();
        winrt::check_hresult(factory->GetForWindow(window,winrt::guid_of<SystemMediaTransportControls>(),winrt::put_abi(session.controls)));
        session.controls.IsEnabled(false);
        session.buttons=session.controls.ButtonPressed([window](const auto&,const auto& args) noexcept {
            try {PostMessageW(window,SystemMediaMessage,static_cast<WPARAM>(args.Button()),0);}catch(...) {}
        });
        session.hasButtons=true;
        session.seek=session.controls.PlaybackPositionChangeRequested([window](const auto&,const auto& args) noexcept {
            try {
                const auto milliseconds=std::chrono::duration_cast<std::chrono::milliseconds>(args.RequestedPlaybackPosition()).count();
                if(milliseconds>=0 && milliseconds<=UINT32_MAX)PostMessageW(window,SystemMediaMessage,Seek,static_cast<LPARAM>(milliseconds));
            }catch(...) {}
        });
        session.hasSeek=true;
    }catch(...) {stopSystemMedia();OutputDebugStringW(L"Musxi: Windows system media session is unavailable.\n");}
}

void handleSystemMedia(WPARAM command,LPARAM value) noexcept {
    if(!session.enabled)return;
    try {
        const auto player=applicationPlayerState();
        if(!player.opened || player.trackId!=session.trackId)return;
        if(command==Seek) {
            if(player.durationMs && value>=0 && static_cast<unsigned long long>(value)<=player.durationMs)
                applicationPlayerCommand(PlayerCommand::Seek,static_cast<std::uint32_t>(value));
            return;
        }
        switch(static_cast<SystemMediaTransportControlsButton>(command)) {
        case SystemMediaTransportControlsButton::Play: applicationPlayerCommand(PlayerCommand::Resume);break;
        case SystemMediaTransportControlsButton::Pause: applicationPlayerCommand(PlayerCommand::Pause);break;
        case SystemMediaTransportControlsButton::Next:
            if(applicationHasQueuedTracks())applicationLibrary("library.skip",R"({"delta":1})");break;
        case SystemMediaTransportControlsButton::Previous:
            if(applicationHasQueuedTracks())applicationLibrary("library.skip",R"({"delta":-1})");break;
        default: break;
        }
    }catch(...) {}
}

void updateSystemMedia() noexcept {
    if(!session.controls)return;
    try {
        const auto player=applicationPlayerState();
        if(!player.opened || player.trackId.empty()) {
            if(session.enabled) {
                session.controls.PlaybackStatus(MediaPlaybackStatus::Closed);
                session.controls.IsEnabled(false);session.controls.DisplayUpdater().ClearAll();
                session.enabled=false;session.trackId.clear();session.last={};
            }
            return;
        }
        const auto now=GetTickCount64();
        const bool changed=player.trackId!=session.trackId;
        if(changed) {
            session.trackId=player.trackId;session.metadata=applicationSystemMediaTrack(player.trackId);
            session.nextCover=0;session.artwork=false;
            const auto updater=session.controls.DisplayUpdater();
            updater.ClearAll();updater.Type(MediaPlaybackType::Music);
            const auto music=updater.MusicProperties();
            music.Title(session.metadata.title);music.Artist(session.metadata.artist);music.AlbumTitle(session.metadata.album);
            updater.Update();
        }
        if(!session.artwork && !session.metadata.cover.empty() && now>=session.nextCover) {
            session.nextCover=now+1000;
            const auto image=applicationSystemMediaCover(session.metadata.cover);
            if(!image.empty()) {
                session.artwork=true;
                try {
                    const auto cover=thumbnail(image);
                    if(cover){const auto updater=session.controls.DisplayUpdater();updater.Thumbnail(cover);updater.Update();}
                }catch(...) {} // A bad image leaves the current track's text visible.
            }
        }
        const bool queue=applicationHasQueuedTracks();
        if(!session.enabled || queue!=session.queue) {
            session.controls.IsNextEnabled(queue);session.controls.IsPreviousEnabled(queue);session.queue=queue;
        }
        if(!session.enabled) {
            session.controls.IsPlayEnabled(true);session.controls.IsPauseEnabled(true);
            session.controls.IsEnabled(true);session.enabled=true;
        }
        const bool statusChanged=changed || player.playing!=session.last.playing || player.phase!=session.last.phase;
        if(statusChanged)session.controls.PlaybackStatus(player.playing?MediaPlaybackStatus::Playing:
            player.phase=="ended" || player.phase=="failed"?MediaPlaybackStatus::Stopped:MediaPlaybackStatus::Paused);
        const auto movement=static_cast<std::int64_t>(player.positionMs)-session.last.positionMs;
        if(statusChanged || player.durationMs!=session.last.durationMs || movement<0 || movement>1500 ||
           (player.playing && now>=session.nextTimeline)) {
            SystemMediaTransportControlsTimelineProperties timeline;
            const auto duration=std::chrono::milliseconds(player.durationMs);
            timeline.StartTime({});timeline.MinSeekTime({});
            timeline.EndTime(duration);timeline.MaxSeekTime(duration);
            timeline.Position(std::chrono::milliseconds((std::min)(player.positionMs,player.durationMs)));
            session.controls.UpdateTimelineProperties(timeline);session.nextTimeline=now+5000;
        }
        session.last=player;
    }catch(...) {stopSystemMedia();OutputDebugStringW(L"Musxi: Windows system media session update failed.\n");}
}

void stopSystemMedia() noexcept {
    if(session.controls) {
        if(session.hasButtons)session.controls.ButtonPressed(session.buttons);
        if(session.hasSeek)session.controls.PlaybackPositionChangeRequested(session.seek);
        try {session.controls.IsEnabled(false);}catch(...) {}
    }
    const bool apartment=session.apartment;
    session={};
    if(apartment)RoUninitialize();
}
}
