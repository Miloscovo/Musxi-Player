#include "extension_worker.hpp"
#include "extension_storage.hpp"
#include <userenv.h>
#include <array>
#include <condition_variable>
#include <deque>
#include <future>
#include <limits>
#include <mutex>
#include <set>
#include <thread>

namespace musxi::cef_adapter {
namespace {
using Json=nlohmann::json;
using namespace std::chrono_literals;
using namespace extension_storage;

[[noreturn]] void protocol(){throw std::runtime_error("extension_worker_protocol");}
[[noreturn]] void ioError(){throw std::runtime_error("extension_worker_io");}

struct SandboxProcess {
    std::wstring name;
    fs::path directory;
    PSID sid=nullptr;
    std::unique_ptr<ExtensionProcess> child;
    uint64_t brokerId=0;
    ~SandboxProcess(){
        child.reset(); // Job and executable must be released before deleting the profile.
        if(sid){DeleteAppContainerProfile(name.c_str());FreeSid(sid);}
        if(!directory.empty()){
            DeleteFileW((directory/L"worker.exe").c_str());
            RemoveDirectoryW(directory.c_str());
        }
    }
    void launch(const fs::path& profile,std::span<const unsigned char> image){
        PinnedDirectories parent(profile);
        name=L"Musxi.Extension."+uniqueName();
        const auto result=CreateAppContainerProfile(name.c_str(),name.c_str(),L"Musxi extension worker",nullptr,0,&sid);
        if(FAILED(result))throw extensionSandboxError("profile",result);
        DirectorySecurity security(hostAcl()+L"(A;OICI;GRGX;;;"+sidString(sid)+L")");
        auto attributes=security.attributes();
        const auto work=profile/name;
        if(!CreateDirectoryW(work.c_str(),&attributes))ioError();
        directory=work;
        PinnedDirectories stage(directory);
        const auto executable=directory/L"worker.exe";
        ExtensionHandle file;
        file.value=CreateFileW(executable.c_str(),GENERIC_WRITE,0,nullptr,CREATE_NEW,FILE_ATTRIBUTE_NORMAL,nullptr);
        DWORD wrote=0;
        if(file.value==INVALID_HANDLE_VALUE ||
           !WriteFile(file.value,image.data(),static_cast<DWORD>(image.size()),&wrote,nullptr) || wrote!=image.size())ioError();
        file.reset();
        SECURITY_CAPABILITIES capabilities{sid,nullptr,0,0};
        child=std::make_unique<ExtensionProcess>();
        launchExtensionProcess(*child,executable,L"",directory,&capabilities);
    }
    void terminate(){
        if(!TerminateJobObject(child->job.value,1))TerminateProcess(child->process.value,1);
    }
    bool exited() const {return WaitForSingleObject(child->process.value,0)!=WAIT_TIMEOUT;}
};

void transfer(HANDLE pipe,void* buffer,size_t size,bool write) {
    auto* bytes=static_cast<unsigned char*>(buffer);
    while(size){
        DWORD actual=0;
        const auto count=static_cast<DWORD>(size);
        if(!(write?WriteFile(pipe,bytes,count,&actual,nullptr):ReadFile(pipe,bytes,count,&actual,nullptr)) || !actual)
            ioError();
        size-=actual;
        bytes+=actual;
    }
}

void send(HANDLE pipe,std::string& payload) {
    const auto size=payload.size();
    std::array<unsigned char,4> header{};
    for(unsigned i=0;i<4;++i)header[i]=static_cast<unsigned char>(size>>(8*i));
    transfer(pipe,header.data(),header.size(),true);
    transfer(pipe,payload.data(),size,true);
}

Json receive(HANDLE pipe) {
    std::array<unsigned char,4> header{};
    transfer(pipe,header.data(),header.size(),false);
    size_t size=0;
    for(unsigned i=0;i<4;++i)size|=size_t(header[i])<<(8*i);
    if(!size || size>ExtensionResponseLimit)protocol();
    std::string payload(size,'\0');
    transfer(pipe,payload.data(),payload.size(),false);
    // Reject BOMs and duplicate keys rather than accepting an ambiguous RPC envelope.
    if(payload.starts_with("\xef\xbb\xbf") || payload.find('\0')!=payload.npos)protocol();
    std::array<std::set<std::string>,33> keys;
    const auto message=Json::parse(payload,[&](int depth,Json::parse_event_t event,Json& value){
        if(depth>32)protocol();
        if(event==Json::parse_event_t::object_start)keys[depth].clear();
        if(event==Json::parse_event_t::key && !keys[depth-1].insert(value.get<std::string>()).second)protocol();
        return true;
    },false);
    if(!message.is_object() || !message.contains("jsonrpc") || message["jsonrpc"]!="2.0" ||
       !message.contains("id") || !message["id"].is_number_unsigned() || message["id"]==0)protocol();
    if(message.contains("method") && size>ExtensionRequestLimit)protocol();
    return message;
}

bool pending(HANDLE pipe){
    DWORD available=0;
    if(!PeekNamedPipe(pipe,nullptr,0,nullptr,&available,nullptr))ioError();
    return available!=0;
}

struct Reply { Json value; bool remoteError=false; };

Reply exchange(SandboxProcess& process,std::string& payload,uint64_t id,const ExtensionBroker* broker,
    ExtensionClock::time_point deadline,bool allowWrite,const std::atomic_bool& cancelled) {
    auto& child=*process.child;
    if(pending(child.output.value))protocol();
    send(child.input.value,payload);
    unsigned calls=0;
    for(;;){
        const auto message=receive(child.output.value);
        if(ExtensionClock::now()>=deadline)throw std::runtime_error("extension_worker_timeout");
        if(message.contains("method")){
            if(++calls>8 || message.size()!=4 || message["method"]!="http.request" ||
               message["id"].get<uint64_t>()<=process.brokerId || !message.contains("params"))protocol();
            process.brokerId=message["id"].get<uint64_t>();
            const auto& params=message["params"];
            if(!params.is_object() || (params.size()!=2 && (params.size()!=3 || !params.contains("arguments"))) || !params.contains("requestId") ||
               !params["requestId"].is_number_unsigned() || params["requestId"]!=id ||
               !params.contains("operation") || !params["operation"].is_string() ||
               params["operation"].get_ref<const std::string&>().size()>128)protocol();
            Json reply={{"jsonrpc","2.0"},{"id",process.brokerId}};
            try{
                if(!broker)throw std::runtime_error("extension_http_denied");
                reply["result"]=broker->request(params["operation"].get_ref<const std::string&>(),
                    params.value("arguments",Json::object()),deadline,allowWrite,&cancelled);
            }catch(const std::exception&){
                reply["error"]={{"code",-32001},{"message","extension_http_failed"}};
            }
            auto body=reply.dump();
            if(body.size()>ExtensionResponseLimit){
                reply.erase("result");
                reply["error"]={{"code",-32001},{"message","extension_http_failed"}};
                body=reply.dump();
            }
            if(ExtensionClock::now()>=deadline)throw std::runtime_error("extension_worker_timeout");
            send(child.input.value,body);
            continue;
        }
        if(message.size()!=3 || message["id"]!=id)protocol();
        if(message.contains("result"))return {message["result"]};
        if(!message.contains("error") || !message["error"].is_object() ||
           !message["error"].contains("code") || !message["error"]["code"].is_number_integer() ||
           !message["error"].contains("message") || !message["error"]["message"].is_string())protocol();
        return {{},true}; // Never relay worker-controlled error text.
    }
}
}

struct ExtensionWorker::State {
    fs::path profile;
    std::vector<unsigned char> image;
    ExtensionWorkerOptions options;
    std::shared_ptr<const ExtensionBroker> broker;
    mutable std::mutex mutex;
    std::condition_variable wake,ioWake;
    std::packaged_task<Reply()> work;
    std::unique_ptr<SandboxProcess> process;
    std::deque<ExtensionClock::time_point> failures;
    ExtensionClock::time_point deadline{},idle{};
    uint64_t nextId=0;
    bool active=false,expired=false,openCircuit=false;
    std::atomic_bool stopped=false,starting=false;
    std::jthread monitor,io;

