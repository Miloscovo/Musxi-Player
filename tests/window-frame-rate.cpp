#include "../src/cef/window_frame_rate.hpp"
#include <stdexcept>
int main() {
    using musxi::cef_adapter::adaptiveWindowFrameRate;
    using musxi::cef_adapter::FrameRateMode;
    using musxi::cef_adapter::windowFrameRate;
    if(windowFrameRate(0)!=60 || windowFrameRate(1)!=60 || windowFrameRate(30)!=30 ||
       windowFrameRate(60)!=60 || windowFrameRate(90)!=90 || windowFrameRate(120)!=120 ||
       windowFrameRate(144)!=120 || windowFrameRate(240)!=120)
        throw std::runtime_error("Window frame rate selection regression");
    if(adaptiveWindowFrameRate(144,FrameRateMode::Hidden)!=1 ||
       adaptiveWindowFrameRate(144,FrameRateMode::Unfocused)!=15 ||
       adaptiveWindowFrameRate(144,FrameRateMode::Steady)!=30 ||
       adaptiveWindowFrameRate(144,FrameRateMode::Active,false)!=60 ||
       adaptiveWindowFrameRate(144,FrameRateMode::Active,true)!=120 ||
       adaptiveWindowFrameRate(10,FrameRateMode::Unfocused)!=10 ||
       adaptiveWindowFrameRate(24,FrameRateMode::Steady)!=24 ||
       adaptiveWindowFrameRate(30,FrameRateMode::Active,false)!=30 ||
       adaptiveWindowFrameRate(60,FrameRateMode::Active,true)!=60)
        throw std::runtime_error("Adaptive window frame rate regression");
}
