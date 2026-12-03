#pragma once

namespace musxi {
// Single owner-thread guard: Win32/COM/CEF calls can dispatch nested messages
// without creating another thread. Leave deferred work to the next timer tick.
class ReentrancyGuard {
public:
    explicit ReentrancyGuard(bool& active) noexcept : active_(active), entered_(!active) {
        if(entered_)active_=true;
    }
    ~ReentrancyGuard() {if(entered_)active_=false;}
    ReentrancyGuard(const ReentrancyGuard&)=delete;
    ReentrancyGuard& operator=(const ReentrancyGuard&)=delete;
    explicit operator bool() const noexcept {return entered_;}
private:
    bool& active_;
    bool entered_;
};
}
