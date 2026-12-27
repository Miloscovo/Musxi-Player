#include "lyrics.hpp"
#include "krc.hpp"
#include "../cxx17_guard.hpp"
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <optional>
#include <unordered_set>

namespace musxi::lyrics {
namespace {
constexpr std::size_t MaxLines=5000;
constexpr std::int64_t TranslationWindowMs=100;
void appendUtf8(std::string& out,std::uint32_t code) {
    if(code<0x80)out+=static_cast<char>(code);
    else if(code<0x800) {out+=static_cast<char>(0xC0|(code>>6));out+=static_cast<char>(0x80|(code&0x3F));}
    else if(code<0x10000) {out+=static_cast<char>(0xE0|(code>>12));out+=static_cast<char>(0x80|((code>>6)&0x3F));out+=static_cast<char>(0x80|(code&0x3F));}
    else {out+=static_cast<char>(0xF0|(code>>18));out+=static_cast<char>(0x80|((code>>12)&0x3F));
        out+=static_cast<char>(0x80|((code>>6)&0x3F));out+=static_cast<char>(0x80|(code&0x3F));}
}
std::string fromUtf16(std::string_view bytes,bool little) {
    std::string out;
    const auto unit=[&](std::size_t i) {
        const auto a=static_cast<unsigned char>(bytes[i]),b=static_cast<unsigned char>(bytes[i+1]);
        return static_cast<std::uint32_t>(little?(a|(b<<8)):((a<<8)|b));
    };
    for(std::size_t i=0;i+1<bytes.size();i+=2) {
        auto code=unit(i);
        if(code>=0xD800 && code<0xDC00 && i+3<bytes.size()) {
            const auto low=unit(i+2);
            if(low>=0xDC00 && low<0xE000) {code=0x10000+((code-0xD800)<<10)+(low-0xDC00);i+=2;}
            else code=0xFFFD;
        } else if(code>=0xD800 && code<0xE000)code=0xFFFD;
        appendUtf8(out,code);
    }
    return out;
}
bool validUtf8(std::string_view s) {
    for(std::size_t i=0;i<s.size();) {
        const auto c=static_cast<unsigned char>(s[i]);
        std::size_t extra=c<0x80?0:(c>>5)==0x6?1:(c>>4)==0xE?2:(c>>3)==0x1E?3:4;
        if(extra==4 || (extra && (c<0xC2 || c>0xF4 || i+extra>=s.size())))return false;
        std::uint32_t code=extra==0?c:extra==1?(c&0x1F):extra==2?(c&0x0F):(c&0x07);
        for(std::size_t k=1;k<=extra;++k) {
            const auto next=static_cast<unsigned char>(s[i+k]);
            if((next&0xC0)!=0x80)return false;
            code=(code<<6)|(next&0x3F);
        }
        if((extra==2 && (code<0x800 || (code>=0xD800 && code<0xE000))) || (extra==3 && (code<0x10000 || code>0x10FFFF)))return false;
        i+=extra+1;
    }
    return true;
}
std::string_view trim(std::string_view s) {
    while(!s.empty() && std::isspace(static_cast<unsigned char>(s.front())))s.remove_prefix(1);
    while(!s.empty() && std::isspace(static_cast<unsigned char>(s.back())))s.remove_suffix(1);
    return s;
}
bool isBlankSlice(std::string_view s) {
    for(const unsigned char c:s)if(!std::isspace(c))return false;
    return true;
}
std::optional<std::int64_t> number(std::string_view s,std::size_t maxDigits) {
    if(s.empty() || s.size()>maxDigits)return std::nullopt;
    std::int64_t value=0;
    for(const char c:s) {if(c<'0' || c>'9')return std::nullopt;value=value*10+(c-'0');}
    return value;
}
// [mm:ss], [mm:ss.x], [mm:ss.xx], [mm:ss.xxx] and the rarer [mm:ss:xx].
std::optional<std::int64_t> timestamp(std::string_view tag) {
    const auto colon=tag.find(':');
    if(colon==std::string_view::npos)return std::nullopt;
    const auto minutes=number(tag.substr(0,colon),3);
    auto rest=tag.substr(colon+1);
    const auto dot=rest.find_first_of(".:");
    const auto seconds=number(rest.substr(0,dot),2);
    if(!minutes || !seconds || *seconds>=60)return std::nullopt;
    std::int64_t fraction=0;
    if(dot!=std::string_view::npos) {
        const auto digits=rest.substr(dot+1);
        const auto value=number(digits,3);
        if(!value)return std::nullopt;
        fraction=digits.size()==1?*value*100:digits.size()==2?*value*10:*value;
    }
    return (*minutes*60+*seconds)*1000+fraction;
}
struct KrcHeader { std::int64_t start=0; std::int64_t duration=0; };
// KRC line header: [startMs,durationMs].
std::optional<KrcHeader> krcLine(std::string_view tag) {
    const auto comma=tag.find(',');
    if(comma==std::string_view::npos)return std::nullopt;
    const auto start=number(tag.substr(0,comma),9),duration=number(tag.substr(comma+1),9);
    if(!start || !duration)return std::nullopt;
    return KrcHeader{*start,*duration};
}
struct KrcTag { std::int64_t offset=0; std::int64_t duration=0; };
std::optional<KrcTag> parseKrcTag(std::string_view inner) {
    const auto c1=inner.find(',');
    if(c1==std::string_view::npos)return std::nullopt;
    const auto c2=inner.find(',',c1+1);
    if(c2==std::string_view::npos || inner.find(',',c2+1)!=std::string_view::npos)return std::nullopt;
    const auto off=number(inner.substr(0,c1),9);
    const auto dur=number(inner.substr(c1+1,c2-c1-1),9);
    const auto flag=number(inner.substr(c2+1),9);
    if(!off || !dur || !flag)return std::nullopt;
    return KrcTag{*off,*dur};
}
bool isWordTagChar(char c) {
    return (c>='0' && c<='9') || c==':' || c=='.' || c==',';
}
// Matches a closed numeric word tag `<[0-9:.,]+>` starting at `pos` (`text[pos] == '<'`).
// Because `<` itself is not a word-tag char, intervals `(pos, j)` across distinct `<`
// positions are pairwise disjoint, guaranteeing strictly O(N) total scan time without
// truncating long literal `<...>` text or oversized malformed numeric tags.
std::optional<std::size_t> scanNumericAngleTag(std::string_view text,std::size_t pos) {
    if(pos>=text.size() || text[pos]!='<')return std::nullopt;
    std::size_t j=pos+1;
    while(j<text.size() && isWordTagChar(text[j]))++j;
    if(j>pos+1 && j<text.size() && text[j]=='>')return j;
    return std::nullopt;
}
// Removes enhanced LRC <mm:ss.xx> and KRC <offset,duration,0> word markers.
std::string stripWordTags(std::string_view text) {
    std::string out;
    for(std::size_t i=0;i<text.size();) {
        if(text[i]=='<') {
            if(const auto close=scanNumericAngleTag(text,i)) {i=*close+1;continue;}
        }
        out+=text[i++];
    }
    return std::string(trim(out));
}
// Collects UTF-16 code unit boundaries for every UTF-8 codepoint.
bool collectUtf16Boundaries(std::string_view utf8,std::unordered_set<std::size_t>& boundaries,std::size_t& totalLen) {
    boundaries.clear();
    totalLen=0;
    boundaries.insert(0);
    for(std::size_t i=0;i<utf8.size();) {
        const auto c=static_cast<unsigned char>(utf8[i]);
        std::size_t extra=c<0x80?0:(c>>5)==0x6?1:(c>>4)==0xE?2:(c>>3)==0x1E?3:4;
        if(extra==4 || (extra && (c<0xC2 || c>0xF4 || i+extra>=utf8.size())))return false;
        std::uint32_t code=extra==0?c:extra==1?(c&0x1F):extra==2?(c&0x0F):(c&0x07);
        for(std::size_t k=1;k<=extra;++k) {
            const auto next=static_cast<unsigned char>(utf8[i+k]);
            if((next&0xC0)!=0x80)return false;
            code=(code<<6)|(next&0x3F);
        }
        if((extra==2 && (code<0x800 || (code>=0xD800 && code<0xE000))) || (extra==3 && (code<0x10000 || code>0x10FFFF)))return false;
        totalLen+=(code>=0x10000?2:1);
        boundaries.insert(totalLen);
        i+=extra+1;
    }
    return true;
}
struct RawWordSpan {
    std::size_t byteStart=0;
    std::size_t byteEnd=0;
    std::int64_t startMs=0;
    std::int64_t endMs=0; // -1 means derive from next word/line (Enhanced LRC).
};
// Converts raw byte spans against untrimmed text into trimmed UTF-16 Word spans.
std::vector<Word> finalizeRawSpans(std::string_view untrimmed,const std::vector<RawWordSpan>& rawSpans,std::string_view& outTrimmed) {
    std::size_t left=0,right=untrimmed.size();
    while(left<right && std::isspace(static_cast<unsigned char>(untrimmed[left])))++left;
    while(right>left && std::isspace(static_cast<unsigned char>(untrimmed[right-1])))--right;
    outTrimmed=untrimmed.substr(left,right-left);
    if(outTrimmed.empty() || rawSpans.empty() || rawSpans.size()>MaxWordsPerLine)return {};
    std::vector<Word> result;
    result.reserve(rawSpans.size());
    std::size_t covered=left;
    std::size_t utf16Cursor=0;
    for(const auto& span:rawSpans) {
        const std::size_t from=std::max(left,span.byteStart);
        const std::size_t to=std::min(right,span.byteEnd);
        if(to<=from)continue;
        if(from!=covered)return {};
        const auto sOff=utf16Cursor;
        const auto delta=utf16Length(untrimmed.substr(from,to-from));
        const auto eOff=sOff+delta;
        if(eOff<=sOff)return {};
        result.push_back({sOff,eOff,span.startMs,span.endMs});
        utf16Cursor=eOff;
        covered=to;
    }
    if(covered!=right || result.empty())return {};
    return result;
}
// Parses KRC <offset,dur,flag> word timings for a single KRC line.
std::vector<Word> extractKrcWords(const KrcHeader& header,std::string_view payload,std::string& outText) {
    if(header.start>MaxWordTimeMs || header.duration>MaxWordTimeMs || header.start+header.duration>MaxWordTimeMs) {
        outText=stripWordTags(payload);
        return {};
    }
    std::string raw;
    std::vector<std::size_t> tagOffsets;
    std::vector<KrcTag> tags;
    bool ok=true;
    std::int64_t prevOff=-1;
    for(std::size_t i=0;i<payload.size();) {
        if(payload[i]=='<') {
            if(const auto close=scanNumericAngleTag(payload,i)) {
                const auto inner=payload.substr(i+1,*close-i-1);
                if(auto tag=parseKrcTag(inner)) {
                    if(tag->offset<prevOff || tag->offset>MaxWordTimeMs || tag->duration>MaxWordTimeMs || tag->offset+tag->duration>header.duration || tags.size()>=MaxWordsPerLine) {
                        ok=false;
                    }
                    prevOff=tag->offset;
                    tagOffsets.push_back(raw.size());
                    tags.push_back(*tag);
                    i=*close+1;
                    continue;
                }
                ok=false;
                i=*close+1;
                continue;
            }
        }
        raw+=payload[i++];
    }
    if(!ok || tags.empty()) {
        outText=stripWordTags(payload);
        return {};
    }
    // Text before first word tag must be blank.
    if(!isBlankSlice(std::string_view(raw).substr(0,tagOffsets[0]))) {
        outText=std::string(trim(raw));
        return {};
    }
    std::vector<RawWordSpan> spans;
    spans.reserve(tags.size());
    for(std::size_t i=0;i<tags.size();++i) {
        const std::size_t s=tagOffsets[i];
        const std::size_t e=(i+1<tags.size()?tagOffsets[i+1]:raw.size());
        spans.push_back({s,e,header.start+tags[i].offset,header.start+tags[i].offset+tags[i].duration});
    }
    std::string_view trimmedView;
    auto words=finalizeRawSpans(raw,spans,trimmedView);
    outText=std::string(trimmedView);
    if(!validWords(outText,words))return {};
    return words;
}
// Parses Enhanced LRC <mm:ss.xx> word timings for a single LRC line.
std::vector<Word> extractEnhancedLrcWords(std::string_view payload,std::string& outText) {
    std::string raw;
    std::vector<std::size_t> tagOffsets;
    std::vector<std::int64_t> times;
    bool ok=true;
    std::int64_t prevTime=-1;
    for(std::size_t i=0;i<payload.size();) {
        if(payload[i]=='<') {
            if(const auto close=scanNumericAngleTag(payload,i)) {
                const auto inner=payload.substr(i+1,*close-i-1);
                if(auto t=timestamp(inner)) {
                    if(*t<prevTime || *t>MaxWordTimeMs || times.size()>=MaxWordsPerLine)ok=false;
                    prevTime=*t;
                    tagOffsets.push_back(raw.size());
                    times.push_back(*t);
                    i=*close+1;
                    continue;
                }
                ok=false;
                i=*close+1;
                continue;
            }
        }
        raw+=payload[i++];
    }
    if(!ok || times.empty()) {
        outText=stripWordTags(payload);
        return {};
    }
    if(!isBlankSlice(std::string_view(raw).substr(0,tagOffsets[0]))) {
        outText=std::string(trim(raw));
        return {};
    }
    std::vector<RawWordSpan> spans;
    spans.reserve(times.size());
    for(std::size_t i=0;i<times.size();++i) {
        const std::size_t s=tagOffsets[i];
        const std::size_t e=(i+1<times.size()?tagOffsets[i+1]:raw.size());
        const std::int64_t endMs=(i+1<times.size()?times[i+1]:-1);
        spans.push_back({s,e,times[i],endMs});
    }
    std::string_view trimmedView;
    auto words=finalizeRawSpans(raw,spans,trimmedView);
    outText=std::string(trimmedView);
    // Validate ranges; endTimeMs == -1 for last word is filled after sorting lines.
    if(words.empty())return {};
    std::unordered_set<std::size_t> boundaries;
    std::size_t totalLen=0;
    if(!collectUtf16Boundaries(outText,boundaries,totalLen))return {};
    std::size_t covered=0;
    for(const auto& w:words) {
        if(w.textStart!=covered || w.textEnd<=w.textStart || w.textEnd>totalLen ||
           !boundaries.count(w.textStart) || !boundaries.count(w.textEnd))return {};
        covered=w.textEnd;
    }
    if(covered!=totalLen)return {};
    return words;
}
}
const char* kindName(Kind kind) {return kind==Kind::Synced?"synced":kind==Kind::Plain?"plain":"none";}
const char* originName(Origin origin) {return origin==Origin::File?"lrc-file":origin==Origin::Embedded?"embedded":"";}
std::size_t utf16Length(std::string_view utf8) {
    std::size_t len=0;
    for(std::size_t i=0;i<utf8.size();) {
        const auto c=static_cast<unsigned char>(utf8[i]);
        std::size_t extra=c<0x80?0:(c>>5)==0x6?1:(c>>4)==0xE?2:(c>>3)==0x1E?3:4;
        if(extra==4 || i+extra>=utf8.size())return len;
        len+=(extra==3?2:1);
        i+=extra+1;
    }
    return len;
}
bool validWords(std::string_view utf8Text,const std::vector<Word>& words) {
    if(words.empty())return true;
    if(words.size()>MaxWordsPerLine)return false;
    std::unordered_set<std::size_t> boundaries;
    std::size_t totalLen=0;
    if(!collectUtf16Boundaries(utf8Text,boundaries,totalLen))return false;
    std::size_t covered=0;
    std::int64_t prevStart=-1;
    for(const auto& w:words) {
        if(w.textStart!=covered || w.textEnd<=w.textStart || w.textEnd>totalLen ||
           w.startTimeMs<0 || w.startTimeMs>MaxWordTimeMs ||
           w.endTimeMs<w.startTimeMs || w.endTimeMs>MaxWordTimeMs ||
           w.startTimeMs<prevStart ||
           !boundaries.count(w.textStart) || !boundaries.count(w.textEnd))return false;
        covered=w.textEnd;
        prevStart=w.startTimeMs;
    }
    return covered==totalLen;
}
bool normalizeText(std::string& bytes) {
    if(bytes.size()>=3 && bytes.compare(0,3,"\xEF\xBB\xBF")==0) {bytes.erase(0,3);return validUtf8(bytes);}
    if(bytes.size()>=2 && (bytes.compare(0,2,"\xFF\xFE")==0 || bytes.compare(0,2,"\xFE\xFF")==0)) {
        bytes=fromUtf16(std::string_view(bytes).substr(2),bytes[0]=='\xFF');return true;
    }
    return validUtf8(bytes);
}
namespace {
// QQ writes "//" for lines it does not translate; credits are often copied verbatim.
bool translationText(const std::string& text,const std::string& original) {
    return !text.empty() && text!="//" && text!=original;
}
}
// Synced times keep the [offset:] shift and may be negative so that
// alignment never collapses early lines/words onto 0 before shiftMs.
Lyrics parseUnclamped(std::string_view text) {
    struct TimedRow { Line line; bool enhancedOpen=false; };
    std::vector<TimedRow> timed;std::vector<std::string> plain;std::int64_t offset=0;
    for(std::size_t start=0;start<text.size() && timed.size()<MaxLines;) {
        auto end=text.find('\n',start);if(end==std::string_view::npos)end=text.size();
        auto line=trim(text.substr(start,end-start));start=end+1;
        std::vector<std::int64_t> times;bool tagged=false;
        std::optional<KrcHeader> krcHdr;
        while(!line.empty() && line.front()=='[') {
            const auto close=line.find(']');
            if(close==std::string_view::npos)break;
            const auto tag=trim(line.substr(1,close-1));
            if(auto time=timestamp(tag))times.push_back(*time);
            else if(auto krc=krcLine(tag)) {times.push_back(krc->start);krcHdr=krc;}
            else if(tag.size()>7 && tag.substr(0,7)=="offset:") {
                auto value=trim(tag.substr(7));const bool negative=!value.empty() && value.front()=='-';
                if(!value.empty() && (value.front()=='-' || value.front()=='+'))value.remove_prefix(1);
                if(auto parsed=number(value,7))offset=negative?-*parsed:*parsed;
            } else if(tag.find(':')==std::string_view::npos)break; // Literal bracketed lyric text.
            tagged=true;line=trim(line.substr(close+1));
        }
        std::string content;
        std::vector<Word> lineWords;
        bool enhancedOpen=false;
        if(!times.empty() && krcHdr) {
            lineWords=extractKrcWords(*krcHdr,line,content);
        } else if(!times.empty() && times.size()==1 && line.find('<')!=std::string_view::npos) {
            lineWords=extractEnhancedLrcWords(line,content);
            enhancedOpen=!lineWords.empty() && lineWords.back().endTimeMs<0;
        } else {
            content=stripWordTags(line);
        }
        if(!times.empty()) {
            for(const auto time:times) {
                Line row;row.timeMs=time;row.text=content;
                if(times.size()==1)row.words=lineWords;
                timed.push_back({std::move(row),times.size()==1 && enhancedOpen});
            }
        } else if(!tagged && !content.empty() && plain.size()<MaxLines)plain.push_back(std::move(content));
    }
    Lyrics result;
    if(std::any_of(timed.begin(),timed.end(),[](const TimedRow& row){return !row.line.text.empty();})) {
        // A positive LRC offset shows lyrics earlier.
        for(auto& row:timed) {
            row.line.timeMs-=offset;
            for(auto& w:row.line.words) {
                w.startTimeMs-=offset;
                if(row.enhancedOpen && w.endTimeMs<0)continue;
                w.endTimeMs-=offset;
            }
        }
        std::stable_sort(timed.begin(),timed.end(),[](const TimedRow& a,const TimedRow& b){return a.line.timeMs<b.line.timeMs;});
        // Resolve Enhanced LRC trailing word endTimeMs using the explicit enhancedOpen flag (never negative KRC end times).
        std::size_t totalWords=0;
        result.lines.reserve(timed.size());
        for(std::size_t i=0;i<timed.size();++i) {
            auto& ws=timed[i].line.words;
            if(!ws.empty()) {
                if(timed[i].enhancedOpen) {
                    const auto lastStart=ws.back().startTimeMs;
                    std::int64_t nextEnd=lastStart+800;
                    if(i+1<timed.size() && timed[i+1].line.timeMs>lastStart && timed[i+1].line.timeMs-lastStart<=15000)
                        nextEnd=timed[i+1].line.timeMs;
                    ws.back().endTimeMs=nextEnd;
                }
                if(totalWords+ws.size()>MaxWordsPerDocument)ws.clear();
                else totalWords+=ws.size();
            }
            result.lines.push_back(std::move(timed[i].line));
        }
        result.kind=Kind::Synced;
    } else if(!plain.empty()) {
        result.kind=Kind::Plain;
        for(auto& row:plain)result.lines.push_back({0,std::move(row)});
    }
    return result;
}
void clampLyrics(Lyrics& lyrics) {
    for(auto& line:lyrics.lines) {
        line.timeMs=std::max<std::int64_t>(0,line.timeMs);
        if(line.words.empty())continue;
        for(auto& w:line.words) {
            w.startTimeMs=std::max<std::int64_t>(0,w.startTimeMs);
            w.endTimeMs=std::max(w.startTimeMs,w.endTimeMs);
        }
        if(!validWords(line.text,line.words))line.words.clear();
    }
}
Lyrics parse(std::string_view text) {auto result=parseUnclamped(text);clampLyrics(result);return result;}
void attachWordsUnclamped(Lyrics& target,const Lyrics& wordSource,std::int64_t shiftMs) {
    if(target.kind!=Kind::Synced || wordSource.kind!=Kind::Synced || target.lines.size()!=wordSource.lines.size())return;
    for(std::size_t i=0;i<target.lines.size();++i) {
        if(target.lines[i].text!=wordSource.lines[i].text ||
           std::abs(target.lines[i].timeMs-wordSource.lines[i].timeMs)>TranslationWindowMs)return;
    }
    std::size_t totalWords=0;
    for(const auto& line:target.lines)totalWords+=line.words.size();
    for(std::size_t i=0;i<target.lines.size();++i) {
        const auto& src=wordSource.lines[i].words;
        if(src.empty())continue;
        const std::size_t nextTotal=totalWords-target.lines[i].words.size()+src.size();
        if(nextTotal>MaxWordsPerDocument)continue;
        std::vector<Word> shifted;
        shifted.reserve(src.size());
        bool ok=true;
        for(const auto& w:src) {
            const std::int64_t s=w.startTimeMs+shiftMs;
            const std::int64_t e=w.endTimeMs+shiftMs;
            if(s>MaxWordTimeMs || e>MaxWordTimeMs || e<s) {ok=false;break;}
            shifted.push_back({w.textStart,w.textEnd,s,e});
        }
        if(ok) {
            totalWords=nextTotal;
            target.lines[i].words=std::move(shifted);
        }
    }
}
void attachWords(Lyrics& target,const Lyrics& wordSource,std::int64_t shiftMs) {
    attachWordsUnclamped(target,wordSource,shiftMs);
    clampLyrics(target);
}
bool sameOriginal(std::string_view first,std::string_view second) {
    const auto a=parseUnclamped(first),b=parseUnclamped(second);
    if(a.kind!=Kind::Synced || b.kind!=Kind::Synced || a.lines.size()!=b.lines.size())return false;
    for(std::size_t i=0;i<a.lines.size();++i)
        if(a.lines[i].text!=b.lines[i].text || std::abs(a.lines[i].timeMs-b.lines[i].timeMs)>TranslationWindowMs)return false;
    return true;
}
bool retimeKrc(KrcLyrics& krc,std::string_view target) {
    if(!sameOriginal(target,krc.original))return false;
    if(krc.state!=Translation::Available)return true;
    const auto original=parseUnclamped(target),translated=parseUnclamped(krc.translation);
    if(translated.lines.size()!=original.lines.size())return false;
    const auto offset=std::max<std::int64_t>(0,-original.lines.front().timeMs);
    std::string text="[offset:"+std::to_string(offset)+"]\n";
    for(std::size_t i=0;i<original.lines.size();++i) {
        const auto ms=original.lines[i].timeMs+offset;
        if(ms>=60000000)return false;
        // Explicit placeholders retain every nonempty original's matching slot.
        const auto content=original.lines[i].text.empty()?std::string{}:
            translated.lines[i].text.empty()?std::string{"//"}:translated.lines[i].text;
        text+='['+std::to_string(ms/60000)+':'+std::to_string(ms/1000%60)+'.'+
            (ms%1000<100?"0":"")+(ms%1000<10?"0":"")+std::to_string(ms%1000)+']'+content+'\n';
    }
    krc.translation=std::move(text);return true;
}
Translated parseTranslatedUnclamped(std::string_view originalText,std::string_view translationText_) {
    Translated result{parseUnclamped(originalText)};
    auto& lines=result.lyrics.lines;
    const auto translation=parseUnclamped(translationText_);
    if(result.lyrics.kind==Kind::Synced && translation.kind==Kind::Synced) {
        // Both lists are time-sorted; equal timestamps pair in their file order.
        std::size_t first=0;
        std::vector<bool> consumed(lines.size(),false);
        for(const auto& row:translation.lines) {
            if(row.text.empty())continue;
            const bool candidate=row.text!="//";
            if(candidate)++result.candidates;
            while(first<lines.size() && lines[first].timeMs<row.timeMs-TranslationWindowMs)++first;
            std::size_t best=lines.size();std::int64_t distance=TranslationWindowMs+1;
            for(auto i=first;i<lines.size() && lines[i].timeMs<=row.timeMs+TranslationWindowMs;++i) {
                const auto gap=std::abs(lines[i].timeMs-row.timeMs);
                if(!lines[i].text.empty() && !consumed[i] && gap<distance) {best=i;distance=gap;}
            }
            if(best==lines.size())continue;
            consumed[best]=true;
            if(!candidate)continue;
            if(translationText(row.text,lines[best].text)) {lines[best].translation=row.text;++result.matched;}
            else --result.candidates; // A copied credit line is not a missed translation.
        }
    }
    return result;
}
Translated parse(std::string_view originalText,std::string_view translationText_,std::int64_t shiftMs) {
    auto result=parseTranslatedUnclamped(originalText,translationText_);
    auto& lines=result.lyrics.lines;
    if(result.lyrics.kind==Kind::Synced) {
        for(auto& line:lines) {
            line.timeMs+=shiftMs;
            for(auto& w:line.words) {
                w.startTimeMs+=shiftMs;
                w.endTimeMs+=shiftMs;
            }
        }
    }
    clampLyrics(result.lyrics);return result;
}
Selected chooseLocal(const std::string* sidecar,const std::string* embedded) {
    if(sidecar) {auto parsed=parse(*sidecar);if(parsed.kind!=Kind::None)return {Origin::File,std::move(parsed)};}
    if(embedded) {auto parsed=parse(*embedded);if(parsed.kind!=Kind::None)return {Origin::Embedded,std::move(parsed)};}
    return {};
}
}
