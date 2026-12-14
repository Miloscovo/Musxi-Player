#pragma once
#include "../../third_party/json.hpp"
#include <atomic>
#include <chrono>
#include <cstdint>
#include <future>
#include <stdexcept>
#include <string>
#include <utility>

namespace musxi {

// Only the application thread dispatches and commits results. A pending service
// job reserves its logical slot while yielding the serial pipe to playback.
class LibraryJob {
    using Json=nlohmann::json;
    std::uint64_t sequence_=0, nextPoll_=0;
    std::string operation_;
public:
    static bool supports(const std::string& op) {
        return op=="search" || op=="sync" || op=="avatar";
    }
    bool active() const {return !operation_.empty();}
    void reset() {operation_.clear();}
    void prepare(Json& request) {
        if(active())throw std::logic_error("Library job already active");
        request["libraryToken"]=std::to_string(++sequence_);
    }
    bool due(std::uint64_t now) const {return active() && now>=nextPoll_;}
    Json poll() const {return {{"op","library_result"},{"libraryToken",std::to_string(sequence_)}};}

    void consume(std::string& op,Json& reply,std::uint64_t now) {
        const bool polling=op=="library_result";
        if(polling)op=operation_;
        else if(!supports(op))return;
        if(!reply.value("ok",false)) {reset();return;}
        auto data=reply.find("data");
        // Older services answer the original operation inline.
        if(!polling && (data==reply.end() || !data->contains("libraryToken")))return;
        if(data!=reply.end() && data->is_object() && data->contains("libraryToken") &&
           data->at("libraryToken")==std::to_string(sequence_) && data->contains("status")) {
            if(data->at("status")=="pending") {
                operation_=op;nextPoll_=now+100;op.clear();return;
            }
            if(data->at("status")=="ready" && data->contains("data") && data->at("data").is_object()) {
                Json payload=std::move(data->at("data"));
                reply["data"]=std::move(payload);reset();return;
            }
            if(data->at("status")=="failed") {
                const auto error=data->contains("error") && data->at("error").is_string()
                    ?data->at("error").get<std::string>():"曲库请求失败";
                reply={{"ok",false},{"error",error}};reset();return;
            }
        }
        reset();reply={{"ok",false},{"error","曲库任务响应无效"}};
    }
};

template<class Result=nlohmann::json>
class ScanTask {
    std::future<std::pair<std::uint64_t,Result>> result_;
    std::uint64_t sequence_=0;
public:
    std::atomic_bool cancelled{false};
    bool valid() const {return result_.valid();}
    bool ready() const {return valid() && result_.wait_for(std::chrono::milliseconds(0))==std::future_status::ready;}
    template<class Work> void start(Work work) {
        if(valid())throw std::logic_error("正在导入音乐，请稍后再试");
        cancelled=false;
        result_=std::async(std::launch::async,[work=std::move(work),id=++sequence_]() mutable {
            return std::make_pair(id,work());
        });
    }
    Result take() {
        auto result=result_.get();
        if(cancelled || result.first!=sequence_)throw std::runtime_error("扫描已取消");
        return std::move(result.second);
    }
    void stop() {
        cancelled=true;
        if(valid())result_.wait();
        result_={};
    }
    ~ScanTask(){stop();}
};

}
