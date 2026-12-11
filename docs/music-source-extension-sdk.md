# 外置音源 SDK

`MusicSourceProvider` v1 接受用户导入的本地 ZIP。导入只安装包。启用时播放器展示当前版本、发布者及网络范围，并绑定本次授权到当前安装身份。更新和回滚都需要重新启用。停用或卸载会终止对应的 LPAC 会话。

## 包和授权

沿用[扩展包规范](extension-architecture-rfc.md#4-外部扩展包规范)。归档上限 32 MiB，单文件 16 MiB，解包总量 64 MiB，最多 512 个条目。文件清单必须覆盖归档内容，`manifest.json` 和可选的 `manifest.sig` 除外。签名是针对清单原始 UTF-8 字节的 ECDSA P-256/SHA-256 IEEE P1363 签名，共 64 字节。宿主可通过构建期 `MUSXI_MUSIC_SOURCE_PUBLIC_KEY` 配置音源发布者公钥。默认没有预置信任的音源发布者。已验证与未验证包均须用户授权。

清单包含 `schemaVersion`、`id`、`name`、`version`、`minHostVersion`、`permissions`、`points`、`files`。版本使用 SemVer。下面是 `points` 内的虚构示例。将可执行文件按归档路径写入 `files`，同时记录实际字节数和小写 SHA-256。

```json
{
  "type": "MusicSourceProvider",
  "version": 1,
  "entry": "provider.exe",
  "runtime": "win32-x64",
  "capabilities": ["search", "listCollections", "listTracks", "resolveAudio"],
  "network": {
    "apiHosts": ["catalog.example.test"],
    "audioHosts": ["audio.example.test"],
    "operations": {
      "catalog.search": {
        "host": "catalog.example.test",
        "path": "/v1/search",
        "queryKeys": ["q", "page"],
        "responseFields": ["items", "hasMore"]
      }
    }
  }
}
```

请将入口构建为自包含 Windows x64 PE 可执行文件，例如使用 MSVC 静态 CRT（`/MT`）。可执行文件须使用 stdin/stdout 的管道协议。宿主只复制校验通过的入口文件到只读 LPAC 工作目录。ZIP 中其余文件可用于许可证、文档和源码；Worker 运行时资源应嵌入可执行文件。LPAC 无直接网络权限，且禁止派生子进程。

## 帧与方法

每帧由小端 32 位无符号字节数和一个 UTF-8 JSON 对象组成。宿主请求上限 64 KiB，Worker 响应上限 1 MiB。stdout 只写协议。正常请求含 `jsonrpc: "2.0"`、宿主递增的 `id`、`method`、`params`、`timeoutMs`，每次返回同一 ID 及一个 `result` 或 `error`。返回错误使用整数 `code` 和字符串 `message`，例如 `-32601` 表示方法不存在、`-32602` 表示参数无效。播放器使用固定错误提示。

| 方法 | `params` | `result` |
| --- | --- | --- |
| `search` | `{query,page,limit}` | `{items,hasMore?,total?}` |
| `listCollections` | `{page,limit}` | `{items,hasMore?}` |
| `listTracks` | `{collectionId,page,limit}` | `{items,hasMore?}` |
| `resolveAudio` | `{id}` | `{url,headers?}` |
| `favoriteStatus` / `setFavorite` | `{id}` / `{id,enabled}` | `{liked}`，需要声明 `favorites` |
| `addToCollection` | `{id,collectionId}` | `{added:true}`，需要声明 `playlistWrite` |
| `lyrics` | `{id}` | `{text}`，纯文本或 LRC，最大 128 KiB，需要声明 `lyrics` |

列表页码从 1 开始，每页最多 50 条，歌单列表或歌单曲目最多读取 20 页。每条包含非空 `id`、`name`；曲目可选 `artist`、`album`、整数毫秒 `durationMs`，歌单可选 `editable`。ID 为最长 384 字节的 UTF-8 不透明值，同一页内唯一。宿主为 ID 加入扩展及连接命名空间。当前每个扩展在一个档案内使用一条连接。空结果用空数组，最后一页应省略 `hasMore` 或返回 `false`。

## HTTPS Broker 与音频

Worker 在处理宿主请求时，可发送嵌套的 `http.request` 帧。`id` 是 Worker 自己递增的整数，`requestId` 对应正在执行的宿主请求。

```json
{"jsonrpc":"2.0","id":1,"method":"http.request","params":{"requestId":7,"operation":"catalog.search","arguments":{"query":{"q":"synthetic","page":1}}}}
```

操作名称、HTTPS 主机、路径及允许的字段由清单固定。分页游标可以声明为查询字段。Broker 将响应投影到 `responseFields`，失败返回 JSON-RPC `-32001`。每次请求最多 8 秒、最多 5 次重定向、最多 1 MiB 响应；每跳验证 HTTPS、精确白名单和公网地址。声明 `bodyKeys` 的操作使用 JSON POST，只能在用户触发的收藏或加歌单方法中调用，禁止重定向重放。

声明 `auth` 时，必须有 `authenticated: true` 的操作，并且这些操作都使用同一个主机。通过扩展页的 Windows 凭据窗口输入该主机的 Bearer 令牌。宿主按扩展、连接及主机绑定 DPAPI 凭据；跨主机跳转剥离认证。卸载时取消勾选「保留扩展数据」会删除凭据和包私有数据。

`resolveAudio.url` 必须命中 `audioHosts`，可选请求头只接受 `Referer` 和 `User-Agent`。宿主匿名下载至临时缓存，单次上限 60 秒及 128 MiB，验证媒体文件后交给 FFmpeg 和 WASAPI。路径和缓存都由宿主管理。Worker 不应将媒体 URL 或本地路径放进曲目信息。

## 离线开发

使用虚构的 `*.example.test` 主机及自己生成的媒体。可以参考 [CTest 夹具](../tests/extension-worker-fixture.cpp)实现帧读写，或运行 `ctest --test-dir build/cef-msvc -C Release -R "music-source-runtime|extension-worker|extension-sandbox" --output-on-failure`。端到端用例临时打包合成 Worker，并由测试传输提供 WAV 数据。运行后临时档案和 ZIP 自动清理。
