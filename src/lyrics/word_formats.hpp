#pragma once
#include "lyrics.hpp"
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>

namespace musxi::lyrics {
// Portable C++17 parsers for QQ Music QRC (decrypted XML/text) and NetEase YRC.
// Mirrors the Android QrcLyricsDecoder / YrcLyricsDecoder timing & bounds contracts.
struct YrcResult {
    std::string originalLrc;
    Lyrics lyrics;
    bool valid = false;
};

// Parses decrypted QQ QRC XML or plain QRC lines into absolute-time word lyrics.
// Returns std::nullopt when absent, unsupported, or invalid.
std::optional<Lyrics> parseQrc(std::string_view utf8);
std::optional<Lyrics> parseQrcUnclamped(std::string_view utf8);

// Parses NetEase YRC lines into both canonical LRC (for ytlrc translation alignment)
// and word-timed Lyrics. Returns valid=false for absent, unsupported (e.g. bg), or invalid data.
YrcResult parseYrc(std::string_view utf8);
YrcResult parseYrcUnclamped(std::string_view utf8);

// Combines original line-level text, translation, and optional verified word track
// ("krc" | "qrc" | "yrc") with user offset shiftMs (positive = later).
Lyrics parseWithWords(
    std::string_view originalText,
    std::string_view translationText,
    std::string_view wordFormat,
    std::string_view wordText,
    std::int64_t shiftMs = 0);
}
