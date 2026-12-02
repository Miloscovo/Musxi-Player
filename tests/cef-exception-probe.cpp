#include <filesystem>
#include <stdexcept>
#if defined(_HAS_EXCEPTIONS) && !_HAS_EXCEPTIONS
#error CEF and Application must use the same MSVC exception layout
#endif

// Compiled with the real CEF target settings. Exercise the STL virtual layout
// and throw handling across the C++20/C++17 static-library boundary.
void cefExceptionProbe() {
    throw std::filesystem::filesystem_error("CEF exception ABI fixture",
        std::make_error_code(std::errc::permission_denied));
}
