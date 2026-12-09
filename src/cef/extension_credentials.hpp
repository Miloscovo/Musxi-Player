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
    explicit ExtensionCredentials(std::filesystem::path profile);
    std::filesystem::path profile() const { return root_.parent_path(); }
    void store(const ExtensionScope&,std::span<const unsigned char>) const;
    ExtensionSecret load(const ExtensionScope&) const;
private:
    std::filesystem::path root_;
};
}
