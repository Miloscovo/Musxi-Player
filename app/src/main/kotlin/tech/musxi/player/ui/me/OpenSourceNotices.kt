package tech.musxi.player.ui.me

/** Grouping of open-source notices grounded in THIRD_PARTY_NOTICES.md. */
enum class OpenSourceCategory(
    val title: String,
    val usageNote: String,
    val footer: String? = null,
) {
    PROJECT(
        title = "项目与上游",
        usageNote = "Musxi 项目自身及其上游源码。",
        footer = "本应用为自由软件，遵循 GNU GPL-3.0-or-later 许可协议。",
    ),
    LIBRARIES(
        title = "界面与运行库",
        usageNote = "作为运行时依赖随应用一同分发。",
        footer = "仅列出随应用分发的运行时开源库与组件，不含仅用于测试的工具。",
    ),
    PROTOCOLS(
        title = "平台协议研究与适配致谢",
        usageNote = "仅作平台接口兼容研究参考，不代表平台官方授权。",
        footer = "平台接口研究仅用于个人多源播放兼容，不代表平台官方授权或内嵌官方 SDK。",
    ),
    DESIGN(
        title = "设计参考致谢",
        usageNote = "仅作交互与视觉参考，未复用任何代码或资源。",
        footer = "仅作交互与视觉体验参考，未引入源码或资源。",
    ),
}

/**
 * One open-source notice entry shown under "我的 → 关于 → 开源致谢".
 *
 * Both asset paths are relative to `assets/` (e.g. `licenses/AndroidX-Apache-2.0.txt`).
 */
data class OpenSourceEntry(
    val id: String,
    val category: OpenSourceCategory,
    val name: String,
    val author: String,
    val license: String,
    val summary: String,
    val licenseAssetPath: String?,
    val fallbackNotice: String,
    val homepageUrl: String? = null,
    val noticeAssetPath: String? = null,
)

