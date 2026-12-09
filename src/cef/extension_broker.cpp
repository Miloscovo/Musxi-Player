#include "extension_broker.hpp"
#include <windows.h>
#include <winhttp.h>
#include <shlwapi.h>
#include <atomic>
#include <memory>
#include <optional>

namespace musxi::cef_adapter {
namespace {
using namespace std::chrono_literals;
using Json=nlohmann::json;

[[noreturn]] void denied(){throw std::runtime_error("extension_http_denied");}
[[noreturn]] void networkError(){throw std::runtime_error("extension_http_unavailable");}
void checkDeadline(ExtensionClock::time_point deadline){
    if(ExtensionClock::now()>=deadline)throw std::runtime_error("extension_http_timeout");
}

bool safeUrl(std::wstring_view url) {
    return !url.empty() && url.size()<=4096 && std::ranges::all_of(url,[](wchar_t c){
        return c>L' ' && c<=L'~' && c!=L'\\' && c!=L'#';
    });
}

ExtensionHttpTarget parseTarget(std::wstring_view url){
    if(!safeUrl(url) || !url.starts_with(L"https://"))denied();
    url.remove_prefix(8);
    const auto end=url.find_first_of(L"/?");
    std::wstring host(url.substr(0,end));
    for(auto& ch:host)if(ch>=L'A' && ch<=L'Z')ch+=L'a'-L'A';
    // Exact DNS names, default HTTPS port, no userinfo or IP literals.
    if(host.empty() || host.size()>253 || !std::ranges::all_of(host,[](wchar_t c){
        return (c>=L'a' && c<=L'z') || (c>=L'0' && c<=L'9') || c==L'-' || c==L'.';
    }) || host.front()==L'.' || host.back()==L'.' || host.find(L"..")!=host.npos ||
       host.find(L'.')==host.npos || host.substr(host.rfind(L'.')+1).find_first_of(L"abcdefghijklmnopqrstuvwxyz")==host.npos)denied();
    std::wstring path=end==url.npos?L"/":std::wstring(url.substr(end));
    if(path.front()==L'?')path.insert(path.begin(),L'/');
    return {std::move(host),std::move(path)};
}

std::wstring redirectUrl(const ExtensionHttpTarget& origin,std::wstring_view location){
    if(!safeUrl(location))denied();
    const std::wstring base=L"https://"+origin.host+origin.path;
    std::wstring combined(4097,L'\0');
    DWORD size=static_cast<DWORD>(combined.size());
    if(FAILED(UrlCombineW(base.c_str(),std::wstring(location).c_str(),combined.data(),&size,0)))denied();
    combined.resize(size);
    return combined;
}

struct CloseHttp { void operator()(void* handle) const { if(handle)WinHttpCloseHandle(handle); } };
using HttpHandle=std::unique_ptr<void,CloseHttp>;

// WinHTTP holds a reference until HANDLE_CLOSING, including for a pending read on timeout.
struct AsyncHttp {
    std::atomic_int refs{1};
    HANDLE event=CreateEventW(nullptr,FALSE,FALSE,nullptr);
    DWORD read=0,error=0;
    char bytes[16*1024]{};
    std::wstring authorization;
    ~AsyncHttp(){if(!authorization.empty())SecureZeroMemory(authorization.data(),authorization.size()*sizeof(wchar_t));}
    void release(){if(--refs==0){if(event)CloseHandle(event);delete this;}}
};

void CALLBACK completed(HINTERNET,DWORD_PTR value,DWORD status,void* data,DWORD length){
    auto* context=reinterpret_cast<AsyncHttp*>(value);
    if(!context)return;
    switch(status){
    case WINHTTP_CALLBACK_STATUS_HANDLE_CLOSING: context->release();break;
    case WINHTTP_CALLBACK_STATUS_REQUEST_ERROR:
        context->error=static_cast<WINHTTP_ASYNC_RESULT*>(data)->dwError;
        SetEvent(context->event);
        break;
    case WINHTTP_CALLBACK_STATUS_READ_COMPLETE:
        context->read=length;
        SetEvent(context->event);
        break;
    case WINHTTP_CALLBACK_STATUS_SENDREQUEST_COMPLETE:
    case WINHTTP_CALLBACK_STATUS_HEADERS_AVAILABLE: SetEvent(context->event);break;
    }
}

struct HttpRequest {
    AsyncHttp* context=new AsyncHttp;
    HttpHandle handle;
    ~HttpRequest(){handle.reset();context->release();}
    void attach(HINTERNET request){
        handle.reset(request);
        if(!handle || !context->event)networkError();
        DWORD_PTR value=reinterpret_cast<DWORD_PTR>(context);
        if(!WinHttpSetOption(handle.get(),WINHTTP_OPTION_CONTEXT_VALUE,&value,sizeof(value)) ||
           WinHttpSetStatusCallback(handle.get(),completed,
               WINHTTP_CALLBACK_FLAG_ALL_COMPLETIONS|WINHTTP_CALLBACK_FLAG_HANDLES,0)==WINHTTP_INVALID_STATUS_CALLBACK)
            networkError();
        ++context->refs;
    }
    void wait(BOOL started,ExtensionClock::time_point deadline){
        if(!started && GetLastError()!=ERROR_IO_PENDING)networkError();
        checkDeadline(deadline);
        const auto remaining=std::chrono::ceil<std::chrono::milliseconds>(deadline-ExtensionClock::now()).count();
        if(WaitForSingleObject(context->event,static_cast<DWORD>((std::max)(0LL,remaining)))!=WAIT_OBJECT_0)
            throw std::runtime_error("extension_http_timeout");
        checkDeadline(deadline);
        if(context->error)networkError();
    }
};

bool isRedirect(unsigned status) {
    return status==301 || status==302 || status==303 || status==307 || status==308;
}

ExtensionHttpResponse winHttp(const ExtensionHttpTarget& target,std::span<const unsigned char> token,
    ExtensionClock::time_point deadline) {
    checkDeadline(deadline);
    HttpHandle session(WinHttpOpen(L"MusxiPlayer-ExtensionBroker/1",WINHTTP_ACCESS_TYPE_NO_PROXY,
        WINHTTP_NO_PROXY_NAME,WINHTTP_NO_PROXY_BYPASS,WINHTTP_FLAG_ASYNC));
    if(!session || !WinHttpSetTimeouts(session.get(),2000,2000,2000,2000))networkError();
    HttpHandle connection(WinHttpConnect(session.get(),target.host.c_str(),INTERNET_DEFAULT_HTTPS_PORT,0));
    if(!connection)networkError();
    HttpRequest request;
    request.attach(WinHttpOpenRequest(connection.get(),L"GET",target.path.c_str(),nullptr,WINHTTP_NO_REFERER,
        WINHTTP_DEFAULT_ACCEPT_TYPES,WINHTTP_FLAG_SECURE));
    DWORD disable=WINHTTP_DISABLE_COOKIES|WINHTTP_DISABLE_REDIRECTS|WINHTTP_DISABLE_AUTHENTICATION;
    DWORD auth=WINHTTP_AUTOLOGON_SECURITY_LEVEL_HIGH,headerLimit=32*1024;
    const auto handle=request.handle.get();
    if(!WinHttpSetOption(handle,WINHTTP_OPTION_DISABLE_FEATURE,&disable,sizeof(disable)) ||
       !WinHttpSetOption(handle,WINHTTP_OPTION_AUTOLOGON_POLICY,&auth,sizeof(auth)) ||
       !WinHttpSetOption(handle,WINHTTP_OPTION_MAX_RESPONSE_HEADER_SIZE,&headerLimit,sizeof(headerLimit)))networkError();
    auto& header=request.context->authorization;
    if(!token.empty()){
        header.reserve(23+token.size());
        header=L"Authorization: Bearer ";
        header.append(token.begin(),token.end());
    }
    checkDeadline(deadline);
    request.wait(WinHttpSendRequest(handle,header.empty()?WINHTTP_NO_ADDITIONAL_HEADERS:header.c_str(),
        static_cast<DWORD>(header.size()),WINHTTP_NO_REQUEST_DATA,0,0,
        reinterpret_cast<DWORD_PTR>(request.context)),deadline);
    request.wait(WinHttpReceiveResponse(handle,nullptr),deadline);
    DWORD status=0,size=sizeof(status);
    if(!WinHttpQueryHeaders(handle,WINHTTP_QUERY_STATUS_CODE|WINHTTP_QUERY_FLAG_NUMBER,WINHTTP_HEADER_NAME_BY_INDEX,
       &status,&size,WINHTTP_NO_HEADER_INDEX))networkError();
    ExtensionHttpResponse result{status,{},{}};
    if(isRedirect(status)){
        wchar_t location[4097]{};
        size=sizeof(location);
        DWORD index=0;
        if(!WinHttpQueryHeaders(handle,WINHTTP_QUERY_LOCATION,WINHTTP_HEADER_NAME_BY_INDEX,location,&size,&index))denied();
        result.location.assign(location,size/sizeof(wchar_t));
        size=sizeof(location);
        if(WinHttpQueryHeaders(handle,WINHTTP_QUERY_LOCATION,WINHTTP_HEADER_NAME_BY_INDEX,location,&size,&index) ||
           GetLastError()!=ERROR_WINHTTP_HEADER_NOT_FOUND)denied();
        return result;
    }
    if(status<200 || status>=300)return result;
    for(;;){
        request.wait(WinHttpReadData(handle,request.context->bytes,sizeof(request.context->bytes),nullptr),deadline);
        const auto count=request.context->read;
        if(!count)return result;
        if(count>ExtensionBroker::BodyLimit-result.body.size())throw std::runtime_error("extension_http_response_limit");
        result.body.append(request.context->bytes,count);
    }
}
}

ExtensionBroker::ExtensionBroker(ExtensionScope scope,ExtensionCredentials credentials,Policy policy,Transport transport):
    scope_(std::move(scope)),credentials_(std::move(credentials)),policy_(std::move(policy)),
    transport_(transport?std::move(transport):winHttp) {}

nlohmann::json ExtensionBroker::request(std::string_view operation,ExtensionClock::time_point deadline) const {
    deadline=(std::min)(deadline,ExtensionClock::now()+8s);
    checkDeadline(deadline);
    const auto approved=policy_.find(operation);
    if(approved==policy_.end())denied();
    const auto& rule=approved->second;
    auto target=parseTarget(rule.url);
    const auto initialHost=target.host;
    std::optional<ExtensionSecret> token;
    if(rule.authenticated){
        token.emplace(credentials_.load(scope_));
        if(!std::ranges::all_of(token->bytes(),[](unsigned char c){return c>32 && c<127;}))denied();
    }
    bool authenticated=rule.authenticated;
    for(unsigned hop=0;;++hop){
        checkDeadline(deadline);
        const auto response=transport_(target,authenticated?token->bytes():std::span<const unsigned char>{},deadline);
        checkDeadline(deadline);
        if(response.body.size()>BodyLimit)throw std::runtime_error("extension_http_response_limit");
        if(isRedirect(response.status)){
            if(hop==5)throw std::runtime_error("extension_http_redirect_limit");
            auto next=parseTarget(redirectUrl(target,response.location));
            if(next.host!=target.host){
                if(next.host!=initialHost &&
                   std::ranges::find(rule.redirectHosts,next.host)==rule.redirectHosts.end())denied();
                authenticated=false;
            }
            target=std::move(next);
            continue;
        }
        if(response.status<200 || response.status>=300)networkError();
        const auto body=Json::parse(response.body,[](int depth,Json::parse_event_t,Json&){
            if(depth>32)throw std::runtime_error("extension_http_invalid_response");
            return true;
        },false);
        if(!body.is_object())throw std::runtime_error("extension_http_invalid_response");
        Json result=Json::object();
        for(const auto& field:rule.responseFields){
            const auto value=body.find(field);
            if(value==body.end() || !value->is_primitive())continue;
            if(token && value->is_string()){
                const auto& text=value->get_ref<const std::string&>();
                const auto secret=token->bytes();
                if(std::search(text.begin(),text.end(),secret.begin(),secret.end())!=text.end())continue;
            }
            result[field]=*value;
        }
        return result;
    }
}
}
