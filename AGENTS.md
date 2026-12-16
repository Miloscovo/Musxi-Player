# Musxi Player 开发规范

## 项目概况

- 目标平台为 Windows x64，使用 MSVC。原生核心和应用使用 C++17，管理播放和媒体库状态。CEF 宿主使用 C++20。
- 前端使用 React 和 TypeScript，由 Vite 在 `frontend/` 下构建。界面运行在 CEF 中，通过 CEF 桥接调用原生应用。歌曲列表使用 `@tanstack/react-virtual`。
- `services/` 下的 Node.js 本地服务负责音乐平台接入、歌词处理等功能。Python 用于 QQ 音乐桥接和扩展包处理。
- 部分 CMake 和脚本名称为兼容性保留了 `Vue` 字样。

## 开始修改前

先追踪受影响的界面或原生调用流程，检查调用方。在完整解决问题的前提下，控制改动范围，避免与任务无关的修改。

## 通用修改边界

- 保留工作区中与任务无关的修改，不要重置、撤销或覆盖这些改动。
- 除非用户要求，避免无关重构、新增依赖、修改生成文件、调整项目结构或进行打包、安装工作。
- 不要在日志中记录凭据、会话数据或私有服务的响应。

## 前端与原生开发规范

### 前端开发

- 能在前端完成的纯界面任务只改 `frontend/`，不要为此修改 C++、音频链路（FFmpeg、WASAPI）、CEF 宿主或桥接契约。涉及原生窗口合成等宿主能力时，按下方原生与桥接规则处理。
- 沿用现有 React、TypeScript 和 CSS 写法。除非任务需要扩大范围，界面修改应集中在现有组件、Hooks、原生 API 客户端和 CSS 中。不要重新引入 Vue。

### 原生与桥接

- CEF 桥接调用统一封装在 `frontend/src/native/`。其他组件通过现有原生 API 客户端获取播放和媒体库状态，不要直接调用原生 API 或在界面层重复维护这些状态。
- 桥接方法名、载荷和行为都属于兼容性契约。修改原生或桥接代码时，除非任务明确要求变更，否则保持现有公共接口和行为。确需变更兼容性时，先说明再实施。

### 构建兼容性

- 构建改动会影响前端产物时，先检查 `frontend/vite.config.ts`。保留 CEF 依赖的相对资源路径、本地文件内容安全策略（CSP）和经典脚本格式的 `app.js`。
- 不要在无关清理中重命名带有 `Vue` 字样的兼容设置。

### 界面与交互

- 虚拟滚动仅用于歌曲列表，其他集合使用普通 React 列表。修改歌曲列表渲染或样式时，默认保持行高、交互和虚拟滚动测量值不变。任务明确要求调整时，可按需修改相应行为，行高变化时同步调整虚拟滚动测量值。
- 主题透明度只作用于背景色。包含文字、控件或专辑封面的容器不得通过降低 `opacity` 实现透明效果。
- 悬停背景统一使用 `--hover-surface`。深色和半透明深色主题使用半透明白色高亮，不要使用绿色高亮。原本有意不设悬停背景的控件保持原样。

## 构建与验证

根据改动选择能覆盖相关行为的检查。Core、Node.js、Python 等模块的检查方法见[贡献指南中的验证范围](CONTRIBUTING.md#选择验证范围)。除非用户要求，不要构建安装包或发布产物。

- **前端**　在 `frontend/` 下运行 `npm run build` 进行类型检查和生产构建。改动影响已有测试覆盖的前端行为时，在同一目录运行 `npm test`。
- **完整构建**　Windows CEF 构建需要配置 CEF 和 FFmpeg SDK。`build.ps1` 支持 `-CefRoot` 和 `-FfmpegRoot`，会构建前端和原生目标。加上 `-Test` 会检查测试清单并运行 Release 配置的 CTest，不会执行前端的 `npm test`。
- **构建目录**　Development 和 Validation 使用 `build/cef-msvc`，Distribution 使用 `build/cef-distribution`。模式差异与参数示例见 [SDK 指南](docs/ffmpeg-development.md)。
- **定向构建**　已配置 `build/cef-msvc` 时，可运行 `cmake --build build/cef-msvc --config Release --target cef_host` 构建宿主及其依赖。默认配置下也会构建并复制前端资源。
- **原生测试**　可从相应构建目录选取相关 CTest 用例。部分测试直接编译 `application.cpp`，仅构建 `cef_host` 可能留下旧的测试程序。运行这些用例前，按需重建受影响的测试目标。

## 第三方许可证

新增生产依赖时，区分仅用于开发的依赖和随应用分发的依赖，并遵循以下要求。

- 添加前核查许可证，不要凭记忆判断。遇到 GPL、AGPL、SSPL、nonfree、专有或条款不明确的许可证，先标记为需人工审核。
- 保留要求随附的版权声明及 `LICENSE`、`COPYING`、`NOTICE` 文件。将必需的许可证文本放入 `licenses/`，必要时更新 `THIRD_PARTY_NOTICES.md`。
- 除非用户明确要求，不要修改项目自身的 `LICENSE`。

## Git 提交与协作署名

按项目所有者要求，今后创建新提交时，如果 OpenAI Codex 协助创建该提交，且实质性参与了其中的开发工作，提交消息末尾必须恰好包含一次以下署名。没有此类协助的提交不添加该署名。

```text
Co-authored-by: Codex <codex@openai.com>
```

- 正文与末尾的 trailer 区块之间留一个空行。保留其他贡献者的 trailer，已有上述署名时不要重复添加。
- 如果 Codex 原生署名提供了不同的 Codex trailer，在创建提交前统一为上述格式。不要再添加旧的备用署名 `AI-assisted-by: OpenAI Codex`。
- 保持实际开发者的 Git `user.name`、`user.email`、Author 和 Committer 不变。不要为补署名重写已有提交、修改已推送的历史或强制推送。
- 创建符合条件的提交前，用 `git interpret-trailers --parse` 检查拟提交的消息，确认上述署名完全匹配且仅出现一次。提交后检查 `git log -1 --format=fuller` 的输出和提交消息，确认 Author 和 Committer 未变，署名仅出现一次。

该署名表示 AI 协作，不代表 Codex 是独立的人类贡献者。署名邮箱是否关联 GitHub 账号需另行核实，不保证 Codex 会出现在贡献者列表中。
