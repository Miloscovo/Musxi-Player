#pragma once
#include "extension_credentials.hpp"
#include "../../third_party/json.hpp"
#include <chrono>
#include <functional>
#include <map>

namespace musxi::cef_adapter {
using ExtensionClock=std::chrono::steady_clock;

struct ExtensionHttpOperation {
    std::wstring url; // Host-provided HTTPS GET endpoint.
    std::vector<std::wstring> redirectHosts;
    std::vector<std::string> responseFields;
    bool authenticated=false;
};

struct ExtensionHttpTarget { std::wstring host,path; };
struct ExtensionHttpResponse { unsigned status; std::wstring location; std::string body; };

class ExtensionBroker {
public:
    using Policy=std::map<std::string,ExtensionHttpOperation,std::less<>>;
    using Transport=std::function<ExtensionHttpResponse(const ExtensionHttpTarget&,std::span<const unsigned char>,
        ExtensionClock::time_point)>;
    static constexpr size_t BodyLimit=1024*1024;

    // This policy and credential store are assigned by the host before launching the worker.
    ExtensionBroker(ExtensionScope,ExtensionCredentials,Policy,Transport={});
    const ExtensionScope& scope() const { return scope_; }
    std::filesystem::path profile() const { return credentials_.profile(); }
    nlohmann::json request(std::string_view operation,ExtensionClock::time_point deadline) const;
private:
    ExtensionScope scope_;
    ExtensionCredentials credentials_;
    Policy policy_;
    Transport transport_;
};
}
