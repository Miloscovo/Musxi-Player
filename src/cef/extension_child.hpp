#pragma once
#include <windows.h>
#include <sddl.h>
#include <algorithm>
#include <filesystem>
#include <functional>
#include <stdexcept>
#include <string>
#include <string_view>
#include <vector>

namespace musxi::cef_adapter {
inline std::runtime_error extensionSandboxError(const char* stage,DWORD code) {
    return std::runtime_error(std::string("extension_sandbox_unavailable:")+stage+":"+std::to_string(code));
}
struct ExtensionHandle {
    HANDLE value=nullptr;
    ~ExtensionHandle(){reset();}
    void reset(){if(value && value!=INVALID_HANDLE_VALUE)CloseHandle(value);value=nullptr;}
    ExtensionHandle()=default;
    ExtensionHandle(const ExtensionHandle&)=delete;
    ExtensionHandle& operator=(const ExtensionHandle&)=delete;
};

inline void verifyExtensionToken(HANDLE process,PSID expected) {
    ExtensionHandle token,identity;
    if(!OpenProcessToken(process,TOKEN_QUERY|TOKEN_DUPLICATE,&token.value))
        throw extensionSandboxError("open_token",GetLastError());
    DWORD size=0;
    GetTokenInformation(token.value,TokenAppContainerSid,nullptr,0,&size);
    std::vector<unsigned char> buffer(size);
    if(!size || !GetTokenInformation(token.value,TokenAppContainerSid,buffer.data(),size,&size))
        throw extensionSandboxError("query_container_sid",GetLastError());
    const auto actual=reinterpret_cast<const TOKEN_APPCONTAINER_INFORMATION*>(buffer.data())->TokenAppContainer;
    if(!actual || !EqualSid(actual,expected))throw extensionSandboxError("wrong_container_sid",0);
    if(!DuplicateToken(token.value,SecurityIdentification,&identity.value))
        throw extensionSandboxError("duplicate_token",GetLastError());
    PSECURITY_DESCRIPTOR descriptor=nullptr;
    if(!ConvertStringSecurityDescriptorToSecurityDescriptorW(
        L"O:SYG:SYD:(A;;0x3;;;AU)(A;;0x1;;;S-1-15-2-1)(A;;0x2;;;S-1-15-2-2)",SDDL_REVISION_1,&descriptor,nullptr))
        throw extensionSandboxError("lpac_descriptor",GetLastError());
    GENERIC_MAPPING mapping{};
    PRIVILEGE_SET privilege{};
    DWORD privilegeSize=sizeof(privilege),granted=0;
    BOOL allowed=FALSE;
    const BOOL checked=AccessCheck(descriptor,identity.value,MAXIMUM_ALLOWED,&mapping,&privilege,&privilegeSize,&granted,&allowed);
    const DWORD error=checked?0:GetLastError();
    LocalFree(descriptor);
    if(!checked || !allowed || (granted&3)!=2)throw extensionSandboxError("lpac_access_check",checked?granted:error);
}

struct ExtensionProcess {
    ExtensionHandle input,output,job,process;
    ~ExtensionProcess() {
        if(process.value){
            if(WaitForSingleObject(process.value,0)==WAIT_TIMEOUT)TerminateProcess(process.value,1);
            WaitForSingleObject(process.value,INFINITE);
        }
    }
};

inline void launchExtensionProcess(ExtensionProcess& child,const std::filesystem::path& executable,
    const std::wstring& arguments,const std::filesystem::path& directory,SECURITY_CAPABILITIES* sandbox) {
    auto& [input,output,job,process]=child;
    SECURITY_ATTRIBUTES inherited{sizeof(inherited),nullptr,TRUE};
    ExtensionHandle childInput,childOutput,errors,thread;
    if(!CreatePipe(&childInput.value,&input.value,nullptr,0)
        || !CreatePipe(&output.value,&childOutput.value,nullptr,0)
        || !SetHandleInformation(childInput.value,HANDLE_FLAG_INHERIT,HANDLE_FLAG_INHERIT)
        || !SetHandleInformation(childOutput.value,HANDLE_FLAG_INHERIT,HANDLE_FLAG_INHERIT))
        throw std::runtime_error("extension_child_io");
    errors.value=CreateFileW(L"NUL",GENERIC_WRITE,FILE_SHARE_READ|FILE_SHARE_WRITE,&inherited,OPEN_EXISTING,0,nullptr);
    if(errors.value==INVALID_HANDLE_VALUE)throw std::runtime_error("extension_child_io");
    HANDLE handles[]{childInput.value,childOutput.value,errors.value};
    struct Attributes {
        std::vector<unsigned char> storage;
        LPPROC_THREAD_ATTRIBUTE_LIST list=nullptr;
        ~Attributes(){if(list)DeleteProcThreadAttributeList(list);}
    } attributes;
    SIZE_T bytes=0;
    const DWORD count=sandbox?4:1;
    InitializeProcThreadAttributeList(nullptr,count,0,&bytes);
    attributes.storage.resize(bytes);
    auto list=reinterpret_cast<LPPROC_THREAD_ATTRIBUTE_LIST>(attributes.storage.data());
    if(!InitializeProcThreadAttributeList(list,count,0,&bytes))throw std::runtime_error("extension_child_attributes");
    attributes.list=list;
    if(!UpdateProcThreadAttribute(list,0,PROC_THREAD_ATTRIBUTE_HANDLE_LIST,handles,sizeof(handles),nullptr,nullptr))
        throw std::runtime_error("extension_child_handles");
    DWORD policy=PROCESS_CREATION_ALL_APPLICATION_PACKAGES_OPT_OUT;
    DWORD children=PROCESS_CREATION_CHILD_PROCESS_RESTRICTED;
    if(sandbox && (!UpdateProcThreadAttribute(list,0,PROC_THREAD_ATTRIBUTE_SECURITY_CAPABILITIES,sandbox,sizeof(*sandbox),nullptr,nullptr)
        || !UpdateProcThreadAttribute(list,0,PROC_THREAD_ATTRIBUTE_ALL_APPLICATION_PACKAGES_POLICY,&policy,sizeof(policy),nullptr,nullptr)
        || !UpdateProcThreadAttribute(list,0,PROC_THREAD_ATTRIBUTE_CHILD_PROCESS_POLICY,&children,sizeof(children),nullptr,nullptr)))
        throw extensionSandboxError("attributes",GetLastError());
    STARTUPINFOEXW si{};
    si.StartupInfo.cb=sizeof(si);
    si.StartupInfo.dwFlags=STARTF_USESTDHANDLES;
    si.StartupInfo.hStdInput=childInput.value;si.StartupInfo.hStdOutput=childOutput.value;si.StartupInfo.hStdError=errors.value;
    si.lpAttributeList=list;
    job.value=CreateJobObjectW(nullptr,nullptr);
    JOBOBJECT_EXTENDED_LIMIT_INFORMATION limits{};
    limits.BasicLimitInformation.LimitFlags=JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE|JOB_OBJECT_LIMIT_ACTIVE_PROCESS|JOB_OBJECT_LIMIT_PROCESS_MEMORY;
    limits.BasicLimitInformation.ActiveProcessLimit=1;
    limits.ProcessMemoryLimit=sandbox?128ull*1024*1024:256ull*1024*1024;
    if(!job.value || !SetInformationJobObject(job.value,JobObjectExtendedLimitInformation,&limits,sizeof(limits)))
        throw std::runtime_error("extension_child_job");
    PROCESS_INFORMATION pi{};
    const auto command=L"\""+executable.wstring()+L"\" "+arguments;
    auto commandBuffer=command;
    std::wstring environment;
    if(sandbox){
        for(const auto* name:{L"LOCALAPPDATA",L"SystemRoot",L"USERPROFILE"}){
            wchar_t value[32768]{};
            const auto length=std::wstring_view(name)==L"SystemRoot"
                ?GetWindowsDirectoryW(value,32768):GetEnvironmentVariableW(name,value,32768);
            if(!length || length>=32768)throw extensionSandboxError("profile_environment",GetLastError());
            environment+=name;environment+=L"=";environment+=value;environment.push_back(L'\0');
        }
        environment.push_back(L'\0');
    }
    if(!CreateProcessW(executable.c_str(),commandBuffer.data(),nullptr,nullptr,TRUE,
        CREATE_NO_WINDOW|CREATE_SUSPENDED|EXTENDED_STARTUPINFO_PRESENT|CREATE_UNICODE_ENVIRONMENT,
        sandbox?environment.data():nullptr,directory.c_str(),&si.StartupInfo,&pi))
        throw sandbox?extensionSandboxError("create_process",GetLastError()):std::runtime_error("extension_child_start");
    process.value=pi.hProcess;thread.value=pi.hThread;
    childInput.reset();childOutput.reset();
    if(!AssignProcessToJobObject(job.value,process.value)){
        TerminateProcess(process.value,1);throw std::runtime_error("extension_child_job");
    }
    if(sandbox)verifyExtensionToken(process.value,sandbox->AppContainerSid);
    if(ResumeThread(thread.value)==DWORD(-1))throw std::runtime_error("extension_child_start");
}

inline std::string extensionChild(const std::filesystem::path& executable,std::wstring arguments,
    const std::filesystem::path& directory,const std::string& message,SECURITY_CAPABILITIES* sandbox=nullptr,
    const std::function<std::string(const std::string&)>& broker={},ULONGLONG hostTimeoutMs=20000,
    const std::function<bool(std::string_view)>& consumeLine={}) {
    constexpr size_t outputLimit=512*1024;
    if(message.size()>4000)throw std::runtime_error("extension_child_io");
    ExtensionProcess child;
    launchExtensionProcess(child,executable,arguments,directory,sandbox);
    auto& [input,output,job,process]=child;
    const auto send=[&](const std::string& frame) {
        DWORD wrote=0;
        if(frame.size()>4000 || !WriteFile(input.value,frame.data(),static_cast<DWORD>(frame.size()),&wrote,nullptr) || wrote!=frame.size())
            throw std::runtime_error("extension_child_io");
    };
    send(message);
    if(!broker)input.reset();
    auto deadline=GetTickCount64()+(sandbox?3000:hostTimeoutMs);
    std::string response;
    const bool streaming=!sandbox && !broker && static_cast<bool>(consumeLine);
    std::string partialLine;
    size_t streamBytes=0;
    while(GetTickCount64()<deadline) {
        DWORD available=0;
        if(PeekNamedPipe(output.value,nullptr,0,nullptr,&available,nullptr) && available) {
            char block[4096];DWORD read=0;
            if(!ReadFile(output.value,block,(std::min<DWORD>)(sizeof(block),available),&read,nullptr))
                throw std::runtime_error("extension_child_io");
            if(streaming){
                streamBytes+=read;
                if(streamBytes>outputLimit)throw std::runtime_error("extension_child_output_limit");
                partialLine.append(block,read);
                size_t start=0;
                for(size_t end;(end=partialLine.find('\n',start))!=std::string::npos;start=end+1){
                    const auto line=std::string_view(partialLine).substr(start,end-start);
                    if(!consumeLine(line))response.append(partialLine,start,end-start+1);
                }
                partialLine.erase(0,start);
            }else response.append(block,read);
            if(response.size()>(sandbox?4096:outputLimit))throw std::runtime_error("extension_child_output_limit");
            if(input.value && response.find('\n')!=std::string::npos){
                const auto filtered=broker(response);
                send(filtered);
                input.reset();response.clear();deadline=GetTickCount64()+3000;
            }
        }else if(WaitForSingleObject(process.value,10)==WAIT_OBJECT_0){
            DWORD exitCode=1;
            if(!GetExitCodeProcess(process.value,&exitCode) || exitCode!=0)
                throw std::runtime_error("extension_child_failed:"+std::to_string(exitCode));
            if(PeekNamedPipe(output.value,nullptr,0,nullptr,&available,nullptr) && available)continue;
            if(streaming)response+=partialLine;
            return response;
        }
    }
    throw std::runtime_error("extension_child_timeout");
}
}