/** Authoritative catalog synchronized with THIRD_PARTY_NOTICES.md and packaged `assets/licenses/`. */
val OpenSourceCatalog: List<OpenSourceEntry> = listOf(
    OpenSourceEntry(
        id = "musxi-pc",
        category = OpenSourceCategory.PROJECT,
        name = "Musxi Player（PC 上游）",
        author = "Miloscovo and contributors",
        license = "GPL-3.0-or-later",
        summary = "桌面端源项目与图标设计来源",
        licenseAssetPath = "licenses/Musxi-GPL-3.0.txt",
        fallbackNotice = "Musxi Player 基于 GNU GPL-3.0-or-later 发布。",
        homepageUrl = "https://github.com/Miloscovo/Musxi-Player",
    ),
    OpenSourceEntry(
        id = "musxi-android",
        category = OpenSourceCategory.PROJECT,
        name = "Musxi Player Android",
        author = "qwt1011 and contributors",
        license = "GPL-3.0-or-later",
        summary = "本安卓客户端独立仓库",
        licenseAssetPath = "licenses/Musxi-GPL-3.0.txt",
        fallbackNotice = "Musxi Player Android 基于 GNU GPL-3.0-or-later 发布。",
        homepageUrl = "https://github.com/qwt1011/Musxi-Player-Android",
    ),
    OpenSourceEntry(
        id = "androidx-media3",
        category = OpenSourceCategory.LIBRARIES,
        name = "Jetpack Compose / AndroidX / Media3",
        author = "Android Open Source Project",
        license = "Apache-2.0",
        summary = "界面框架、系统兼容与音频播放引擎",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "AndroidX 与 Media3 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://developer.android.com/jetpack",
    ),
    OpenSourceEntry(
        id = "androidx-camerax",
        category = OpenSourceCategory.LIBRARIES,
        name = "AndroidX CameraX 1.4.2",
        author = "Android Open Source Project",
        license = "Apache-2.0 / BSD-3-Clause",
        summary = "纯开源相机预览与图像分析管线（零 GMS）",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        noticeAssetPath = "licenses/libyuv-BSD-3-Clause.txt",
        fallbackNotice = "AndroidX CameraX 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://developer.android.com/training/camerax",
    ),
    OpenSourceEntry(
        id = "zxing-core",
        category = OpenSourceCategory.LIBRARIES,
        name = "ZXing Core 3.5.3",
        author = "ZXing Authors",
        license = "Apache-2.0",
        summary = "纯 Java 二维码识别与解码核心库",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "ZXing Core 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://github.com/zxing/zxing",
    ),
    OpenSourceEntry(
        id = "kotlin",
        category = OpenSourceCategory.LIBRARIES,
        name = "Kotlin & Coroutines",
        author = "JetBrains",
        license = "Apache-2.0",
        summary = "编程语言与结构化并发运行时",
        licenseAssetPath = "licenses/Kotlin-Apache-2.0.txt",
        fallbackNotice = "Kotlin 与 kotlinx.coroutines 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://kotlinlang.org/",
    ),
    OpenSourceEntry(
        id = "coil3",
        category = OpenSourceCategory.LIBRARIES,
        name = "Coil 3",
        author = "Coil Contributors",
        license = "Apache-2.0",
        summary = "封面与头像异步图片加载",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "Coil 3 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://coil-kt.github.io/coil/",
    ),
    OpenSourceEntry(
        id = "okhttp",
        category = OpenSourceCategory.LIBRARIES,
        name = "OkHttp & Okio",
        author = "Square",
        license = "Apache-2.0",
        summary = "网络传输与底层流缓冲",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "OkHttp 与 Okio 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://square.github.io/okhttp/",
    ),
    OpenSourceEntry(
        id = "haze",
        category = OpenSourceCategory.LIBRARIES,
        name = "Haze",
        author = "Chris Banes",
        license = "Apache-2.0",
        summary = "浮卡、顶栏与面板的实时高斯模糊材质",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "Haze 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://github.com/chrisbanes/haze",
    ),
    OpenSourceEntry(
        id = "backdrop",
        category = OpenSourceCategory.LIBRARIES,
        name = "Backdrop",
        author = "Kyant",
        license = "Apache-2.0",
        summary = "Android 13+ 液态玻璃折射与高光效果",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "Backdrop 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://github.com/Kyant0/AndroidLiquidGlass",
    ),
    OpenSourceEntry(
        id = "kyant-shapes",
        category = OpenSourceCategory.LIBRARIES,
        name = "Shapes",
        author = "Kyant",
        license = "Apache-2.0",
        summary = "G2 连续曲率圆角形状系统",
        licenseAssetPath = "licenses/AndroidX-Apache-2.0.txt",
        fallbackNotice = "Shapes 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://github.com/Kyant0/Shapes",
    ),
    OpenSourceEntry(
        id = "lyricon",
        category = OpenSourceCategory.LIBRARIES,
        name = "Lyricon Provider / Model",
        author = "Proify, Tomakino",
        license = "Apache-2.0",
        summary = "状态栏 / 灵动岛歌词系统桥接协议（0.1.70）",
        licenseAssetPath = "licenses/Lyricon-Apache-2.0.txt",
        fallbackNotice = "Lyricon Provider / Model 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://github.com/tomakino/lyricon-api",
    ),
    OpenSourceEntry(
        id = "guava",
        category = OpenSourceCategory.LIBRARIES,
        name = "Guava",
        author = "Google / Guava Authors",
        license = "Apache-2.0",
        summary = "集合与异步工具（Media3 传递依赖）",
        licenseAssetPath = "licenses/Guava-LICENSE.txt",
        noticeAssetPath = "licenses/Guava-NOTICE.txt",
        fallbackNotice = "Guava 遵循 Apache License 2.0 许可协议。",
        homepageUrl = "https://github.com/google/guava",
    ),
    OpenSourceEntry(
        id = "curve25519",
        category = OpenSourceCategory.LIBRARIES,
        name = "curve25519-java",
        author = "Whisper Systems",
        license = "GPL-3.0",
        summary = "纯 Java X25519 密钥交换实现",
        licenseAssetPath = "licenses/curve25519-java-GPL-3.0.txt",
        fallbackNotice = "curve25519-java 遵循 GNU GPL v3.0 许可协议。",
        homepageUrl = "https://github.com/signalapp/curve25519-java",
    ),
    OpenSourceEntry(
        id = "qrcode",
        category = OpenSourceCategory.LIBRARIES,
        name = "QR-Code-generator",
        author = "Project Nayuki",
        license = "MIT",
        summary = "登录二维码矩阵生成",
        licenseAssetPath = "licenses/QR-Code-generator-MIT.txt",
        fallbackNotice = "QR-Code-generator 遵循 MIT 许可协议。",
        homepageUrl = "https://github.com/nayuki/QR-Code-generator",
    ),
    OpenSourceEntry(
        id = "netease-api",
        category = OpenSourceCategory.PROTOCOLS,
        name = "NeteaseCloudMusicApiEnhanced",
        author = "Binaryify & Contributors",
        license = "MIT",
        summary = "网易云音乐协议与接口兼容研究参考",
        licenseAssetPath = "licenses/NeteaseCloudMusicApi-MIT.txt",
        noticeAssetPath = "platform-netease-NOTICE.txt",
        fallbackNotice = "NeteaseCloudMusicApiEnhanced 遵循 MIT 许可协议。",
        homepageUrl = "https://github.com/NeteaseCloudMusicApiEnhanced/api-enhanced",
    ),
    OpenSourceEntry(
        id = "kugou-api",
        category = OpenSourceCategory.PROTOCOLS,
        name = "KuGouMusicApi",
        author = "MakcRe",
        license = "MIT",
        summary = "酷狗音乐协议与接口兼容研究参考",
        licenseAssetPath = "licenses/KuGouMusicApi-MIT.txt",
        noticeAssetPath = "platform-kugou-NOTICE.txt",
        fallbackNotice = "KuGouMusicApi 遵循 MIT 许可协议。",
        homepageUrl = "https://github.com/MakcRe/KuGouMusicApi",
    ),
    OpenSourceEntry(
        id = "qq-api",
        category = OpenSourceCategory.PROTOCOLS,
        name = "QQMusicApi / qqmusic-api-python",
        author = "Luren & L-1124",
        license = "GPL-3.0-or-later",
        summary = "QQ 音乐协议与接口兼容研究参考",
        licenseAssetPath = "licenses/QQMusicApi-GPL-3.0.txt",
        noticeAssetPath = "platform-qq-NOTICE.txt",
        fallbackNotice = "QQMusicApi 遵循 GNU GPL-3.0-or-later 许可协议。",
        homepageUrl = "https://github.com/L-1124/QQMusicApi",
    ),
    OpenSourceEntry(
        id = "qrc-decoder",
        category = OpenSourceCategory.PROTOCOLS,
        name = "QrcCipher / QQMusicDecoder",
        author = "沉默の金 & WXRIW",
        license = "GPL-3.0-only",
        summary = "QQ 音乐 QRC 逐字歌词解密参考与实现",
        licenseAssetPath = "licenses/QQMusicApi-GPL-3.0.txt",
        fallbackNotice = "QrcCipher 与 QQMusicDecoder 参考部分遵循 GNU GPL-3.0-only 许可协议。",
        homepageUrl = "https://github.com/WXRIW/QQMusicDecoder",
    ),
    OpenSourceEntry(
        id = "meilox",
        category = OpenSourceCategory.DESIGN,
        name = "MeiloX",
        author = "NEORUAA & Contributors",
        license = "GPL-3.0",
        summary = "移动端交互体验与排版细节参考（无代码复用）",
        licenseAssetPath = "licenses/Musxi-GPL-3.0.txt",
        fallbackNotice = "MeiloX 基于 GNU GPL v3.0 开源。",
        homepageUrl = "https://github.com/NEORUAA/MeiloX",
    ),
)