    State(fs::path path,std::span<const unsigned char> bytes,ExtensionWorkerOptions settings,
        std::shared_ptr<const ExtensionBroker> policy):
        profile(std::move(path)),image(bytes.begin(),bytes.end()),options(settings),broker(std::move(policy)) {
        monitor=std::jthread([this](std::stop_token stop){watch(stop);});
        try {io=std::jthread([this](std::stop_token stop){runIo(stop);});}
        catch(...){stopThreads();throw;}
    }
    ~State(){stopThreads();}

    void stopThreads(){
        {
            std::lock_guard lock(mutex);
            monitor.request_stop();
            io.request_stop();
        }
        wake.notify_one();
        ioWake.notify_one();
        if(io.joinable())io.join();
        if(monitor.joinable())monitor.join();
    }

    void runIo(std::stop_token stop){
        std::unique_lock lock(mutex);
        while(!stop.stop_requested()){
            ioWake.wait(lock,[&]{return stop.stop_requested() || work.valid();});
            if(stop.stop_requested())return;
            auto task=std::move(work);
            lock.unlock();
            task();
            lock.lock();
        }
    }

    void fail(){
        process.reset();
        const auto now=ExtensionClock::now();
        while(!failures.empty() && now-failures.front()>=options.restartWindow)failures.pop_front();
        failures.push_back(now);
        if(failures.size()>2)openCircuit=true;
    }

