#pragma once
#include "../player/player_service.hpp"
#include <memory>
#include <functional>
namespace musxi::updates { class Fixture; }
namespace musxi {
// C++17 boundary: ownership stays in the application; no CEF types exposed.
void prefetchLocalCatalog(const std::wstring& file,bool synchronous=false);
int runApplication(void* instance);
struct LibraryReply;
// Host integration runs on the Application thread.
// Install before runApplication; the host owns callback lifetime.
struct HostHooks {
    void (*ready)(void* window)=nullptr;
    void (*tick)()=nullptr;
    bool (*canClose)()=nullptr;
    bool connectCloud=true; // Disable network startup for host smoke tests only.
    bool testProfile=false; // Existing independent test installation only.
    std::shared_ptr<updates::Fixture> updateFixture; // Validated dev-only fixture, owned across shutdown.
    LibraryReply (*musicSource)(const std::string&)=nullptr; // Background, host-owned RPC.
    std::vector<std::string> (*takeMusicSourceInvalidations)()=nullptr;
    void (*stopMusicSources)()=nullptr;
    std::wstring catalogSmokeHistory; // Offline CEF startup fixture only.
};
void setHostHooks(HostHooks hooks);
// Application-thread only; returns a copy, never a borrowed backend object.
PlayerState applicationPlayerState();
bool applicationHasQueuedTracks();
// Single consumer on the application thread. Coalesce commits between host ticks.
struct ApplicationChanges { bool library=false, lyrics=false, extensions=false; };
ApplicationChanges takeApplicationChanges();
struct SystemMediaTrack { std::wstring title,artist,album; std::string cover; };
SystemMediaTrack applicationSystemMediaTrack(const std::string& trackId);
std::string applicationSystemMediaCover(const std::string& url);
PlayerResult applicationPlayerCommand(PlayerCommand command, std::uint32_t value=0);
// Single host-owned observer. Clear before destroying the host; callbacks must not reenter.
void setApplicationPlayerEvents(PlayerService::Events sink);
// C++17 serialized DTO boundary. No SDK, UI framework, credentials or file handles.
struct LibraryReply { int code=0; std::string message; std::string json; };
LibraryReply applicationLibrary(const std::string& command,const std::string& params);
using LibraryCallback=std::function<void(LibraryReply)>;
void dispatchLibrary(const std::string& command,const std::string& params,LibraryCallback callback);
// Additive update API; does not change playback/library bridge contracts.
LibraryReply applicationUpdates(const std::string& command,const std::string& params);
}
