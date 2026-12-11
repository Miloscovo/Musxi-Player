#pragma once
#include "extension_broker.hpp"
#include <memory>
#include <atomic>

namespace musxi::cef_adapter {
inline constexpr size_t ExtensionRequestLimit=64*1024;
inline constexpr size_t ExtensionResponseLimit=1024*1024;

struct ExtensionWorkerOptions {
    std::chrono::milliseconds idleTimeout=std::chrono::seconds(60);
    std::chrono::milliseconds restartWindow=std::chrono::seconds(60);
};

// One session per host profile and granted scope. Only pass an image whose signature and
// digest the trusted caller has already verified. Invoke request on a background thread.
class ExtensionWorker {
public:
    ExtensionWorker(std::filesystem::path profile,ExtensionScope,std::span<const unsigned char> verifiedImage,
        ExtensionWorkerOptions options={},std::shared_ptr<const ExtensionBroker> broker={});
    ~ExtensionWorker();
    ExtensionWorker(const ExtensionWorker&)=delete;
    ExtensionWorker& operator=(const ExtensionWorker&)=delete;

    nlohmann::json request(std::string_view method,const nlohmann::json& params,std::chrono::milliseconds budget);
    void retry();
    void stop();
    bool running() const;
    bool starting() const;
    bool stopped() const;
    const std::atomic_bool& cancellation() const;
    bool circuitOpen() const;
private:
    struct State;
    std::unique_ptr<State> state_;
};
}
