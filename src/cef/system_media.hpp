#pragma once
#include <windows.h>

namespace musxi::cef_adapter {
inline constexpr UINT SystemMediaMessage=WM_APP+46;
void startSystemMedia(HWND window) noexcept;
void updateSystemMedia() noexcept;
void handleSystemMedia(WPARAM command,LPARAM value) noexcept;
void stopSystemMedia() noexcept;
}
