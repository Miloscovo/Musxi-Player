#include "extension_packages.hpp"
#include "extension_child.hpp"
#include "webwallgl_package.hpp"
#include "../../third_party/json.hpp"
#include <shobjidl.h>
#include <mutex>

namespace musxi::cef_adapter {
namespace {
namespace fs=std::filesystem;
using Json=nlohmann::json;
fs::path root,app;
std::mutex packageMutex;
bool needsCleanup=true;
Json run(const Json& request,const fs::path& storage=root,ULONGLONG timeoutMs=20000) {
    const auto python=app/L"runtime/python/python.exe";
    const auto script=app/L"services/extension_packages.py";
    if(!fs::is_regular_file(python) || !fs::is_regular_file(script))throw std::runtime_error("missing_package_runtime");
    Json reply=Json::parse(extensionChild(python,L"-I -B \""+script.wstring()+L"\" \""+storage.wstring()+L"\" "+fs::path(MUSXI_VERSION).wstring(),
        app,request.dump(-1,' ',true)+"\n",nullptr,{},timeoutMs));
    if(!reply.value("ok",false))throw std::runtime_error(reply.value("error",std::string("package_or_storage_error")));
    return reply.at("result");
}
}
void initExtensionPackages(const std::filesystem::path& profile,const std::filesystem::path& application) {
    root=profile/L"extension-packages";
    app=application;
}
std::string officialWallpaperPackage(const std::string& operation) {
    std::lock_guard lock(packageMutex);
    const auto storage=root.parent_path()/L"webwallgl-package";
    if(operation=="select")return selectWebWallglPackage(storage,MUSXI_VERSION,MUSXI_WEBWALLGL_PUBLIC_KEY).dump();
    const ULONGLONG timeoutMs = operation == "download" ? 90000 : operation == "check" ? 30000 : 20000;
    return run({{"officialWallpaper",true},{"operation",operation},{"public",MUSXI_WEBWALLGL_PUBLIC_KEY}},
               storage,timeoutMs).dump();
}
std::filesystem::path chooseExtensionPackage(void* owner) {
    IFileOpenDialog* dialog=nullptr;
    if(FAILED(CoCreateInstance(CLSID_FileOpenDialog,nullptr,CLSCTX_INPROC_SERVER,IID_PPV_ARGS(&dialog))))
        throw std::runtime_error("package_picker_failed");
    COMDLG_FILTERSPEC types[]{{L"ZIP 扩展包",L"*.zip"}};
    FILEOPENDIALOGOPTIONS options=0;
    HRESULT result=dialog->GetOptions(&options);
    if(SUCCEEDED(result))result=dialog->SetOptions(options|FOS_FORCEFILESYSTEM|FOS_FILEMUSTEXIST|FOS_PATHMUSTEXIST|FOS_NOCHANGEDIR);
    if(SUCCEEDED(result))result=dialog->SetFileTypes(1,types);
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
        return {0,{},run(data).dump()};
    }catch(const std::exception& error){
        static const std::map<std::string,std::string> messages{
            {"invalid_package","无效或不支持的扩展包"}, {"requires_newer_host","该扩展包需要更高版本的播放器"},
            {"digest_mismatch","扩展包文件校验失败"}, {"invalid_extension_id","无效或保留的扩展 ID"},
            {"version_conflict","同一版本已存在且内容不同"}, {"package_not_found","找不到扩展包或可回滚版本"},
            {"package_too_large","扩展包超过大小限制"}, {"package_limit","已达到扩展包数量上限"},
            {"missing_package_runtime","缺少随应用安装的扩展包运行组件"}};
        const auto found=messages.find(error.what());
        return {500, found==messages.end()?"无法处理扩展包，请检查档案权限和包格式":found->second,{}};
    }
}
}
