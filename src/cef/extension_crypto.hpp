#pragma once
#include <windows.h>
#include <bcrypt.h>
#include <array>
#include <limits>
#include <span>
#include <stdexcept>
#include <string>
#include <string_view>

namespace musxi::cef_adapter::extension_crypto {
class Algorithm {
public:
    BCRYPT_ALG_HANDLE handle=nullptr;
    explicit Algorithm(LPCWSTR name) {
        if(BCryptOpenAlgorithmProvider(&handle,name,nullptr,0)<0)
            throw std::runtime_error("signature_unavailable");
    }
    ~Algorithm(){BCryptCloseAlgorithmProvider(handle,0);}
    Algorithm(const Algorithm&)=delete;
    Algorithm& operator=(const Algorithm&)=delete;
};

using Digest=std::array<unsigned char,32>;

inline Digest sha256(std::span<const unsigned char> bytes) {
    if(bytes.size()>(std::numeric_limits<ULONG>::max)())throw std::runtime_error("signature_unavailable");
    Algorithm provider(BCRYPT_SHA256_ALGORITHM);
    Digest digest{};
    if(BCryptHash(provider.handle,nullptr,0,const_cast<PUCHAR>(bytes.data()),static_cast<ULONG>(bytes.size()),
                  digest.data(),static_cast<ULONG>(digest.size()))<0)
        throw std::runtime_error("signature_unavailable");
    return digest;
}

inline std::string hex(std::span<const unsigned char> bytes) {
    constexpr char digits[]="0123456789abcdef";
    std::string result;
    result.reserve(bytes.size()*2);
    for(const auto byte:bytes) {
        result+=digits[byte>>4];
        result+=digits[byte&15];
    }
    return result;
}

inline void verifyP256(const Digest& digest,std::span<const unsigned char> signature,std::string_view publicPoint) {
    constexpr std::string_view digits="0123456789abcdef0123456789ABCDEF";
    if(publicPoint.size()!=128 || signature.size()!=64 || publicPoint.find_first_not_of(digits)!=publicPoint.npos)
        throw std::runtime_error("invalid_signature");
    struct {BCRYPT_ECCKEY_BLOB header;unsigned char point[64];} blob{{BCRYPT_ECDSA_PUBLIC_P256_MAGIC,32},{}};
    for(size_t i=0;i<64;++i)
        blob.point[i]=static_cast<unsigned char>(((digits.find(publicPoint[2*i])&15)<<4)|(digits.find(publicPoint[2*i+1])&15));
    Algorithm provider(BCRYPT_ECDSA_P256_ALGORITHM);
    BCRYPT_KEY_HANDLE key=nullptr;
    if(BCryptImportKeyPair(provider.handle,nullptr,BCRYPT_ECCPUBLIC_BLOB,&key,reinterpret_cast<PUCHAR>(&blob),sizeof(blob),0)<0)
        throw std::runtime_error("invalid_signature");
    const auto status=BCryptVerifySignature(key,nullptr,const_cast<PUCHAR>(digest.data()),static_cast<ULONG>(digest.size()),
        const_cast<PUCHAR>(signature.data()),static_cast<ULONG>(signature.size()),0);
    BCryptDestroyKey(key);
    if(status<0)throw std::runtime_error("invalid_signature");
}
}
