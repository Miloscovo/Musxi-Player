#pragma once
#include <atomic>
#include <chrono>
#include <cstdint>
#include <initializer_list>

// Single output thread resets after releasing the previous source, before starting decode.
namespace timing {
enum class Fault { None, Changed, Invalidated, Padding };
inline std::atomic<Fault> fault{};
inline std::atomic_bool enableReuse{},reused{};
inline std::atomic<const char*> decision{"none"};
using Stamp=std::atomic<std::int64_t>;
inline Stamp deviceBegin{},deviceReady{},open{},read{},pcm{},submit{},start{},clockAdvance{};
inline std::int64_t now() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}
inline void first(Stamp& stamp) {
    if(stamp.load(std::memory_order_relaxed))return;
    std::int64_t empty=0;
    stamp.compare_exchange_strong(empty,now());
}
inline void reset() {
    reused=false;
    for(auto* stamp:{&deviceBegin,&deviceReady,&open,&read,&pcm,&submit,&start,&clockAdvance})stamp->store(0);
}
}
