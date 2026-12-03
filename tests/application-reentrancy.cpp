#include "../src/application/application.hpp"
#include "../src/reentrancy_guard.hpp"
#include <windows.h>
#include <functional>
#include <iostream>
#include <stdexcept>

namespace {
HWND window=nullptr;
int calls=0,depth=0,maxDepth=0;
bool injected=false;
void require(bool value,const char* message) {if(!value)throw std::runtime_error(message);}
void ready(void* handle) {window=static_cast<HWND>(handle);}
void tick() {
    ++calls;++depth;if(depth>maxDepth)maxDepth=depth;
    if(!injected) {
        injected=true;
        // A CEF/COM nested message loop dispatches the same background timer.
        SendMessageW(window,WM_TIMER,0xCEF,0);
    }
    --depth;
    // A subsequent top-level tick must still run after the guard is released.
    if(calls==2)throw std::runtime_error("simulated host task failure");
    if(calls>=3)PostMessageW(window,WM_CLOSE,0,0);
}
}
int main() try {
    bool active=false;
    int workCalls=0,workDepth=0,maximum=0;
    std::function<void()> pump=[&] {
        musxi::ReentrancyGuard entry(active);
        if(!entry)return;
        ++workCalls;++workDepth;if(workDepth>maximum)maximum=workDepth;
        // Model interleaved main-window, overlay and background pump requests.
        for(int i=0;i<500;++i)pump();
        --workDepth;
    };
    pump();pump();
    require(workCalls==2 && maximum==1 && !active,"nested pump executed work or blocked later ticks");
    try {musxi::ReentrancyGuard entry(active);throw std::runtime_error("fixture");}
    catch(const std::runtime_error&) {}
    require(!active,"exception left the pump permanently active");
    musxi::HostHooks hooks{};
    hooks.ready=ready;hooks.tick=tick;hooks.connectCloud=false;hooks.testProfile=true;
    musxi::setHostHooks(hooks);
    require(musxi::runApplication(GetModuleHandleW(nullptr))==0,"application exit failed");
    require(calls==3 && maxDepth==1 && !IsWindow(window),"background timer reentered or failed to recover");
    std::cout<<"Nested message pumps and background timers stay at depth one and resume: PASS\n";
    return 0;
} catch(const std::exception& e) {std::cerr<<e.what()<<'\n';return 1;}
