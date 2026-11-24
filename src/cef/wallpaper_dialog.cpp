#include "wallpaper_dialog.hpp"
#include "wallpaper_store.hpp"
#include "../application/application.hpp"
#include "../../third_party/json.hpp"
#include "include/cef_parser.h"
#include <shobjidl.h>
#include <memory>

namespace musxi::cef_adapter {
namespace {
std::unique_ptr<musxi::wallpaper::Store> wallpaperStore;
bool wallpaperChoosing=false;
std::string wallpaperTestChoice;
bool wallpaperSmoke=false;
nlohmann::json wallpaperImage(const musxi::wallpaper::Image& image) {
    if(image.id.empty())return nullptr;
    return {{"id",image.id},{"url","data:"+image.mime+";base64,"+CefBase64Encode(image.bytes.data(),image.bytes.size()).ToString()},
        {"width",image.width},{"height",image.height}};
}
nlohmann::json chooseWallpaper(HWND owner) {
    IFileOpenDialog* dialog=nullptr;
    auto result=CoCreateInstance(CLSID_FileOpenDialog,nullptr,CLSCTX_INPROC_SERVER,IID_PPV_ARGS(&dialog));
    std::filesystem::path selected;
    if(SUCCEEDED(result)) {
        FILEOPENDIALOGOPTIONS options{};result=dialog->GetOptions(&options);
        if(SUCCEEDED(result))result=dialog->SetOptions(options|FOS_FORCEFILESYSTEM|FOS_FILEMUSTEXIST|FOS_PATHMUSTEXIST|FOS_NOCHANGEDIR);
        const COMDLG_FILTERSPEC filter[]{ {L"静态图片（JPG、PNG、WebP）",L"*.jpg;*.jpeg;*.png;*.webp"} };
        if(SUCCEEDED(result))result=dialog->SetFileTypes(1,filter);
        if(SUCCEEDED(result))result=dialog->SetTitle(L"选择壁纸图片");
        if(SUCCEEDED(result))result=dialog->Show(owner);
        if(SUCCEEDED(result)) {
            IShellItem* item=nullptr;result=dialog->GetResult(&item);
            if(SUCCEEDED(result)) {
                PWSTR path=nullptr;result=item->GetDisplayName(SIGDN_FILESYSPATH,&path);
                if(SUCCEEDED(result))selected=path;
                CoTaskMemFree(path);item->Release();
            }
        }
        dialog->Release();
    }
    if(result==HRESULT_FROM_WIN32(ERROR_CANCELLED))return nullptr;
    if(FAILED(result))throw std::runtime_error("无法打开图片，请检查文件访问权限后重试");
    return wallpaperImage(wallpaperStore->select(selected));
}
}

void initWallpaper(const std::filesystem::path& profile,bool smoke) {
    wallpaperSmoke=smoke;
    wallpaperStore=std::make_unique<musxi::wallpaper::Store>(profile/(smoke?L"wallpaper-smoke":L"wallpaper"));
}
LibraryReply staticWallpaperCommand(const std::string& command,const std::string& params,HWND owner) {
    using Json=nlohmann::json;
    try {
        if(wallpaperChoosing)return {409,"正在选择壁纸，请完成当前操作",{}};
        const auto data=Json::parse(params);
        if(!data.is_object())return {400,"无效壁纸参数",{}};
        if(wallpaperSmoke && command=="wallpaper.testNextChoice" && data.size()==1 && data.contains("format") && data["format"].is_string()) {
            const auto format=data["format"].get<std::string>();
            if(format!="png" && format!="jpg" && format!="webp" && format!="cancel" && format!="invalid")return {400,"无效测试图片",{}};
            wallpaperTestChoice=format;return {0,{},"true"};
        }
        if(command=="wallpaper.getState" && data.empty())return {0,{},wallpaperImage(wallpaperStore->current()).dump()};
        if(command=="wallpaper.choose" && data.empty()) {
            if(wallpaperSmoke && !wallpaperTestChoice.empty()) {
                const auto format=wallpaperTestChoice;wallpaperTestChoice.clear();if(format=="cancel")return {0,{},"null"};
                wchar_t executable[32768];GetModuleFileNameW(nullptr,executable,32768);
                const auto file=std::filesystem::path(executable).parent_path()/L"wallpaper-fixtures"/(format=="invalid"?"invalid.png":"test."+format);
                return {0,{},wallpaperImage(wallpaperStore->select(file)).dump()};
            }
            wallpaperChoosing=true;
            try {const auto reply=chooseWallpaper(owner);wallpaperChoosing=false;return {0,{},reply.dump()};}
            catch(...){wallpaperChoosing=false;throw;}
        }
        if(command=="wallpaper.reset" && data.empty()){wallpaperStore->reset();return {0,{},"true"};}
        if((command=="wallpaper.accept" || command=="wallpaper.discard" || command=="wallpaper.apply") && data.size()==1 && data.contains("id") && data["id"].is_string()) {
            const auto id=data["id"].get<std::string>();if(id.size()>64)return {400,"无效壁纸标识",{}};
            if(command=="wallpaper.apply")return {0,{},wallpaperImage(wallpaperStore->apply(id)).dump()};
            if(command=="wallpaper.accept")wallpaperStore->accept(id);else wallpaperStore->discard(id);
            return {0,{},"true"};
        }
        return {400,"无效壁纸操作或参数",{}};
    }catch(const Json::exception&){return {400,"无效壁纸参数",{}};}
    catch(const std::filesystem::filesystem_error&){return {500,"无法读取或保存壁纸，请重新选择图片",{}};}
    catch(const std::exception& error){return {400,error.what(),{}};}
}
}
