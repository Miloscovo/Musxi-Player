#include <winsock2.h>
#include <ws2tcpip.h>
#include "extension_broker.hpp"
#include <windows.h>
#include <winhttp.h>
#include <shlwapi.h>
#include <atomic>
#include <array>
#include <cstring>
#include <memory>
#include <optional>
#include <set>

namespace musxi::cef_adapter {
namespace {
using namespace std::chrono_literals;
using Json=nlohmann::json;

[[noreturn]] void denied(){throw std::runtime_error("extension_http_denied");}
[[noreturn]] void networkError(){throw std::runtime_error("extension_http_unavailable");}
void checkDeadline(ExtensionClock::time_point deadline){
    if(ExtensionClock::now()>=deadline)throw std::runtime_error("extension_http_timeout");
}

bool containsSecret(const Json& value,std::span<const unsigned char> secret){
    const auto contains=[&](std::string_view text){
        return std::search(text.begin(),text.end(),secret.begin(),secret.end())!=text.end();
    };
    if(value.is_string())return contains(value.get_ref<const std::string&>());
    if(value.is_object())for(const auto& [key,child]:value.items())
        if(contains(key) || containsSecret(child,secret))return true;
    if(value.is_array())for(const auto& child:value)
        if(containsSecret(child,secret))return true;
    return value.is_primitive() && contains(value.dump());
}

bool safeUrl(std::wstring_view url) {
    return !url.empty() && url.size()<=4096 && std::ranges::all_of(url,[](wchar_t c){
        return c>L' ' && c<=L'~' && c!=L'\\' && c!=L'#';
    });
}

bool publicAddress(const std::wstring& value) {
    IN_ADDR ipv4{};
    if(InetPtonW(AF_INET,value.c_str(),&ipv4)==1){
        const auto ip=ntohl(ipv4.s_addr);
        const auto a=ip>>24,b=(ip>>16)&255,c=(ip>>8)&255;
        return a!=0 && a!=10 && a!=127 && a<224 && !(a==100 && b>=64 && b<=127)
            && !(a==169 && b==254) && !(a==172 && b>=16 && b<=31)
            && !(a==192 && (b==168 || (b==0 && (c==0 || c==2)) || (b==88 && c==99)))
            && !(a==198 && (b==18 || b==19 || (b==51 && c==100))) && !(a==203 && b==0 && c==113);
    }
    IN6_ADDR ipv6{};
    if(InetPtonW(AF_INET6,value.c_str(),&ipv6)!=1)return false;
    const auto* bytes=ipv6.u.Byte;
    return (bytes[0]&0xe0)==0x20 && !(bytes[0]==0x20 && bytes[1]==0x02)
        && !(bytes[0]==0x20 && bytes[1]==0x01 && (bytes[2]<=1 || (bytes[2]==0x0d && bytes[3]==0xb8)))
        && !(bytes[0]==0x3f && bytes[1]==0xff && (bytes[2]&0xf0)==0);
}

std::vector<std::wstring> resolveAddresses(const std::wstring& host,ExtensionClock::time_point deadline) {
    checkDeadline(deadline);
    struct Lookup {
        WSADATA ws{};
        OVERLAPPED operation{};
        ADDRINFOEXW* addresses=nullptr;
        HANDLE cancellation=nullptr;
        bool initialized=WSAStartup(MAKEWORD(2,2),&ws)==0;
        ~Lookup(){
            if(addresses)FreeAddrInfoExW(addresses);
            if(operation.hEvent)CloseHandle(operation.hEvent);
            if(initialized)WSACleanup();
        }
    } lookup;
    if(!lookup.initialized || !(lookup.operation.hEvent=CreateEventW(nullptr,TRUE,FALSE,nullptr)))networkError();
    ADDRINFOEXW hints{};
    hints.ai_family=AF_UNSPEC;hints.ai_socktype=SOCK_STREAM;hints.ai_protocol=IPPROTO_TCP;
    auto result=GetAddrInfoExW(host.c_str(),L"443",NS_DNS,nullptr,&hints,&lookup.addresses,
        nullptr,&lookup.operation,nullptr,&lookup.cancellation);
    if(result==WSA_IO_PENDING){
        const auto remaining=std::chrono::ceil<std::chrono::milliseconds>(deadline-ExtensionClock::now()).count();
        if(WaitForSingleObject(lookup.operation.hEvent,static_cast<DWORD>((std::max)(0LL,remaining)))!=WAIT_OBJECT_0){
            GetAddrInfoExCancel(&lookup.cancellation);
            WaitForSingleObject(lookup.operation.hEvent,INFINITE);
            throw std::runtime_error("extension_http_timeout");
        }
        result=GetAddrInfoExOverlappedResult(&lookup.operation);
    }
    if(result)networkError();
    checkDeadline(deadline);
    std::vector<std::wstring> addresses;
    for(auto* item=lookup.addresses;item;item=item->ai_next){
        wchar_t text[INET6_ADDRSTRLEN]{};
        const void* address=nullptr;
        if(item->ai_family==AF_INET && item->ai_addrlen>=sizeof(sockaddr_in))
            address=&reinterpret_cast<const sockaddr_in*>(item->ai_addr)->sin_addr;
        else if(item->ai_family==AF_INET6 && item->ai_addrlen>=sizeof(sockaddr_in6)){
            const auto& peer=*reinterpret_cast<const sockaddr_in6*>(item->ai_addr);
            if(peer.sin6_scope_id)denied();
            address=&peer.sin6_addr;
        }
        if(!address || !InetNtopW(item->ai_family,address,text,std::size(text)) || addresses.size()>=64)denied();
        addresses.emplace_back(text);
    }
    return addresses;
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
    return {std::move(host),std::move(path),{},{},false,{},{}};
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
    std::string body;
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

ExtensionHttpResponse winHttpTransfer(const ExtensionHttpTarget& target,std::span<const unsigned char> token,
    ExtensionClock::time_point deadline,const ExtensionBroker::AudioSink& sink) {
    checkDeadline(deadline);
    HttpHandle session(WinHttpOpen(target.userAgent.empty()?L"MusxiPlayer-ExtensionBroker/1":target.userAgent.c_str(),WINHTTP_ACCESS_TYPE_NO_PROXY,
        WINHTTP_NO_PROXY_NAME,WINHTTP_NO_PROXY_BYPASS,WINHTTP_FLAG_ASYNC));
    if(!session || !WinHttpSetTimeouts(session.get(),2000,2000,2000,2000))networkError();
    HttpHandle connection(WinHttpConnect(session.get(),target.host.c_str(),INTERNET_DEFAULT_HTTPS_PORT,0));
    if(!connection)networkError();
    HttpRequest request;
    request.attach(WinHttpOpenRequest(connection.get(),target.post?L"POST":L"GET",target.path.c_str(),nullptr,
        target.referer.empty()?WINHTTP_NO_REFERER:target.referer.c_str(),
        WINHTTP_DEFAULT_ACCEPT_TYPES,WINHTTP_FLAG_SECURE));
    DWORD disable=WINHTTP_DISABLE_COOKIES|WINHTTP_DISABLE_REDIRECTS|WINHTTP_DISABLE_AUTHENTICATION;
    DWORD auth=WINHTTP_AUTOLOGON_SECURITY_LEVEL_HIGH,headerLimit=32*1024;
    const auto handle=request.handle.get();
    if(!target.address.empty() && !WinHttpSetOption(handle,WINHTTP_OPTION_RESOLUTION_HOSTNAME,
        const_cast<wchar_t*>(target.address.c_str()),static_cast<DWORD>((target.address.size()+1)*sizeof(wchar_t))))denied();
    if(!WinHttpSetOption(handle,WINHTTP_OPTION_DISABLE_FEATURE,&disable,sizeof(disable)) ||
       !WinHttpSetOption(handle,WINHTTP_OPTION_AUTOLOGON_POLICY,&auth,sizeof(auth)) ||
       !WinHttpSetOption(handle,WINHTTP_OPTION_MAX_RESPONSE_HEADER_SIZE,&headerLimit,sizeof(headerLimit)))networkError();
    auto& header=request.context->authorization;
    if(!token.empty()){
        header.reserve(23+token.size());
        header=L"Authorization: Bearer ";
        header.append(token.begin(),token.end());
    }
    if(target.post){
        if(!header.empty())header+=L"\r\n";
        header+=L"Content-Type: application/json";
        request.context->body=target.body;
    }
    auto& body=request.context->body;
    checkDeadline(deadline);
    request.wait(WinHttpSendRequest(handle,header.empty()?WINHTTP_NO_ADDITIONAL_HEADERS:header.c_str(),
        static_cast<DWORD>(header.size()),body.empty()?WINHTTP_NO_REQUEST_DATA:body.data(),
        static_cast<DWORD>(body.size()),static_cast<DWORD>(body.size()),
        reinterpret_cast<DWORD_PTR>(request.context)),deadline);
    request.wait(WinHttpReceiveResponse(handle,nullptr),deadline);
    if(!target.address.empty()){
        WINHTTP_CONNECTION_INFO peer{};
        peer.cbSize=sizeof(peer);
        DWORD bytes=sizeof(peer);
        if(!WinHttpQueryOption(handle,WINHTTP_OPTION_CONNECTION_INFO,&peer,&bytes))denied();
        const auto& remote=peer.RemoteAddress;
        if(remote.ss_family==AF_INET){
            IN_ADDR pinned{};
            if(InetPtonW(AF_INET,target.address.c_str(),&pinned)!=1 ||
               pinned.s_addr!=reinterpret_cast<const sockaddr_in&>(remote).sin_addr.s_addr)denied();
        } else if(remote.ss_family==AF_INET6){
            IN6_ADDR pinned{};
            if(InetPtonW(AF_INET6,target.address.c_str(),&pinned)!=1 ||
               std::memcmp(&pinned,&reinterpret_cast<const sockaddr_in6&>(remote).sin6_addr,sizeof(pinned)))denied();
        } else denied();
    }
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
    if(status<200 || status>=300 || (sink && status!=200))return result;
    for(;;){
        request.wait(WinHttpReadData(handle,request.context->bytes,sizeof(request.context->bytes),nullptr),deadline);
        const auto count=request.context->read;
        if(!count)return result;
        if(sink)sink(std::span(request.context->bytes,count));
        else {
            if(count>ExtensionBroker::BodyLimit-result.body.size())throw std::runtime_error("extension_http_response_limit");
            result.body.append(request.context->bytes,count);
        }
    }
}
ExtensionHttpResponse winHttp(const ExtensionHttpTarget& target,std::span<const unsigned char> token,
    ExtensionClock::time_point deadline) {
    return winHttpTransfer(target,token,deadline,{});
}
}

ExtensionBroker::ExtensionBroker(ExtensionScope scope,ExtensionCredentials credentials,Policy policy,Transport transport,AddressResolver resolver):
    scope_(std::move(scope)),credentials_(std::move(credentials)),policy_(std::move(policy)),
    transport_(transport?transport:winHttp),resolver_(resolver?std::move(resolver):transport?AddressResolver{}:resolveAddresses),
    injectedTransport_(static_cast<bool>(transport)) {}

void ExtensionBroker::pin(ExtensionHttpTarget& target,ExtensionClock::time_point deadline) const {
    if(!resolver_)return;
    const auto addresses=resolver_(target.host,deadline);
    if(addresses.empty() || !std::ranges::all_of(addresses,publicAddress))denied();
    target.address=addresses.front();
}

nlohmann::json ExtensionBroker::request(std::string_view operation,ExtensionClock::time_point deadline) const {
    return request(operation,Json::object(),deadline);
}
nlohmann::json ExtensionBroker::request(std::string_view operation,const Json& arguments,ExtensionClock::time_point deadline,
    bool allowWrite,const std::atomic_bool* cancelled) const {
    deadline=(std::min)(deadline,ExtensionClock::now()+8s);
    checkDeadline(deadline);
    const auto approved=policy_.find(operation);
    if(approved==policy_.end())denied();
    const auto& rule=approved->second;
    if(!allowWrite && rule.publicOnly && !rule.bodyKeys.empty())denied();
    auto target=parseTarget(rule.url);
    if(!arguments.is_object() || arguments.size()>2)denied();
    for(const auto& [key,value]:arguments.items()){
        const bool query=key=="query";
        if((!query && key!="body") || !value.is_object() || value.size()>24)denied();
        const auto& keys=query?rule.queryKeys:rule.bodyKeys;
        if(!query && keys.empty())denied();
        for(const auto& [name,argument]:value.items()){
            if(std::ranges::find(keys,name)==keys.end() || !argument.is_primitive())denied();
            const auto raw=argument.is_string()?argument.get<std::string>():argument.dump();
            if(raw.size()>1024)denied();
            if(query){
                const auto encode=[](std::string_view input){
                    constexpr wchar_t hex[]=L"0123456789ABCDEF";
                    std::wstring result;
                    for(unsigned char ch:input){
                        if((ch>='A' && ch<='Z') || (ch>='a' && ch<='z') || (ch>='0' && ch<='9') ||
                           ch=='-' || ch=='_' || ch=='.' || ch=='~')result+=static_cast<wchar_t>(ch);
                        else {result+=L'%';result+=hex[ch>>4];result+=hex[ch&15];}
                    }
                    return result;
                };
                target.path+=(target.path.find(L'?')==target.path.npos?L'?':L'&');
                target.path+=encode(name)+L"="+encode(raw);
                if(target.path.size()>4096)denied();
            }
        }
        if(!query){target.body=value.dump();if(target.body.size()>8192)denied();}
    }
    target.post=!rule.bodyKeys.empty();
    if(target.post && target.body.empty())target.body="{}";
    const auto initialHost=target.host;
    std::optional<ExtensionSecret> token;
    if(rule.authenticated){
        if(rule.publicOnly && !std::ranges::equal(target.host,scope_.service))denied();
        token.emplace(credentials_.load(scope_));
        if(!std::ranges::all_of(token->bytes(),[](unsigned char c){return c>32 && c<127;}))denied();
    }
    bool authenticated=rule.authenticated;
    for(unsigned hop=0;;++hop){
        if(cancelled && cancelled->load())denied();
        checkDeadline(deadline);
        if(rule.publicOnly)pin(target,deadline);
        if(cancelled && cancelled->load())denied();
        const auto response=transport_(target,authenticated?token->bytes():std::span<const unsigned char>{},deadline);
        checkDeadline(deadline);
        if(response.body.size()>BodyLimit)throw std::runtime_error("extension_http_response_limit");
        if(isRedirect(response.status)){
            if(target.post)denied(); // Never replay a write after a redirect.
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
        std::array<std::set<std::string>,33> keys;
        const auto body=Json::parse(response.body,[&](int depth,Json::parse_event_t event,Json& value){
            if(depth>32)throw std::runtime_error("extension_http_invalid_response");
            if(rule.structured && event==Json::parse_event_t::object_start)keys[depth].clear();
            if(rule.structured && event==Json::parse_event_t::key && !keys[depth-1].insert(value.get<std::string>()).second)
                throw std::runtime_error("extension_http_invalid_response");
            return true;
        },false);
        if(!body.is_object())throw std::runtime_error("extension_http_invalid_response");
        Json result=Json::object();
        for(const auto& field:rule.responseFields){
            const auto value=body.find(field);
            if(value==body.end() || (!rule.structured && !value->is_primitive()))continue;
            if(token && containsSecret(*value,token->bytes()))continue;
            result[field]=*value;
        }
        return result;
    }
}

void ExtensionBroker::downloadAudio(std::wstring_view url,const Json& headers,std::span<const std::wstring> hosts,
    const AudioSink& write,ExtensionClock::time_point deadline,const std::atomic_bool* cancelled) const {
    deadline=(std::min)(deadline,ExtensionClock::now()+60s);
    auto target=parseTarget(url);
    const auto allowed=[&](const std::wstring& host){return std::ranges::find(hosts,host)!=hosts.end();};
    if(!allowed(target.host) || !headers.is_object() || headers.size()>2 || !write)denied();
    for(const auto& [name,value]:headers.items()){
        if(!value.is_string())denied();
        const auto& text=value.get_ref<const std::string&>();
        if(text.empty() || text.size()>240 || !std::ranges::all_of(text,[](unsigned char c){return c>=32 && c<127;}))denied();
        const std::wstring wide(text.begin(),text.end());
        if(name=="Referer" && allowed(parseTarget(wide).host))target.referer=wide;
        else if(name=="User-Agent")target.userAgent=wide;
        else denied();
    }
    size_t received=0;
    const auto append=[&](std::span<const char> chunk){
        checkDeadline(deadline);
        if(chunk.size()>AudioLimit-received)throw std::runtime_error("extension_audio_size_limit");
        received+=chunk.size();
        write(chunk);
    };
    for(unsigned hop=0;;++hop){
        if(cancelled && cancelled->load())denied();
        pin(target,deadline);
        if(cancelled && cancelled->load())denied();
        checkDeadline(deadline);
        const auto response=injectedTransport_?transport_(target,{},deadline):winHttpTransfer(target,{},deadline,append);
        checkDeadline(deadline);
        if(isRedirect(response.status)){
            if(hop==5)throw std::runtime_error("extension_http_redirect_limit");
            auto next=parseTarget(redirectUrl(target,response.location));
            if(!allowed(next.host))denied();
            if(next.host==target.host){
                next.referer=std::move(target.referer);
                next.userAgent=std::move(target.userAgent);
            }
            target=std::move(next);
            continue;
        }
        if(response.status!=200)networkError();
        if(injectedTransport_)append(response.body);
        if(!received)throw std::runtime_error("extension_audio_empty");
        return;
    }
}
}
