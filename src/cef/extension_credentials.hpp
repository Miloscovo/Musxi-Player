#pragma once
#include <filesystem>
#include <span>
#include <string>
#include <vector>

namespace musxi::cef_adapter {
struct ExtensionScope {
    std::string extensionId,connectionId,service;
    bool operator==(const ExtensionScope&) const=default;
};

class ExtensionSecret {
public:
    explicit ExtensionSecret(std::vector<unsigned char> bytes):bytes_(std::move(bytes)){}
    ExtensionSecret(ExtensionSecret&&) noexcept=default;
    ExtensionSecret& operator=(ExtensionSecret&&)=delete;
    ~ExtensionSecret();
    std::span<const unsigned char> bytes() const { return bytes_; }
private:
    std::vector<unsigned char> bytes_;
};

class ExtensionCredentials {
public:
    explicit ExtensionCredentials(std::filesystem::path profile,const std::string& extensionId={});
    std::filesystem::path profile() const { return profile_; }
    void store(const ExtensionScope&,std::span<const unsigned char>) const;
    ExtensionSecret load(const ExtensionScope&) const;
    void erase(const ExtensionScope&) const;
    void eraseExtension() const;
private:
    std::filesystem::path profile_,root_;
    std::string extensionId_;
};
}
