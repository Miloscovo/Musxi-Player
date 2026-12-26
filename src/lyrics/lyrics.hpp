#pragma once
#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace musxi::lyrics {
// Portable C++17 boundary: no Windows, FFmpeg, network or application state.
constexpr std::size_t MaxWordsPerLine = 4096;
constexpr std::size_t MaxWordsPerDocument = 100000;
constexpr std::int64_t MaxWordTimeMs = 86400000;

// UTF-16 code unit range [textStart, textEnd) indexing Line::text,
// with absolute track milliseconds (aligned with Android LyricWord).
struct Word {
    std::size_t textStart = 0;
    std::size_t textEnd = 0;
    std::int64_t startTimeMs = 0;
    std::int64_t endTimeMs = 0;
};

enum class Kind { None, Plain, Synced };
struct Line {
    std::int64_t timeMs = 0;
    std::string text;
    std::string translation;
    std::vector<Word> words;
};
struct Lyrics {
    Kind kind = Kind::None;
    std::vector<Line> lines;
};

const char* kindName(Kind kind);
// Returns the UTF-16 code unit length of valid UTF-8 text.
std::size_t utf16Length(std::string_view utf8);
// Verifies strict contiguous UTF-16 coverage without splitting surrogate pairs,
// bounded counts, and monotonic non-negative word timestamps.
bool validWords(std::string_view utf8Text, const std::vector<Word>& words);

// Converts BOM-marked UTF-8/UTF-16 to UTF-8 in place. Returns false when the
// bytes are not valid UTF-8 so the caller can apply a platform code page.
bool normalizeText(std::string& bytes);
// Accepts LRC (multiple/enhanced timestamps, [offset:]) and decoded KRC text.
// Preserves valid word timings in Line::words; invalid word timing falls back to line-only.
Lyrics parse(std::string_view utf8);
// Internal signed-time helpers used for cross-format alignment before final clamping.
Lyrics parseUnclamped(std::string_view utf8);
void clampLyrics(Lyrics& lyrics);
// Attaches a platform translation to synced original lines by timestamp, after
// each text's own [offset:] and before clamping, never by line index. shiftMs
// (user correction, positive = later) is applied after alignment to lines and words.
// candidates counts translated rows; matched counts those attached to a line.
struct Translated { Lyrics lyrics; std::size_t candidates = 0, matched = 0; };
Translated parse(std::string_view originalUtf8, std::string_view translationUtf8, std::int64_t shiftMs = 0);
Translated parseTranslatedUnclamped(std::string_view originalUtf8, std::string_view translationUtf8);
// Attaches verified word timings from wordSource onto target when line count,
// exact trimmed text, and timestamps (within 100ms) match strictly.
void attachWords(Lyrics& target, const Lyrics& wordSource, std::int64_t shiftMs = 0);
void attachWordsUnclamped(Lyrics& target, const Lyrics& wordSource, std::int64_t shiftMs = 0);
// Local priority: a usable sidecar .lrc corrects embedded tags.
enum class Origin { None, File, Embedded };
struct Selected { Origin origin = Origin::None; Lyrics lyrics; };
Selected chooseLocal(const std::string* sidecarUtf8, const std::string* embeddedUtf8);
const char* originName(Origin origin);
}