    void watch(std::stop_token stop){
        std::unique_lock lock(mutex);
        while(!stop.stop_requested()){
            const auto now=ExtensionClock::now();
            if(process){
                if(active){
                    if(!expired && now>=deadline){
                        expired=true;
                        process->terminate(); // Close the only peer pipe ends and unblock pending stdin/stdout I/O.
                    }
                    if(expired || stopped)CancelSynchronousIo(io.native_handle());
                    wake.wait_until(lock,expired || stopped?now+25ms:deadline);
                    continue;
                }else{
                    if(process->exited())fail();
                    else if(now-idle>=options.idleTimeout)process.reset();
                    else {wake.wait_until(lock,(std::min)(idle+options.idleTimeout,now+25ms));continue;}
                }
            }
            wake.wait(lock,[&]{return stop.stop_requested() || (process && (!active || !expired));});
        }
    }
};

ExtensionWorker::ExtensionWorker(fs::path profile,ExtensionScope scope,std::span<const unsigned char> verifiedImage,
    ExtensionWorkerOptions options,std::shared_ptr<const ExtensionBroker> broker) {
    if(verifiedImage.empty() || verifiedImage.size()>16*1024*1024 || scope.extensionId.empty() ||
       scope.connectionId.empty() || scope.service.empty() ||
       (broker && (!(scope==broker->scope()) || profile!=broker->profile())) ||
       options.idleTimeout<=0ms || options.restartWindow<=0ms)
        throw std::runtime_error("extension_worker_configuration");
    state_=std::make_unique<State>(std::move(profile),verifiedImage,options,std::move(broker));
}
ExtensionWorker::~ExtensionWorker()=default;

Json ExtensionWorker::request(std::string_view method,const Json& params,std::chrono::milliseconds budget) {
    const auto now=ExtensionClock::now();
    if(budget<=0ms || budget>5min || method.empty() || method.size()>128)
        throw std::runtime_error("extension_worker_request");
    auto& s=*state_;
    std::unique_lock lock(s.mutex);
    if(s.stopped)throw std::runtime_error("extension_worker_stopped");
    if(s.active)throw std::runtime_error("extension_worker_busy");
    if(s.process && s.process->exited())s.fail();
    if(s.openCircuit)throw std::runtime_error("extension_worker_circuit_open");
    if(s.nextId==(std::numeric_limits<uint64_t>::max)())protocol();
    const auto id=++s.nextId;
    auto payload=Json{{"jsonrpc","2.0"},{"id",id},{"method",method},{"params",params},{"timeoutMs",budget.count()}}.dump();
    if(payload.size()>ExtensionRequestLimit)throw std::runtime_error("extension_worker_request_limit");
    try {
        if(!s.process){
            s.starting=true;
            s.process=std::make_unique<SandboxProcess>();
            s.process->launch(s.profile,s.image);
            s.starting=false;
        }
    }catch(...){s.starting=false;s.fail();throw;}
    s.deadline=now+budget;
    if(ExtensionClock::now()>=s.deadline){s.fail();throw std::runtime_error("extension_worker_timeout");}
    auto& process=*s.process;
    s.work=std::packaged_task<Reply()>([&process,&cancelled=s.stopped,policy=s.broker.get(),id,end=s.deadline,body=std::move(payload),
        allowWrite=method=="setFavorite" || method=="addToCollection"]() mutable {
        return exchange(process,body,id,policy,end,allowWrite,cancelled);
    });
    auto result=s.work.get_future();
    s.active=true;
    s.expired=false;
    s.wake.notify_one();
    s.ioWake.notify_one();
    lock.unlock();

    Reply reply;
    try {reply=result.get();}
    catch(...){
        lock.lock();
        const bool timeout=s.expired || ExtensionClock::now()>=s.deadline;
        s.active=false;
        if(s.stopped)s.process.reset();
        else s.fail();
        s.wake.notify_one();
        if(s.stopped)throw std::runtime_error("extension_worker_stopped");
        if(timeout)throw std::runtime_error("extension_worker_timeout");
        throw;
    }
    lock.lock();
    s.active=false;
    s.idle=ExtensionClock::now();
    s.wake.notify_one();
    if(s.stopped){s.process.reset();throw std::runtime_error("extension_worker_stopped");}
    if(s.expired || s.idle>=s.deadline){s.fail();throw std::runtime_error("extension_worker_timeout");}
    if(reply.remoteError)throw std::runtime_error("extension_worker_remote_error");
    return std::move(reply.value);
}

void ExtensionWorker::retry(){
    std::lock_guard lock(state_->mutex);
    if(state_->stopped)throw std::runtime_error("extension_worker_stopped");
    if(state_->active)throw std::runtime_error("extension_worker_busy");
    state_->failures.clear();
    state_->openCircuit=false;
}

void ExtensionWorker::stop(){
    auto& s=*state_;
    std::lock_guard lock(s.mutex);
    if(s.stopped)return;
    s.stopped=true;
    if(s.process && s.active)s.process->terminate();
    else s.process.reset();
    s.wake.notify_one();
}

bool ExtensionWorker::running() const {
    std::lock_guard lock(state_->mutex);
    return state_->process && !state_->process->exited();
}
bool ExtensionWorker::starting() const {return state_->starting;}
bool ExtensionWorker::stopped() const {
    return state_->stopped;
}
const std::atomic_bool& ExtensionWorker::cancellation() const {return state_->stopped;}

bool ExtensionWorker::circuitOpen() const {
    std::lock_guard lock(state_->mutex);
    return state_->openCircuit && !state_->stopped;
}
}
