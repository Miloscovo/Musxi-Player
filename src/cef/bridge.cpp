#include "bridge.hpp"
#include "include/wrapper/cef_helpers.h"
#include "include/wrapper/cef_message_router.h"
#include "../application/application.hpp"
#include "../../third_party/json.hpp"
#include <map>
#include <set>
#include <vector>
#include <algorithm>
#include <iostream>
#include <commctrl.h>
#include <windowsx.h>
#include "include/cef_render_handler.h"
#include "include/cef_display_handler.h"
#include "include/cef_task.h"
#include "dynamic_wallpaper.hpp"
#include "extension_packages.hpp"
#include "music_source_runtime.hpp"
#include "extension_registry.hpp"

namespace musxi::cef_adapter {
namespace {
using Json=nlohmann::json;
CefRefPtr<CefBrowser> activeBrowser;
CefRefPtr<CefBrowser> trayBrowser;
CefRefPtr<CefBrowser> lyricsBrowser;
std::map<HWND,CefRefPtr<CefBrowser>> overlayBrowsers;
class Client;
std::vector<Client*> eventClients;
// The UI thread broadcasts the same complete state to every active subscription.
std::uint64_t playerEventRevision=0;
std::map<std::string,std::uint64_t> changeRevisions{{"library",0},{"lyrics",0},{"extensions",0}};
bool extensionsChanged=false;
std::string changeMessage(const std::string& domain,std::uint64_t revision) {
    return Json{{"version",1},{"event",domain+".changed"},{"revision",revision}}.dump();
}
void dispatchPlayerEvents(const char* name,const PlayerState& state);
bool shuttingDown=false;
bool passed=false;
class WallpaperTask final:public CefTask {
    std::function<void()> run_;
public:
    explicit WallpaperTask(std::function<void()> run):run_(std::move(run)){}
    void Execute()override {run_();}
    IMPLEMENT_REFCOUNTING(WallpaperTask);
};
Json desktopReport;
LRESULT CALLBACK dragHitTest(HWND hwnd,UINT message,WPARAM wp,LPARAM lp,UINT_PTR id,DWORD_PTR parent) {
    if(message==WM_NCHITTEST) {
        auto host=reinterpret_cast<HWND>(parent);
        POINT p{GET_X_LPARAM(lp),GET_Y_LPARAM(lp)};ScreenToClient(host,&p);
        auto region=static_cast<HRGN>(GetPropW(host,DragRegionProperty));
        if(region && PtInRegion(region,p.x,p.y))return HTTRANSPARENT;
    }
    if(message==WM_NCDESTROY)RemoveWindowSubclass(hwnd,dragHitTest,id);
    return DefSubclassProc(hwnd,message,wp,lp);
}
Json stateJson(const PlayerState& s) {
    return {{"opened",s.opened},{"playing",s.playing},{"positionMs",s.positionMs},
            {"durationMs",s.durationMs},{"volumePercent",s.volumePercent},{"trackId",s.trackId},
            {"phase",s.phase},{"error",s.error},{"pending",s.pending},{"requestedPlaying",s.requestedPlaying}};
}
class App final : public CefApp, public CefRenderProcessHandler {
public:
    void OnBeforeCommandLineProcessing(const CefString& process,CefRefPtr<CefCommandLine> command) override {
        // Preserve the privilege level explicitly chosen by the user for elevated fullscreen-apps.
        if(process.empty())command->AppendSwitch("do-not-de-elevate");
    }
    CefRefPtr<CefRenderProcessHandler> GetRenderProcessHandler() override {return this;}
    void OnWebKitInitialized() override {
        router_=CefMessageRouterRendererSide::Create(CefMessageRouterConfig());
    }
    void OnContextCreated(CefRefPtr<CefBrowser> b,CefRefPtr<CefFrame> f,
                          CefRefPtr<CefV8Context> c) override {if(f->IsMain())router_->OnContextCreated(b,f,c);}
    void OnContextReleased(CefRefPtr<CefBrowser> b,CefRefPtr<CefFrame> f,
                           CefRefPtr<CefV8Context> c) override {if(f->IsMain())router_->OnContextReleased(b,f,c);}
    bool OnProcessMessageReceived(CefRefPtr<CefBrowser> b,CefRefPtr<CefFrame> f,
                                  CefProcessId source,CefRefPtr<CefProcessMessage> m) override {
        return router_ && router_->OnProcessMessageReceived(b,f,source,m);
    }
private:
    CefRefPtr<CefMessageRouterRendererSide> router_;
    IMPLEMENT_REFCOUNTING(App);
};
class Client final : public CefClient, public CefLifeSpanHandler,
                     public CefRequestHandler, public CefDragHandler, public CefRenderHandler,
                     public CefDisplayHandler, public CefMessageRouterBrowserSide::Handler {
public:
    Client(std::string url,void* window,bool smoke,void* testWindow,bool tray=false,bool lyrics=false,bool overlay=false)
        :url_(std::move(url)),window_(static_cast<HWND>(window)),testWindow_(static_cast<HWND>(testWindow)),smoke_(smoke),tray_(tray),lyrics_(lyrics),overlay_(overlay) {
        router_=CefMessageRouterBrowserSide::Create(CefMessageRouterConfig());
        router_->AddHandler(this,false);
    }
    ~Client() override {router_->RemoveHandler(this);if(dragRegion_)DeleteObject(dragRegion_);}
    CefRefPtr<CefLifeSpanHandler> GetLifeSpanHandler() override {return this;}
    CefRefPtr<CefRequestHandler> GetRequestHandler() override {return this;}
    CefRefPtr<CefDragHandler> GetDragHandler() override {return this;}
    CefRefPtr<CefRenderHandler> GetRenderHandler() override {return testWindow_?this:nullptr;}
    CefRefPtr<CefDisplayHandler> GetDisplayHandler() override {return this;}
    bool OnConsoleMessage(CefRefPtr<CefBrowser>,cef_log_severity_t,const CefString& message,const CefString&,int) override {
        if(smoke_ && message.ToString().rfind("CEF smoke failed:",0)==0)std::cerr<<message.ToString()<<"\n";
        return false;
    }
    void GetViewRect(CefRefPtr<CefBrowser>,CefRect& rect) override {
        if(const auto frozen=static_cast<const RECT*>(GetPropW(testWindow_,ResizeViewProperty))) {
            rect=CefRect(0,0,frozen->right,frozen->bottom);return;
        }
        RECT r{};GetClientRect(testWindow_,&r);const int dpi=GetDpiForWindow(testWindow_);
        rect=CefRect(0,0,std::max(1,MulDiv(r.right,96,dpi)),std::max(1,MulDiv(r.bottom,96,dpi)));
    }
    bool GetScreenPoint(CefRefPtr<CefBrowser>,int x,int y,int& screenX,int& screenY) override {
        const int dpi=GetDpiForWindow(testWindow_);POINT p{MulDiv(x,dpi,96),MulDiv(y,dpi,96)};
        ClientToScreen(testWindow_,&p);screenX=p.x;screenY=p.y;return true;
    }
    bool GetScreenInfo(CefRefPtr<CefBrowser>,CefScreenInfo& info) override {
        const int dpi=GetDpiForWindow(testWindow_);info.device_scale_factor=static_cast<float>(dpi)/96;
        MONITORINFO monitor{sizeof(monitor)};
        if(!GetMonitorInfoW(MonitorFromWindow(testWindow_,MONITOR_DEFAULTTONEAREST),&monitor))return false;
        const auto convert=[dpi](RECT r){return CefRect(MulDiv(r.left,96,dpi),MulDiv(r.top,96,dpi),MulDiv(r.right-r.left,96,dpi),MulDiv(r.bottom-r.top,96,dpi));};
        info.rect=convert(monitor.rcMonitor);info.available_rect=convert(monitor.rcWork);info.depth=32;info.depth_per_component=8;return true;
    }
    void OnPaint(CefRefPtr<CefBrowser> browser,PaintElementType type,const RectList& dirty,const void* pixels,int width,int height) override {
        if(overlay_) {if(type==PET_VIEW)presentFullscreenAppOverlay(testWindow_,pixels,width,height);return;}
        if(lyrics_) {if(type==PET_VIEW)presentDesktopLyrics(pixels,width,height);return;}
        if(replaced_ || (!tray_ && (!activeBrowser || !browser->IsSame(activeBrowser))))return;
        presentBrowser(type==PET_POPUP,pixels,width,height,dirty);
    }
    void OnAcceleratedPaint(CefRefPtr<CefBrowser> browser,PaintElementType type,const RectList& dirty,const CefAcceleratedPaintInfo& info) override {
        if(overlay_ || lyrics_ || tray_)return;
        if(replaced_ || !activeBrowser || !browser->IsSame(activeBrowser))return;
        presentBrowserAccelerated(type==PET_POPUP,info.shared_texture_handle,info.format,dirty);
    }
    void OnPopupShow(CefRefPtr<CefBrowser> browser,bool show) override {
        if(lyrics_ || overlay_)return;
        if(replaced_ || (!tray_ && (!activeBrowser || !browser->IsSame(activeBrowser))))return;
        browserPopup(show,popupBounds_);
    }
    void OnPopupSize(CefRefPtr<CefBrowser> browser,const CefRect& bounds) override {
        if(lyrics_ || overlay_)return;
        if(replaced_ || (!tray_ && (!activeBrowser || !browser->IsSame(activeBrowser))))return;
        popupBounds_=bounds;browserPopup(true,bounds);
    }
    bool OnCursorChange(CefRefPtr<CefBrowser> browser,CefCursorHandle cursor,cef_cursor_type_t,const CefCursorInfo&) override {
        if(!testWindow_)return false;
        if(lyrics_ || overlay_){SetCursor(cursor);return true;}
        if(replaced_ || (!tray_ && (!activeBrowser || !browser->IsSame(activeBrowser))))return false;
        browserCursor(cursor);return true;
    }
    void OnImeCompositionRangeChanged(CefRefPtr<CefBrowser> browser,const CefRange&,const RectList& bounds) override {
        if(lyrics_ || overlay_)return;
        if(replaced_ || (!tray_ && (!activeBrowser || !browser->IsSame(activeBrowser))))return;
        browserImeBounds(bounds);
    }
    void OnDraggableRegionsChanged(CefRefPtr<CefBrowser> browser,CefRefPtr<CefFrame> frame,
                                  const std::vector<CefDraggableRegion>& regions) override {
        if(!testWindow_ || !frame->IsMain() || frame->GetURL().ToString()!=url_)return;
        if(replaced_ || (!overlay_ && !lyrics_ && !tray_ && (!activeBrowser || !browser->IsSame(activeBrowser))))return;
        if(!dragRegion_)dragRegion_=CreateRectRgn(0,0,0,0);
        SetRectRgn(dragRegion_,0,0,0,0);
        POINT origin{};
        if(!browser->GetHost()->IsWindowRenderingDisabled())MapWindowPoints(browser->GetHost()->GetWindowHandle(),testWindow_,&origin,1);
        const int dpi=GetDpiForWindow(testWindow_);
        // Page changes can reorder CEF regions; no-drag controls must win every overlap.
        for(const int draggable:{1,0}) for(const auto& item:regions) {
            if(item.draggable!=draggable)continue;
            const auto& r=item.bounds;
            auto part=CreateRectRgn(origin.x+MulDiv(r.x,dpi,96),origin.y+MulDiv(r.y,dpi,96),
                origin.x+MulDiv(r.x+r.width,dpi,96),origin.y+MulDiv(r.y+r.height,dpi,96));
            CombineRgn(dragRegion_,dragRegion_,part,item.draggable?RGN_OR:RGN_DIFF);DeleteObject(part);
        }
        SetPropW(testWindow_,DragRegionProperty,dragRegion_);
        EnumChildWindows(testWindow_,[](HWND child,LPARAM host)->BOOL {
            SetWindowSubclass(child,dragHitTest,1,static_cast<DWORD_PTR>(host));return TRUE;
        },reinterpret_cast<LPARAM>(testWindow_));
    }
    void OnAfterCreated(CefRefPtr<CefBrowser> browser) override {
        if(tray_){trayBrowser=browser;return;}
        CEF_REQUIRE_UI_THREAD();
        if(overlay_)overlayBrowsers[testWindow_]=browser;else if(lyrics_)lyricsBrowser=browser;else activeBrowser=browser;
        if(!lyrics_ && !overlay_)browser->GetHost()->SetAudioMuted(true); // Music plays in the native core; wallpaper scripts must remain silent.
        eventClients.push_back(this);
        setApplicationPlayerEvents(dispatchPlayerEvents);
    }
    void OnBeforeClose(CefRefPtr<CefBrowser> browser) override {
        if(tray_) {
            router_->OnBeforeClose(browser);trayBrowser=nullptr;trayMenuClosed();
            if(shuttingDown)PostMessageW(window_,WM_CLOSE,0,0);
            return;
        }
        CEF_REQUIRE_UI_THREAD();
        eventClients.erase(std::remove(eventClients.begin(),eventClients.end(),this),eventClients.end());
        if(eventClients.empty())setApplicationPlayerEvents({});
        router_->OnBeforeClose(browser);subscriptions_.clear();desktopSubscriptions_.clear();overlaySubscriptions_.clear();changes_.clear();
        if(!lyrics_ && !overlay_)resetShortcutInput();
        if(overlay_)overlayBrowsers.erase(testWindow_);
        else if(lyrics_)lyricsBrowser=nullptr;
        else if(activeBrowser && activeBrowser->IsSame(browser))activeBrowser=nullptr;
        if(testWindow_ && (overlay_ || lyrics_ || !activeBrowser))RemovePropW(testWindow_,DragRegionProperty);
        if(overlay_) {fullscreenAppOverlayClosed(testWindow_);if(shuttingDown)PostMessageW(window_,WM_CLOSE,0,0);return;}
        if(lyrics_) {desktopLyricsClosed();if(shuttingDown)PostMessageW(window_,WM_CLOSE,0,0);return;}
        if(replaced_)return;
        if(closing_ || smoke_ || testWindow_) PostMessageW(window_,WM_CLOSE,0,0);
    }
    bool OnBeforePopup(CefRefPtr<CefBrowser>,CefRefPtr<CefFrame>,int,
        const CefString&,const CefString&,CefLifeSpanHandler::WindowOpenDisposition,bool,
        const CefPopupFeatures&,CefWindowInfo&,CefRefPtr<CefClient>&,
        CefBrowserSettings&,CefRefPtr<CefDictionaryValue>&,bool*) override {return true;}
    bool OnBeforeBrowse(CefRefPtr<CefBrowser> b,CefRefPtr<CefFrame> f,
                        CefRefPtr<CefRequest> request,bool,bool) override {
        CEF_REQUIRE_UI_THREAD();router_->OnBeforeBrowse(b,f);
        if(!f->IsMain()) {
            const auto url=request->GetURL().ToString();
            const auto health=std::string(WallpaperOrigin)+"/health/player.html?v=";
            return tray_ || lyrics_ || overlay_ || !(wallpaperFrameUrl(url)
                || (url.starts_with(health) && url.size()>health.size() && url.find_first_not_of("0123456789",health.size())==std::string::npos));
        }
        return request->GetURL().ToString()!=url_;
    }
    bool OnOpenURLFromTab(CefRefPtr<CefBrowser>,CefRefPtr<CefFrame>,
                         const CefString&,CefRequestHandler::WindowOpenDisposition,bool) override {return true;}
    bool OnProcessMessageReceived(CefRefPtr<CefBrowser> b,CefRefPtr<CefFrame> f,
                                  CefProcessId source,CefRefPtr<CefProcessMessage> m) override {
        return router_->OnProcessMessageReceived(b,f,source,m);
    }
    void OnRenderProcessTerminated(CefRefPtr<CefBrowser> b,TerminationStatus,
                                   int,const CefString&) override {
        if(tray_){b->GetHost()->CloseBrowser(true);return;}
        router_->OnRenderProcessTerminated(b);subscriptions_.clear();desktopSubscriptions_.clear();overlaySubscriptions_.clear();changes_.clear();
        if(!lyrics_ && !tray_ && !overlay_)resetShortcutInput();
        if(dragRegion_)SetRectRgn(dragRegion_,0,0,0,0);
        if(closing_)return;
        if(lyrics_ || overlay_) {if(!recovered_){recovered_=true;b->Reload();}else b->GetHost()->CloseBrowser(true);return;}
        if(!recovered_) {recovered_=true;b->Reload();}
        else if(testWindow_)PostMessageW(testWindow_,RecoveryFailed,0,0);
        else if(MessageBoxW(window_,L"界面恢复失败，音乐仍由后台播放。是否重试？",L"Musxi Player",MB_RETRYCANCEL|MB_ICONERROR)==IDRETRY) {
            b->Reload();
        }
    }
    void OnQueryCanceled(CefRefPtr<CefBrowser>,CefRefPtr<CefFrame>,int64_t id) override {
        CEF_REQUIRE_UI_THREAD();subscriptions_.erase(id);desktopSubscriptions_.erase(id);overlaySubscriptions_.erase(id);changes_.erase(id);
    }
    bool OnQuery(CefRefPtr<CefBrowser> browser,CefRefPtr<CefFrame> frame,int64_t id,
                 const CefString& request,bool persistent,CefRefPtr<Callback> callback) override {
        CEF_REQUIRE_UI_THREAD();
        if(!frame->IsMain() || frame->GetURL().ToString()!=url_) {
            callback->Failure(403,"Untrusted frame");return true;
        }
        if(request.length()>4096) {callback->Failure(400,"Invalid request");return true;}
        try {
            const auto q=Json::parse(request.ToString());
            if(!q.is_object() || q.value("version",0)!=1 ||
               !q.contains("command") || !q["command"].is_string() ||
               !q.contains("params") || !q["params"].is_object()) {
                callback->Failure(400,"Invalid protocol envelope");return true;
            }
            const auto command=q["command"].get<std::string>();
            const auto& params=q["params"];
            if(command=="changes.subscribe") {
                const auto domain=params.value("domain",std::string{});
                const bool main=!tray_ && !lyrics_ && !overlay_ && activeBrowser && browser->IsSame(activeBrowser);
                if(!main && !(domain=="lyrics" && (lyrics_ || overlay_) && !tray_)) {
                    callback->Failure(403,"Domain unavailable in this window");return true;
                }
                if(!persistent || params.size()!=1 || !changeRevisions.count(domain) || changes_.size()>=16) {
                    callback->Failure(400,"Invalid change subscription");return true;
                }
                changes_[id]={domain,callback};
                callback->Success(changeMessage(domain,changeRevisions.at(domain)));
                return true;
            }
            if(command.rfind("extensions.",0)==0) {
                if(tray_ || lyrics_ || overlay_ || !activeBrowser || !browser->IsSame(activeBrowser)) {
                    callback->Failure(403,"Command unavailable outside the main window");return true;
                }
                if(persistent){callback->Failure(400,"Persistent command not allowed");return true;}
                if(command.rfind("extensions.webwallgl.",0)==0 && params.empty()){
                    std::filesystem::path source;
                    if(command=="extensions.webwallgl.import"){
                        if(smoke_){callback->Failure(403,"测试档案禁止安装官方扩展");return true;}
                        try {source=chooseExtensionPackage(testWindow_?testWindow_:window_,L"导入并安装");}
                        catch(const std::exception&) {callback->Failure(500,"无法打开扩展包文件选择器");return true;}
                        if(source.empty()){
                            callback->Success(Json{{"version",1},{"result",nullptr}}.dump());
                            return true;
                        }
                    }
                    CefPostTask(TID_FILE_USER_VISIBLE,new WallpaperTask([command,source,callback]{
                        const auto reply=wallpaperPackageCommand(command,source);
                        CefPostTask(TID_UI,new WallpaperTask([reply,callback]{
                            if(reply.code)callback->Failure(reply.code,reply.message);
                            else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                        }));
                    }));
                    return true;
                }
                if(command.rfind("extensions.packages.",0)==0){
                    std::filesystem::path selected;
                    if(command=="extensions.packages.prepare" && params.empty()){
                        try {selected=chooseExtensionPackage(testWindow_?testWindow_:window_);}
                        catch(const std::exception&) {callback->Failure(500,"无法打开扩展包文件选择器");return true;}
                    }
                    CefPostTask(TID_FILE_USER_VISIBLE,new WallpaperTask([command,params,selected,callback]{
                        auto reply=extensionPackageCommand(command,params.dump(),selected);
                        if(command=="extensions.packages.install" || command=="extensions.packages.rollback" ||
                            command=="extensions.packages.remove")reconcileMusicSourceWorkers();
                        if(!reply.code && command=="extensions.packages.remove" && params.at("keepData")==false){
                            try {eraseMusicSourceCredentials(params.at("id").get<std::string>());}
                            catch(const std::exception&){reply={500,"扩展包已卸载，但音源凭据清理失败",{}};}
                        }
                        CefPostTask(TID_UI,new WallpaperTask([reply,callback,command]{
                            if(command=="extensions.packages.install" || command=="extensions.packages.rollback" ||
                               command=="extensions.packages.remove")extensionsChanged=true;
                            if(reply.code)callback->Failure(reply.code,reply.message);
                            else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                        }));
                    }));
                    return true;
                }
                if(command=="extensions.musicSource.configure"){
                    const auto reply=configureMusicSource(params.dump(),testWindow_?testWindow_:window_);
                    if(reply.code)callback->Failure(reply.code,reply.message);
                    else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                    return true;
                }
                CefPostTask(TID_FILE_BACKGROUND,new WallpaperTask([command,params,callback]{
                    const auto reply=extensionsCommand(command,params.dump());
                    CefPostTask(TID_UI,new WallpaperTask([reply,callback,command]{
                        if(!reply.code && command!="extensions.list")extensionsChanged=true;
                        if(reply.code)callback->Failure(reply.code,reply.message);
                        else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                    }));
                }));
                return true;
            }
            if(lyrics_ && command.rfind("fullscreenAppOverlay.",0)==0){callback->Failure(403,"Command unavailable in desktop lyrics");return true;}
            if(command=="fullscreenAppOverlay.reportTrackHeight" && (!overlay_ || url_.find("fullscreenAppOverlay=track")==std::string::npos)) {
                callback->Failure(403,"Only the track widget can report its height");return true;
            }
            if(overlay_) {
                static const std::set<std::string> allowed{"fullscreenAppOverlay.getState","fullscreenAppOverlay.subscribe","fullscreenAppOverlay.setEditing",
                    "fullscreenAppOverlay.setLyricsVisible","fullscreenAppOverlay.setTrackVisible","fullscreenAppOverlay.reportTrackHeight","player.subscribe","player.getState","player.pause","player.resume",
                    "library.getState","library.lyrics","library.skip","library.image"};
                const bool lyrics=url_.find("fullscreenAppOverlay=lyrics")!=std::string::npos;
                const bool lyricsControl=lyrics && (command=="desktopLyrics.getState" || command=="desktopLyrics.subscribe"
                    || command=="desktopLyrics.setLocked" || command=="desktopLyrics.setPanel" || command=="desktopLyrics.setFontSize"
                    || command=="desktopLyrics.setVisible" && params.size()==1 && params.contains("visible") && params.at("visible")==false);
                if(!allowed.count(command) && !lyricsControl && !(smoke_ && lyrics && command=="test.desktopReport")) {
                    callback->Failure(403,"Command unavailable in fullscreen-app overlay");return true;
                }
                if(command=="fullscreenAppOverlay.setLyricsVisible" || command=="fullscreenAppOverlay.setTrackVisible") {
                    const char* key=lyrics?"lyricsVisible":"trackVisible";
                    if(command!=(lyrics?"fullscreenAppOverlay.setLyricsVisible":"fullscreenAppOverlay.setTrackVisible") || params.size()!=1 || !params.contains(key) || params.at(key)!=false) {
                        callback->Failure(403,"A widget can only close itself");return true;
                    }
                }
                if(command=="library.lyrics") {
                    const auto state=applicationPlayerState();
                    if(!state.opened || params.value("id",std::string{})!=state.trackId || params.contains("retryTranslation")) {
                        callback->Failure(409,"Playing song changed");return true;
                    }
                }
                if(command=="library.image") {
                    const auto reply=applicationLibrary("library.getState",R"({"pagedQueue":true})");
                    if(reply.code){callback->Failure(reply.code,reply.message);return true;}
                    const auto cover=Json::parse(reply.json).at("now").value("cover",std::string{});
                    if(cover.empty() || params.value("url",std::string{})!=cover){callback->Failure(403,"Only the playing song cover is available");return true;}
                }
            }
            if(command=="fullscreenAppOverlay.subscribe") {
                if(!persistent || !params.empty() || overlaySubscriptions_.size()>=4){callback->Failure(400,"Invalid subscription");return true;}
                overlaySubscriptions_[id]=callback;
                callback->Success(Json{{"version",1},{"event","fullscreenAppOverlay.changed"},{"state",Json::parse(fullscreenAppOverlayState())}}.dump());return true;
            }
            if(command.rfind("fullscreenAppOverlay.",0)==0) {
                if(persistent){callback->Failure(400,"Persistent fullscreen-app overlay command not allowed");return true;}
                const auto reply=fullscreenAppOverlayCommand(command,params.dump());
                if(reply.code)callback->Failure(reply.code,reply.message);
                else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());return true;
            }
            if(command=="desktopLyrics.subscribe") { // The tray only needs the initial state.
                if(!persistent || !params.empty() || desktopSubscriptions_.size()>=4) {callback->Failure(400,"Invalid subscription");return true;}
                desktopSubscriptions_[id]=callback;
                callback->Success(Json{{"version",1},{"event","desktopLyrics.changed"},{"state",Json::parse(desktopLyricsState())}}.dump());
                return true;
            }
            if(command.rfind("desktopLyrics.",0)==0) {
                if(persistent){callback->Failure(400,"Persistent desktop command not allowed");return true;}
                const auto reply=desktopLyricsCommand(command,params.dump());
                if(reply.code)callback->Failure(reply.code,reply.message);
                else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                return true;
            }
            if(tray_) {
                if(persistent || !params.empty()) {callback->Failure(400,"Invalid tray command");return true;}
                if(command=="window.toggleVisibility")toggleTrayWindow();
                else if(command=="window.dismissTrayMenu")dismissTrayMenu();
                else if(command=="window.close")PostMessageW(window_,WM_CLOSE,0,0);
                else {callback->Failure(403,"Command unavailable in tray menu");return true;}
                callback->Success(Json{{"version",1},{"result",{{"enabled",true},{"maximized",false}}}}.dump());return true;
            }
            if(command=="player.subscribe") {
                if(!persistent || !params.empty() || subscriptions_.size()>=16) {
                    callback->Failure(400,"Invalid subscription");return true;
                }
                subscriptions_[id]=callback;
                callback->Success(Json{{"version",1},{"event","player.stateChanged"},{"revision",playerEventRevision},
                    {"state",stateJson(applicationPlayerState())}}.dump());
                return true;
            }
            if(persistent) {callback->Failure(400,"Persistent command not allowed");return true;}
            if(smoke_ && command=="test.desktopReport" && (lyrics_ || overlay_)) {
                desktopReport=params;callback->Success(Json{{"version",1},{"result",true}}.dump());return true;
            }
            if(smoke_ && command=="test.desktop" && !lyrics_) {
                auto diagnostics=Json::parse(desktopLyricsDiagnostics());diagnostics["page"]=desktopReport;
                callback->Success(Json{{"version",1},{"result",diagnostics}}.dump());return true;
            }
            // The desktop page shows and controls the song that is playing. It
            // cannot browse, edit the library or fetch other songs' lyrics.
            if(lyrics_) {
                static const std::set<std::string> allowed{"player.getState","player.pause","player.resume","library.getState","library.lyrics","library.skip"};
                if(!allowed.count(command)) {callback->Failure(403,"Command unavailable in desktop lyrics");return true;}
                if(command=="library.lyrics") {
                    const auto state=applicationPlayerState();
                    if(!state.opened || params.value("id",std::string{})!=state.trackId || params.contains("retryTranslation")) {
                        callback->Failure(409,"Playing song changed");return true;
                    }
                }
            }
            if(command.rfind("updates.",0)==0) {
                const auto reply=applicationUpdates(command,params.dump());
                if(reply.code)callback->Failure(reply.code,reply.message);
                else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                return true;
            }
            if(command.rfind("shortcuts.",0)==0) {
                const auto reply=shortcutsCommand(command,params.dump());
                if(reply.code)callback->Failure(reply.code,reply.message);
                else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                return true;
            }
            if(command.rfind("dynamicWallpaper.",0)==0) {
                if(tray_ || lyrics_ || overlay_){callback->Failure(403,"Command unavailable in this window");return true;}
                const auto run=[command,params,callback,owner=testWindow_?testWindow_:window_]() {
                    const auto reply=dynamicWallpaperCommand(command,params.dump(),owner);
                    const auto respond=[callback,reply]() {
                        if(reply.code)callback->Failure(reply.code,reply.message);
                        else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                    };
                    if(CefCurrentlyOn(TID_UI))respond();else CefPostTask(TID_UI,new WallpaperTask(respond));
                };
                if(command=="dynamicWallpaper.scan")CefPostTask(TID_FILE_USER_VISIBLE,new WallpaperTask(run));else run();
                return true;
            }
            if(command.rfind("wallpaper.",0)==0) {
                const auto reply=wallpaperCommand(command,params.dump());
                if(reply.code)callback->Failure(reply.code,reply.message);
                else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                return true;
            }
            if(command.rfind("window.",0)==0) {
                const bool theme=command=="window.setTheme";
                if(theme) {
                    if(params.size()!=1 || !params.contains("theme") || !params["theme"].is_string()) {
                        callback->Failure(400,"Invalid theme");return true;
                    }
                    const auto value=params["theme"].get<std::string>();
                    if(value!="light" && value!="dark" && value!="glass" && value!="glass-light") {callback->Failure(400,"Invalid theme");return true;}
                    if(testWindow_) {
                        PostMessageW(testWindow_,WM_APP+43,value=="dark" || value=="glass",0);
                        // Background alpha is supplied by CSS and composited by
                        // the windowless host; text and controls remain opaque.
                        RedrawWindow(testWindow_,nullptr,nullptr,RDW_INVALIDATE|RDW_ALLCHILDREN);
                    }
                } else if(command=="window.setCompact") {
                    if(params.size()!=2 || !params.contains("compact") || !params["compact"].is_boolean() ||
                            !params.contains("height") || !params["height"].is_number_integer() || params["height"]<88 || params["height"]>200) {
                        callback->Failure(400,"Invalid compact window parameters");return true;
                    }
                    const auto window=testWindow_;
                    if(!window || !setMainWindowCompact(params["compact"].get<bool>(),params["height"].get<int>(),[callback,window](bool success) {
                        if(!success){callback->Failure(500,"无法调整窗口大小，请重试。");return;}
                        callback->Success(Json{{"version",1},{"result",{{"enabled",true},{"maximized",IsZoomed(window)!=FALSE},{"compact",mainWindowCompact()}}}}.dump());
                    })) {
                        callback->Failure(500,"无法调整窗口大小，请重试。");return true;
                    }
                    return true;
                } else {
                    if(!params.empty()){callback->Failure(400,"Unexpected window parameters");return true;}
                    if(command!="window.getState" && command!="window.minimize" && command!="window.maximize" && command!="window.close" && command!="window.minimizeToTray") {
                        callback->Failure(404,"Unknown window command");return true;
                    }
                    if(testWindow_) {
                        if(command!="window.getState")finishMainWindowTransition();
                        if(command=="window.minimizeToTray" && !minimizeToTray()) {callback->Failure(500,"无法创建系统托盘图标，请重试。");return true;}
                        if(command=="window.minimize")ShowWindow(testWindow_,SW_MINIMIZE);
                        if(command=="window.maximize")ShowWindow(testWindow_,IsZoomed(testWindow_)?SW_RESTORE:SW_MAXIMIZE);
                        if(command=="window.close")PostMessageW(testWindow_,WM_CLOSE,0,0);
                    }
                }
                callback->Success(Json{{"version",1},{"result",{{"enabled",testWindow_!=nullptr},{"maximized",testWindow_ && IsZoomed(testWindow_)},{"compact",mainWindowCompact()}}}}.dump());return true;
            }
            if(command.rfind("library.",0)==0) {
                dispatchLibrary(command,params.dump(),[callback](LibraryReply reply) {
                    if(reply.code) callback->Failure(reply.code,reply.message);
                    else callback->Success(Json{{"version",1},{"result",Json::parse(reply.json)}}.dump());
                });
                return true;
            }
            if(smoke_ && testWindow_ && command=="test.resizeWindow") {
                if(params.size()!=3 || !params.contains("width") || !params.contains("height") || !params.contains("stage") ||
                   !params["width"].is_number_unsigned() || !params["height"].is_number_unsigned() || !params["stage"].is_string() ||
                   params["width"].get<uint64_t>()<800 || params["width"].get<uint64_t>()>4096 ||
                   params["height"].get<uint64_t>()<560 || params["height"].get<uint64_t>()>2160) {
                    callback->Failure(400,"Invalid resize test parameters");return true;
                }
                const auto stage=params["stage"].get<std::string>();
                if(stage!="begin" && stage!="update" && stage!="end") {callback->Failure(400,"Invalid resize stage");return true;}
                if((stage=="begin")==static_cast<bool>(GetPropW(testWindow_,ResizeViewProperty))) {
                    callback->Failure(409,"Invalid resize test sequence");return true;
                }
                if(stage=="begin")SendMessageW(testWindow_,WM_ENTERSIZEMOVE,0,0);
                const int dpi=GetDpiForWindow(testWindow_);
                const bool resized=SetWindowPos(testWindow_,nullptr,0,0,MulDiv(params["width"].get<int>(),dpi,96),
                    MulDiv(params["height"].get<int>(),dpi,96),SWP_NOMOVE|SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE;
                if(stage=="end" || !resized)SendMessageW(testWindow_,WM_EXITSIZEMOVE,0,0);
                if(!resized){callback->Failure(500,"Test window resize failed");return true;}
                callback->Success(Json{{"version",1},{"result",true}}.dump());return true;
            }
            if(smoke_ && testWindow_ && command=="test.windowSize" && params.empty()) {
                RECT bounds{};GetClientRect(testWindow_,&bounds);const auto dpi=GetDpiForWindow(testWindow_);
                callback->Success(Json{{"version",1},{"result",{{"width",MulDiv(bounds.right,96,dpi)},{"height",MulDiv(bounds.bottom,96,dpi)}}}}.dump());return true;
            }
            if(smoke_ && testWindow_ && command=="test.pressSpace" && params.empty()) {
                const LPARAM keyData=(static_cast<LPARAM>(MapVirtualKeyW(VK_SPACE,MAPVK_VK_TO_VSC))<<16)|1;
                browserHost()->SetFocus(true);
                if(!PostMessageW(testWindow_,WM_KEYDOWN,VK_SPACE,keyData) ||
                   !PostMessageW(testWindow_,WM_KEYUP,VK_SPACE,keyData|static_cast<LPARAM>(0xc0000000UL))) {
                    callback->Failure(500,"Native space key test failed");return true;
                }
                callback->Success(Json{{"version",1},{"result",true}}.dump());return true;
            }
            if(smoke_ && command=="test.pixelAlpha") {
                if(params.size()!=2 || !params.contains("x") || !params.contains("y") ||
                   !params["x"].is_number_unsigned() || !params["y"].is_number_unsigned() ||
                   params["x"].get<uint64_t>()>16384 || params["y"].get<uint64_t>()>16384) {
                    callback->Failure(400,"Invalid pixel coordinates");return true;
                }
                callback->Success(Json{{"version",1},{"result",browserPixelAlpha(params["x"].get<int>(),params["y"].get<int>())}}.dump());return true;
            }
            const bool volume=command=="player.setVolume",seek=command=="player.seek";
            std::uint32_t value=0;
            if(volume || seek) {
                const char* key=volume?"volumePercent":"positionMs";
                if(params.size()!=1 || !params.contains(key) || !params[key].is_number_unsigned() ||
                   params[key].get<std::uint64_t>()>(volume?100ULL:0xffffffffULL)) {
                    callback->Failure(400,"Invalid command parameters");return true;
                }
                value=params[key].get<std::uint32_t>();
            } else if(smoke_ && command=="test.complete" && url_.find("resourceSmoke=1")!=std::string::npos) {
                if(params.size()!=5 || !testWindow_ || IsWindowVisible(testWindow_)) {
                    callback->Failure(400,"Invalid tray measurement");return true;
                }
                for(const auto key:{"idle","playing","trayPlaying","trayIdle","end"}) {
                    if(!params.at(key).is_number_unsigned()){callback->Failure(400,"Invalid sample time");return true;}
                }
                const auto timing=params.dump()+"\n";
                DWORD written=0;
                WriteFile(GetStdHandle(STD_OUTPUT_HANDLE),timing.data(),static_cast<DWORD>(timing.size()),&written,nullptr);
            } else if(smoke_ && command=="test.complete" && url_.find("catalogSmoke=1")!=std::string::npos) {
                if(params.size()!=4 || !params.at("restored").is_boolean() || !params.at("interactive").is_number_unsigned() ||
                   !params.at("observed").is_number_unsigned() || !params.at("count").is_number_unsigned()) {
                    callback->Failure(400,"Invalid catalog timings");return true;
                }
                const auto timing=params.dump()+"\n";
                DWORD written=0;
                WriteFile(GetStdHandle(STD_OUTPUT_HANDLE),timing.data(),static_cast<DWORD>(timing.size()),&written,nullptr);
            } else if(!params.empty()) {callback->Failure(400,"Unexpected parameters");return true;}
            if(command=="player.getState") {
                // The CEF Browser UI and Application share the native main thread.
                callback->Success(Json{{"version",1},{"result",stateJson(applicationPlayerState())}}.dump());
            } else if(command=="player.pause" || command=="player.resume" || volume || seek) {
                const auto operation=volume?PlayerCommand::SetVolume:seek?PlayerCommand::Seek:
                    command=="player.pause"?PlayerCommand::Pause:PlayerCommand::Resume;
                if(volume)rememberShortcutVolume(applicationPlayerState().volumePercent);
                const auto result=applicationPlayerCommand(operation,value);
                if(!result) {
                    const auto code=result.error==PlayerError::NotReady?409:
                        result.error==PlayerError::InvalidArgument?400:500;
                    callback->Failure(code,code==409?"No playable track is open":"Player command failed");
                } else callback->Success(Json{{"version",1},{"result",stateJson(applicationPlayerState())}}.dump());
            } else if(smoke_ && command=="test.complete") {
                passed=true;callback->Success("{}");PostMessageW(window_,WM_CLOSE,0,0);
            } else callback->Failure(404,"Unknown command");
        } catch(const Json::exception&) {callback->Failure(400,"Invalid JSON or types");}
        catch(const std::exception&) {callback->Failure(500,"Application state unavailable");}
        return true;
    }
    void requestClose() {closing_=true;if(activeBrowser)activeBrowser->GetHost()->CloseBrowser(false);}
    void markReplaced() {replaced_=true;}
    void deliverChange(const std::string& domain,const std::string& message) {
        const auto entries=changes_;
        for(const auto& [id,entry]:entries)if(entry.first==domain)entry.second->Success(message);
    }
    void deliverPlayerEvent(const std::string& message) {
        // A callback can cancel itself; iterate a copy of the subscription handles.
        const auto entries=subscriptions_;for(const auto& entry:entries)entry.second->Success(message);
    }
    void deliverDesktopEvent(const std::string& message) {
        const auto entries=desktopSubscriptions_;for(const auto& entry:entries)entry.second->Success(message);
    }
    void deliverOverlayEvent(const std::string& message) {
        const auto entries=overlaySubscriptions_;for(const auto& entry:entries)entry.second->Success(message);
    }
private:
    std::string url_;HWND window_,testWindow_;bool smoke_,tray_,lyrics_,overlay_,closing_=false,recovered_=false,replaced_=false;
    HRGN dragRegion_=nullptr;
    CefRect popupBounds_;
    std::map<int64_t,std::pair<std::string,CefRefPtr<Callback>>> changes_;
    std::map<int64_t,CefRefPtr<Callback>> subscriptions_,desktopSubscriptions_,overlaySubscriptions_;
    CefRefPtr<CefMessageRouterBrowserSide> router_;
    IMPLEMENT_REFCOUNTING(Client);
};
void dispatchPlayerEvents(const char* name,const PlayerState& state) {
    const auto message=Json{{"version",1},{"event",name},{"revision",++playerEventRevision},{"state",stateJson(state)}}.dump();
    for(auto* client:eventClients)client->deliverPlayerEvent(message);
}
}
void publishApplicationChanges() {
    CEF_REQUIRE_UI_THREAD();
    static ULONGLONG next=0;
    static std::uint64_t wallpaper=0;
    const auto now=GetTickCount64();
    if(now<next)return;
    next=now+50;
    const auto changes=takeApplicationChanges();
    const auto current=wallpaperExtensionRevision();
    const bool extensions=extensionsChanged || changes.extensions || current!=wallpaper;
    extensionsChanged=false;wallpaper=current;
    const auto publish=[](const std::string& domain) {
        const auto message=changeMessage(domain,++changeRevisions.at(domain));
        for(auto* client:eventClients)client->deliverChange(domain,message);
    };
    if(changes.library)publish("library");
    if(changes.lyrics)publish("lyrics");
    if(extensions)publish("extensions");
}
void publishDesktopLyrics(const std::string& state) {
    const auto message=Json{{"version",1},{"event","desktopLyrics.changed"},{"state",Json::parse(state)}}.dump();
    for(auto* client:eventClients)client->deliverDesktopEvent(message);
}
void publishFullscreenAppOverlay(const std::string& state) {
    const auto message=Json{{"version",1},{"event","fullscreenAppOverlay.changed"},{"state",Json::parse(state)}}.dump();
    for(auto* client:eventClients)client->deliverOverlayEvent(message);
}
CefRefPtr<CefApp> makeApp() {return new App;}
CefRefPtr<CefClient> makeClient(const std::string& url,void* window,bool smoke,void* testWindow) {
    passed=false;return new Client(url,window,smoke,testWindow);
}
bool closeBrowsers() {
    CEF_REQUIRE_UI_THREAD();
    shuttingDown=true;closeTrayBrowser();closeDesktopLyricsBrowser();
    const auto overlays=overlayBrowsers;for(const auto& entry:overlays)entry.second->GetHost()->CloseBrowser(true);
    if(activeBrowser)static_cast<Client*>(activeBrowser->GetHost()->GetClient().get())->requestClose();
    return !activeBrowser && !trayBrowser && !lyricsBrowser && overlayBrowsers.empty();
}
CefRefPtr<CefClient> makeFullscreenAppOverlayClient(const std::string& url,void* window,void* overlayWindow) {return new Client(url,window,url.find("desktopSmoke=1")!=std::string::npos,overlayWindow,false,false,true);}
CefRefPtr<CefBrowserHost> fullscreenAppOverlayBrowserHost(void* window) {const auto found=overlayBrowsers.find(static_cast<HWND>(window));return found==overlayBrowsers.end()?nullptr:found->second->GetHost();}
CefRefPtr<CefClient> makeDesktopLyricsClient(const std::string& url,void* window,void* lyricsWindow) {desktopReport=nullptr;return new Client(url,window,url.find("desktopSmoke=1")!=std::string::npos,lyricsWindow,false,true);}
CefRefPtr<CefBrowserHost> desktopLyricsBrowserHost() {return lyricsBrowser?lyricsBrowser->GetHost():nullptr;}
void closeDesktopLyricsBrowser() {if(lyricsBrowser)lyricsBrowser->GetHost()->CloseBrowser(true);}
bool desktopLyricsBrowserReadyToClose() {return lyricsBrowser && lyricsBrowser->GetHost()->IsReadyToBeClosed();}
CefRefPtr<CefClient> makeTrayClient(const std::string& url,void* window) {return new Client(url,window,false,nullptr,true);}
void closeTrayBrowser() {if(trayBrowser)trayBrowser->GetHost()->CloseBrowser(false);}
bool trayBrowserReadyToClose() {return trayBrowser && trayBrowser->GetHost()->IsReadyToBeClosed();}
bool smokePassed() {return passed;}
bool browserReadyToClose() {return activeBrowser && activeBrowser->GetHost()->IsReadyToBeClosed();}
void retryBrowser() {if(activeBrowser)activeBrowser->Reload();}
void beginMainBrowserReplace() {
    if(!activeBrowser)return;
    auto old=activeBrowser;
    activeBrowser=nullptr;
    static_cast<Client*>(old->GetHost()->GetClient().get())->markReplaced();
    old->GetHost()->CloseBrowser(true);
}
CefRefPtr<CefBrowserHost> browserHost() {return activeBrowser?activeBrowser->GetHost():nullptr;}
}
