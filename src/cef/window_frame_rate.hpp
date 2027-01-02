#pragma once

namespace musxi::cef_adapter {
constexpr int windowFrameRate(unsigned refreshRate) {
    return refreshRate <= 1 ? 60 : refreshRate > 120 ? 120 : static_cast<int>(refreshRate);
}
enum class FrameRateMode { Active, Steady, Unfocused, Hidden };
constexpr int adaptiveWindowFrameRate(unsigned refreshRate, FrameRateMode mode, bool hardwareAccelerated = false) {
    const int maxRate = windowFrameRate(refreshRate);
    switch (mode) {
    case FrameRateMode::Hidden: return 1;
    case FrameRateMode::Unfocused: return maxRate < 15 ? maxRate : 15;
    case FrameRateMode::Steady: return maxRate < 30 ? maxRate : 30;
    case FrameRateMode::Active: return hardwareAccelerated ? maxRate : (maxRate < 60 ? maxRate : 60);
    }
    return maxRate < 60 ? maxRate : 60;
}
}