private val TrustedOpenSourceUrls: Set<String> =
    OpenSourceCatalog.mapNotNull { it.homepageUrl }.toSet()

fun openSourceEntryById(id: String): OpenSourceEntry? =
    OpenSourceCatalog.firstOrNull { it.id == id }

/** Broad license family used for restrained semantic pill tinting. */
enum class LicenseFamily { GPL, APACHE, PERMISSIVE, OTHER }

fun licenseFamily(license: String): LicenseFamily = when {
    "GPL" in license -> LicenseFamily.GPL
    license.startsWith("Apache") -> LicenseFamily.APACHE
    "MIT" in license || "BSD" in license -> LicenseFamily.PERMISSIVE
    else -> LicenseFamily.OTHER
}

const val LicenseSummaryFallback = "详见许可原文。"

/** Concise plain-Chinese summary of the license terms for inline expansion cards. */
fun licenseSummaryZh(license: String): String = when {
    license == "Apache-2.0" -> "允许自由使用、修改与分发，需保留版权与声明。"
    license == "Apache-2.0 / BSD-3-Clause" ->
        "Apache-2.0 与 BSD-3-Clause 宽松许可，允许自由使用、修改与分发，需保留版权与许可声明。"
    license == "MIT" -> "宽松许可，允许自由使用与修改，需保留版权声明。"
    license.startsWith("GPL-3.0") -> "强传染性自由软件许可，衍生作品需以同协议开源。"
    else -> LicenseSummaryFallback
}

fun openSourceCountText(): String = "共收录 ${OpenSourceCatalog.size} 项开源项目与参考致谢"

/** Allowlist check so only fixed, known HTTPS project homepages can be opened from the notices screen. */
fun isTrustedOpenSourceUrl(url: String): Boolean =
    url.startsWith("https://") && url in TrustedOpenSourceUrls
