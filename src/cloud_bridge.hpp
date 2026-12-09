#pragma once
#include "../third_party/json.hpp"
#include <wincrypt.h>
#include <future>
#include <thread>
#include <atomic>
#include <chrono>

using Json = nlohmann::json;
namespace cloud {
inline bool testProfile=false;
inline std::wstring toWide(const std::string& value) {
    int n = MultiByteToWideChar(CP_UTF8, 0, value.data(), (int)value.size(), nullptr, 0);
    std::wstring out(n, L'\0');
    MultiByteToWideChar(CP_UTF8, 0, value.data(), (int)value.size(), out.data(), n); return out;
}
inline std::filesystem::path dataDir() {
    wchar_t p[MAX_PATH]{};
    if (FAILED(SHGetFolderPathW(nullptr, CSIDL_LOCAL_APPDATA, nullptr, 0, p))) throw std::runtime_error("Cannot find application data directory");
    auto dir = std::filesystem::path(p) / (testProfile?L"MusxiPlayer-Test":L"MusxiPlayer");
    std::filesystem::create_directories(dir); return dir;
}
inline bool importProfileOnce(const std::filesystem::path& source,const std::filesystem::path& target) {
    std::filesystem::create_directories(target);
    auto marker=target/L".test-profile-imported";
    if(std::filesystem::exists(marker))return true;
    for(const auto* name:{L"kugou-session.dat",L"kugou-library.json"}) {
        auto from=source/name,to=target/name,temp=to;temp+=L".import";
        if(!std::filesystem::exists(from) || std::filesystem::exists(to))continue;
        std::filesystem::copy_file(from,temp,std::filesystem::copy_options::overwrite_existing);
        if(std::filesystem::file_size(from)!=std::filesystem::file_size(temp))throw std::runtime_error("Incomplete profile copy");
        std::filesystem::rename(temp,to);
    }
    std::ofstream done(marker,std::ios::binary);done<<"Imported from MusxiPlayer-Test once.\n";
    return done.good();
}
inline bool migrateTestProfile() {
    if(testProfile)return true;
    try {auto target=dataDir();return importProfileOnce(target.parent_path()/L"MusxiPlayer-Test",target);}
    catch(...) {return false;} // Retry on the next start; never overwrite either profile.
}
inline Json readSession() {
    try {
        std::ifstream file(dataDir() / L"kugou-session.dat", std::ios::binary);
        std::vector<char> bytes((std::istreambuf_iterator<char>(file)), {});
        if (bytes.empty() || bytes.size() > 1024 * 1024) return nullptr;
        DATA_BLOB in{(DWORD)bytes.size(), reinterpret_cast<BYTE*>(bytes.data())}, out{};
        if (!CryptUnprotectData(&in, nullptr, nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out)) return nullptr;
        std::string text(reinterpret_cast<char*>(out.pbData), out.cbData);
        SecureZeroMemory(out.pbData, out.cbData); LocalFree(out.pbData);
        auto json = Json::parse(text, nullptr, false); SecureZeroMemory(text.data(), text.size());
        return json.is_discarded() ? Json(nullptr) : json;
    } catch (...) { return nullptr; }
}
inline bool saveSession(const Json& value) {
    try {
        auto path = dataDir() / L"kugou-session.dat";
        auto text = value.dump(); DATA_BLOB in{(DWORD)text.size(), reinterpret_cast<BYTE*>(text.data())}, out{};
        bool ok = CryptProtectData(&in, L"Musxi Player KuGou", nullptr, nullptr, nullptr, CRYPTPROTECT_UI_FORBIDDEN, &out);
        SecureZeroMemory(text.data(), text.size()); if (!ok) return false;
        auto temp = path; temp += L".tmp";
        std::ofstream file(temp, std::ios::binary | std::ios::trunc);
        file.write(reinterpret_cast<char*>(out.pbData), out.cbData); file.close(); LocalFree(out.pbData);
        return !file.fail() && MoveFileExW(temp.c_str(), path.c_str(), MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH);
    } catch (...) { return false; }
}
inline void forgetSession() { std::error_code ec; std::filesystem::remove(dataDir() / L"kugou-session.dat", ec); }

// One in-flight request per bridge. The UI polls its future without blocking.
class Bridge {
    HANDLE input = nullptr, output = nullptr;
    HANDLE job = nullptr;
    std::atomic<HANDLE> process{nullptr};
    std::atomic<bool> stopping{false};
public:
    ~Bridge() { stop(); }
    bool running() const { return process.load() != nullptr; }
    bool exited() const { auto p=process.load();return p && WaitForSingleObject(p,0)==WAIT_OBJECT_0; }
    bool start(std::wstring& error,const wchar_t* serviceName=L"bridge.cjs") {
        if (running()) return true;
        stopping = false;
        wchar_t exe[32768]{}; GetModuleFileNameW(nullptr, exe, 32768);
        auto base = std::filesystem::path(exe).parent_path();
        auto service = base / L"services" / serviceName;
        if (!std::filesystem::exists(service)) service = base.parent_path() / L"services" / serviceName;
        if (!std::filesystem::exists(service)) { error = L"缺少酷狗接口服务，请运行 setup-cloud.ps1"; return false; }
        auto node = base / L"runtime" / L"node.exe";
        if (!std::filesystem::exists(node)) {
            wchar_t found[32768]{};
            if (!SearchPathW(nullptr, L"node.exe", nullptr, 32768, found, nullptr)) { error = L"请先运行 setup-cloud.ps1 安装本机接口运行环境"; return false; }
            node = found;
        }
        SECURITY_ATTRIBUTES sa{sizeof(sa), nullptr, TRUE}; HANDLE childIn = nullptr, childOut = nullptr;
        if (!CreatePipe(&childIn, &input, &sa, 0) || !CreatePipe(&output, &childOut, &sa, 0)) {
            if (childIn) CloseHandle(childIn);
            if (childOut) CloseHandle(childOut);
            stop(); error = L"无法建立本机接口连接"; return false;
        }
        SetHandleInformation(input, HANDLE_FLAG_INHERIT, 0); SetHandleInformation(output, HANDLE_FLAG_INHERIT, 0);
        HANDLE nullHandle = CreateFileW(L"NUL", GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, &sa, OPEN_EXISTING, 0, nullptr);
        STARTUPINFOEXW si{}; si.StartupInfo.cb = sizeof(si); si.StartupInfo.dwFlags = STARTF_USESTDHANDLES | STARTF_USESHOWWINDOW;
        si.StartupInfo.wShowWindow = SW_HIDE;
        si.StartupInfo.hStdInput = childIn; si.StartupInfo.hStdOutput = childOut; si.StartupInfo.hStdError = nullHandle;
        PROCESS_INFORMATION pi{};
        std::wstring cmd = L"\"" + node.wstring() + L"\" \"" + service.wstring() + L"\"";
        job=CreateJobObjectW(nullptr,nullptr);
        JOBOBJECT_EXTENDED_LIMIT_INFORMATION limits{};limits.BasicLimitInformation.LimitFlags=JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE;
        if(!job || !SetInformationJobObject(job,JobObjectExtendedLimitInformation,&limits,sizeof(limits))) {
            CloseHandle(childIn);CloseHandle(childOut);if(nullHandle!=INVALID_HANDLE_VALUE)CloseHandle(nullHandle);
            stop();error=L"无法建立接口进程回收机制";return false;
        }
        // Do not inherit the pipe ends of another subprocess being created concurrently.
        HANDLE handles[]{childIn,childOut,nullHandle};
        SIZE_T bytes=0;
        InitializeProcThreadAttributeList(nullptr,1,0,&bytes);
        std::vector<unsigned char> attributes(bytes);
        auto list=reinterpret_cast<LPPROC_THREAD_ATTRIBUTE_LIST>(attributes.data());
        bool ok=false;
        if(nullHandle!=INVALID_HANDLE_VALUE && bytes && InitializeProcThreadAttributeList(list,1,0,&bytes)){
            si.lpAttributeList=list;
            if(UpdateProcThreadAttribute(list,0,PROC_THREAD_ATTRIBUTE_HANDLE_LIST,handles,sizeof(handles),nullptr,nullptr))
                ok=CreateProcessW(node.c_str(),cmd.data(),nullptr,nullptr,TRUE,
                    CREATE_NO_WINDOW|CREATE_SUSPENDED|EXTENDED_STARTUPINFO_PRESENT,nullptr,
                    service.parent_path().c_str(),&si.StartupInfo,&pi)!=FALSE;
            DeleteProcThreadAttributeList(list);
        }
        CloseHandle(childIn); CloseHandle(childOut); if (nullHandle != INVALID_HANDLE_VALUE) CloseHandle(nullHandle);
        if (!ok) { stop(); error = L"酷狗接口进程启动失败"; return false; }
        if(!AssignProcessToJobObject(job,pi.hProcess)) {
            TerminateProcess(pi.hProcess,0);CloseHandle(pi.hThread);CloseHandle(pi.hProcess);
            stop();error=L"无法管理接口子进程";return false;
        }
        ResumeThread(pi.hThread);
        CloseHandle(pi.hThread); process = pi.hProcess; return true;
    }
    Json call(const Json& request,ULONGLONG timeoutMs=120000,DWORD pollMs=30) {
        try {
            auto line = request.dump() + "\n"; DWORD wrote = 0;
            if (stopping || !WriteFile(input, line.data(), (DWORD)line.size(), &wrote, nullptr) || wrote != line.size()) throw std::runtime_error("pipe");
            SecureZeroMemory(line.data(), line.size());
            std::string result; auto deadline = GetTickCount64() + timeoutMs;
            while (!stopping && GetTickCount64() < deadline) {
                DWORD available = 0;
                if (!PeekNamedPipe(output, nullptr, 0, nullptr, &available, nullptr)) throw std::runtime_error("pipe");
                if (available) {
                    char buf[8192]; DWORD got = 0;
                    if (!ReadFile(output, buf, std::min<DWORD>(available, sizeof(buf)), &got, nullptr)) throw std::runtime_error("pipe");
                    result.append(buf, got);
                    if (result.size() > 32 * 1024 * 1024) throw std::runtime_error("size");
                    auto end = result.find('\n');
                    if (end != std::string::npos) return Json::parse(result.substr(0, end));
                } else {
                    auto handle = process.load();
                    if (!handle || WaitForSingleObject(handle, 0) == WAIT_OBJECT_0) throw std::runtime_error("exit");
                    std::this_thread::sleep_for(std::chrono::milliseconds(pollMs));
                }
            }
            return {{"ok", false}, {"error", "请求超时，请退出账号连接后重试"}, {"fatal", true}, {"reason", "timeout"}};
        } catch (...) { return {{"ok", false}, {"error", "本机接口连接已中断，请重新连接"}, {"fatal", true}, {"reason", "internal_error"}}; }
    }
    void cancel() { stopping = true; if(job)TerminateJobObject(job,0);else {auto p = process.load(); if (p) TerminateProcess(p, 0);} }
    // Call stop only after the request future has completed.
    void stop() {
        cancel(); auto p = process.exchange(nullptr);
        if (p) { WaitForSingleObject(p, 1000); CloseHandle(p); }
        if (input) { CloseHandle(input); input = nullptr; }
        if (output) { CloseHandle(output); output = nullptr; }
        if (job) { CloseHandle(job); job = nullptr; }
    }
};
}
