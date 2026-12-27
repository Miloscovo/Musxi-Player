#include "../src/lyrics/lyrics.hpp"
#include "../src/lyrics/word_formats.hpp"
#include <iostream>
#include <stdexcept>
#include <string>
void require(bool ok,const char* message) {if(!ok) throw std::runtime_error(message);}
using namespace musxi::lyrics;
// Core-only parser contract: portable C++17, no Windows, FFmpeg or network.
int main() {
    try {
    auto lrc=parse("[ti:Song]\r\n[ar:Artist]\r\n[00:01.50]First\r\n[00:03.123][00:10.2]Repeat\r\n[00:05:40]Colon fraction\r\n");
    require(lrc.kind==Kind::Synced && lrc.lines.size()==4,"synced line count");
    require(lrc.lines[0].timeMs==1500 && lrc.lines[0].text=="First","two-digit fraction");
    require(lrc.lines[1].timeMs==3123 && lrc.lines[1].text=="Repeat","three-digit fraction");
    require(lrc.lines[2].timeMs==5400 && lrc.lines[2].text=="Colon fraction","colon fraction");
    require(lrc.lines[3].timeMs==10200 && lrc.lines[3].text=="Repeat","multiple timestamps or sorting");
    auto offset=parse("[offset:+500]\n[00:01.00]Early\n[00:00.20]Clamped\n");
    require(offset.lines[0].timeMs==0 && offset.lines[1].timeMs==500,"positive offset");
    require(parse("[offset:-250]\n[00:01.00]Late").lines[0].timeMs==1250,"negative offset");
    auto spacer=parse("[00:01.00]Intro\n[00:02.00]\n[00:03.00]Verse");
    require(spacer.lines.size()==3 && spacer.lines[1].text.empty(),"blank spacer line dropped");
    require(parse("[00:01.00]\n[00:02.00]").kind==Kind::None,"timestamps without text treated as lyrics");
    auto enhanced=parse("[00:01.00]<00:01.00>Word <00:01.50>by <00:02.00>word");
    require(enhanced.lines[0].text=="Word by word","enhanced LRC word tags kept");
    auto krc=parse("[id:$00000000]\n[language:eyJjb250ZW50IjpbXX0=]\n[1200,2000]<0,400,0>Hel<400,600,0>lo\n[3500,900]<0,900,0>World");
    require(krc.kind==Kind::Synced && krc.lines.size()==2,"KRC line count");
    require(krc.lines[0].timeMs==1200 && krc.lines[0].text=="Hello" && krc.lines[1].timeMs==3500,"KRC line timing");
    require(krc.lines[0].words.size()==2,"KRC word count");
    require(krc.lines[0].words[0].textStart==0 && krc.lines[0].words[0].textEnd==3 &&
        krc.lines[0].words[0].startTimeMs==1200 && krc.lines[0].words[0].endTimeMs==1600,"KRC first word");
    require(krc.lines[0].words[1].textStart==3 && krc.lines[0].words[1].textEnd==5 &&
        krc.lines[0].words[1].startTimeMs==1600 && krc.lines[0].words[1].endTimeMs==2200,"KRC second word");
    auto krcEmoji=parse("[1000,1000]<0,400,0>Hi<400,300,0>\xF0\x9F\x98\x80<700,300,0>!");
    require(krcEmoji.lines[0].words.size()==3 && krcEmoji.lines[0].words[1].textStart==2 &&
        krcEmoji.lines[0].words[1].textEnd==4 && krcEmoji.lines[0].words[2].textStart==4 &&
        krcEmoji.lines[0].words[2].textEnd==5,"KRC UTF-16 emoji surrogate range");
    auto enhWords=parse("[00:01.00]<00:01.00>Word <00:01.50>by <00:02.00>word\n[00:03.20]Next");
    require(enhWords.lines[0].words.size()==3 && enhWords.lines[0].words[0].startTimeMs==1000 &&
        enhWords.lines[0].words[0].endTimeMs==1500 && enhWords.lines[0].words[2].endTimeMs==3200,"Enhanced LRC word timings");
    auto qrc=parseQrc("<QrcInfos><Lyric_1 LyricType=\"1\" LyricContent=\"[kana:foo]\n[1000,1000]Hel(1000,400)lo(1400,600)\n[2000,1000]\xE4\xBD\xA0(2000,500)\xE5\xA5\xBD(2500,500)\"/></QrcInfos>");
    require(qrc && qrc->lines.size()==2 && qrc->lines[0].words.size()==2 &&
        qrc->lines[0].words[0].startTimeMs==1000 && qrc->lines[0].words[1].endTimeMs==2000,"QRC XML parsing");
    require(qrc->lines[1].words.size()==2 && qrc->lines[1].words[0].textStart==0 && qrc->lines[1].words[0].textEnd==1 &&
        qrc->lines[1].words[1].textEnd==2,"QRC CJK UTF-16 range");
    require(!parseQrc("<!DOCTYPE x><QrcInfos LyricContent=\"[0,1]a(0,1)\"></QrcInfos>"),"QRC DTD rejected");
    auto yrc=parseYrc("{\"t\":0,\"c\":[{\"tx\":\"credit\"}]}\n[1000,1000](1000,400,0)Hel(1400,600,0)lo\n[2500,900](2500,900,0)World");
    require(yrc.valid && yrc.lyrics.lines.size()==2 && yrc.lyrics.lines[0].words.size()==2 &&
        yrc.lyrics.lines[0].words[0].startTimeMs==1000 && yrc.lyrics.lines[0].words[1].endTimeMs==2000,"YRC parsing");
    auto yrcWithTrans=parseWithWords(yrc.originalLrc,"[00:01.000]\xE4\xBD\xA0\xE5\xA5\xBD","yrc",
        "[1000,1000](1000,400,0)Hel(1400,600,0)lo\n[2500,900](2500,900,0)World",500);
    require(yrcWithTrans.lines[0].translation=="\xE4\xBD\xA0\xE5\xA5\xBD" &&
        yrcWithTrans.lines[0].words.size()==2 && yrcWithTrans.lines[0].words[0].startTimeMs==1500,"YRC shift and translation");
    require(!parseYrc("[1000,500]untimed(1000,500,0)word").valid,"YRC untimed prefix rejected");
    require(!parseYrc("[1000,500][00:01.00]text(1000,500,0)x").valid,"YRC LRC prefix rejected");
    auto mismatched=parseWithWords("[00:01.00]Different","","qrc","[1000,1000]Hel(1000,400)lo(1400,600)");
    require(mismatched.lines[0].words.empty(),"mismatched word source dropped");
    auto qrcBom=parseQrc("\xEF\xBB\xBF[offset:10000000]\n[1000,1000]Hel(1000,400)lo(1400,600)");
    require(qrcBom && qrcBom->lines[0].timeMs==1000,"QRC BOM and 8-digit offset limit");
    auto yrcBom=parseYrc("\xEF\xBB\xBF[offset:10000000]\n[1000,1000](1000,400,0)Hel(1400,600,0)lo");
    require(yrcBom.valid && yrcBom.lyrics.lines[0].timeMs==1000,"YRC BOM and 8-digit offset limit");
    // P1-04: Positive file offset + positive user shift must preserve negative signed times before clamping.
    auto signedShift=parseWithWords("[offset:500]\n[00:00.10]A","","yrc","[offset:500]\n[100,600](100,600,0)A",500);
    require(signedShift.lines[0].timeMs==100 && signedShift.lines[0].words.size()==1 &&
        signedShift.lines[0].words[0].startTimeMs==100 && signedShift.lines[0].words[0].endTimeMs==700,
        "signed offset + shiftMs keeps line and word aligned");
    // P2-01: Negative KRC end time after positive [offset:] must NOT be overwritten with +800ms.
    auto krcNegEnd=parse("[offset:500]\n[100,100]<0,100,0>A");
    require(krcNegEnd.lines[0].words.size()==1 &&
        krcNegEnd.lines[0].words[0].startTimeMs==0 && krcNegEnd.lines[0].words[0].endTimeMs==0,
        "KRC negative end time preserved instead of enhanced LRC +800ms");
    // P2-02: YRC literal parentheses and trailing whitespace do not invalidate the document.
    auto yrcParen=parseYrc("[1000,800](1000,400,0)A(oh)(1400,400,0)B   ");
    require(yrcParen.valid && yrcParen.lyrics.lines[0].text=="A(oh)B" &&
        yrcParen.lyrics.lines[0].words.size()==2,"YRC literal paren and trailing space");
    // P2-03: YRC canonical round-trip rejects texts swallowed as LRC meta tags.
    require(!parseYrc("[1000,500](1000,500,0)[Verse:1]A\n[2000,500](2000,500,0)B").valid,
        "YRC canonical round-trip rejects bracket-colon prefix");
    // P2-04: QRC XML ignores Other-LyricContent and allows benign XML comments.
    require(!parseQrc("<QrcInfos><Lyric_1 Other-LyricContent=\"[1000,500]A(1000,500)\"/></QrcInfos>"),
        "QRC ignores Other-LyricContent");
    auto qrcComment=parseQrc("<!-- benign --><QrcInfos><Lyric_1 LyricContent=\"[1000,500]A(1000,500)\"/></QrcInfos>");
    require(qrcComment && qrcComment->lines.size()==1,"QRC allows benign XML comment");
    // R2 P1-01: Endogenous Enhanced LRC word timings must shift once with shiftMs (+500 / -500 / external mismatch).
    auto enhPosShift=parseWithWords("[00:01.00]<00:01.00>A<00:01.50>B","","","",500);
    require(enhPosShift.lines[0].timeMs==1500 && enhPosShift.lines[0].words.size()==2 &&
        enhPosShift.lines[0].words[0].startTimeMs==1500 && enhPosShift.lines[0].words[0].endTimeMs==2000 &&
        enhPosShift.lines[0].words[1].startTimeMs==2000,"Enhanced LRC positive shiftMs");
    auto enhNegShift=parseWithWords("[00:01.00]<00:01.00>A<00:01.50>B","","","",-500);
    require(enhNegShift.lines[0].timeMs==500 && enhNegShift.lines[0].words.size()==2 &&
        enhNegShift.lines[0].words[0].startTimeMs==500 && enhNegShift.lines[0].words[0].endTimeMs==1000 &&
        enhNegShift.lines[0].words[1].startTimeMs==1000,"Enhanced LRC negative shiftMs");
    auto enhMismatch=parseWithWords("[00:01.00]<00:01.00>A<00:01.50>B","","qrc","[1000,1000]Other(1000,1000)",500);
    require(enhMismatch.lines[0].timeMs==1500 && enhMismatch.lines[0].words.size()==2 &&
        enhMismatch.lines[0].words[0].startTimeMs==1500,"Enhanced LRC fallback shiftMs on QRC mismatch");
    auto mixedShift=parseWithWords("[00:01.00]<00:01.00>A<00:01.50>B\n[00:03.00]C","","qrc","[1000,1000]AB(1000,1000)\n[3000,500]C(3000,500)",400);
    require(mixedShift.lines[0].timeMs==1400 && mixedShift.lines[0].words[0].startTimeMs==1400 &&
        mixedShift.lines[1].timeMs==3400 && mixedShift.lines[1].words[0].startTimeMs==3400,"mixed endogenous/external shiftMs");
    // R2 P2-02: YRC literal parens with two commas and cross-word parens; malformed numeric tags still rejected.
    auto yrcCommas=parseYrc("[1000,800](1000,400,0)A(oh,yeah,hey)(1400,400,0)B");
    require(yrcCommas.valid && yrcCommas.lyrics.lines[0].text=="A(oh,yeah,hey)B" &&
        yrcCommas.lyrics.lines[0].words.size()==2,"YRC literal paren with two commas");
    auto yrcCross=parseYrc("[1000,800](1000,400,0)(A(1400,400,0)B)");
    require(yrcCross.valid && yrcCross.lyrics.lines[0].text=="(AB)" &&
        yrcCross.lyrics.lines[0].words.size()==2,"YRC cross-word literal paren");
    require(!parseYrc("[1000,800](-1,400,0)A").valid,"YRC rejects malformed negative timing tag");
    require(!parseYrc("[1000,800](100,200)A").valid,"YRC rejects malformed two-value numeric tag");
    // R3 P2-02: YRC with only whitespace timed word followed by untimed line must return invalid.
    require(!parseYrc("[1000,100](1000,100,0)   \n[2000,200]A").valid,
        "YRC whitespace-only timed word does not masquerade as valid word track");
    // R3 P2-03: Many unclosed literal '(' after valid word tag must stay fast and valid (O(N)).
    const std::string manyParens="[1000,1000](1000,1000,0)A"+std::string(8000,'(');
    auto parenStress=parseYrc(manyParens);
    require(parenStress.valid && parenStress.lyrics.lines[0].words.size()==1,
        "YRC handles long unclosed literal parenthesis run linearly");
    // R4 P2-01: QRC literal '(' run before valid tag, YRC trailing '<' run canonical round-trip, and plain LRC '<' run stay O(N).
    const std::string qrcManyParens="[1000,1000]"+std::string(8000,'(')+"A(1000,100)";
    auto qrcParenStress=parseQrc(qrcManyParens);
    require(qrcParenStress && qrcParenStress->lines.size()==1 && qrcParenStress->lines[0].words.size()==1 &&
        qrcParenStress->lines[0].text==std::string(8000,'(')+"A",
        "QRC handles long literal parenthesis run linearly");
    const std::string yrcManyAngles="[1000,1000](1000,1000,0)A"+std::string(8000,'<');
    auto yrcAngleStress=parseYrc(yrcManyAngles);
    require(yrcAngleStress.valid && yrcAngleStress.lyrics.lines.size()==1 &&
        yrcAngleStress.lyrics.lines[0].text=="A"+std::string(8000,'<'),
        "YRC canonical round-trip handles long unclosed '<' run linearly");
    const std::string lrcManyAngles="[00:01.00]A"+std::string(8000,'<');
    auto lrcAngleStress=parse(lrcManyAngles);
    require(lrcAngleStress.kind==Kind::Synced && lrcAngleStress.lines.size()==1 &&
        lrcAngleStress.lines[0].text=="A"+std::string(8000,'<'),
        "LRC handles long unclosed '<' run linearly and preserves text");
    // R5 P2-01: Long literal <...> (31/32/33 ASCII bytes & 11-hanzi UTF-8 = 33 bytes) must NOT clear valid KRC/Enhanced LRC words;
    // oversized (>32 bytes) closed malformed numeric tags must downgrade and be stripped consistently.
    for(const std::size_t len:{std::size_t(31),std::size_t(32),std::size_t(33)}) {
        const std::string mid(len,'a');
        const std::string expected="A<"+mid+">BC";
        auto enhLit=parse("[00:01.00]<00:01.00>A<"+mid+">B<00:01.50>C");
        require(enhLit.kind==Kind::Synced && enhLit.lines.size()==1 && enhLit.lines[0].text==expected &&
            enhLit.lines[0].words.size()==2 && enhLit.lines[0].words[0].startTimeMs==1000 &&
            enhLit.lines[0].words[1].startTimeMs==1500,
            "Enhanced LRC preserves words across long literal <...>");
        auto krcLit=parse("[1000,1000]<0,500,0>A<"+mid+">B<500,500,0>C");
        require(krcLit.kind==Kind::Synced && krcLit.lines.size()==1 && krcLit.lines[0].text==expected &&
            krcLit.lines[0].words.size()==2 && krcLit.lines[0].words[0].startTimeMs==1000 &&
            krcLit.lines[0].words[1].startTimeMs==1500,
            "KRC preserves words across long literal <...>");
    }
    const std::string cjk11="\xE4\xB8\x80\xE4\xBA\x8C\xE4\xB8\x89\xE5\x9B\x9B\xE4\xBA\x94\xE5\x85\xAD\xE4\xB8\x83\xE5\x85\xAB\xE4\xB9\x9D\xE5\x8D\x81\xE5\xA3\xB9";
    const std::string expectedCjk="A<"+cjk11+">BC";
    auto enhCjk=parse("[00:01.00]<00:01.00>A<"+cjk11+">B<00:01.50>C");
    require(enhCjk.kind==Kind::Synced && enhCjk.lines.size()==1 && enhCjk.lines[0].text==expectedCjk &&
        enhCjk.lines[0].words.size()==2,
        "Enhanced LRC preserves words across 11-hanzi UTF-8 literal <...>");
    auto krcCjk=parse("[1000,1000]<0,500,0>A<"+cjk11+">B<500,500,0>C");
    require(krcCjk.kind==Kind::Synced && krcCjk.lines.size()==1 && krcCjk.lines[0].text==expectedCjk &&
        krcCjk.lines[0].words.size()==2,
        "KRC preserves words across 11-hanzi UTF-8 literal <...>");
    const std::string badNum="<"+std::string(40,'9')+">";
    auto enhBadNum=parse("[00:01.00]<00:01.00>A"+badNum+"B");
    require(enhBadNum.kind==Kind::Synced && enhBadNum.lines.size()==1 &&
        enhBadNum.lines[0].words.empty() && enhBadNum.lines[0].text=="AB",
        "Enhanced LRC downgrades and strips oversized numeric tag");
    auto krcBadNum=parse("[1000,1000]<0,500,0>A"+badNum+"B");
    require(krcBadNum.kind==Kind::Synced && krcBadNum.lines.size()==1 &&
        krcBadNum.lines[0].words.empty() && krcBadNum.lines[0].text=="AB",
        "KRC downgrades and strips oversized numeric tag");
    // R3 P2-04: Complementary endogenous Enhanced LRC (52k words) + external QRC (52k words, <512 KiB) stays <= 100k words.
    std::string enhBig,qrcBig;
    for(int line=0;line<26;++line) {
        const std::string frac=(line<10?"00":line<100?"0":"")+std::to_string(line);
        const std::string ts="00:00."+frac;
        if(line<13) {
            enhBig+="["+ts+"]";
            qrcBig+="["+std::to_string(line)+",50]";
            for(int w=0;w<4000;++w) {enhBig+="<"+ts+">a";qrcBig+='a';}
            enhBig+="\n";qrcBig+="\n";
        } else {
            enhBig+="["+ts+"]"+std::string(4000,'a')+"\n";
            qrcBig+="["+std::to_string(line)+",50]";
            for(int w=0;w<4000;++w) {qrcBig+="a("+std::to_string(line)+",0)";}
            qrcBig+="\n";
        }
    }
    auto mergedBig=parseWithWords(enhBig,"","qrc",qrcBig);
    std::size_t mergedWordCount=0;
    for(const auto& row:mergedBig.lines)mergedWordCount+=row.words.size();
    require(mergedWordCount==100000,"complementary merge capped at 100000 words");
    auto plain=parse("Line one\n\n[Chorus]\nLine two");
    require(plain.kind==Kind::Plain && plain.lines.size()==3 && plain.lines[1].text=="[Chorus]","plain text or literal brackets");
    require(parse("[00:99.00]Bad\n[ab:cd]x").kind!=Kind::Synced,"invalid timestamp accepted");
    require(parse("").kind==Kind::None && parse("[ti:Only]\n[ar:Tags]").kind==Kind::None,"metadata-only lyrics");
    std::string utf8="\xEF\xBB\xBF[00:01.00]\xE4\xBD\xA0\xE5\xA5\xBD";
    require(normalizeText(utf8) && utf8=="[00:01.00]\xE4\xBD\xA0\xE5\xA5\xBD","UTF-8 BOM");
    std::string utf16("\xFF\xFE[\0" "0\0" "]\0" "`O}Y",12);
    require(normalizeText(utf16) && utf16=="[0]\xE4\xBD\xA0\xE5\xA5\xBD","UTF-16LE BOM");
    std::string utf16be("\xFE\xFF\xD8\x3D\xDE\x00",6);
    require(normalizeText(utf16be) && utf16be=="\xF0\x9F\x98\x80","UTF-16BE surrogate pair");
    std::string gbk="[00:01.00]\xC4\xE3\xBA\xC3";
    require(!normalizeText(gbk),"GBK bytes reported as UTF-8");
    std::string overlong="\xC0\xAF",truncated="\xE4\xBD";
    require(!normalizeText(overlong) && !normalizeText(truncated),"invalid UTF-8 accepted");
    const std::string sidecar="[00:01.00]From file",embedded="[00:01.00]From tag",empty="[ti:none]";
    require(chooseLocal(&sidecar,&embedded).origin==Origin::File,"sidecar priority");
    auto fallback=chooseLocal(&empty,&embedded);
    require(fallback.origin==Origin::Embedded && fallback.lyrics.lines[0].text=="From tag","unusable sidecar should fall back");
    require(chooseLocal(nullptr,nullptr).origin==Origin::None && chooseLocal(nullptr,nullptr).lyrics.kind==Kind::None,"missing lyrics");
    std::string many;for(int i=0;i<6000;++i)many+="[00:01.00]x\n";
    require(parse(many).lines.size()==5000,"line limit");
    // Translation alignment, shaped after real NetEase tlyric / QQ trans payloads.
    auto pair=parse("[00:00.00] 作词 : A\n[00:01.430]First\n[00:03.00]\n[00:05.20]Second\n[00:07.00]Third",
        "[by:someone]\n[00:01.43]第一\n[00:03.00]\n[00:05.200]第二\n[00:07.00]//\n[00:09.00]");
    require(pair.lyrics.kind==Kind::Synced && pair.lyrics.lines.size()==5,"translation changed original lines");
    require(pair.lyrics.lines[1].translation=="第一" && pair.lyrics.lines[3].translation=="第二","2/3-digit fraction alignment");
    require(pair.lyrics.lines[0].translation.empty() && pair.lyrics.lines[2].translation.empty() && pair.lyrics.lines[4].translation.empty(),
        "credit, spacer or // placeholder shown as translation");
    require(pair.candidates==2 && pair.matched==2,"translation counts");
    auto copied=parse("[00:00.10]Piano: X\n[00:02.00]Hello","[00:00.10]Piano: X\n[00:02.00]你好");
    require(copied.lyrics.lines[0].translation.empty() && copied.candidates==1 && copied.matched==1,"copied credit counted as translation");
    auto repeated=parse("[00:02.00][00:10.00]Chorus\n[00:02.00]Echo","[00:02.00]副歌\n[00:02.00]回声\n[00:10.00]副歌");
    require(repeated.lyrics.lines[0].translation=="副歌" && repeated.lyrics.lines[1].translation=="回声" &&
        repeated.lyrics.lines[2].translation=="副歌" && repeated.matched==3,"duplicate timestamps pair in file order");
    auto duplicateCredit=parse("[00:01]Credit\n[00:01]Hello","[00:01]Credit\n[00:01]你好");
    require(duplicateCredit.lyrics.lines[0].translation.empty() && duplicateCredit.lyrics.lines[1].translation=="你好","copied credit did not consume duplicate timestamp slot");
    auto duplicatePlaceholder=parse("[00:01]Untranslated\n[00:01]Hello","[00:01]//\n[00:01]你好");
    require(duplicatePlaceholder.lyrics.lines[0].translation.empty() && duplicatePlaceholder.lyrics.lines[1].translation=="你好","placeholder did not consume duplicate timestamp slot");
    auto far=parse("[00:01.00]One\n[00:04.00]Two","[00:01.20]一\n[00:04.00]二");
    require(far.lyrics.lines[0].translation.empty() && far.candidates==2 && far.matched==1,"translation outside window attached");
    auto offsets=parse("[offset:2000]\n[00:00.50]A\n[00:01.00]B\n[00:03.00]C","[offset:2000]\n[00:00.50]甲\n[00:01.00]乙\n[00:03.00]丙");
    require(offsets.lyrics.lines[0].timeMs==0 && offsets.lyrics.lines[1].timeMs==0 && offsets.lyrics.lines[2].timeMs==1000,"offset or clamp");
    require(offsets.lyrics.lines[0].translation=="甲" && offsets.lyrics.lines[1].translation=="乙","alignment ran after clamping");
    auto separate=parse("[00:02.00]A","[offset:-1000]\n[00:01.00]甲");
    require(separate.lyrics.lines[0].translation=="甲","translation [offset:] not applied on its own text");
    auto shifted=parse("[00:01.00]A\n[00:02.00]B","[00:01.00]甲\n[00:02.00]乙",-1500);
    require(shifted.lyrics.lines[0].timeMs==0 && shifted.lyrics.lines[1].timeMs==500 && shifted.lyrics.lines[0].translation=="甲" &&
        shifted.lyrics.lines[1].translation=="乙","user shift before alignment");
    auto plainTranslation=parse("[00:01.00]A\n[00:02.00]B","甲\n乙");
    require(plainTranslation.lyrics.lines[0].translation.empty() && plainTranslation.matched==0,"plain translation glued by line index");
    auto plainOriginal=parse("A\nB","[00:01.00]甲");
    require(plainOriginal.lyrics.kind==Kind::Plain && plainOriginal.lyrics.lines[0].translation.empty(),"plain original translated");
    require(parse("[00:01.00]A","").lyrics.lines[0].translation.empty(),"empty translation");
    std::cout<<"PASS lyrics parser and local priority\n";
    } catch(const std::exception& error) {std::cerr<<"FAIL "<<error.what()<<'\n';return 1;}
}
