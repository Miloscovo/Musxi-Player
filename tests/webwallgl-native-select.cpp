#include "../src/cef/extension_crypto.hpp"
#include "../src/cef/extension_child.hpp"
#include "../src/cef/extension_packages.hpp"
#include "../src/cef/webwallgl_package.hpp"
#include <fstream>
#include <iostream>

namespace {
namespace fs=std::filesystem;
using Json=nlohmann::json;
using namespace musxi::cef_adapter;
constexpr char id[]="com.github.miloscovo.webwallgl";
constexpr char activeKey[]="11111111111111111111111111111111";
constexpr char previousKey[]="22222222222222222222222222222222";
constexpr char extraKey[]="33333333333333333333333333333333";
constexpr char orphanKey[]="44444444444444444444444444444444";

void expect(bool value,const char* label) {
    if(!value)throw std::runtime_error(label);
}

void expectError(std::string_view error,const auto& action) {
    try { action(); }
    catch(const std::exception& result) {
        if(result.what()==error)return;
        throw std::runtime_error("Expected "+std::string(error)+", got "+result.what());
    }
    throw std::runtime_error("Expected "+std::string(error));
}

void write(const fs::path& path,std::string_view bytes) {
    std::ofstream out(path,std::ios::binary|std::ios::trunc);
    out.write(bytes.data(),static_cast<std::streamsize>(bytes.size()));
    out.close();
    expect(static_cast<bool>(out),"fixture write");
}

Json readJson(const fs::path& path) {
    std::ifstream input(path,std::ios::binary);
    return Json::parse(input);
}

Json record(const char* package,const char* key) {
    return {{"id",package},{"key",key},{"version","metadata is not trusted"}};
}

class Signer {
    extension_crypto::Algorithm algorithm{BCRYPT_ECDSA_P256_ALGORITHM};
    BCRYPT_KEY_HANDLE key=nullptr;
public:
    Signer() {
        expect(BCryptGenerateKeyPair(algorithm.handle,&key,256,0)>=0,"generate fixture key");
        expect(BCryptFinalizeKeyPair(key,0)>=0,"finalize fixture key");
    }
    ~Signer(){BCryptDestroyKey(key);}
    std::string point() {
        std::array<unsigned char,sizeof(BCRYPT_ECCKEY_BLOB)+64> blob{};
        ULONG size=0;
        expect(BCryptExportKey(key,nullptr,BCRYPT_ECCPUBLIC_BLOB,blob.data(),static_cast<ULONG>(blob.size()),&size,0)>=0
            && size==blob.size(),"export fixture key");
        auto hex=extension_crypto::hex(std::span(blob).subspan(sizeof(BCRYPT_ECCKEY_BLOB)));
        for(auto& ch:hex)if(ch>='a' && ch<='f')ch=static_cast<char>(ch-'a'+'A');
        return hex;
    }
    void sign(const fs::path& directory,const std::string& raw) {
        auto digest=extension_crypto::sha256({reinterpret_cast<const unsigned char*>(raw.data()),raw.size()});
        std::array<unsigned char,64> signature{};
        ULONG size=0;
        expect(BCryptSignHash(key,nullptr,digest.data(),static_cast<ULONG>(digest.size()),signature.data(),
            static_cast<ULONG>(signature.size()),&size,0)>=0 && size==signature.size(),"sign fixture manifest");
        write(directory/L"manifest.json",raw);
        write(directory/L"manifest.sig",{reinterpret_cast<const char*>(signature.data()),signature.size()});
    }
};

void verifyOfficialDispatch(const fs::path& work) {
    const auto profile=work/L"壁纸";
    const auto root=profile/L"webwallgl-package";
    const auto active=root/L"versions"/activeKey;
    const auto previous=root/L"versions"/previousKey;
    const auto fixture=work/L"fixture";
    const auto registryPath=root/L"registry.json";
    initExtensionPackages(profile,work/L"no-python");
    const auto select=[] {return Json::parse(officialWallpaperPackage("select"));};
    expectError("missing_package_runtime",[]{officialWallpaperPackage("check");});
    expect(select().is_null(),"missing store without Python");
    fs::create_directory(profile);
    write(root,"not a directory");
    expect(select().is_null(),"no registry under a plain file");
    fs::remove(root);
    fs::create_directory(root);
    write(root/L"versions","not a directory");
    expect(select().is_null(),"no registry with a plain versions file");
    fs::remove(root/L"versions");
    fs::create_directories(root/L"versions");
    expect(select().is_null(),"missing registry without Python");
    write(registryPath,"{}");
    expect(select().is_null(),"missing record without Python");

    const auto installed=Json{{"active",record(id,activeKey)}};
    auto registry=Json{{id,installed}};
    fs::copy(fixture,active,fs::copy_options::recursive);
    write(registryPath,registry.dump());
    const auto result=select();
    const auto path=active.u8string();
    expect(result.at("path")==std::string(path.begin(),path.end()) && result.at("version")=="1.0.0"
        && result.at("hashes").size()==3 && result.at("rolledBack")==false,"installed without Python");

    expectError("storage_conflict",[&] {selectWebWallglPackage(work/L"junction","0.7.1",MUSXI_WEBWALLGL_PUBLIC_KEY);});
    fs::rename(active,previous);
    fs::rename(work/L"junction",active);
    registry[id]["previous"]=record(id,previousKey);
    write(registryPath,registry.dump());
    expectError("storage_conflict",select);
    fs::rename(active,work/L"junction");
    fs::copy(fixture,active,fs::copy_options::recursive);

    registry[id]["active"]["key"]="../escape";
    write(registryPath,registry.dump());
    expectError("package_not_found",select);
    registry[id]["active"]=record(id,activeKey);
    write(registryPath,registry.dump());
    write(active/L"manifest.sig",std::string(64,'x'));
    write(previous/L"renderer.css","tampered");
    expectError("invalid_wallpaper_package",select);
    fs::copy_file(fixture/L"renderer.css",previous/L"renderer.css",fs::copy_options::overwrite_existing);

    fs::create_directory(root/L"versions"/extraKey);
    registry["org.example.other"]={{"active",record("org.example.other",extraKey)}};
    write(registryPath,registry.dump());
    fs::rename(work/L"junction",root/L"versions"/orphanKey);
    expectError("storage_conflict",select);
    auto restored=readJson(registryPath);
    expect(restored.at(id)==Json{{"active",record(id,previousKey)}},"rollback persists when cleanup fails");
    expect(restored.at("org.example.other")==registry.at("org.example.other"),"rollback preserves other entries");
    fs::rename(root/L"versions"/orphanKey,work/L"junction");
    fs::create_directory(root/L"versions"/orphanKey);
    fs::rename(work/L"junction",root/L"versions"/orphanKey/L"linked");
    write(registryPath,registry.dump());
    expect(select().at("rolledBack")==true,"rollback signalled");
    expect(!fs::exists(active) && !fs::exists(root/L"versions"/orphanKey) && fs::exists(fixture/L"manifest.json")
        && fs::exists(root/L"versions"/extraKey),"cleanup removed only unreferenced versions");
    expect(select().at("rolledBack")==false,"rollback survives subsequent startup");

    write(registryPath,std::string(1024*1024+1,' '));
    expectError("storage_conflict",select);
    write(registryPath,R"({"duplicate":1,"duplicate":2})");
    expectError("invalid_package",select);
}

void verifyManifest(const fs::path& work) {
    const auto root=work/L"custom";
    const auto active=root/L"versions"/activeKey;
    const auto fixture=work/L"fixture";
    fs::create_directories(root/L"versions");
    fs::copy(fixture,active,fs::copy_options::recursive);
    write(root/L"registry.json",Json{{id,{{"active",record(id,activeKey)}}}}.dump());
    const auto original=readJson(fixture/L"manifest.json");
    Signer signer;
    const auto point=signer.point();
    const auto select=[&] {return selectWebWallglPackage(root,"0.7.1-rc.10+host",point);};
    const auto check=[&](Json manifest,bool accepted) {
        signer.sign(active,manifest.dump());
        if(accepted)expect(select().at("version")==manifest.at("version"),"signed manifest accepted");
        else expectError("invalid_wallpaper_package",select);
    };
    auto manifest=original;
    manifest["name"]="动态壁纸 🌌";
    manifest["version"]="1.0.0-preview.12345678901234567890123456";
    manifest["minHostVersion"]="0.7.1-rc.2";
    check(manifest,true);
    manifest["minHostVersion"]="0.7.1-rc.10+package";
    check(manifest,true);
    for(const auto* incompatible:{"0.7.1","0.7.1-rc.11","0.7.1-rc.01","v0.7.1","1000000000.0.0"}) {
        auto modified=manifest;
        modified["minHostVersion"]=incompatible;
        check(modified,false);
    }
    auto modified=manifest;
    modified["name"]="Wallpaper\u200b";
    check(modified,false);
    modified=manifest;
    modified["files"].push_back({{"path","docs/COM1.txt"},{"size",0},{"sha256",std::string(64,'0')}});
    check(modified,false);
    modified=manifest;
    auto duplicate=modified.at("files").front();
    duplicate["path"]="PLAYER.HTML";
    modified["files"].push_back(duplicate);
    check(modified,false);
    modified=manifest;
    modified["files"].front()["size"]=std::numeric_limits<uint64_t>::max();
    check(modified,false);
    signer.sign(active,"{\"schemaVersion\":1,"+manifest.dump().substr(1));
    expectError("invalid_wallpaper_package",select);
    check(manifest,true);
    expectError("invalid_wallpaper_package",[&] {selectWebWallglPackage(root,"0.7.1",std::string(128,'g'));});
}

void verifyProgressPipe(const fs::path& executable,const fs::path& work) {
    std::vector<std::string> phases;
    const auto reply=extensionChild(executable,L"--fixture-progress",work,"{}\n",nullptr,{},5000,[&](std::string_view line) {
        const auto frame=Json::parse(line);
        if(!frame.contains("progress"))return false;
        phases.push_back(frame.at("progress").at("phase").get<std::string>());
        return true;
    });
    expect(phases==std::vector<std::string>{"checking","downloading"},"fragmented progress pipe");
    expect(Json::parse(reply)==Json{{"ok",true},{"result",true}},"only final reply remains");
}
}

int wmain(int argc,wchar_t* argv[]) {
    if(argc!=2)return 2;
    if(std::wstring_view(argv[1])==L"--fixture-progress") {
        std::string request;
        if(!std::getline(std::cin,request) || request!="{}")return 1;
        std::cout<<R"({"progress":)"<<std::flush;
        Sleep(40);
        std::cout<<R"({"phase":"checking"}})"<<'\n'
                 <<R"({"progress":{"phase":"downloading"}})"<<'\n'
                 <<R"({"ok":true,"result":true})"<<'\n'<<std::flush;
        return 0;
    }
    try {
        verifyOfficialDispatch(argv[1]);
        verifyManifest(argv[1]);
        verifyProgressPipe(fs::absolute(argv[0]),argv[1]);
        return 0;
    } catch(const std::exception& error) {
        std::cerr<<error.what()<<'\n';
        return 1;
    }
}
