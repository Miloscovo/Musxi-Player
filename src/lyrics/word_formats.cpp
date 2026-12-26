#include "word_formats.hpp"
#include <algorithm>
#include <cctype>
#include <cstdio>
#include <cstdlib>
#include <vector>

namespace musxi::lyrics {
namespace {
constexpr std::size_t MaxWordSourceBytes = 512 * 1024;
constexpr std::size_t MaxSourceLines = 10000;

std::string_view trim(std::string_view s) {
    while (!s.empty() && std::isspace(static_cast<unsigned char>(s.front()))) s.remove_prefix(1);
    while (!s.empty() && std::isspace(static_cast<unsigned char>(s.back()))) s.remove_suffix(1);
    return s;
}

bool validText(std::string_view s) {
    if (s.size() > MaxWordSourceBytes) return false;
    for (std::size_t i = 0; i < s.size();) {
        const auto c = static_cast<unsigned char>(s[i]);
        if (c < 0x20 && c != '\t' && c != '\r' && c != '\n') return false;
        std::size_t extra = c < 0x80 ? 0 : (c >> 5) == 0x6 ? 1 : (c >> 4) == 0xE ? 2 : (c >> 3) == 0x1E ? 3 : 4;
        if (extra == 4 || (extra && (c < 0xC2 || c > 0xF4 || i + extra >= s.size()))) return false;
        std::uint32_t code = extra == 0 ? c : extra == 1 ? (c & 0x1F) : extra == 2 ? (c & 0x0F) : (c & 0x07);
        for (std::size_t k = 1; k <= extra; ++k) {
            const auto next = static_cast<unsigned char>(s[i + k]);
            if ((next & 0xC0) != 0x80) return false;
            code = (code << 6) | (next & 0x3F);
        }
        if ((extra == 2 && (code < 0x800 || (code >= 0xD800 && code < 0xE000))) ||
            (extra == 3 && (code < 0x10000 || code > 0x10FFFF))) return false;
        i += extra + 1;
    }
    return true;
}

void appendUtf8(std::string& out, std::uint32_t code) {
    if (code < 0x80) out += static_cast<char>(code);
    else if (code < 0x800) {
        out += static_cast<char>(0xC0 | (code >> 6));
        out += static_cast<char>(0x80 | (code & 0x3F));
    } else if (code < 0x10000) {
        out += static_cast<char>(0xE0 | (code >> 12));
        out += static_cast<char>(0x80 | ((code >> 6) & 0x3F));
        out += static_cast<char>(0x80 | (code & 0x3F));
    } else {
        out += static_cast<char>(0xF0 | (code >> 18));
        out += static_cast<char>(0x80 | ((code >> 12) & 0x3F));
        out += static_cast<char>(0x80 | ((code >> 6) & 0x3F));
        out += static_cast<char>(0x80 | (code & 0x3F));
    }
}

std::optional<std::int64_t> parseNumber(std::string_view s, std::size_t maxDigits = 10) {
    if (s.empty() || s.size() > maxDigits) return std::nullopt;
    std::int64_t val = 0;
    for (const char c : s) {
        if (c < '0' || c > '9') return std::nullopt;
        val = val * 10 + (c - '0');
        if (val > MaxWordTimeMs) return std::nullopt;
    }
    return val;
}

bool startsWithNoCase(std::string_view text, std::string_view prefix) {
    if (text.size() < prefix.size()) return false;
    for (std::size_t i = 0; i < prefix.size(); ++i) {
        if (std::tolower(static_cast<unsigned char>(text[i])) !=
            std::tolower(static_cast<unsigned char>(prefix[i]))) return false;
    }
    return true;
}

bool isMetaTag(std::string_view line, bool allowKana) {
    if (line.size() < 4 || line.front() != '[' || line.back() != ']') return false;
    const auto inner = line.substr(1, line.size() - 2);
    const auto colon = inner.find(':');
    if (colon == std::string_view::npos) return false;
    const auto key = inner.substr(0, colon);
    for (const auto* allowed : {"ti", "ar", "al", "by", "re", "ve", "length"}) {
        if (key.size() == std::char_traits<char>::length(allowed) && startsWithNoCase(key, allowed)) return true;
    }
    if (allowKana && key.size() == 4 && startsWithNoCase(key, "kana")) return true;
    return false;
}

bool isOffsetTagLine(std::string_view line) {
    if (line.size() < 9 || line.front() != '[' || line.back() != ']') return false;
    const auto inner = line.substr(1, line.size() - 2);
    return startsWithNoCase(inner, "offset:");
}

std::optional<std::int64_t> parseOffsetTag(std::string_view line) {
    if (!isOffsetTagLine(line)) return std::nullopt;
    const auto inner = line.substr(1, line.size() - 2);
    auto val = trim(inner.substr(7));
    bool neg = false;
    if (!val.empty() && (val.front() == '+' || val.front() == '-')) {
        neg = val.front() == '-';
        val.remove_prefix(1);
    }
    auto num = parseNumber(val, 7);
    if (!num) return std::nullopt;
    return neg ? -*num : *num;
}

bool parseLineHeader(std::string_view line, std::int64_t& start, std::int64_t& duration, std::string_view& body) {
    if (line.size() < 5 || line.front() != '[') return false;
    const auto close = line.find(']');
    if (close == std::string_view::npos) return false;
    const auto inner = line.substr(1, close - 1);
    const auto comma = inner.find(',');
    if (comma == std::string_view::npos) return false;
    auto s = parseNumber(inner.substr(0, comma));
    auto d = parseNumber(inner.substr(comma + 1));
    if (!s || !d || *s + *d > MaxWordTimeMs) return false;
    start = *s;
    duration = *d;
    body = line.substr(close + 1);
    return true;
}

std::optional<std::string> unescapeXml(std::string_view value) {
    std::string out;
    out.reserve(value.size());
    for (std::size_t i = 0; i < value.size(); ++i) {
        if (value[i] != '&') { out += value[i]; continue; }
        const auto end = value.find(';', i + 1);
        if (end == std::string_view::npos || end - i > 12) return std::nullopt;
        const auto name = value.substr(i + 1, end - i - 1);
        if (name == "amp") out += '&';
        else if (name == "lt") out += '<';
        else if (name == "gt") out += '>';
        else if (name == "quot") out += '"';
        else if (name == "apos") out += '\'';
        else if (name.size() >= 2 && name[0] == '#') {
            std::uint32_t code = 0;
            if (name[1] == 'x' || name[1] == 'X') {
                if (name.size() < 3 || name.size() > 8) return std::nullopt;
                for (std::size_t k = 2; k < name.size(); ++k) {
                    const char ch = name[k];
                    std::uint32_t d = 0;
                    if (ch >= '0' && ch <= '9') d = static_cast<std::uint32_t>(ch - '0');
                    else if (ch >= 'a' && ch <= 'f') d = static_cast<std::uint32_t>(ch - 'a' + 10);
                    else if (ch >= 'A' && ch <= 'F') d = static_cast<std::uint32_t>(ch - 'A' + 10);
                    else return std::nullopt;
                    code = (code << 4) | d;
                }
            } else {
                if (name.size() > 8) return std::nullopt;
                for (std::size_t k = 1; k < name.size(); ++k) {
                    const char ch = name[k];
                    if (ch < '0' || ch > '9') return std::nullopt;
                    code = code * 10 + static_cast<std::uint32_t>(ch - '0');
                }
            }
            if (code == 0 || code > 0x10FFFF || (code >= 0xD800 && code <= 0xDFFF)) return std::nullopt;
            appendUtf8(out, code);
        } else {
            return std::nullopt;
        }
        i = end;
    }
    return out;
}

std::optional<std::string> extractQrcXmlContent(std::string_view xml) {
    if (xml.find("<QrcInfos") == std::string_view::npos ||
        xml.size() < 11 || xml.substr(xml.size() - 11) != "</QrcInfos>") return std::nullopt;
    // Reject dangerous declarations (DOCTYPE/ENTITY/ELEMENT/ATTLIST) while skipping benign comments.
    for (std::size_t p = 0; (p = xml.find("<!", p)) != std::string_view::npos;) {
        if (xml.compare(p, 4, "<!--") == 0) {
            const auto end = xml.find("-->", p + 4);
            if (end == std::string_view::npos) return std::nullopt;
            p = end + 3;
            continue;
        }
        return std::nullopt;
    }
    const std::string_view attr = "LyricContent";
    std::optional<std::string_view> foundValue;
    for (std::size_t i = 0; i < xml.size();) {
        if (xml.compare(i, 4, "<!--") == 0) {
            const auto end = xml.find("-->", i + 4);
            if (end == std::string_view::npos) return std::nullopt;
            i = end + 3;
            continue;
        }
        if (xml[i] != '<') { ++i; continue; }
        ++i;
        if (i >= xml.size() || xml[i] == '/' || xml[i] == '?') { continue; }
        const std::size_t nameStart = i;
        while (i < xml.size() && !std::isspace(static_cast<unsigned char>(xml[i])) && xml[i] != '>' && xml[i] != '/') ++i;
        const std::string_view tagName = xml.substr(nameStart, i - nameStart);
        const bool isLyricTag = tagName.size() >= 6 && tagName.substr(0, 6) == "Lyric_";
        while (i < xml.size()) {
            while (i < xml.size() && std::isspace(static_cast<unsigned char>(xml[i]))) ++i;
            if (i >= xml.size()) return std::nullopt;
            if (xml[i] == '>') { ++i; break; }
            if (xml[i] == '/' && i + 1 < xml.size() && xml[i + 1] == '>') { i += 2; break; }
            const std::size_t attrStart = i;
            while (i < xml.size() && !std::isspace(static_cast<unsigned char>(xml[i])) && xml[i] != '=' && xml[i] != '>' && xml[i] != '/') ++i;
            const std::string_view attrName = xml.substr(attrStart, i - attrStart);
            if (attrName.empty()) return std::nullopt;
            while (i < xml.size() && std::isspace(static_cast<unsigned char>(xml[i]))) ++i;
            if (i >= xml.size() || xml[i] != '=') return std::nullopt;
            ++i;
            while (i < xml.size() && std::isspace(static_cast<unsigned char>(xml[i]))) ++i;
            if (i >= xml.size() || (xml[i] != '"' && xml[i] != '\'')) return std::nullopt;
            const char quote = xml[i++];
            const std::size_t valStart = i;
            const auto valEnd = xml.find(quote, valStart);
            if (valEnd == std::string_view::npos) return std::nullopt;
            if (isLyricTag && attrName == attr) {
                if (foundValue) return std::nullopt; // Duplicate LyricContent.
                foundValue = xml.substr(valStart, valEnd - valStart);
            }
            i = valEnd + 1;
        }
    }
    if (!foundValue) return std::nullopt;
    return unescapeXml(*foundValue);
}

bool looksLikeLrcTimestampPrefix(std::string_view s) {
    if (s.size() < 7 || s[0] != '[') return false;
    std::size_t i = 1;
    while (i < s.size() && s[i] >= '0' && s[i] <= '9') ++i;
    if (i == 1 || i >= s.size() || s[i] != ':') return false;
    ++i;
    if (i + 2 >= s.size() || s[i] < '0' || s[i] > '5' || s[i + 1] < '0' || s[i + 1] > '9') return false;
    i += 2;
    if (s[i] == '.') {
        ++i;
        std::size_t digits = 0;
        while (i < s.size() && s[i] >= '0' && s[i] <= '9' && digits < 3) { ++i; ++digits; }
        if (digits == 0) return false;
    }
    return i < s.size() && s[i] == ']';
}

bool looksLikeNumericTimingTag(std::string_view s, std::size_t open) {
    if (open >= s.size() || s[open] != '(') return false;
    std::size_t j = open + 1;
    if (j < s.size() && (s[j] == '+' || s[j] == '-')) ++j;
    const std::size_t digitsStart = j;
    while (j < s.size() && s[j] >= '0' && s[j] <= '9') ++j;
    if (j == digitsStart) return false;
    while (j < s.size() && std::isspace(static_cast<unsigned char>(s[j]))) ++j;
    return j < s.size() && s[j] == ',';
}

bool parseYrcTagAt(std::string_view body, std::size_t open, std::size_t& closeOut, std::int64_t& t, std::int64_t& d, std::int64_t& f) {
    if (open >= body.size() || body[open] != '(' || !looksLikeNumericTimingTag(body, open)) return false;
    // Bounded close search (3 x max 10-digit numbers + 2 commas + whitespace <= 35 bytes) keeps scanning strictly O(N).
    const auto relClose = body.substr(open + 1, 34).find(')');
    if (relClose == std::string_view::npos) return false;
    const auto close = open + 1 + relClose;
    const auto inner = body.substr(open + 1, close - open - 1);
    const auto c1 = inner.find(',');
    const auto c2 = c1 == std::string_view::npos ? std::string_view::npos : inner.find(',', c1 + 1);
    if (c1 == std::string_view::npos || c2 == std::string_view::npos || inner.find(',', c2 + 1) != std::string_view::npos) return false;
    const auto tv = parseNumber(inner.substr(0, c1));
    const auto dv = parseNumber(inner.substr(c1 + 1, c2 - c1 - 1));
    const auto fv = parseNumber(inner.substr(c2 + 1));
    if (!tv || !dv || !fv) return false;
    closeOut = close;
    t = *tv;
    d = *dv;
    f = *fv;
    return true;
}

bool hasBrokenParenTag(std::string_view s) {
    for (std::size_t i = 0; i < s.size(); ++i) {
        if (s[i] == '(' && looksLikeNumericTimingTag(s, i)) return true;
    }
    return false;
}

std::vector<Word> trimByteWords(std::string_view full, const std::vector<std::pair<std::pair<std::size_t, std::size_t>, std::pair<std::int64_t, std::int64_t>>>& raw, std::string& outDisplayed, bool validateSigned = true) {
    std::size_t left = 0, right = full.size();
    while (left < right && std::isspace(static_cast<unsigned char>(full[left]))) ++left;
    while (right > left && std::isspace(static_cast<unsigned char>(full[right - 1]))) --right;
    outDisplayed = std::string(full.substr(left, right - left));
    if (outDisplayed.empty() || raw.empty()) return {};
    std::vector<Word> result;
    result.reserve(raw.size());
    std::size_t covered = left;
    std::size_t utf16Cursor = 0;
    for (const auto& entry : raw) {
        const auto from = std::max(left, entry.first.first);
        const auto to = std::min(right, entry.first.second);
        if (to <= from) continue;
        if (from != covered) return {};
        const auto sOff = utf16Cursor;
        const auto eOff = sOff + utf16Length(full.substr(from, to - from));
        if (eOff <= sOff) return {};
        result.push_back({sOff, eOff, entry.second.first, entry.second.second});
        utf16Cursor = eOff;
        covered = to;
    }
    if (covered != right || result.empty()) return {};
    if (validateSigned) {
        std::vector<Word> check = result;
        for (auto& w : check) {
            w.startTimeMs = std::max<std::int64_t>(0, w.startTimeMs);
            w.endTimeMs = std::max(w.startTimeMs, w.endTimeMs);
        }
        return validWords(outDisplayed, check) ? result : std::vector<Word>{};
    }
    return validWords(outDisplayed, result) ? result : std::vector<Word>{};
}

std::string formatLrcTimestamp(std::int64_t ms) {
    char buf[32];
    const long long clamped = static_cast<long long>(std::max<std::int64_t>(0, ms));
    std::snprintf(buf, sizeof(buf), "[%02lld:%02lld.%03lld]", clamped / 60000, (clamped / 1000) % 60, clamped % 1000);
    return buf;
}

std::vector<std::string_view> splitLines(std::string_view text) {
    std::vector<std::string_view> out;
    for (std::size_t start = 0; start <= text.size();) {
        const auto end = text.find('\n', start);
        auto line = text.substr(start, end == std::string_view::npos ? text.size() - start : end - start);
        if (!line.empty() && line.back() == '\r') line.remove_suffix(1);
        out.push_back(line);
        if (end == std::string_view::npos) break;
        start = end + 1;
    }
    return out;
}
}

std::optional<Lyrics> parseQrcUnclamped(std::string_view utf8) {
    if (utf8.empty() || !validText(utf8)) return std::nullopt;
    if (utf8.size() >= 3 && utf8.substr(0, 3) == "\xEF\xBB\xBF") utf8.remove_prefix(3);
    utf8 = trim(utf8);
    std::string xmlDecoded;
    if (!utf8.empty() && utf8.front() == '<') {
        auto extracted = extractQrcXmlContent(utf8);
        if (!extracted || !validText(*extracted)) return std::nullopt;
        xmlDecoded = std::move(*extracted);
        utf8 = xmlDecoded;
    }
    const auto lines = splitLines(utf8);
    if (lines.size() > MaxSourceLines) return std::nullopt;
    std::int64_t offset = 0;
    for (const auto raw : lines) {
        if (auto off = parseOffsetTag(trim(raw))) offset = *off;
    }
    Lyrics result;
    std::size_t totalWords = 0;
    for (const auto raw : lines) {
        const auto line = trim(raw);
        if (line.empty() || isMetaTag(line, true) || isOffsetTagLine(line)) continue;
        std::int64_t start = 0, duration = 0;
        std::string_view body;
        if (!parseLineHeader(line, start, duration, body)) return std::nullopt;
        std::string full;
        std::vector<std::pair<std::pair<std::size_t, std::size_t>, std::pair<std::int64_t, std::int64_t>>> rawWords;
        std::size_t cursor = 0;
        std::size_t wordFrom = 0;
        std::int64_t lastAt = -1;
        while (cursor < body.size()) {
            const auto open = body.find('(', cursor);
            if (open == std::string_view::npos) break;
            if (!looksLikeNumericTimingTag(body, open)) {
                // Non-numeric literal parenthesis in lyric text; skip in O(1).
                full.append(body.substr(cursor, open - cursor + 1));
                cursor = open + 1;
                continue;
            }
            // Bounded close search (2 x max 10-digit numbers + 1 comma <= 21 bytes) keeps scanning strictly O(N).
            const auto relClose = body.substr(open + 1, 24).find(')');
            if (relClose == std::string_view::npos) {
                full.append(body.substr(cursor, open - cursor + 1));
                cursor = open + 1;
                continue;
            }
            const auto close = open + 1 + relClose;
            const auto inner = body.substr(open + 1, close - open - 1);
            const auto comma = inner.find(',');
            if (comma == std::string_view::npos || inner.find(',', comma + 1) != std::string_view::npos) {
                // Literal parenthesis in lyric text; advance past '('.
                full.append(body.substr(cursor, open - cursor + 1));
                cursor = open + 1;
                continue;
            }
            const auto at = parseNumber(inner.substr(0, comma));
            const auto len = parseNumber(inner.substr(comma + 1));
            if (!at || !len) {
                full.append(body.substr(cursor, open - cursor + 1));
                cursor = open + 1;
                continue;
            }
            full.append(body.substr(cursor, open - cursor));
            const std::size_t to = full.size();
            // Keep signed offset-adjusted times so shiftMs and 100ms alignment stay exact.
            const std::int64_t ws = *at - offset;
            const std::int64_t we = *at + *len - offset;
            if (*at < start || *at < lastAt || *at + *len > MaxWordTimeMs ||
                ws > MaxWordTimeMs || we > MaxWordTimeMs ||
                to == wordFrom || rawWords.size() >= MaxWordsPerLine || ++totalWords > MaxWordsPerDocument) {
                return std::nullopt;
            }
            rawWords.push_back({{wordFrom, to}, {ws, we}});
            wordFrom = to;
            lastAt = *at;
            cursor = close + 1;
        }
        full.append(body.substr(cursor));
        std::string displayed;
        auto words = trimByteWords(full, rawWords, displayed, true);
        if (displayed.empty()) continue;
        if (!rawWords.empty() && words.empty()) return std::nullopt;
        Line row;
        row.timeMs = start - offset;
        row.text = std::move(displayed);
        row.words = std::move(words);
        result.lines.push_back(std::move(row));
    }
    const bool hasUsableQrcWords = std::any_of(
        result.lines.begin(),
        result.lines.end(),
        [](const Line& line) { return !line.words.empty(); });
    if (totalWords == 0 || result.lines.empty() || !hasUsableQrcWords) return std::nullopt;
    std::stable_sort(result.lines.begin(), result.lines.end(), [](const Line& a, const Line& b) { return a.timeMs < b.timeMs; });
    result.kind = Kind::Synced;
    return result;
}

std::optional<Lyrics> parseQrc(std::string_view utf8) {
    auto res = parseQrcUnclamped(utf8);
    if (!res) return std::nullopt;
    clampLyrics(*res);
    return res;
}

YrcResult parseYrcUnclamped(std::string_view utf8) {
    YrcResult out;
    if (utf8.empty() || !validText(utf8)) return out;
    if (utf8.size() >= 3 && utf8.substr(0, 3) == "\xEF\xBB\xBF") utf8.remove_prefix(3);
    const auto lines = splitLines(utf8);
    if (lines.size() > MaxSourceLines) return out;
    std::int64_t offset = 0;
    for (const auto raw : lines) {
        if (auto off = parseOffsetTag(trim(raw))) offset = *off;
    }
    std::string canonical = "[offset:" + std::to_string(offset) + "]\n";
    std::size_t totalWords = 0;
    for (const auto raw : lines) {
        // Trim leading whitespace and trailing \r only; keep trailing spaces inside lyric body for trimByteWords.
        auto line = raw;
        while (!line.empty() && std::isspace(static_cast<unsigned char>(line.front()))) line.remove_prefix(1);
        const auto trimmed = trim(line);
        if (trimmed.empty() || isMetaTag(trimmed, false) || isOffsetTagLine(trimmed)) continue;
        // Skip NetEase JSON credit annotation lines without exposing links.
        if (trimmed.front() == '{' && trimmed.back() == '}') continue;
        std::int64_t start = 0, duration = 0;
        std::string_view body;
        if (!parseLineHeader(line, start, duration, body)) return YrcResult{};
        if (start >= 60000000 || start - offset > MaxWordTimeMs) return YrcResult{};
        std::string full;
        std::vector<std::pair<std::pair<std::size_t, std::size_t>, std::pair<std::int64_t, std::int64_t>>> rawWords;
        std::size_t cursor = 0;
        std::size_t searchFrom = 0;
        bool hasTag = false;
        std::int64_t curTime = -1, curEnd = -1, lastStart = -1;
        while (searchFrom < body.size()) {
            const auto open = body.find('(', searchFrom);
            if (open == std::string_view::npos) break;
            std::size_t close = 0;
            std::int64_t t = 0, d = 0, f = 0;
            if (!parseYrcTagAt(body, open, close, t, d, f)) {
                // Reject malformed numeric timing tags like "(-1,400,0)" or "(100,200)",
                // while treating literal parens like "(oh)", "(oh,yeah,hey)", or "(A(1400,400,0)B)" as lyric text.
                if (looksLikeNumericTimingTag(body, open)) return YrcResult{};
                searchFrom = open + 1;
                continue;
            }
            const auto part = body.substr(cursor, open - cursor);
            if (hasBrokenParenTag(part)) return YrcResult{};
            if (hasTag) {
                if (part.empty()) return YrcResult{};
                const std::size_t from = full.size();
                full.append(part);
                const std::int64_t ws = curTime - offset;
                const std::int64_t we = curEnd - offset;
                if (rawWords.size() >= MaxWordsPerLine || ++totalWords > MaxWordsPerDocument) return YrcResult{};
                rawWords.push_back({{from, full.size()}, {ws, we}});
            } else if (!part.empty()) {
                return YrcResult{};
            }
            if (t < start || t < lastStart || t + d > MaxWordTimeMs || t + d - offset > MaxWordTimeMs) return YrcResult{};
            curTime = t;
            curEnd = t + d;
            lastStart = t;
            hasTag = true;
            cursor = close + 1;
            searchFrom = cursor;
        }
        const auto tail = body.substr(cursor);
        if (hasBrokenParenTag(tail)) return YrcResult{};
        if (hasTag) {
            if (!tail.empty()) {
                const std::size_t from = full.size();
                full.append(tail);
                const std::int64_t ws = curTime - offset;
                const std::int64_t we = curEnd - offset;
                if (rawWords.size() >= MaxWordsPerLine || ++totalWords > MaxWordsPerDocument) return YrcResult{};
                rawWords.push_back({{from, full.size()}, {ws, we}});
            } else if (rawWords.empty()) {
                return YrcResult{};
            }
        } else {
            full.append(tail);
        }
        std::string displayed;
        auto words = trimByteWords(full, rawWords, displayed, true);
        if (displayed.empty()) continue;
        if (looksLikeLrcTimestampPrefix(displayed)) return YrcResult{};
        if (hasTag && words.empty()) return YrcResult{};
        if (out.lyrics.lines.size() >= 5000) return YrcResult{};
        Line row;
        row.timeMs = start - offset;
        row.text = displayed;
        row.words = std::move(words);
        out.lyrics.lines.push_back(std::move(row));
        canonical += formatLrcTimestamp(start) + displayed + "\n";
    }
    const bool hasUsableYrcWords = std::any_of(
        out.lyrics.lines.begin(),
        out.lyrics.lines.end(),
        [](const Line& line) { return !line.words.empty(); });
    if (out.lyrics.lines.empty() || totalWords == 0 || !hasUsableYrcWords || !validText(canonical)) return YrcResult{};
    std::stable_sort(out.lyrics.lines.begin(), out.lyrics.lines.end(), [](const Line& a, const Line& b) { return a.timeMs < b.timeMs; });
    // Verify canonical LRC round-trips losslessly through parseUnclamped (catches "[Verse:1]A", >999m, etc.).
    const auto reparsed = parseUnclamped(canonical);
    if (reparsed.kind != Kind::Synced || reparsed.lines.size() != out.lyrics.lines.size()) return YrcResult{};
    for (std::size_t i = 0; i < reparsed.lines.size(); ++i) {
        if (reparsed.lines[i].timeMs != out.lyrics.lines[i].timeMs ||
            reparsed.lines[i].text != out.lyrics.lines[i].text) {
            return YrcResult{};
        }
    }
    out.lyrics.kind = Kind::Synced;
    out.originalLrc = std::move(canonical);
    out.valid = true;
    return out;
}

YrcResult parseYrc(std::string_view utf8) {
    auto res = parseYrcUnclamped(utf8);
    if (res.valid) clampLyrics(res.lyrics);
    return res;
}

Lyrics parseWithWords(
    std::string_view originalText,
    std::string_view translationText,
    std::string_view wordFormat,
    std::string_view wordText,
    std::int64_t shiftMs) {
    auto lyrics = parseTranslatedUnclamped(originalText, translationText).lyrics;
    if (lyrics.kind != Kind::Synced) {
        clampLyrics(lyrics);
        return lyrics;
    }
    if (!wordFormat.empty() && !wordText.empty()) {
        std::optional<Lyrics> wordSource;
        if (wordFormat == "krc") {
            auto parsed = parseUnclamped(wordText);
            if (parsed.kind == Kind::Synced) wordSource = std::move(parsed);
        } else if (wordFormat == "qrc") {
            wordSource = parseQrcUnclamped(wordText);
        } else if (wordFormat == "yrc") {
            auto yrc = parseYrcUnclamped(wordText);
            if (yrc.valid) wordSource = std::move(yrc.lyrics);
        }
        if (wordSource) {
            attachWordsUnclamped(lyrics, *wordSource, 0);
        }
    }
    // Apply user shiftMs uniformly to ALL lines and ALL final words (endogenous & external) exactly once,
    // and enforce final document-level word count cap matching the frontend protocol.
    std::size_t finalWords = 0;
    for (auto& line : lyrics.lines) {
        line.timeMs += shiftMs;
        if (line.words.empty()) continue;
        if (finalWords + line.words.size() > MaxWordsPerDocument) {
            line.words.clear();
            continue;
        }
        bool ok = true;
        for (auto& word : line.words) {
            word.startTimeMs += shiftMs;
            word.endTimeMs += shiftMs;
            if (word.startTimeMs > MaxWordTimeMs || word.endTimeMs > MaxWordTimeMs || word.endTimeMs < word.startTimeMs) {
                ok = false;
                break;
            }
        }
        if (!ok) line.words.clear();
        else finalWords += line.words.size();
    }
    clampLyrics(lyrics);
    return lyrics;
}
}
