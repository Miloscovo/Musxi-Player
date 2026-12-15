#pragma once
#include "../../third_party/json.hpp"
#include <atomic>
#include <chrono>
#include <cstdint>
#include <future>
#include <optional>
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

// A service revision identifies a batch, not the public track-page snapshot.
// A pending poll can omit unchanged rows. Only complete lists may be persisted.
class PlaylistJob {
    using Json=nlohmann::json;
    std::uint64_t sequence_=0,nextPoll_=0;
    std::string id_,token_;
    int revision_=-1;
    bool incomplete_=false;
public:
    enum class Result { Accepted, Stale, Invalid };
    static bool isMessage(const std::string& op) {
        return op=="tracks_start" || op=="tracks_progress";
    }
    bool loading() const {return !token_.empty();}
    bool incomplete() const {return incomplete_;}
    bool complete() const {return !loading() && !incomplete_;}
    void reset() {token_.clear();id_.clear();incomplete_=false;}
    void fail() {token_.clear();incomplete_=true;}
    void interrupt() {if(loading())fail();}
    Json start(const std::string& id) {
        id_=id;token_=std::to_string(++sequence_);
        revision_=-1;nextPoll_=0;incomplete_=false;
        return {{"op","tracks_start"},{"id",id_},{"token",token_}};
    }
    std::optional<Json> poll(std::uint64_t now) {
        if(!loading() || now<nextPoll_)return std::nullopt;
        nextPoll_=now+200;
        return Json{{"op","tracks_progress"},{"token",token_},{"revision",revision_}};
    }
    Result consume(const Json& data) {
        if(!loading())return Result::Stale;
        const auto invalid=[&]{interrupt();return Result::Invalid;};
        if(!data.contains("token") || !data.at("token").is_string())return invalid();
        if(data.at("token")!=token_)return Result::Stale;
        if(data.contains("revision")) {
            const auto& revision=data.at("revision");
            if(!revision.is_number_integer() || revision<0 || revision>INT32_MAX)return invalid();
            if(revision<revision_)return Result::Stale;
        }
        if(!data.contains("status"))return invalid();
        const auto& status=data.at("status");
        if(status!="pending" && status!="completed" && status!="failed")return invalid();
        if(data.contains("tracks") && (!data.at("tracks").is_array() || !data.contains("playlist")))return invalid();
        if(data.contains("playlist")) {
            const auto& list=data.at("playlist");
            if(!list.contains("id") || list.at("id")!=id_)return invalid();
        }
        if(data.contains("revision"))revision_=data.at("revision").get<int>();
        incomplete_=status=="failed" || (data.contains("warnings") && !data.at("warnings").empty());
        if(status!="pending")token_.clear();
        return Result::Accepted;
    }
};

// Built-in service jobs use the playback generation as their wire token.
// The caller owns IPC, timers and the disposition of late cache files.
class AudioJob {
    using Json=nlohmann::json;
    bool supported_=false;
    std::optional<int> generation_;
    std::uint64_t nextPoll_=0;
public:
    static constexpr std::uint64_t pollIntervalMs=15;
    static bool isMessage(const std::string& op) {
        return op=="audio_start" || op=="audio_result" || op=="audio_job_cancel";
    }
    void observeCapabilities(const Json& reply) {
        const auto data=reply.find("data");
        if(reply.value("ok",false) && data!=reply.end() && data->contains("audioJobs") &&
           data->at("audioJobs")==true)supported_=true;
    }
    void disconnect() {finish();supported_=false;}
    void finish() {generation_.reset();}
    bool owns(int generation) const {return generation_==generation;}
    void prepare(Json& request,int generation) {
        if(!supported_ || request.value("op","")!="audio")return;
        request["op"]="audio_start";
        request["token"]=std::to_string(generation);
        generation_=generation;
        nextPoll_=0;
    }
    std::optional<Json> cancelSuperseded(int current) {
        if(!generation_ || owns(current))return std::nullopt;
        const auto token=std::to_string(*generation_);
        finish();
        return Json{{"op","audio_job_cancel"},{"token",token}};
    }
    std::optional<Json> poll(std::uint64_t now) {
        if(!generation_ || now<nextPoll_)return std::nullopt;
        nextPoll_=now+pollIntervalMs;
        return Json{{"op","audio_result"},{"token",std::to_string(*generation_)}};
    }
    // Normalize even late replies for cache cleanup, but only the matching
    // terminal reply may end the active job and stop its timer.
    bool consume(std::string& op,Json& reply,int generation) {
        if(op!="audio_start" && op!="audio_result")return false;
        const auto payload=reply.find("data");
        const bool valid=reply.value("ok",false) && payload!=reply.end() &&
            payload->contains("token") && payload->at("token")==std::to_string(generation) &&
            payload->contains("status") && payload->at("status").is_string();
        if(valid && payload->at("status")=="pending") {op.clear();return false;}
        op="audio";
        if(valid && payload->at("status")=="ready" && payload->contains("data") && payload->at("data").is_object()) {
            Json data=std::move(payload->at("data"));
            reply={{"ok",true},{"data",std::move(data)}};
        } else if(reply.value("ok",false)) {
            const std::string error=!valid?"点播响应无效":
                payload->contains("error") && payload->at("error").is_string()?
                    payload->at("error").get<std::string>():"歌曲加载已取消";
            reply={{"ok",false},{"error",error}};
        }
        if(!owns(generation))return false;
        finish();
        return true;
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
