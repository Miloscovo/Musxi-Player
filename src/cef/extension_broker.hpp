#pragma once
#include "extension_credentials.hpp"
#include "../../third_party/json.hpp"
#include <chrono>
#include <atomic>
#include <functional>
#include <map>

namespace musxi::cef_adapter {
using ExtensionClock=std::chrono::steady_clock;

struct ExtensionHttpOperation {
    std::wstring url; // Host-provided HTTPS GET endpoint.
    std::vector<std::wstring> redirectHosts;
    std::vector<std::string> responseFields;
    bool authenticated=false;
    std::vector<std::string> queryKeys, bodyKeys;
    bool structured=false;
    bool publicOnly=false;
};

struct ExtensionHttpTarget {
    std::wstring host,path,address;
    std::string body;
    bool post=false;
    std::wstring referer,userAgent;
};
struct ExtensionHttpResponse { unsigned status; std::wstring location; std::string body; };

class ExtensionBroker {
public:
    using Policy=std::map<std::string,ExtensionHttpOperation,std::less<>>;
    using Transport=std::function<ExtensionHttpResponse(const ExtensionHttpTarget&,std::span<const unsigned char>,
        ExtensionClock::time_point)>;
    using AddressResolver=std::function<std::vector<std::wstring>(const std::wstring&,ExtensionClock::time_point)>;
    using AudioSink=std::function<void(std::span<const char>)>;
    static constexpr size_t BodyLimit=1024*1024;
    static constexpr size_t AudioLimit=128*1024*1024;

    // This policy and credential store are assigned by the host before launching the worker.
    ExtensionBroker(ExtensionScope,ExtensionCredentials,Policy,Transport={},AddressResolver={});
    const ExtensionScope& scope() const { return scope_; }
    std::filesystem::path profile() const { return credentials_.profile(); }
    nlohmann::json request(std::string_view operation,ExtensionClock::time_point deadline) const;
    nlohmann::json request(std::string_view operation,const nlohmann::json& arguments,
        ExtensionClock::time_point deadline,bool allowWrite=true,const std::atomic_bool* cancelled=nullptr) const;
    void downloadAudio(std::wstring_view url,const nlohmann::json& headers,std::span<const std::wstring> hosts,
        const AudioSink&,ExtensionClock::time_point deadline,const std::atomic_bool* cancelled=nullptr) const;
private:
    void pin(ExtensionHttpTarget&,ExtensionClock::time_point) const;
    ExtensionScope scope_;
    ExtensionCredentials credentials_;
    Policy policy_;
    Transport transport_;
    AddressResolver resolver_;
    bool injectedTransport_;
};
}
