# Windows 播放 SDK 开发与验证

Core、前端和服务测试可按[贡献指南](../CONTRIBUTING.md)独立运行。完整桌面构建需要同时准备 [CEF 和服务依赖](../README.md) 以及与[清单](../licenses/FFmpeg-build.json)匹配的播放 SDK。

## 使用经核查的 SDK

目前尚未公开提供 MusxiPlayer-FFmpeg-SDK-musxi-local-2.zip。取得匹配压缩包后，在仓库根目录执行以下命令。后续可直接运行 ./setup-ffmpeg.ps1 复核现有安装。

```powershell
./setup-ffmpeg.ps1 -SdkArchive 'D:/downloads/MusxiPlayer-FFmpeg-SDK-musxi-local-2.zip'
./verify-ffmpeg.ps1 -FfmpegRoot ./build/deps/ffmpeg-musxi-a5923073-msvc
```

## 在独立目录重建

使用 [API 源码包](https://api.github.com/repos/FFmpeg/FFmpeg/zipball/a5923073bfd8f25b7300d93af3f8e690174ebd30)。普通 archive ZIP 的目录名与哈希不同，参见[核验记录](../licenses/CEF-Source-Verification.md)。下例中的路径按本机工具位置调整。保留已验证的 SDK，重建使用单独目录。

```powershell
./build-ffmpeg.ps1 -SourceArchive 'D:/downloads/ffmpeg-api.zip' `
  -VcVars 'D:/VS/VC/Auxiliary/Build/vcvars64.bat' `
  -Bash 'D:/msys64/usr/bin/bash.exe' -Make 'D:/msys64/usr/bin/make.exe' `
  -NasmDirectory 'D:/nasm' -WorkDirectory "$PWD/build/ffmpeg-dev" `
  -Prefix "$PWD/build/deps/ffmpeg-dev"
Get-FileHash ./build/deps/ffmpeg-dev/bin/*.dll -Algorithm SHA256
./verify-ffmpeg.ps1 -FfmpegRoot ./build/deps/ffmpeg-dev
```

构建脚本检查输入源码。输出校验另行比对 DLL、头文件、许可和构建材料。路径、工具链或时间戳可能导致输出差异。校验失败时，标准 CMake 配置也会停止。请报告工具版本、源码 SHA、配置和各 DLL 哈希，将独立开发测试与发行验证分开记录。保留原清单与校验逻辑，维护者复核差异后再决定是否接纳新构建。

## 发布前核查

1. 从全新目录解压候选 SDK，核对清单、归档哈希、架构、导入库和许可。复跑 setup、verify 和完整构建。
2. 按[发行记录](../licenses/Release-Readiness.md)复核对应源码、修改、构建配方、许可和替换材料。分别核对播放 SDK 与 CEF 内置 FFmpeg。
3. 记录原生回归及 CEF 验证结果。维护者确认发行后，在 GitHub Releases 同步提供版本、SHA-256、对应源码和说明，验证匿名下载与干净环境安装后更新 README。
