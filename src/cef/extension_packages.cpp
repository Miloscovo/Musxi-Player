#include "extension_packages.hpp"
#include "extension_child.hpp"
#include "webwallgl_package.hpp"
#include "../../third_party/json.hpp"
#include <shobjidl.h>
#include <mutex>

#ifndef MUSXI_MUSIC_SOURCE_PUBLIC_KEY
#define MUSXI_MUSIC_SOURCE_PUBLIC_KEY ""
#endif

namespace musxi::cef_adapter {
#ifdef MUSXI_MUSIC_SOURCE_TEST
void probePackageRead(std::string_view operation);
#endif
namespace {
namespace fs=std::filesystem;
using Json=nlohmann::json;
fs::path root,app;
std::mutex packageMutex, wallpaperPackageMutex, musicSourcesMutex;
bool needsCleanup=true;
Json musicSources, cachedMusicSources;
constexpr size_t localPackageOutputLimit=4*1024*1024;
Json publisherRequest(Json data) {
    data["trustedPublishers"]=Json::array();
    if constexpr (sizeof(MUSXI_WEBWALLGL_PUBLIC_KEY)>1)
        data["trustedPublishers"].push_back({{"name","Miloscovo"},{"publicKey",MUSXI_WEBWALLGL_PUBLIC_KEY}});
    data["musicPublishers"]=Json::array();
    if constexpr (sizeof(MUSXI_MUSIC_SOURCE_PUBLIC_KEY)>1)
        data["musicPublishers"].push_back({{"name","Configured music source publisher"},{"publicKey",MUSXI_MUSIC_SOURCE_PUBLIC_KEY}});
    return data;
}
bool consumeProgress(std::string_view line,const WallpaperProgressCallback& publish) {
    const auto frame=Json::parse(line,nullptr,false);
    if(!frame.contains("progress"))return false;
    const auto& progress=frame.at("progress");
    if(frame.contains("ok") || !progress.contains("phase") || !progress.at("phase").is_string()
        || !progress.contains("receivedBytes") || !progress.at("receivedBytes").is_number_unsigned()
        || !progress.contains("totalBytes"))return true;
    const auto phase=progress.at("phase").get<std::string>();
    if(phase!="checking" && phase!="downloading" && phase!="verifying" && phase!="installing")return true;
    constexpr std::uint64_t archiveLimit=32*1024*1024;
    const auto received=progress.at("receivedBytes").get<std::uint64_t>();
    const auto& totalValue=progress.at("totalBytes");
    if(received>archiveLimit || (!totalValue.is_null() && !totalValue.is_number_unsigned()))return true;
    std::optional<std::uint64_t> total;
    if(!totalValue.is_null()){
        total=totalValue.get<std::uint64_t>();
        if(*total==0 || *total>archiveLimit || received>*total)return true;
    }
    if(phase!="downloading" && (received!=0 || total))return true;
    publish({phase,received,total});
    return true;
}
Json run(const Json& request,const fs::path& storage=root,ULONGLONG timeoutMs=20000,
    const WallpaperProgressCallback& progress={},size_t outputLimit=512*1024) {
    const auto python=app/L"runtime/python/python.exe";
    const auto script=app/L"services/extension_packages.py";
    if(!fs::is_regular_file(python) || !fs::is_regular_file(script))throw std::runtime_error("missing_package_runtime");
    std::function<bool(std::string_view)> consumeLine;
    if(progress)consumeLine=[&](std::string_view line){return consumeProgress(line,progress);};
    Json reply=Json::parse(extensionChild(python,L"-I -B \""+script.wstring()+L"\" \""+storage.wstring()+L"\" "+fs::path(MUSXI_VERSION).wstring(),
        app,request.dump(-1,' ',true)+"\n",nullptr,{},timeoutMs,consumeLine,outputLimit));
    if(!reply.value("ok",false))throw std::runtime_error(reply.value("error",std::string("package_or_storage_error")));
    return reply.at("result");
}
}
void initExtensionPackages(const std::filesystem::path& profile,const std::filesystem::path& application) {
    root=profile/L"extension-packages";
    app=application;
    {
        std::lock_guard cacheLock(musicSourcesMutex);
        cachedMusicSources=nullptr;
    }
    std::lock_guard lock(packageMutex);
    musicSources=nullptr;
    needsCleanup=true;
}
Json installedMusicSources(bool refresh) {
    // Non-refresh reads (such as toggling the built-in wallpaper) must not stall behind Python package commands.
    if(!refresh) {
        {
            std::lock_guard cacheLock(musicSourcesMutex);
            if(!cachedMusicSources.is_null())return cachedMusicSources;
        }
        std::error_code ec;
        if(!fs::exists(root/L"registry.json",ec) && !ec) {
            std::lock_guard cacheLock(musicSourcesMutex);
            if(cachedMusicSources.is_null())cachedMusicSources=Json::array();
            return cachedMusicSources;
        }
    }
    std::lock_guard lock(packageMutex);
    if(musicSources.is_null() || refresh) {
        musicSources=nullptr;
        {
            std::lock_guard cacheLock(musicSourcesMutex);
            cachedMusicSources=nullptr;
        }
        if(!fs::exists(root/L"registry.json"))musicSources=Json::array();
        else musicSources=run(publisherRequest({{"operation","musicSources"}}),root,20000,{},localPackageOutputLimit);
        std::lock_guard cacheLock(musicSourcesMutex);
        cachedMusicSources=musicSources;
    }
    return musicSources;
}
Json musicSourceDescriptor(const std::string& id,const std::string& approval) {
    std::lock_guard lock(packageMutex);
    return run(publisherRequest({{"operation","musicSourceRuntime"},{"id",id},{"approval",approval}}));
}
std::string officialWallpaperPackage(const std::string& operation,const fs::path& source,const WallpaperProgressCallback& progress) {
    std::lock_guard lock(wallpaperPackageMutex);
    const auto storage=root.parent_path()/L"webwallgl-package";
    if(operation=="select")return selectWebWallglPackage(storage,MUSXI_VERSION,MUSXI_WEBWALLGL_PUBLIC_KEY).dump();
    const ULONGLONG timeoutMs = operation == "download" ? 90000 : operation == "check" ? 30000 : 20000;
    Json request={{"officialWallpaper",true},{"operation",operation},{"public",MUSXI_WEBWALLGL_PUBLIC_KEY}};
    if(operation=="import"){
        const auto path=source.u8string();
        request["source"]=std::string(path.begin(),path.end());
    }
    if(operation=="download" && progress){
        request["reportProgress"]=true;
        return run(request,storage,timeoutMs,progress).dump();
    }
    return run(request,storage,timeoutMs).dump();
}
std::filesystem::path chooseExtensionPackage(void* owner,const wchar_t* confirmLabel) {
    IFileOpenDialog* dialog=nullptr;
    if(FAILED(CoCreateInstance(CLSID_FileOpenDialog,nullptr,CLSCTX_INPROC_SERVER,IID_PPV_ARGS(&dialog))))
        throw std::runtime_error("package_picker_failed");
    COMDLG_FILTERSPEC types[]{{L"ZIP 扩展包",L"*.zip"}};
    FILEOPENDIALOGOPTIONS options=0;
    HRESULT result=dialog->GetOptions(&options);
    if(SUCCEEDED(result))result=dialog->SetOptions(options|FOS_FORCEFILESYSTEM|FOS_FILEMUSTEXIST|FOS_PATHMUSTEXIST|FOS_NOCHANGEDIR);
    if(SUCCEEDED(result))result=dialog->SetFileTypes(1,types);
    if(SUCCEEDED(result) && confirmLabel)result=dialog->SetOkButtonLabel(confirmLabel);
    if(SUCCEEDED(result))result=dialog->Show(static_cast<HWND>(owner));
    std::filesystem::path path;
    if(SUCCEEDED(result)){
        IShellItem* item=nullptr;
        result=dialog->GetResult(&item);
        if(SUCCEEDED(result)){
            PWSTR value=nullptr;
            result=item->GetDisplayName(SIGDN_FILESYSPATH,&value);
            if(SUCCEEDED(result))path=value;
            CoTaskMemFree(value);item->Release();
        }
    }
    dialog->Release();
    if(FAILED(result) && result!=HRESULT_FROM_WIN32(ERROR_CANCELLED))throw std::runtime_error("package_picker_failed");
    return path;
}
LibraryReply extensionPackageCommand(const std::string& command,const std::string& params,const std::filesystem::path& selected) {
    try {
        auto data=Json::parse(params);
        const auto operation=command.substr(std::string("extensions.packages.").size());
        if(operation=="prepare"){
            if(!data.empty())return {400,"无效的扩展包参数",{}};
            if(selected.empty())return {0,{},"null"};
            const auto path=selected.u8string();
            data["source"]=std::string(path.begin(),path.end());
        } else if(operation=="list"){
            if(!data.empty())return {400,"无效的扩展包参数",{}};
        } else if(operation=="install" || operation=="cancel"){
            if(data.size()!=1 || !data.contains("ticket") || !data["ticket"].is_string())return {400,"无效的扩展包参数",{}};
        } else if(operation=="rollback" || operation=="remove") {
            if(data.size()!=(operation=="remove"?2:1) || !data.contains("id") || !data["id"].is_string()
                || (operation=="remove" && (!data.contains("keepData") || !data["keepData"].is_boolean())))
                return {400,"无效的扩展包参数",{}};
        } else return {400,"未知的扩展包命令",{}};
        std::lock_guard lock(packageMutex);
        if(needsCleanup){run({{"operation","cleanup"}});needsCleanup=false;}
        data["operation"]=operation;
        if(operation=="install" || operation=="rollback" || operation=="remove") {
            musicSources=nullptr;
            std::lock_guard cacheLock(musicSourcesMutex);
            cachedMusicSources=nullptr;
        }
#ifdef MUSXI_MUSIC_SOURCE_TEST
        probePackageRead(operation);
#endif
        if(operation=="prepare")return {0,{},run(publisherRequest(std::move(data))).dump()};
        data["includeMusicSources"]=true;
        auto result=run(publisherRequest(std::move(data)),root,20000,{},localPackageOutputLimit);
        musicSources=std::move(result.at("musicSources"));
        {
            std::lock_guard cacheLock(musicSourcesMutex);
            cachedMusicSources=musicSources;
        }
        return {0,{},result.at("packages").dump()};
    }catch(const std::exception& error){
        static const std::map<std::string,std::string> messages{
            {"invalid_package","无效或不支持的扩展包"}, {"invalid_music_source","无效的外置音源声明"},
            {"requires_newer_host","该扩展包需要更高版本的播放器"},
            {"digest_mismatch","扩展包文件校验失败"}, {"invalid_extension_id","无效或保留的扩展 ID"},
            {"version_conflict","同一版本已存在且内容不同"}, {"package_not_found","找不到扩展包或可回滚版本"},
            {"package_too_large","扩展包超过大小限制"}, {"package_limit","已达到扩展包数量上限"},
            {"missing_package_runtime","缺少随应用安装的扩展包运行组件"}};
        const auto found=messages.find(error.what());
        return {500, found==messages.end()?"无法处理扩展包，请检查档案权限和包格式":found->second,{}};
    }
}
}
