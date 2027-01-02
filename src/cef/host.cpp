#include "bridge.hpp"
#include "include/cef_sandbox_win.h"
#include "include/cef_command_line.h"
#include "include/cef_parser.h"
#include "../application/application.hpp"
#include "../reentrancy_guard.hpp"
#include "../updates/fixture.hpp"
#include <cstdio>
#include <commctrl.h>
#include <filesystem>
#include <shlwapi.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <shellapi.h>
#include <algorithm>
#include <cmath>
#include <windowsx.h>
#include <string>
#include <imm.h>
#include "composition_surface.hpp"
#include "overlay_pixels.hpp"
#include "../../third_party/json.hpp"
#include <fstream>
#include <climits>
#include <map>
#include <vector>
#include "shortcuts.hpp"
#include "fullscreen_app_window.hpp"
#include <memory>
#include "wallpaper_dialog.hpp"
#include "window_animation.hpp"
#include "window_frame_rate.hpp"
#include "dynamic_wallpaper.hpp"
#include "extension_packages.hpp"
#include "extension_registry.hpp"
#include "music_source_runtime.hpp"
#include "system_media.hpp"

namespace {
std::wstring pagePath;
HWND nativeWindow=nullptr;
bool cefPumpActive=false;
void pumpCefMessages() {
    // Shared by the background tick and both resize timers. CEF callbacks can
    // dispatch any of those timers while this call is still on the stack.
    musxi::ReentrancyGuard pump(cefPumpActive);
    if(pump)CefDoMessageLoopWork();
}
HWND testWindow=nullptr;
HWND recoveryText=nullptr,retryButton=nullptr,exitButton=nullptr;
bool smoke=false,createFailed=false,testApp=false,preview=false,hostClosing=false,desktopSmoke=false;
bool resourceSmoke=false;
bool paintMetrics=false,partialPaint=false,verifyPaint=false,verifiedRegion=false;
std::vector<PaintSample> paintSamples;
COLORREF frameColor=RGB(255,255,255);
ULONGLONG startTick=0;
CompositionSurface surface;
RECT resizeView{};
HCURSOR webCursor=nullptr;
bool mouseTracked=false,imeActive=false,releasingCapture=false,renderFailed=false;
constexpr UINT TrayMessage=WM_APP+44;
constexpr UINT ResizeBrowserMessage=WM_APP+45;
constexpr UINT SoftwareFallbackMessage=WM_APP+48;
bool resizeBrowserPending=false;
HMONITOR frameMonitor=nullptr;
bool windowFocused=true;
bool acceleratedPaint=false,softwareFallbackAttempted=false;
ULONGLONG lastInputTick=0,lastFrameRateCheck=0;
unsigned monitorRefreshFrequency(HMONITOR monitor) {
    MONITORINFOEXW info{};info.cbSize=sizeof(info);
    DEVMODEW mode{};mode.dmSize=sizeof(mode);
    if(!monitor || !GetMonitorInfoW(monitor,reinterpret_cast<MONITORINFO*>(&info)) ||
       !EnumDisplaySettingsW(info.szDevice,ENUM_CURRENT_SETTINGS,&mode))return 0;
    return mode.dmDisplayFrequency;
}
int monitorFrameRate(HMONITOR monitor) {
    return musxi::cef_adapter::windowFrameRate(monitorRefreshFrequency(monitor));
}
void refreshAdaptiveFrameRate(HWND hwnd,bool force=false);
void markUserInput(HWND hwnd) {
    const auto now=GetTickCount64();
    const bool wake=now-lastInputTick>=400;
    lastInputTick=now;
    if(wake && hwnd)refreshAdaptiveFrameRate(hwnd,true);
}
void updateWindowFrameRate(HWND hwnd,bool force=false) {
    const auto browser=musxi::cef_adapter::browserHost();if(!browser)return;
    const auto monitor=MonitorFromWindow(hwnd,MONITOR_DEFAULTTONEAREST);
    if(!force && monitor==frameMonitor)return;
    frameMonitor=monitor;
    if(smoke || verifyPaint || paintMetrics) {
        const auto rate=monitorFrameRate(monitor);
        if(browser->GetWindowlessFrameRate()!=rate)browser->SetWindowlessFrameRate(rate);
        return;
    }
    refreshAdaptiveFrameRate(hwnd,true);
}
void scheduleBrowserResize(HWND hwnd) {
    if(!resizeBrowserPending)resizeBrowserPending=PostMessageW(hwnd,ResizeBrowserMessage,0,0)!=FALSE;
}
const UINT TaskbarCreated=RegisterWindowMessageW(L"TaskbarCreated");
bool trayAdded=false;
HICON trayIcon=nullptr;
HWND trayWindow=nullptr;
std::string mainUrl;
std::string updatesUiSmoke;
NOTIFYICONDATAW trayData(HWND hwnd) {
    NOTIFYICONDATAW data{};data.cbSize=sizeof(data);data.hWnd=hwnd;data.uID=1;
    data.uFlags=NIF_MESSAGE|NIF_ICON|NIF_TIP|NIF_SHOWTIP;
    data.uCallbackMessage=TrayMessage;data.hIcon=trayIcon;
    wcscpy_s(data.szTip,L"Musxi Player");return data;
}
bool addTray(HWND hwnd) {
    if(trayAdded)return true;
    if(!trayIcon) {
        wchar_t exe[32768];GetModuleFileNameW(nullptr,exe,32768);
        ExtractIconExW(exe,0,nullptr,&trayIcon,1);
        if(!trayIcon)trayIcon=CopyIcon(LoadIconW(nullptr,IDI_APPLICATION));
    }
    auto data=trayData(hwnd);
    if(!Shell_NotifyIconW(NIM_ADD,&data))return false;
    data.uVersion=NOTIFYICON_VERSION_4;Shell_NotifyIconW(NIM_SETVERSION,&data);
    trayAdded=true;return true;
}
void removeTray(HWND hwnd) {
    if(trayAdded){auto data=trayData(hwnd);Shell_NotifyIconW(NIM_DELETE,&data);trayAdded=false;}
    if(trayIcon){DestroyIcon(trayIcon);trayIcon=nullptr;}
}
void showFromTray(HWND hwnd) {
    ShowWindow(hwnd,IsIconic(hwnd)?SW_RESTORE:SW_SHOW);
    if(auto browser=musxi::cef_adapter::browserHost()){browser->WasHidden(false);scheduleBrowserResize(hwnd);}
    SetForegroundWindow(hwnd);
}
bool hideToTray(HWND hwnd) {
    // Never hide the only reachable window if the notification icon cannot be added.
    if(!addTray(hwnd))return false;
    musxi::cef_adapter::finishMainWindowTransition();
    KillTimer(hwnd,102);
    if(auto browser=musxi::cef_adapter::browserHost())browser->WasHidden(true);
    ShowWindow(hwnd,SW_HIDE);
    return true;
}
void exitFromTray() {
    if(nativeWindow)PostMessageW(nativeWindow,WM_CLOSE,0,0);
}
LRESULT CALLBACK trayProc(HWND hwnd,UINT message,WPARAM wp,LPARAM lp) {
    if(message==WM_ACTIVATE && LOWORD(wp)==WA_INACTIVE && IsWindowVisible(hwnd)) {
        // Finish the focus-changing command before closing its CEF window.
        PostMessageW(hwnd,WM_CLOSE,0,0);return 0;
    }
    if(message==WM_CLOSE && musxi::cef_adapter::trayBrowserReadyToClose()) {DestroyWindow(hwnd);return 0;}
    if(message==WM_CLOSE) {
        ShowWindow(hwnd,SW_HIDE);musxi::cef_adapter::closeTrayBrowser();return 0;
    }
    return DefWindowProcW(hwnd,message,wp,lp);
}
void trayMenu(HWND) {
    if(trayWindow){SetForegroundWindow(trayWindow);return;}
    POINT p{};GetCursorPos(&p);MONITORINFO monitor{sizeof(monitor)};
    GetMonitorInfoW(MonitorFromPoint(p,MONITOR_DEFAULTTONEAREST),&monitor);
    // Match the shadcn menu itself, without a visible backing-window margin.
    const int dpi=GetDpiForWindow(testWindow);
    const int width=MulDiv(208,dpi,96),height=MulDiv(156,dpi,96);
    p.x=std::clamp(p.x,monitor.rcWork.left,monitor.rcWork.right-width);
    p.y=std::clamp(p.y-height-MulDiv(4,dpi,96),monitor.rcWork.top,monitor.rcWork.bottom-height);
    WNDCLASSW wc{};wc.lpfnWndProc=trayProc;wc.hInstance=GetModuleHandleW(nullptr);
    wc.lpszClassName=L"MusxiTrayMenu";wc.hCursor=LoadCursorW(nullptr,IDC_ARROW);RegisterClassW(&wc);
    trayWindow=CreateWindowExW(WS_EX_TOOLWINDOW|WS_EX_TOPMOST,wc.lpszClassName,L"Musxi Player",WS_POPUP|WS_CLIPCHILDREN,
        p.x,p.y,width,height,nullptr,nullptr,wc.hInstance,nullptr);
    if(!trayWindow)return;
    const int corner=MulDiv(20,dpi,96);
    auto region=CreateRoundRectRgn(0,0,width+1,height+1,corner,corner);
    if(region && !SetWindowRgn(trayWindow,region,FALSE))DeleteObject(region);
    CefWindowInfo info;info.SetAsChild(trayWindow,CefRect(0,0,width,height));info.runtime_style=CEF_RUNTIME_STYLE_ALLOY;
    CefBrowserSettings settings;settings.background_color=CefColorSetARGB(255,24,24,24);
    const auto url=mainUrl.substr(0,mainUrl.find('?'))+"?tray=1";
    auto browser=CefBrowserHost::CreateBrowserSync(info,musxi::cef_adapter::makeTrayClient(url,nativeWindow),url,settings,nullptr,nullptr);
    if(!browser){DestroyWindow(trayWindow);trayWindow=nullptr;return;}
    ShowWindow(trayWindow,SW_SHOW);SetForegroundWindow(trayWindow);
}
int modifiers() {
    int flags=0;
    if(GetKeyState(VK_SHIFT)&0x8000)flags|=EVENTFLAG_SHIFT_DOWN;
    if(GetKeyState(VK_CONTROL)&0x8000)flags|=EVENTFLAG_CONTROL_DOWN;
    if(GetKeyState(VK_MENU)&0x8000)flags|=EVENTFLAG_ALT_DOWN;
    if(GetKeyState(VK_LBUTTON)&0x8000)flags|=EVENTFLAG_LEFT_MOUSE_BUTTON;
    if(GetKeyState(VK_RBUTTON)&0x8000)flags|=EVENTFLAG_RIGHT_MOUSE_BUTTON;
    if(GetKeyState(VK_MBUTTON)&0x8000)flags|=EVENTFLAG_MIDDLE_MOUSE_BUTTON;
    if(GetKeyState(VK_CAPITAL)&1)flags|=EVENTFLAG_CAPS_LOCK_ON;
    if(GetKeyState(VK_NUMLOCK)&1)flags|=EVENTFLAG_NUM_LOCK_ON;
    return flags;
}
CefMouseEvent mouseEvent(HWND hwnd,LPARAM lp,bool screen=false) {
    POINT p{GET_X_LPARAM(lp),GET_Y_LPARAM(lp)};if(screen)ScreenToClient(hwnd,&p);
    const int dpi=GetDpiForWindow(hwnd);CefMouseEvent event;
    event.x=MulDiv(p.x,96,dpi);event.y=MulDiv(p.y,96,dpi);event.modifiers=modifiers();return event;
}
std::wstring imeText(HIMC context,DWORD type) {
    const LONG bytes=ImmGetCompositionStringW(context,type,nullptr,0);
    if(bytes<=0)return {};
    std::wstring text(static_cast<size_t>(bytes)/sizeof(wchar_t),L'\0');
    ImmGetCompositionStringW(context,type,text.data(),bytes);return text;
}
LRESULT hostHitTest(HWND hwnd,LPARAM lp) {
    RECT r;GetWindowRect(hwnd,&r);
    const int edge=IsZoomed(hwnd)?0:MulDiv(7,GetDpiForWindow(hwnd),96);
    const int x=GET_X_LPARAM(lp),y=GET_Y_LPARAM(lp);
    const bool l=x<r.left+edge,rr=x>=r.right-edge,t=y<r.top+edge,b=y>=r.bottom-edge;
    if(t)return l?HTTOPLEFT:rr?HTTOPRIGHT:HTTOP;
    if(b)return l?HTBOTTOMLEFT:rr?HTBOTTOMRIGHT:HTBOTTOM;
    if(l)return HTLEFT;if(rr)return HTRIGHT;
    POINT p{x,y};ScreenToClient(hwnd,&p);
    auto region=static_cast<HRGN>(GetPropW(hwnd,musxi::cef_adapter::DragRegionProperty));
    return region && PtInRegion(region,p.x,p.y)?HTCAPTION:HTCLIENT;
}
#include "desktop_lyrics.inc"
#include "fullscreen_app_overlay.inc"
#include "shortcuts.inc"
#include "taskbar.inc"
// Main window placement, remembered across launches in the native profile.
std::filesystem::path mainSettingsPath;
RECT mainBounds{};bool mainMaximized=false;
bool mainCompact=false;
int compactHeight=130;
WINDOWPLACEMENT expandedPlacement{sizeof(WINDOWPLACEMENT)};
POINT expandedWorkOffset{};
RECT expandedScreenBounds{},compactTransitionFrom{},compactTransitionTo{};
bool compactTransitionRunning=false;
bool compactTransitionWaiting=false;
ULONGLONG compactTransitionStart=0;
ULONGLONG compactFrameRequestTick=0;
std::function<void(bool)> compactTransitionComplete;
void refreshAdaptiveFrameRate(HWND hwnd,bool force) {
    if(!hwnd || smoke || verifyPaint || paintMetrics)return;
    const auto browser=musxi::cef_adapter::browserHost();if(!browser)return;
    const auto now=GetTickCount64();
    if(!force && now-lastFrameRateCheck<80)return;
    lastFrameRateCheck=now;
    const auto monitor=MonitorFromWindow(hwnd,MONITOR_DEFAULTTONEAREST);
    frameMonitor=monitor;
    using musxi::cef_adapter::FrameRateMode;
    const auto mode=(!IsWindowVisible(hwnd) || IsIconic(hwnd))?FrameRateMode::Hidden:
        (!windowFocused && !compactTransitionRunning)?FrameRateMode::Unfocused:
        (compactTransitionRunning || (now-lastInputTick<450))?FrameRateMode::Active:FrameRateMode::Steady;
    const auto rate=musxi::cef_adapter::adaptiveWindowFrameRate(monitorRefreshFrequency(monitor),mode,acceleratedPaint);
    if(browser->GetWindowlessFrameRate()!=rate)browser->SetWindowlessFrameRate(rate);
}
void finishCompactTransition(bool success=true) {
    if(!compactTransitionRunning)return;
    compactTransitionRunning=false;compactTransitionWaiting=false;KillTimer(testWindow,103);
    RemovePropW(testWindow,musxi::cef_adapter::ResizeViewProperty);
    if(success) {
        const auto& r=compactTransitionTo;
        success=SetWindowPos(testWindow,nullptr,r.left,r.top,r.right-r.left,r.bottom-r.top,SWP_NOZORDER|SWP_NOACTIVATE)!=FALSE;
        if(success && !mainCompact)success=SetWindowPlacement(testWindow,&expandedPlacement)!=FALSE;
    }
    if(!success) {
        mainCompact=!mainCompact;
        if(!mainCompact)SetWindowPlacement(testWindow,&expandedPlacement);
        else {const auto& r=compactTransitionFrom;SetWindowPos(testWindow,nullptr,r.left,r.top,r.right-r.left,r.bottom-r.top,SWP_NOZORDER|SWP_NOACTIVATE);}
    }
    if(!surface.present(testWindow))PostMessageW(testWindow,musxi::cef_adapter::RecoveryFailed,0,0);
    surface.setResizing(false);scheduleBrowserResize(testWindow);refreshAdaptiveFrameRate(testWindow,true);
    auto complete=std::move(compactTransitionComplete);
    if(complete)complete(success);
}
void advanceCompactTransition() {
    if(!compactTransitionRunning)return;
    if(compactTransitionWaiting) {
        const auto now=GetTickCount64();
        if(now-compactTransitionStart>=1000){finishCompactTransition(false);return;}
        // An in-flight resize can still deliver the compact frame before the full viewport.
        if(now-compactFrameRequestTick>=50) {
            compactFrameRequestTick=now;
            if(auto browser=musxi::cef_adapter::browserHost()){browser->WasHidden(false);browser->WasResized();browser->Invalidate(PET_VIEW);}
        }
        return;
    }
    const double progress=static_cast<double>(GetTickCount64()-compactTransitionStart)/musxi::cef_adapter::windowTransitionMilliseconds;
    if(progress>=1){finishCompactTransition();return;}
    const auto amount=musxi::cef_adapter::windowTransitionProgress(progress);
    const auto interpolate=[amount](LONG from,LONG to){return from+static_cast<LONG>(std::lround((to-from)*amount));};
    const auto& a=compactTransitionFrom;const auto& b=compactTransitionTo;
    const int left=interpolate(a.left,b.left),top=interpolate(a.top,b.top);
    if(!SetWindowPos(testWindow,nullptr,left,top,interpolate(a.right,b.right)-left,interpolate(a.bottom,b.bottom)-top,SWP_NOZORDER|SWP_NOACTIVATE))
        finishCompactTransition(false);
}
void loadMainWindow(const std::filesystem::path& profile) {
    mainSettingsPath=profile/L"window.json";
    if(smoke)return;
    try {
        if(!std::filesystem::is_regular_file(mainSettingsPath) || std::filesystem::file_size(mainSettingsPath)>1024)return;
        std::ifstream file(mainSettingsPath,std::ios::binary);const auto data=DesktopJson::parse(file);
        if(data.at("version")!=1)return;
        const auto x=data.at("x").get<std::int64_t>(),y=data.at("y").get<std::int64_t>();
        const auto width=data.at("width").get<std::int64_t>(),height=data.at("height").get<std::int64_t>();
        if(x < -1000000 || x > 1000000 || y < -1000000 || y > 1000000 || width<1 || width>100000 || height<1 || height>100000)return;
        mainBounds={static_cast<LONG>(x),static_cast<LONG>(y),static_cast<LONG>(x+width),static_cast<LONG>(y+height)};
        mainMaximized=data.at("maximized").get<bool>();
    }catch(...) {mainBounds={};mainMaximized=false;}
}
void saveMainWindow() {
    if(smoke || !testWindow || mainSettingsPath.empty())return;
    WINDOWPLACEMENT placement{sizeof(placement)};
    if(!GetWindowPlacement(testWindow,&placement))return;
    if(mainCompact)placement=expandedPlacement;
    // rcNormalPosition is in workspace coordinates; store screen coordinates.
    MONITORINFO monitor{sizeof(monitor)};GetMonitorInfoW(MonitorFromWindow(testWindow,MONITOR_DEFAULTTONEAREST),&monitor);
    auto r=placement.rcNormalPosition;
    OffsetRect(&r,mainCompact?expandedWorkOffset.x:monitor.rcWork.left-monitor.rcMonitor.left,
        mainCompact?expandedWorkOffset.y:monitor.rcWork.top-monitor.rcMonitor.top);
    try {
        const auto data=DesktopJson{{"version",1},{"x",r.left},{"y",r.top},{"width",r.right-r.left},{"height",r.bottom-r.top},
            {"maximized",placement.showCmd==SW_SHOWMAXIMIZED || (!mainCompact && IsZoomed(testWindow))}}.dump();
        auto temporary=mainSettingsPath;temporary+=L".tmp";
        {std::ofstream file(temporary,std::ios::binary|std::ios::trunc);file<<data;file.close();if(!file)return;}
        MoveFileExW(temporary.c_str(),mainSettingsPath.c_str(),MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH);
    }catch(...) {}
}
// A saved placement is clamped to the nearest work area. Otherwise the default
// is scaled for the monitor's DPI: physical 1360x850 is only ~567 DIP tall at 150%.
RECT initialMainBounds() {
    const bool saved=mainBounds.right-mainBounds.left>0 && mainBounds.bottom-mainBounds.top>0;
    POINT anchor{};if(saved)anchor={mainBounds.left,mainBounds.top};else GetCursorPos(&anchor);
    const auto handle=saved?MonitorFromRect(&mainBounds,MONITOR_DEFAULTTONEAREST):MonitorFromPoint(anchor,MONITOR_DEFAULTTOPRIMARY);
    MONITORINFO monitor{sizeof(monitor)};if(!GetMonitorInfoW(handle,&monitor))return {CW_USEDEFAULT,CW_USEDEFAULT,1360,850};
    // Per-monitor DPI without linking Shcore: the process is per-monitor aware,
    // so the system DPI is a close start and WM_DPICHANGED fixes the rest.
    const UINT dpiX=GetDpiForSystem();
    const auto& work=monitor.rcWork;const int availableWidth=work.right-work.left,availableHeight=work.bottom-work.top;
    const int minWidth=MulDiv(800,dpiX,96),minHeight=MulDiv(560,dpiX,96);
    int width=saved?mainBounds.right-mainBounds.left:std::min(MulDiv(1440,dpiX,96),availableWidth*4/5);
    int height=saved?mainBounds.bottom-mainBounds.top:std::min(MulDiv(940,dpiX,96),availableHeight*22/25);
    width=std::min(std::max(width,minWidth),availableWidth);height=std::min(std::max(height,minHeight),availableHeight);
    const int x=saved?std::clamp<int>(mainBounds.left,work.left,work.right-width):work.left+(availableWidth-width)/2;
    const int y=saved?std::clamp<int>(mainBounds.top,work.top,work.bottom-height):work.top+(availableHeight-height)/2;
    return {x,y,x+width,y+height};
}
LRESULT CALLBACK testProc(HWND hwnd,UINT msg,WPARAM wp,LPARAM lp) {
    const auto browser=musxi::cef_adapter::browserHost();
    if(msg==TaskbarButtonCreated){createTaskbar(hwnd);return 0;}
    // Pointer coordinates belong to the frozen viewport until the transition ends.
    if(compactTransitionRunning && msg>=WM_MOUSEFIRST && msg<=WM_MOUSELAST)return 0;
    if(msg==TaskbarCreated && trayAdded) {
        trayAdded=false;
        if(!addTray(hwnd))showFromTray(hwnd);
        return 0;
    }
    switch(msg) {
    case TrayMessage:
        if(LOWORD(lp)==WM_LBUTTONDBLCLK || LOWORD(lp)==NIN_KEYSELECT)showFromTray(hwnd);
        if(LOWORD(lp)==WM_CONTEXTMENU || LOWORD(lp)==WM_RBUTTONUP)trayMenu(hwnd);
        return 0;
    case WM_DESTROY: musxi::cef_adapter::stopSystemMedia();clearTaskbar();shortcutRegistry.clear();removeTray(hwnd);return 0;
    case WM_HOTKEY: {
        const auto index=static_cast<int>(wp)-0x5100;
        if(index>=0 && index<static_cast<int>(musxi::shortcuts::actions.size()) && shortcutRegistry.registered[index]) {
            const auto binding=shortcutRegistry.settings.bindings[index];
            if(HIWORD(lp)==binding.key && LOWORD(lp)==binding.modifiers)executeShortcut(musxi::shortcuts::actions[index]);
        }
        return 0;
    }
    case WM_ACTIVATE: windowFocused=LOWORD(wp)!=WA_INACTIVE;refreshAdaptiveFrameRate(hwnd,true);break;
    case WM_SETFOCUS: windowFocused=true;if(browser)browser->SetFocus(true);refreshAdaptiveFrameRate(hwnd,true);return 0;
    case WM_KILLFOCUS: windowFocused=false;if(browser){browser->SetFocus(false);if(imeActive)browser->ImeCancelComposition();}imeActive=false;refreshAdaptiveFrameRate(hwnd,true);return 0;
    case WM_SETCURSOR: if(LOWORD(lp)==HTCLIENT){SetCursor(webCursor?webCursor:LoadCursorW(nullptr,IDC_ARROW));return TRUE;}break;
    case WM_MOUSEMOVE:
        if(browser) {
            markUserInput(hwnd);
            if(!mouseTracked){TRACKMOUSEEVENT track{sizeof(track),TME_LEAVE,hwnd,0};TrackMouseEvent(&track);mouseTracked=true;}
            browser->SendMouseMoveEvent(mouseEvent(hwnd,lp),false);
        }return 0;
    case WM_MOUSELEAVE: mouseTracked=false;if(browser)browser->SendMouseMoveEvent(mouseEvent(hwnd,0),true);return 0;
    case WM_LBUTTONDOWN: case WM_LBUTTONUP: case WM_LBUTTONDBLCLK:
    case WM_RBUTTONDOWN: case WM_RBUTTONUP: case WM_RBUTTONDBLCLK:
    case WM_MBUTTONDOWN: case WM_MBUTTONUP: case WM_MBUTTONDBLCLK:
        if(browser) {
            markUserInput(hwnd);
            const bool up=msg==WM_LBUTTONUP || msg==WM_RBUTTONUP || msg==WM_MBUTTONUP;
            const auto button=(msg==WM_RBUTTONDOWN || msg==WM_RBUTTONUP || msg==WM_RBUTTONDBLCLK)?MBT_RIGHT:
                (msg==WM_MBUTTONDOWN || msg==WM_MBUTTONUP || msg==WM_MBUTTONDBLCLK)?MBT_MIDDLE:MBT_LEFT;
            static int clickCount=1;
            if(!up) {SetFocus(hwnd);SetCapture(hwnd);clickCount=(msg==WM_LBUTTONDBLCLK || msg==WM_RBUTTONDBLCLK || msg==WM_MBUTTONDBLCLK)?2:1;}
            browser->SendMouseClickEvent(mouseEvent(hwnd,lp),button,up,clickCount);
            if(up && !(GetKeyState(VK_LBUTTON)&0x8000) && !(GetKeyState(VK_RBUTTON)&0x8000) && !(GetKeyState(VK_MBUTTON)&0x8000)) {
                releasingCapture=true;ReleaseCapture();releasingCapture=false;
            }
        }return 0;
    case WM_CAPTURECHANGED: if(browser && !releasingCapture)browser->SendCaptureLostEvent();return 0;
    case WM_MOUSEWHEEL: case WM_MOUSEHWHEEL:
        if(browser) {markUserInput(hwnd);const auto event=mouseEvent(hwnd,lp,true);const int delta=GET_WHEEL_DELTA_WPARAM(wp);
            browser->SendMouseWheelEvent(event,msg==WM_MOUSEHWHEEL?delta:0,msg==WM_MOUSEWHEEL?delta:0);}
        return 0;
    case WM_KEYDOWN: case WM_SYSKEYDOWN: case WM_KEYUP: case WM_SYSKEYUP: case WM_CHAR: case WM_SYSCHAR:
        if(browser) {
            markUserInput(hwnd);
            CefKeyEvent key;key.windows_key_code=static_cast<int>(wp);key.native_key_code=static_cast<int>(lp);key.modifiers=modifiers();
            key.is_system_key=msg==WM_SYSKEYDOWN || msg==WM_SYSKEYUP || msg==WM_SYSCHAR;
            key.type=(msg==WM_CHAR || msg==WM_SYSCHAR)?KEYEVENT_CHAR:(msg==WM_KEYUP || msg==WM_SYSKEYUP)?KEYEVENT_KEYUP:KEYEVENT_RAWKEYDOWN;
            if(key.type==KEYEVENT_CHAR)key.character=key.unmodified_character=static_cast<char16_t>(wp);
            if(wp==VK_SHIFT || wp==VK_CONTROL || wp==VK_MENU) {
                const bool right=wp==VK_SHIFT?MapVirtualKeyW((lp>>16)&255,MAPVK_VSC_TO_VK_EX)==VK_RSHIFT:(lp&(1<<24))!=0;
                key.modifiers|=right?EVENTFLAG_IS_RIGHT:EVENTFLAG_IS_LEFT;
            }
            if((wp>=VK_NUMPAD0 && wp<=VK_DIVIDE) || (wp==VK_RETURN && (lp&(1<<24))))key.modifiers|=EVENTFLAG_IS_KEY_PAD;
            browser->SendKeyEvent(key);
        }
        if(msg==WM_SYSKEYDOWN && wp==VK_F4)break;
        return 0;
    case WM_IME_SETCONTEXT: lp&=~ISC_SHOWUICOMPOSITIONWINDOW;break;
    case WM_IME_STARTCOMPOSITION: imeActive=true;return 0;
    case WM_IME_ENDCOMPOSITION: if(browser && imeActive)browser->ImeCancelComposition();imeActive=false;return 0;
    case WM_IME_CHAR: return 0; // The result string is committed below, once.
    case WM_IME_COMPOSITION:
        if(browser) {
            const auto context=ImmGetContext(hwnd);
            if(context) {
                if(lp&GCS_RESULTSTR){browser->ImeCommitText(imeText(context,GCS_RESULTSTR),CefRange(UINT32_MAX,UINT32_MAX),0);imeActive=false;}
                if(lp&GCS_COMPSTR) {
                    const auto text=imeText(context,GCS_COMPSTR);const LONG caret=ImmGetCompositionStringW(context,GCS_CURSORPOS,nullptr,0);
                    CefCompositionUnderline underline;underline.range=CefRange(0,static_cast<uint32_t>(text.size()));underline.color=CefColorSetARGB(255,100,100,100);
                    browser->ImeSetComposition(text,{underline},CefRange(UINT32_MAX,UINT32_MAX),CefRange(std::max<LONG>(0,caret),std::max<LONG>(0,caret)));imeActive=true;
                }
                ImmReleaseContext(hwnd,context);
            }
        }return 0;
    case WM_MOVE: if(browser){updateWindowFrameRate(hwnd);browser->NotifyMoveOrResizeStarted();}break;
    case WM_SHOWWINDOW: surface.invalidateRegion();break;
    case WM_DISPLAYCHANGE: surface.invalidateRegion();updateWindowFrameRate(hwnd,true);break;
    case WM_ENTERSIZEMOVE: {
        markUserInput(hwnd);
        finishCompactTransition();
        surface.setBottomAligned(false);
        KillTimer(hwnd,102);
        GetClientRect(hwnd,&resizeView);const int dpi=GetDpiForWindow(hwnd);
        resizeView.right=std::max(1,MulDiv(resizeView.right,96,dpi));
        resizeView.bottom=std::max(1,MulDiv(resizeView.bottom,96,dpi));
        SetPropW(hwnd,musxi::cef_adapter::ResizeViewProperty,&resizeView);
        surface.setResizing(true);SetTimer(hwnd,101,16,nullptr);return 0;
    }
    case WM_EXITSIZEMOVE:
        RemovePropW(hwnd,musxi::cef_adapter::ResizeViewProperty);
        surface.setResizing(false);KillTimer(hwnd,101);
        scheduleBrowserResize(hwnd);return 0;
    case WM_TIMER:
        if(wp==103){advanceCompactTransition();return 0;}
        if(wp==101){pumpCefMessages();return 0;}
        if(wp==102){if(browser)browser->Invalidate(PET_VIEW);else KillTimer(hwnd,102);return 0;}
        break;
    case WM_ERASEBKGND: {if(GetWindowLongPtrW(hwnd,GWL_EXSTYLE)&WS_EX_NOREDIRECTIONBITMAP)return 1;RECT r;GetClientRect(hwnd,&r);auto brush=CreateSolidBrush(frameColor);FillRect(reinterpret_cast<HDC>(wp),&r,brush);DeleteObject(brush);return 1;}
    case WM_APP+43: frameColor=wp?RGB(16,18,20):RGB(255,255,255);InvalidateRect(hwnd,nullptr,TRUE);return 0;
    case musxi::cef_adapter::SystemMediaMessage:
        if(!hostClosing)musxi::cef_adapter::handleSystemMedia(wp,lp);
        return 0;
    case WM_NCCALCSIZE: return 0;
    case WM_NCPAINT: return 0;
    case WM_NCHITTEST: return compactTransitionRunning?HTCLIENT:hostHitTest(hwnd,lp);
    case WM_NCLBUTTONDBLCLK: if(mainCompact && wp==HTCAPTION)return 0;break;
    case WM_SYSCOMMAND:
        finishCompactTransition();
        if(mainCompact && (wp&0xfff0)==SC_MAXIMIZE)return 0;
        if((wp&0xfff0)==SC_SIZE || (wp&0xfff0)==SC_MOVE) {
            // Let Chromium complete resize frames inside Windows' sizing loop.
            CefScopedSetNestableTasksAllowed allowTasks;
            return DefWindowProcW(hwnd,msg,wp,lp);
        }
        break;
    case WM_GETMINMAXINFO: {
        auto m=reinterpret_cast<MINMAXINFO*>(lp);
        const auto height=MulDiv(mainCompact || compactTransitionRunning?compactHeight:560,GetDpiForWindow(hwnd),96);
        m->ptMinTrackSize={MulDiv(800,GetDpiForWindow(hwnd),96),height};
        m->ptMaxTrackSize.y=mainCompact && !compactTransitionRunning?height:GetSystemMetricsForDpi(SM_CYMAXTRACK,GetDpiForWindow(hwnd));
        MONITORINFO info{sizeof(info)};
        if(GetMonitorInfoW(MonitorFromWindow(hwnd,MONITOR_DEFAULTTONEAREST),&info)) {
            m->ptMaxPosition={info.rcWork.left-info.rcMonitor.left,info.rcWork.top-info.rcMonitor.top};
            m->ptMaxSize={info.rcWork.right-info.rcWork.left,info.rcWork.bottom-info.rcWork.top};
        }return 0;
    }
    case WM_DPICHANGED: {surface.invalidateRegion();finishCompactTransition();auto r=reinterpret_cast<RECT*>(lp);SetWindowPos(hwnd,nullptr,r->left,r->top,r->right-r->left,mainCompact?MulDiv(compactHeight,HIWORD(wp),96):r->bottom-r->top,SWP_NOZORDER);if(browser){updateWindowFrameRate(hwnd,true);browser->NotifyScreenInfoChanged();browser->WasResized();}return 0;}
    case WM_SIZE: {
        surface.invalidateRegion();
        if(wp==SIZE_MINIMIZED)KillTimer(hwnd,102);
        else markUserInput(hwnd);
        refreshAdaptiveFrameRate(hwnd,true);
        if(browser) {
            browser->WasHidden(wp==SIZE_MINIMIZED);
            if(wp!=SIZE_MINIMIZED) {
                if(GetPropW(hwnd,musxi::cef_adapter::ResizeViewProperty)) {
                    if(!surface.present(hwnd))PostMessageW(hwnd,musxi::cef_adapter::RecoveryFailed,0,0);
                } else {
                    scheduleBrowserResize(hwnd);
                }
            }
        }
        return 0;
    }
    case ResizeBrowserMessage:
        resizeBrowserPending=false;
        // Query the final bounds after synchronous restore/compact window changes finish.
        if(browser && !IsIconic(hwnd) && !GetPropW(hwnd,musxi::cef_adapter::ResizeViewProperty)) {
            // Keep requesting frames until CEF acknowledges the final size, releasing its resize hold.
            SetTimer(hwnd,102,50,nullptr);
            browser->WasResized();browser->Invalidate(PET_VIEW);
        }
        return 0;
    case musxi::cef_adapter::RecoveryFailed:
        KillTimer(hwnd,102);
        surface.clear();
        SetWindowLongPtrW(hwnd,GWL_EXSTYLE,GetWindowLongPtrW(hwnd,GWL_EXSTYLE)&~WS_EX_NOREDIRECTIONBITMAP);
        InvalidateRect(hwnd,nullptr,TRUE);
        if(!recoveryText) {
            const auto instance=GetModuleHandleW(nullptr);
            recoveryText=CreateWindowW(L"STATIC",L"界面恢复失败，后台播放不受影响。",WS_CHILD|WS_VISIBLE,40,80,600,40,hwnd,nullptr,instance,nullptr);
            retryButton=CreateWindowW(L"BUTTON",L"重试",WS_CHILD|WS_VISIBLE|WS_TABSTOP,40,140,140,44,hwnd,reinterpret_cast<HMENU>(1),instance,nullptr);
            exitButton=CreateWindowW(L"BUTTON",L"关闭播放器",WS_CHILD|WS_VISIBLE|WS_TABSTOP,200,140,140,44,hwnd,reinterpret_cast<HMENU>(2),instance,nullptr);
        }
        ShowWindow(recoveryText,SW_SHOW);ShowWindow(retryButton,SW_SHOW);ShowWindow(exitButton,SW_SHOW);SetFocus(retryButton);return 0;
    case SoftwareFallbackMessage: {
        if(!testWindow || hostClosing)return 0;
        surface.clear();
        musxi::cef_adapter::beginMainBrowserReplace();
        CefWindowInfo info;
        info.SetAsWindowless(testWindow);
        info.shared_texture_enabled=false;
        info.runtime_style=CEF_RUNTIME_STYLE_ALLOY;
        CefBrowserSettings settings;
        settings.background_color=0;
        settings.windowless_frame_rate=monitorFrameRate(MonitorFromWindow(testWindow,MONITOR_DEFAULTTONEAREST));
        auto replaced=CefBrowserHost::CreateBrowserSync(info,
            musxi::cef_adapter::makeClient(mainUrl,nativeWindow,smoke,testWindow),mainUrl,settings,nullptr,nullptr);
        if(replaced) {
            renderFailed=false;
            SendMessageW(testWindow,WM_SIZE,0,0);
            refreshAdaptiveFrameRate(testWindow,true);
            return 0;
        }
        renderFailed=true;
        if(smoke)createFailed=true;
        PostMessageW(testWindow,musxi::cef_adapter::RecoveryFailed,0,0);
        return 0;
    }
    case WM_COMMAND:
        if(taskbarCommand(hwnd,wp))return 0;
        if(LOWORD(wp)==1) {
            renderFailed=false;
            ShowWindow(recoveryText,SW_HIDE);ShowWindow(retryButton,SW_HIDE);ShowWindow(exitButton,SW_HIDE);
            SetWindowLongPtrW(hwnd,GWL_EXSTYLE,GetWindowLongPtrW(hwnd,GWL_EXSTYLE)|WS_EX_NOREDIRECTIONBITMAP);
            if(musxi::cef_adapter::browserHost()) {
                musxi::cef_adapter::retryBrowser();
            } else {
                PostMessageW(hwnd,SoftwareFallbackMessage,0,0);
            }
            return 0;
        }
        if(LOWORD(wp)==2)exitFromTray();return 0;
    case WM_CLOSE:
        if(musxi::cef_adapter::browserReadyToClose())DestroyWindow(hwnd);
        else if(nativeWindow)PostMessageW(nativeWindow,WM_CLOSE,0,0);
        return 0;
    }
    return DefWindowProcW(hwnd,msg,wp,lp);
}
void ready(void* window) {
    nativeWindow=static_cast<HWND>(window);
    wchar_t buffer[32768];DWORD size=32768;
    if(FAILED(UrlCreateFromPathW(pagePath.c_str(),buffer,&size,0))) {
        createFailed=true;PostMessageW(nativeWindow,WM_CLOSE,0,0);return;
    }
    // Match Chromium's UTF-8 escaping before using an exact navigation/IPC allowlist.
    CefURLParts parts;
    const auto query=resourceSmoke?"?smoke=1&resourceSmoke=1":
        smoke && CefCommandLine::GetGlobalCommandLine()->HasSwitch("cef-catalog-smoke")?"?smoke=1&catalogSmoke=1":
        !updatesUiSmoke.empty()?"?smoke=1&updatesSmoke="+updatesUiSmoke:
        smoke && CefCommandLine::GetGlobalCommandLine()->HasSwitch("cef-dynamic-wallpaper-smoke")?"?smoke=1&dynamicWallpaperSmoke=1":
        desktopSmoke?"?smoke=1&desktopSmoke=1":verifyPaint?"?smoke=1&verifyPaint=1":smoke?"?smoke=1":"";
    if(!CefParseURL(CefString(buffer).ToString()+query,parts)) {
        createFailed=true;PostMessageW(nativeWindow,WM_CLOSE,0,0);return;
    }
    const auto url=CefString(&parts.spec).ToString();
    mainUrl=url;
    CefWindowInfo info;
    if(!preview) {
        WNDCLASSW wc{};wc.style=CS_DBLCLKS;wc.lpfnWndProc=testProc;wc.hInstance=GetModuleHandleW(nullptr);
        wc.hIcon=LoadIconW(wc.hInstance,IDI_APPLICATION);
        wc.lpszClassName=L"MusxiPlayerTestHost";wc.hCursor=LoadCursorW(nullptr,IDC_ARROW);
        wc.hbrBackground=nullptr;RegisterClassW(&wc);
        const auto bounds=initialMainBounds();
        testWindow=CreateWindowExW(WS_EX_NOREDIRECTIONBITMAP,wc.lpszClassName,L"Musxi Player 测试版",WS_POPUP|WS_THICKFRAME|WS_MINIMIZEBOX|WS_MAXIMIZEBOX|WS_SYSMENU|WS_CLIPCHILDREN,
            bounds.left,bounds.top,bounds.right-bounds.left,bounds.bottom-bounds.top,nullptr,nullptr,wc.hInstance,nullptr);
        if(!testWindow){createFailed=true;PostMessageW(nativeWindow,WM_CLOSE,0,0);return;}
        SendMessageW(testWindow,WM_SETICON,ICON_BIG,reinterpret_cast<LPARAM>(wc.hIcon));
        SendMessageW(testWindow,WM_SETICON,ICON_SMALL,reinterpret_cast<LPARAM>(LoadImageW(wc.hInstance,IDI_APPLICATION,
            IMAGE_ICON,GetSystemMetrics(SM_CXSMICON),GetSystemMetrics(SM_CYSMICON),LR_SHARED)));
        SetWindowPos(testWindow,nullptr,0,0,0,0,SWP_NOMOVE|SWP_NOSIZE|SWP_NOZORDER|SWP_FRAMECHANGED);
        info.SetAsWindowless(testWindow);
        if(acceleratedPaint)info.shared_texture_enabled=true;
    } else info.SetAsPopup(nullptr,"Musxi Player - CEF Preview");
    info.runtime_style=CEF_RUNTIME_STYLE_ALLOY;
    if(preview)info.bounds=CefRect(160,120,960,680);
    CefBrowserSettings settings;
    if(!preview){settings.background_color=0;settings.windowless_frame_rate=monitorFrameRate(MonitorFromWindow(testWindow,MONITOR_DEFAULTTONEAREST));}
    auto browser=CefBrowserHost::CreateBrowserSync(info,
        musxi::cef_adapter::makeClient(url,window,smoke,testWindow),url,settings,nullptr,nullptr);
    if(!browser) {createFailed=true;PostMessageW(nativeWindow,WM_CLOSE,0,0);}
    else if(smoke && preview)ShowWindow(browser->GetHost()->GetWindowHandle(),SW_HIDE);
    if(browser && !preview) {
        shortcutRegistry.restore();
        SendMessageW(testWindow,WM_SIZE,0,0);
        if(resourceSmoke)ShowWindow(testWindow,SW_SHOWNOACTIVATE);
        if(!smoke) {
            ShowWindow(testWindow,mainMaximized?SW_SHOWMAXIMIZED:SW_SHOW);
            addTray(testWindow);
            musxi::cef_adapter::startSystemMedia(testWindow);
        }
    }
    startTick=GetTickCount64();
    if(browser && !preview && !syncFullscreenAppOverlayWindows()) {fullscreenAppOverlayVisible=false;syncFullscreenAppOverlayWindows();}
}
void tick() {
    if(testWindow){updateTaskbar(testWindow);refreshAdaptiveFrameRate(testWindow);}
    if(!hostClosing) {
        musxi::cef_adapter::publishApplicationChanges();
        musxi::cef_adapter::updateSystemMedia();
    }
    if(testWindow){refreshShortcutSuspension();sampleFullscreenAppOverlayPointer();refreshFullscreenAppOverlayOrder();refreshWindowCompatibility();}
    pumpCefMessages();
    if(smoke && GetTickCount64()-startTick>90000)PostMessageW(nativeWindow,WM_CLOSE,0,0);
}
bool canClose() {
    if(!restoreCompatibilityWindow()){
        windowCompatibilityStatus="error";publishFullscreenAppOverlayState();
        if(trayAdded){auto data=trayData(testWindow);data.uFlags=NIF_INFO;data.dwInfoFlags=NIIF_WARNING;
            wcscpy_s(data.szInfoTitle,L"全屏应用窗口恢复失败");wcscpy_s(data.szInfo,L"播放器尚未退出。请先关闭所选全屏应用，再退出播放器。");Shell_NotifyIconW(NIM_MODIFY,&data);}
        return false;
    }
    finishCompactTransition();
    if(!hostClosing){shortcutRegistry.clear();fullscreenAppOverlayEditing=false;fullscreenAppLyrics.hoverEditing=fullscreenAppTrack.hoverEditing=false;syncFullscreenAppOverlayWindows();saveFullscreenAppOverlaySettings();saveMainWindow();hostClosing=true;}
    if(!musxi::cef_adapter::closeBrowsers())return false;
    // The windowless browser is gone. Remove its frozen surface before blocking
    // native cleanup and CefShutdown, rather than leaving a dead window visible.
    if(testWindow) {surface.clear();DestroyWindow(testWindow);testWindow=nullptr;}
    return true;
}
int run(HINSTANCE instance,int show,void* sandbox) {
    auto app=musxi::cef_adapter::makeApp();
    const int child=CefExecuteProcess(CefMainArgs(instance),app,sandbox);
    if(child>=0)return child;
    wchar_t exe[32768];GetModuleFileNameW(nullptr,exe,32768);
    const auto directory=std::filesystem::path(exe).parent_path();
    auto command=CefCommandLine::CreateCommandLine();command->InitFromString(GetCommandLineW());
    std::shared_ptr<musxi::updates::Fixture> updateFixture;
    if(command->HasSwitch("update-fixture")) {
        try {
            updateFixture=musxi::updates::Fixture::load(std::filesystem::path(command->GetSwitchValue("update-fixture").ToWString()));
        }catch(const std::exception& error) {
            const auto message=std::string("Musxi update fixture rejected: ")+error.what()+"\n";
            OutputDebugStringA(message.c_str());std::fputs(message.c_str(),stderr);
            return 2; // Never fall back to the real update source after a fixture error.
        }
    }
    if(command->HasSwitch("cef-updates-ui-smoke")) {
        // This selector only launches real UI assertions with validated local input.
        updatesUiSmoke=command->GetSwitchValue("cef-updates-ui-smoke").ToString();
        static const std::vector<std::string> scenarios{"available","current","empty","missing","development","checking","failed","stale","changed",
            "download","download-network","download-checksum","download-install-failed","download-changed"};
        if(!updateFixture || !command->HasSwitch("cef-smoke") ||
            std::find(scenarios.begin(),scenarios.end(),updatesUiSmoke)==scenarios.end() ||
            command->HasSwitch("cef-preview") || command->HasSwitch("cef-updates-smoke") ||
            command->HasSwitch("cef-desktop-smoke") || command->HasSwitch("cef-smoke-unicode"))return 2;
    }
    testApp=command->HasSwitch("test-app") || std::filesystem::path(exe).filename()==L"MusxiPlayerTest.exe";
    preview=command->HasSwitch("cef-preview");
    if(!preview)SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    pagePath=(directory/(preview?L"ui":L"ui-vue")/L"index.html").wstring();
    // Isolated bridge fixture; the smoke flag also disables cloud/update I/O.
    if(command->HasSwitch("cef-smoke") && command->HasSwitch("cef-updates-smoke"))
        pagePath=(directory/L"updates-smoke"/L"index.html").wstring();
    desktopSmoke=command->HasSwitch("cef-desktop-smoke");
    smoke=command->HasSwitch("cef-smoke") || desktopSmoke;
    if(smoke && command->HasSwitch("cef-smoke-unicode"))pagePath=(directory/L"测试 空格"/L"index.html").wstring();
    if(!std::filesystem::exists(pagePath))return 2;
    CefSettings settings;
    settings.no_sandbox=sandbox==nullptr;
    settings.windowless_rendering_enabled=!preview;
    wchar_t local[MAX_PATH]{};
    if(FAILED(SHGetFolderPathW(nullptr,CSIDL_LOCAL_APPDATA,nullptr,0,local)))return 2;
    const bool catalogSmoke=smoke && command->HasSwitch("cef-catalog-smoke");
    if(catalogSmoke && !testApp)return 2;
    resourceSmoke=catalogSmoke && command->GetSwitchValue("cef-catalog-smoke").ToString()=="resources";
    paintMetrics=resourceSmoke && command->HasSwitch("cef-paint-metrics");
    // Guarded regional updates are the default. Legacy --cef-partial-paint is redundant.
    partialPaint=!preview && !updateFixture && !command->HasSwitch("cef-full-paint");
    verifyPaint=smoke && testApp && command->HasSwitch("cef-verify-paint");
    if(verifyPaint && !partialPaint)return 2;
    acceleratedPaint=!preview && !command->HasSwitch("cef-software-paint") &&
        !command->HasSwitch("cef-full-paint") && !verifyPaint && !paintMetrics &&
        CompositionSurface::supportsHardwareSharedTexture();
    if(resourceSmoke && (preview || updateFixture || desktopSmoke))return 2;
    const bool serial=catalogSmoke && command->GetSwitchValue("cef-catalog-smoke").ToString()=="serial";
    const auto data=catalogSmoke?std::filesystem::temp_directory_path()/L"catalog-fixture":
        std::filesystem::path(local)/(preview?L"MusxiPlayer-Preview":testApp?L"MusxiPlayer-Test":L"MusxiPlayer");
    std::error_code ec;std::filesystem::create_directories(data,ec);if(ec)return 2;
    if(!preview && !updateFixture){loadDesktopSettings(data);loadFullscreenAppOverlaySettings(data);loadMainWindow(data);}
    initShortcuts(data);
    CefString(&settings.root_cache_path)=(data/(updateFixture?L"cef-update-fixture-cache":smoke?L"cef-smoke-cache":L"cef-cache")).wstring();
    CefString(&settings.log_file)=(data/L"cef.log").wstring();
    settings.log_severity=LOGSEVERITY_WARNING;
    // Overlap catalog parsing with CEF startup, including sessions restoring local audio.
    if((catalogSmoke && !serial) || (!smoke && !preview && !updateFixture))
        musxi::prefetchLocalCatalog((data/L"local-music.json").wstring());
    // CEF Browser UI uses the application's main thread; Renderer uses IPC.
    // A singleton redirect/early exit is not a successful IPC smoke test.
    if(!CefInitialize(CefMainArgs(instance),settings,app,sandbox))
        return smoke?4:CefGetExitCode();
    auto wallpaperProfile=data;
    if(smoke) {
        const auto temp=std::filesystem::temp_directory_path(ec);
        const auto root=ec?std::filesystem::path{}:std::filesystem::canonical(temp,ec);
        wallpaperProfile=root/(L"musxi-extensions-smoke-"+std::to_wstring(GetCurrentProcessId())+L"-"+std::to_wstring(GetTickCount64()));
        if(ec || !std::filesystem::create_directory(wallpaperProfile,ec)){CefShutdown();return 2;}
    }
    musxi::cef_adapter::initWallpaper(wallpaperProfile,smoke);
    musxi::cef_adapter::initExtensionPackages(wallpaperProfile,directory);
    musxi::cef_adapter::initExtensionRegistry(wallpaperProfile);
    musxi::cef_adapter::initMusicSourceRuntime(wallpaperProfile);
    musxi::cef_adapter::initDynamicWallpaper(wallpaperProfile,directory/L"webwallgl-smoke",smoke);
    musxi::HostHooks hooks{ready,tick,canClose,!smoke && !preview && !updateFixture,testApp,updateFixture};
    if(!smoke && !preview && !updateFixture){
        hooks.musicSource=musxi::cef_adapter::musicSourceRequest;
        hooks.takeMusicSourceInvalidations=musxi::cef_adapter::takeMusicSourceInvalidations;
        hooks.stopMusicSources=musxi::cef_adapter::shutdownExtensionRegistry;
    }
    if(catalogSmoke && std::filesystem::exists(data/L"playback-history.json"))
        hooks.catalogSmokeHistory=(data/L"playback-history.json").wstring();
    if(serial)musxi::prefetchLocalCatalog((data/L"local-music.json").wstring(),true);
    musxi::setHostHooks(hooks);
    const int result=musxi::runApplication(instance);
    musxi::setHostHooks({});
    if(verifyPaint && !desktopSmoke && !verifiedRegion) {
        std::fputs("No partial main-view upload observed during paint verification\n",stderr);
        createFailed=true;
    }
    const bool ok=!createFailed && (!smoke || musxi::cef_adapter::smokePassed());
    if(ok && paintMetrics) {
        std::ofstream report(data/L"paint.csv");
        report<<"timeMs,frameBytes,copied,boundsBytes,uploaded,copyNs,submitNs,outside\n";
        for(const auto& s:paintSamples)
            report<<s.timeMs<<','<<s.frameBytes<<','<<s.copied<<','<<s.boundsBytes<<','<<s.uploaded<<','<<s.copyNs<<','<<s.submitNs<<','<<s.outside<<'\n';
    }
    CefShutdown();
    musxi::cef_adapter::shutdownExtensionRegistry();
    if(smoke && std::filesystem::canonical(wallpaperProfile,ec)==wallpaperProfile && !ec)
        std::filesystem::remove_all(wallpaperProfile,ec);
    surface.clear();
    if(testWindow)DestroyWindow(testWindow);
    return ok?result:3;
}
}
namespace musxi::cef_adapter {
std::string fullscreenAppOverlayState() {return fullscreenAppOverlayStateJson();}
void fullscreenAppOverlayClosed(void* window) {
    for(auto* item:{&fullscreenAppLyrics,&fullscreenAppTrack})if(item->window==window) {
        clearFullscreenAppOverlayPixels(*item);DestroyWindow(item->window);item->window=nullptr;
        if(!hostClosing) {
            if(item==&fullscreenAppLyrics)fullscreenAppLyricsVisible=false;else fullscreenAppTrackVisible=false;
            saveFullscreenAppOverlaySettings();publishFullscreenAppOverlayState();
        }
        return;
    }
}
void presentFullscreenAppOverlay(void* window,const void* pixels,int width,int height) {
    FullscreenAppOverlayWindow* target=nullptr;
    for(auto* item:{&fullscreenAppLyrics,&fullscreenAppTrack})if(item->window==window)target=item;
    if(!target || width<=0 || height<=0 || width>16384 || height>16384)return;
    auto& item=*target;RECT rect{};GetWindowRect(item.window,&rect);
    const int w=rect.right-rect.left,h=rect.bottom-rect.top,slack=MulDiv(2,GetDpiForWindow(item.window),96);
    const bool settled=!item.moving && std::abs(width-w)<=slack && std::abs(height-h)<=slack;
    if(settled){item.resizeHolding=false;KillTimer(item.window,102);}
    if(!item.resizeHolding && !settled)return;
    if(item.resizeHolding && pixels!=item.resizePixels.data()) {
        item.resizePixelWidth=width;item.resizePixelHeight=height;
        item.resizePixels.resize(static_cast<std::size_t>(width)*height*4);
        std::memcpy(item.resizePixels.data(),pixels,item.resizePixels.size());
    }
    if(w!=item.pixelWidth || h!=item.pixelHeight) {
        clearFullscreenAppOverlayPixels(item);item.dc=CreateCompatibleDC(nullptr);
        BITMAPINFO info{};info.bmiHeader.biSize=sizeof(BITMAPINFOHEADER);info.bmiHeader.biWidth=w;info.bmiHeader.biHeight=-h;
        info.bmiHeader.biPlanes=1;info.bmiHeader.biBitCount=32;info.bmiHeader.biCompression=BI_RGB;
        item.bitmap=CreateDIBSection(item.dc,&info,DIB_RGB_COLORS,&item.pixels,nullptr,0);
        if(!item.dc || !item.bitmap){clearFullscreenAppOverlayPixels(item);if(auto browser=fullscreenAppOverlayBrowserHost(item.window))browser->CloseBrowser(true);return;}
        item.previous=SelectObject(item.dc,item.bitmap);item.pixelWidth=w;item.pixelHeight=h;
    }
    if(item.resizeHolding && (w!=width || h!=height))copyResizingWindowPixels(item.pixels,w,h,pixels,width,height,
        MulDiv(2,GetDpiForWindow(item.window),96),MulDiv(14,GetDpiForWindow(item.window),96));
    else copyOverlayPixels(item.pixels,w,h,pixels,width,height);
    POINT origin{rect.left,rect.top},source{};SIZE size{w,h};BLENDFUNCTION blend{AC_SRC_OVER,0,255,AC_SRC_ALPHA};
    if(!UpdateLayeredWindow(item.window,nullptr,&origin,&size,item.dc,&source,0,&blend,ULW_ALPHA))
        if(auto browser=fullscreenAppOverlayBrowserHost(item.window))browser->CloseBrowser(true);
    if(settled)item.resizePixels.clear();
}
musxi::LibraryReply fullscreenAppOverlayCommand(const std::string& command,const std::string& params) {
    try {
        const auto data=DesktopJson::parse(params);
        if(!data.is_object())return {400,"无效全屏应用悬浮参数",{}};
        if(command=="fullscreenAppOverlay.getState") {if(!data.empty())return {400,"无效全屏应用悬浮参数",{}};return {0,{},fullscreenAppOverlayStateJson()};}
        if(!testWindow || hostClosing)return {409,"当前窗口不支持全屏应用悬浮",{}};
        if(command=="fullscreenAppOverlay.setLyricsMode" || command=="fullscreenAppOverlay.setLyricsFontSize") {
            const bool mode=command=="fullscreenAppOverlay.setLyricsMode";const auto key=mode?"lyricsMode":"lyricsFontSize";
            if(data.size()!=1 || !data.contains(key))return {400,"无效歌词参数",{}};
            if(mode) {
                if(!data.at(key).is_string() || (data.at(key)!="single" && data.at(key)!="multi"))return {400,"无效歌词模式",{}};
                floatingLyricsMode=data.at(key).get<std::string>();
            }else {
                if(!data.at(key).is_number_integer() || data.at(key)<16 || data.at(key)>48)return {400,"无效歌词字号",{}};
                floatingLyricsFontSize=data.at(key).get<int>();
            }
            saveFullscreenAppOverlaySettings();publishFullscreenAppOverlayState();return {0,{},fullscreenAppOverlayStateJson()};
        }
        if(command=="fullscreenAppOverlay.setWindowCompatibility" || command=="fullscreenAppOverlay.listCompatibilityWindows"
            || command=="fullscreenAppOverlay.applyWindowCompatibility" || command=="fullscreenAppOverlay.restoreWindowCompatibility")return windowCompatibilityCommand(command,data);
        if(command=="fullscreenAppOverlay.reportTrackHeight") {
            if(data.size()!=1 || !data.contains("height") || !data.at("height").is_number_integer() || data.at("height")<80 || data.at("height")>1000)
                return {400,"无效歌曲信息组件高度",{}};
            if(!fullscreenAppTrack.window)return {409,"歌曲信息组件尚未就绪",{}};
            RECT rect{};if(!GetWindowRect(fullscreenAppTrack.window,&rect))return {500,"无法读取组件尺寸",{}};
            const int height=MulDiv(data.at("height").get<int>(),GetDpiForWindow(fullscreenAppTrack.window),96);
            if(rect.bottom-rect.top!=height) {
                rect.bottom=rect.top+height;placeDesktop(fullscreenAppTrack.window,rect,SWP_NOZORDER);saveFullscreenAppOverlaySettings();
            }
            return {0,{},"true"};
        }
        static const std::map<std::string,std::string> fields{{"fullscreenAppOverlay.setEnabled","enabled"},{"fullscreenAppOverlay.setVisible","visible"},
            {"fullscreenAppOverlay.setLyricsVisible","lyricsVisible"},{"fullscreenAppOverlay.setTrackVisible","trackVisible"},
            {"fullscreenAppOverlay.setEditing","editing"},{"fullscreenAppOverlay.setHideOnHover","hideOnHover"},{"fullscreenAppOverlay.setTopmost","topmost"}};
        const auto found=fields.find(command);if(found==fields.end())return {404,"未知全屏应用悬浮操作",{}};
        const auto& field=found->second;
        if(data.size()!=1 || !data.contains(field) || !data.at(field).is_boolean())return {400,"无效全屏应用悬浮参数",{}};
        const bool value=data.at(field).get<bool>();
        if(field=="enabled") {
            if(!value)return {409,"悬浮组件已成为常驻功能，请使用显示开关隐藏组件",{}};
            return {0,{},fullscreenAppOverlayStateJson()};
        }
        if(field=="editing" && value && !fullscreenAppOverlayEnabled)return {409,"请先开启全屏应用悬浮",{}};
        {
            const auto old=DesktopJson::parse(fullscreenAppOverlayStateJson());
            const bool oldHoverEditing=fullscreenAppLyrics.hoverEditing,oldSuppressed=fullscreenAppLyrics.hoverSuppressed;
            const bool oldTrackEditing=fullscreenAppTrack.hoverEditing,oldTrackSuppressed=fullscreenAppTrack.hoverSuppressed;
            if(field=="visible"){fullscreenAppOverlayVisible=value;if(!value){fullscreenAppOverlayEditing=false;for(auto* item:{&fullscreenAppLyrics,&fullscreenAppTrack}){item->hoverEditing=false;item->hoverSuppressed=true;}}}
            else if(field=="lyricsVisible"){fullscreenAppLyricsVisible=value;if(value && !fullscreenAppOverlayVisible){fullscreenAppTrackVisible=false;fullscreenAppOverlayVisible=true;}}
            else if(field=="trackVisible"){fullscreenAppTrackVisible=value;if(value && !fullscreenAppOverlayVisible){fullscreenAppLyricsVisible=false;fullscreenAppOverlayVisible=true;}}
            else if(field=="hideOnHover")fullscreenAppOverlayHideOnHover=value;
            else if(field=="topmost")fullscreenAppOverlayTopmost=value;
            else {fullscreenAppOverlayEditing=value;for(auto* item:{&fullscreenAppLyrics,&fullscreenAppTrack}){item->hoverEditing=false;item->hoverSuppressed=!value;}if(value)fullscreenAppOverlayVisible=true;}
            if(!syncFullscreenAppOverlayWindows()) {
                fullscreenAppOverlayEnabled=old.at("enabled");fullscreenAppOverlayVisible=old.at("visible");fullscreenAppLyricsVisible=old.at("lyricsVisible");fullscreenAppTrackVisible=old.at("trackVisible");fullscreenAppOverlayEditing=old.at("editing");
                fullscreenAppOverlayHideOnHover=old.at("hideOnHover");fullscreenAppOverlayTopmost=old.at("topmost");
                fullscreenAppLyrics.hoverEditing=oldHoverEditing;fullscreenAppLyrics.hoverSuppressed=oldSuppressed;
                fullscreenAppTrack.hoverEditing=oldTrackEditing;fullscreenAppTrack.hoverSuppressed=oldTrackSuppressed;
                syncFullscreenAppOverlayWindows();publishFullscreenAppOverlayState();return {500,"无法打开悬浮组件，请重试",{}};
            }
            refreshWindowCompatibility(true);refreshShortcutSuspension();saveFullscreenAppOverlaySettings();publishFullscreenAppOverlayState();
        }
        return {0,{},fullscreenAppOverlayStateJson()};
    }catch(const DesktopJson::exception&){return {400,"无效全屏应用悬浮参数",{}};}
}
musxi::LibraryReply wallpaperCommand(const std::string& command,const std::string& params) {
    return staticWallpaperCommand(command,params,testWindow?testWindow:nativeWindow);
}
void rememberShortcutVolume(int volume) {if(volume>0)shortcutLastVolume=volume;}
void resetShortcutInput() {shortcutEditing=false;shortcutRecording=false;if(hostClosing)shortcutRegistry.clear();else refreshShortcutSuspension();}
musxi::LibraryReply shortcutsCommand(const std::string& command,const std::string& params) {
    try {
        const auto data=ShortcutJson::parse(params);
        if(command=="shortcuts.getState" && data.is_object() && data.empty())return {0,{},shortcutSnapshot().dump()};
        if(command=="shortcuts.setSettings") {
            const auto next=musxi::shortcuts::parse(data);
            if(next.global && !testWindow)return {409,"此预览窗口不支持全局快捷键",{}};
            if(!shortcutRegistry.change(next,saveShortcuts))return {409,"无法保存快捷键：组合键被占用、无法启动监听或配置无法写入；已保留原设置。",{}};
        } else if(command=="shortcuts.suspend") {
            if(!data.is_object() || data.size()!=2 || !data.at("recording").is_boolean() || !data.at("editing").is_boolean())return {400,"无效录制状态",{}};
            shortcutRecording=data.at("recording");shortcutEditing=data.at("editing");refreshShortcutSuspension();
        } else if(command=="shortcuts.execute") {
            if(!data.is_object() || data.size()!=1 || !data.at("action").is_string())return {400,"无效快捷键操作",{}};
            const auto action=data.at("action").get<std::string>();
            if(std::none_of(musxi::shortcuts::actions.begin(),musxi::shortcuts::actions.end(),[&](const char* item){return action==item;}))return {400,"无效快捷键功能",{}};
            return executeShortcut(action);
        } else return {404,"未知快捷键操作",{}};
        return {0,{},shortcutSnapshot().dump()};
    }catch(const std::exception&){return {400,"无效快捷键参数",{}};}
}
bool mainWindowCompact() {return mainCompact;}
void finishMainWindowTransition() {finishCompactTransition();}
bool setMainWindowCompact(bool compact,int height,std::function<void(bool)> complete) {
    if(!testWindow)return false;
    finishCompactTransition();
    if(compact==mainCompact){if(complete)complete(true);return true;}
    RECT bounds{};if(!GetWindowRect(testWindow,&bounds))return false;
    if(compact) {
        if(!GetWindowPlacement(testWindow,&expandedPlacement))return false;
        MONITORINFO monitor{sizeof(monitor)};
        if(!GetMonitorInfoW(MonitorFromWindow(testWindow,MONITOR_DEFAULTTONEAREST),&monitor))return false;
        expandedWorkOffset={monitor.rcWork.left-monitor.rcMonitor.left,monitor.rcWork.top-monitor.rcMonitor.top};
        compactHeight=height;expandedScreenBounds=bounds;
        const int pixels=MulDiv(compactHeight,GetDpiForWindow(testWindow),96);
        compactTransitionTo={bounds.left,bounds.bottom-pixels,bounds.right,bounds.bottom};
    } else compactTransitionTo=expandedScreenBounds;
    compactTransitionFrom=bounds;compactTransitionStart=GetTickCount64();
    compactTransitionComplete=std::move(complete);compactTransitionRunning=true;mainCompact=compact;
    BOOL animate=TRUE;
    SystemParametersInfoW(SPI_GETCLIENTAREAANIMATION,0,&animate,0);
    compactTransitionWaiting=!compact && animate;compactFrameRequestTick=compactTransitionStart;
    surface.setResizing(true);surface.setBottomAligned(true);
    const int dpi=GetDpiForWindow(testWindow);
    resizeView={0,0,MulDiv(expandedScreenBounds.right-expandedScreenBounds.left,96,dpi),MulDiv(expandedScreenBounds.bottom-expandedScreenBounds.top,96,dpi)};
    SetPropW(testWindow,musxi::cef_adapter::ResizeViewProperty,&resizeView);
    KillTimer(testWindow,102);
    if(compact && IsZoomed(testWindow)) {
        ShowWindow(testWindow,SW_RESTORE);
        if(!SetWindowPos(testWindow,nullptr,bounds.left,bounds.top,bounds.right-bounds.left,bounds.bottom-bounds.top,SWP_NOZORDER|SWP_NOACTIVATE)) {
            finishCompactTransition(false);return true;
        }
    }
    if(!animate || !SetTimer(testWindow,103,USER_TIMER_MINIMUM,nullptr))finishCompactTransition();
    else if(auto browser=musxi::cef_adapter::browserHost()){refreshAdaptiveFrameRate(testWindow,true);browser->WasHidden(false);browser->WasResized();browser->Invalidate(PET_VIEW);}
    return true;
}
void presentDesktopLyrics(const void*,int,int) {} // Retained for the legacy CEF client interface.
std::string desktopLyricsDiagnostics() {
    bool painted=false,transparent=false;
    if(fullscreenAppLyrics.pixels) {
        const auto* pixels=static_cast<const unsigned char*>(fullscreenAppLyrics.pixels);
        for(std::size_t i=3;i<static_cast<std::size_t>(fullscreenAppLyrics.pixelWidth)*fullscreenAppLyrics.pixelHeight*4;i+=4) {
            if(pixels[i])painted=true;else transparent=true;
        }
    }
    const auto style=fullscreenAppLyrics.window?GetWindowLongPtrW(fullscreenAppLyrics.window,GWL_EXSTYLE):0;
    return DesktopJson{{"exists",fullscreenAppLyrics.window!=nullptr},{"visible",fullscreenAppLyrics.window && IsWindowVisible(fullscreenAppLyrics.window)},{"painted",painted},{"transparent",transparent},
        {"noActivate",bool(style&WS_EX_NOACTIVATE)},{"toolWindow",bool(style&WS_EX_TOOLWINDOW)},
        {"topmost",bool(style&WS_EX_TOPMOST)},{"clickThrough",bool(style&WS_EX_TRANSPARENT)}}.dump();
}
void desktopLyricsClosed() {}
std::string desktopLyricsState() {return desktopStateJson();}
// Legacy callers and tray actions share the same window and preferences.
musxi::LibraryReply desktopLyricsCommand(const std::string& command,const std::string& params) {
    try {
        const auto data=DesktopJson::parse(params);
        if(!data.is_object())return {400,"无效歌词参数",{}};
        if(command=="desktopLyrics.getState") {if(!data.empty())return {400,"无效歌词参数",{}};return {0,{},desktopStateJson()};}
        if(!testWindow || hostClosing)return {409,"当前窗口不支持歌词悬浮组件",{}};
        static const std::map<std::string,std::string> fields{{"desktopLyrics.setVisible","visible"},{"desktopLyrics.setLocked","locked"},
            {"desktopLyrics.setDual","dual"},{"desktopLyrics.setPanel","panel"},{"desktopLyrics.setFontSize","fontSize"},{"desktopLyrics.setColor","color"}};
        const auto found=fields.find(command);if(found==fields.end())return {404,"未知歌词操作",{}};
        const auto& field=found->second;
        if(data.size()!=1 || !data.contains(field))return {400,"无效歌词参数",{}};
        const auto& value=data.at(field);
        if(field=="color")return {409,"悬浮歌词颜色跟随歌词页面",{}};
        if(field=="dual")return {409,"译文开关已与歌词页面同步，请使用歌词页面或悬浮工具栏调整",{}};
        if(field=="fontSize") {
            if(!value.is_number_integer() || value<16 || value>48)return {400,"无效歌词字号",{}};
            floatingLyricsFontSize=value.get<int>();
        }else {
            if(!value.is_boolean())return {400,"无效歌词参数",{}};
            const bool on=value.get<bool>();
            if(field=="visible") {
                const bool oldVisible=fullscreenAppOverlayVisible,oldLyrics=fullscreenAppLyricsVisible,oldTrack=fullscreenAppTrackVisible;
                // Showing only lyrics must not accidentally show the track widget.
                if(on && !fullscreenAppOverlayVisible){fullscreenAppTrackVisible=false;fullscreenAppOverlayVisible=true;}
                fullscreenAppLyricsVisible=on;
                if(!on)floatingLyricsPanel=false;
                if(!syncFullscreenAppOverlayWindows()) {
                    fullscreenAppOverlayVisible=oldVisible;fullscreenAppLyricsVisible=oldLyrics;fullscreenAppTrackVisible=oldTrack;
                    syncFullscreenAppOverlayWindows();publishFullscreenAppOverlayState();return {500,"无法显示歌词悬浮组件",{}};
                }
            }else if(field=="locked") {
                const auto result=fullscreenAppOverlayCommand("fullscreenAppOverlay.setEditing",DesktopJson{{"editing",!on}}.dump());
                if(result.code)return result;
            }else if(field=="panel") {
                return {409,"歌词工具栏随鼠标悬停自动显示",{}};
            }
        }
        saveFullscreenAppOverlaySettings();publishFullscreenAppOverlayState();return {0,{},desktopStateJson()};
    }catch(const DesktopJson::exception&){return {400,"无效歌词参数",{}};}
}
bool minimizeToTray() {return testWindow && hideToTray(testWindow);}
void toggleTrayWindow() {if(testWindow){if(IsWindowVisible(testWindow))hideToTray(testWindow);else showFromTray(testWindow);}}
void dismissTrayMenu() {if(trayWindow)PostMessageW(trayWindow,WM_CLOSE,0,0);}
void trayMenuClosed() {if(trayWindow){DestroyWindow(trayWindow);trayWindow=nullptr;}}
void presentBrowser(bool popup,const void* pixels,int width,int height,const std::vector<CefRect>& dirty) {
    if(!testWindow || renderFailed)return;
    if(!popup) {
        if(compactTransitionRunning) {
            const int dpi=GetDpiForWindow(testWindow);
            if(std::abs(width-MulDiv(resizeView.right,dpi,96))>2 || std::abs(height-MulDiv(resizeView.bottom,dpi,96))>2)return;
            if(compactTransitionWaiting){compactTransitionWaiting=false;compactTransitionStart=GetTickCount64();}
        }
        RECT bounds{};GetClientRect(testWindow,&bounds);
        if(!compactTransitionRunning && std::abs(bounds.right-width)<=1 && std::abs(bounds.bottom-height)<=1) {
            KillTimer(testWindow,102);surface.setBottomAligned(false);
        }
    }
    if((!paintMetrics && (!partialPaint || surface.regionFailed())) || popup) {
        if(surface.paint(testWindow,popup,pixels,width,height))return;
    } else {
        PaintSample sample;
        if(paintMetrics)sample.timeMs=std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::system_clock::now().time_since_epoch()).count();
        // One bounding box models a single rectangular DirectComposition update.
        RECT bounds{};
        for(const auto& r:dirty) {
            if(r.x<0 || r.y<0 || r.width<=0 || r.height<=0 || r.width>width-r.x || r.height>height-r.y) {
                bounds={};break;
            }
            const RECT rect{r.x,r.y,r.x+r.width,r.y+r.height};
            UnionRect(&bounds,&bounds,&rect);
        }
        if(IsRectEmpty(&bounds))bounds={0,0,width,height};
        sample.boundsBytes=static_cast<size_t>(bounds.right-bounds.left)*(bounds.bottom-bounds.top)*4;
        auto* counters=(paintMetrics || verifyPaint)?&sample:nullptr;
        if(surface.paint(testWindow,false,pixels,width,height,counters,partialPaint?&bounds:nullptr)) {
            if(verifyPaint && sample.uploaded && sample.uploaded==sample.copied && sample.copied<sample.frameBytes)
                verifiedRegion=true;
            if(smoke && surface.regionFailed())createFailed=true;
            if(verifyPaint && !surface.matchesView(pixels,static_cast<size_t>(width)*height*4)) {
                std::fputs("Paint cache mismatch\n",stderr);
                createFailed=true;
            }
            if(paintMetrics)paintSamples.push_back(sample);
            return;
        }
        if(smoke)createFailed=true;
    }
    surface.clear();
    if(!popup && surface.paint(testWindow,false,pixels,width,height))return;
    renderFailed=true;
    if(smoke)createFailed=true;
    PostMessageW(testWindow,RecoveryFailed,0,0);
}
void presentBrowserAccelerated(bool popup,void* sharedHandle,cef_color_type_t format,const std::vector<CefRect>& dirty) {
    if(!testWindow || renderFailed || !sharedHandle)return;
    const auto fallbackToSoftware=[&]() {
        if(acceleratedPaint && !softwareFallbackAttempted) {
            softwareFallbackAttempted=true;acceleratedPaint=false;renderFailed=true;
            std::fputs("Musxi: accelerated OSR unavailable; falling back to software OSR\n",stderr);
            OutputDebugStringA("Musxi: accelerated OSR unavailable; falling back to software OSR\n");
            PostMessageW(testWindow,SoftwareFallbackMessage,0,0);
            return;
        }
        std::fputs("Accelerated OSR paint failed; triggering recovery\n",stderr);
        OutputDebugStringA("Musxi: accelerated OSR paint failed\n");
        renderFailed=true;
        if(smoke)createFailed=true;
        PostMessageW(testWindow,RecoveryFailed,0,0);
    };
    if(format!=CEF_COLOR_TYPE_BGRA_8888) {fallbackToSoftware();return;}
    RECT bounds{};
    bool hasDirty=false;
    for(const auto& r:dirty) {
        if(r.x<0 || r.y<0 || r.width<=0 || r.height<=0) {hasDirty=false;bounds={};break;}
        const RECT rect{r.x,r.y,r.x+r.width,r.y+r.height};
        if(!hasDirty){bounds=rect;hasDirty=true;}else UnionRect(&bounds,&bounds,&rect);
    }
    const bool retainGpu=smoke || compactTransitionRunning || GetPropW(testWindow,ResizeViewProperty)!=nullptr;
    int reqW=0,reqH=0;
    if(!popup && compactTransitionRunning) {
        const int dpi=GetDpiForWindow(testWindow);
        reqW=MulDiv(resizeView.right,dpi,96);reqH=MulDiv(resizeView.bottom,dpi,96);
    }
    int width=0,height=0;
    if(surface.paintAccelerated(testWindow,popup,static_cast<HANDLE>(sharedHandle),hasDirty?&bounds:nullptr,retainGpu,&width,&height,reqW,reqH)) {
        if(!popup && width>0 && height>0) {
            if(compactTransitionRunning) {
                const int dpi=GetDpiForWindow(testWindow);
                if(std::abs(width-MulDiv(resizeView.right,dpi,96))<=2 && std::abs(height-MulDiv(resizeView.bottom,dpi,96))<=2) {
                    if(compactTransitionWaiting){compactTransitionWaiting=false;compactTransitionStart=GetTickCount64();}
                }
            }
            RECT client{};GetClientRect(testWindow,&client);
            if(!compactTransitionRunning && std::abs(client.right-width)<=1 && std::abs(client.bottom-height)<=1) {
                KillTimer(testWindow,102);surface.setBottomAligned(false);
            }
        }
        return;
    }
    if(popup) {
        surface.resetPopup();
        if(surface.paintAccelerated(testWindow,true,static_cast<HANDLE>(sharedHandle),nullptr,retainGpu,&width,&height))return;
    }
    surface.clear();
    if(surface.paintAccelerated(testWindow,popup,static_cast<HANDLE>(sharedHandle),nullptr,retainGpu,&width,&height,reqW,reqH)) {
        if(popup)if(auto browser=musxi::cef_adapter::browserHost())browser->Invalidate(PET_VIEW);
        return;
    }
    fallbackToSoftware();
}
void browserPopup(bool visible,const CefRect& bounds) {
    const int dpi=GetDpiForWindow(testWindow);
    surface.popup(visible,{MulDiv(bounds.x,dpi,96),MulDiv(bounds.y,dpi,96),MulDiv(bounds.x+bounds.width,dpi,96),MulDiv(bounds.y+bounds.height,dpi,96)});
    surface.present(testWindow);
}
void browserCursor(CefCursorHandle cursor) {webCursor=cursor;SetCursor(cursor);}
int browserPixelAlpha(int x,int y) {
    const int dpi=GetDpiForWindow(testWindow);return surface.alphaAt(MulDiv(x,dpi,96),MulDiv(y,dpi,96));
}
void browserImeBounds(const std::vector<CefRect>& bounds) {
    if(bounds.empty() || !testWindow)return;
    const auto context=ImmGetContext(testWindow);if(!context)return;
    const int dpi=GetDpiForWindow(testWindow);const auto& rect=bounds.back();
    CANDIDATEFORM candidate{};candidate.dwStyle=CFS_EXCLUDE;
    candidate.ptCurrentPos={MulDiv(rect.x,dpi,96),MulDiv(rect.y+rect.height,dpi,96)};
    candidate.rcArea={MulDiv(rect.x,dpi,96),MulDiv(rect.y,dpi,96),MulDiv(rect.x+rect.width,dpi,96),MulDiv(rect.y+rect.height,dpi,96)};
    ImmSetCandidateWindow(context,&candidate);
    COMPOSITIONFORM composition{};composition.dwStyle=CFS_POINT;composition.ptCurrentPos=candidate.ptCurrentPos;
    ImmSetCompositionWindow(context,&composition);ImmReleaseContext(testWindow,context);
}
}
CEF_BOOTSTRAP_EXPORT int RunWinMain(HINSTANCE instance,LPWSTR,int show,
                                    void* sandbox,cef_version_info_t*) {
    return run(instance,show,sandbox);
}
