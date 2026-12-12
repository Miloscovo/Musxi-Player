# Windows 原生依赖与构建模式

项目不提供预编译 FFmpeg SDK，也不会自动下载 FFmpeg 或 CEF。贡献者可自行编译或使用自备的第三方 SDK。Core、前端和服务测试可按[贡献指南](../CONTRIBUTING.md)独立运行。

## 准备本地环境

- FFmpeg 需要 Windows x64 共享开发包，包含 avcodec、avformat、avutil、swresample 四个组件。以 avcodec 为例，需要 `include/libavcodec/avcodec.h`、MSVC 导入库 `lib/avcodec.lib` 和唯一的 `bin/avcodec-<主版本>.dll`。只有 ffmpeg.exe 的工具包不足以构建播放器。
- CEF 使用 Windows x64 Standard 分发包，需含 cmake/FindCEF.cmake、Release/libcef.dll、libcef.lib 和 bootstrap.exe。使用与所选 CEF 兼容的 MSVC 工具链。服务运行时和 Node 依赖准备方法见 [README](../README.md)。
- 发行参考版本见[依赖清单](../licenses/FFmpeg-build.json)。其他版本可尝试构建。通过编译、链接和相应运行测试后，按已测场景记录为兼容。未经验证的组合按实验性支持处理。

在仓库根目录运行。显式参数优先，其次是 FFMPEG_ROOT 和 CEF_ROOT 环境变量，再读取当前模式构建目录的 CMake 缓存，最后使用 build/deps/ffmpeg-musxi-a5923073-msvc 和 build/deps/cef-sdk。切换 SDK 时显式传入新路径。

```powershell
$env:FFMPEG_ROOT = 'D:/deps/ffmpeg'
$env:CEF_ROOT = 'D:/deps/cef'
./setup-ffmpeg.ps1
./build.ps1
./build.ps1 -Mode Validation -Test -FixtureTool 'D:/tools/ffmpeg.exe'
```

可传入 `-Generator 'Visual Studio 17 2022'` 等本机可用且兼容的生成器。更换生成器时需要独立的干净构建树。已安装前端依赖且当前构建树已有 libwebp 源码时，使用 `./build.ps1 -Offline` 跳过 npm ci 并禁用 FetchContent 下载。默认下载的 libwebp 源码仍校验固定哈希。直接配置 CMake 时可用 `-DFETCHCONTENT_SOURCE_DIR_MUSXI_WEBP=本地源码目录` 试用其他版本。

## 三种模式

| -Mode 或 CMake 的 MUSXI_SDK_MODE | 行为 | 脚本输出目录 |
|---|---|---|
| Development（默认） | 检查必要文件、DLL 架构和可读取的头文件主版本，允许不同来源和版本 | build/cef-msvc |
| Validation | 额外报告 DLL、导入库、版本头和许可材料与发行参考值的差异，允许继续测试 | build/cef-msvc |
| Distribution | 按发行清单强制核对 SDK、许可、构建配方和部署产物，拒绝本地 libwebp 源码覆盖 | build/cef-distribution |

前两种模式在桌面构建后对比部署的 DLL 与本次选择的 SDK。这个检查可发现残留的旧 DLL。它无法单独证明 ABI 兼容，仍需运行解码、宿主和受影响的接口测试。提交 PR 时说明版本、工具链、差异和测试范围，无需为本地差异修改发行清单。

三个模式都可使用 MSVC Release 优化配置。`-ReleaseBuild` 仍要求正式版本标签，并强制使用 Distribution。测试打包和正式打包同样强制使用 Distribution。单独执行 `verify-ffmpeg.ps1` 默认严格核查。维护者已有的本地归档可继续用 `setup-ffmpeg.ps1 -SdkArchive` 严格校验，该归档不作为贡献者的构建前提。

## 在独立目录重建

使用 [API 源码包](https://api.github.com/repos/FFmpeg/FFmpeg/zipball/a5923073bfd8f25b7300d93af3f8e690174ebd30)。普通 archive ZIP 的目录名与哈希不同，参见[核验记录](../licenses/CEF-Source-Verification.md)。下例中的路径按本机工具位置调整。保留已验证的 SDK，重建使用单独目录。

```powershell
./build-ffmpeg.ps1 -SourceArchive 'D:/downloads/ffmpeg-api.zip' `
  -VcVars 'D:/VS/VC/Auxiliary/Build/vcvars64.bat' `
  -Bash 'D:/msys64/usr/bin/bash.exe' -Make 'D:/msys64/usr/bin/make.exe' `
  -NasmDirectory 'D:/nasm' -WorkDirectory "$PWD/build/ffmpeg-dev" `
  -Prefix "$PWD/build/deps/ffmpeg-dev"
Get-FileHash ./build/deps/ffmpeg-dev/bin/*.dll -Algorithm SHA256
./setup-ffmpeg.ps1 -Mode Validation -FfmpegRoot ./build/deps/ffmpeg-dev
```

该配方固定输入源码哈希。编译器、路径或时间戳产生的二进制差异可在 Validation 中查看。其他版本可使用各自的构建配方，再传入生成的 SDK 路径。自行编译时保留来源、构建参数和许可文件。

## 验证与发行

`./tests/sdk-modes.ps1` 使用临时模拟目录验证各模式的接受和拒绝条件，无需真实 SDK。维护者可用 `./tests/ffmpeg-license-check.ps1 -FfmpegRoot <已核查目录>` 测试发行材料及内部存档。按[发行记录](../licenses/Release-Readiness.md)分别核查播放 SDK 和 CEF 内置 FFmpeg 对应的源码、修改、许可与构建材料。播放器发行所需的源码交付流程保持不变。
