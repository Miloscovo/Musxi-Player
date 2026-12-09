package tech.musxi.player.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tech.musxi.core.settings.ThemeMode

/**
 * Visual card styles for Musxi home-screen widgets, aligned with the in-app calm fluid & glass
 * aesthetic and customizable to blend with the user's home wallpaper.
 */
enum class WidgetStyle(val id: String, val label: String, val subtitle: String) {
    COVER_GLOW("cover_glow", "封面流光", "随当前封面色调柔和渐变，呼应播放页流光"),
    FROSTED_GLASS("frosted_glass", "通透玻璃", "半透明轻薄磨砂与细高光边，自然融入桌面壁纸"),
    COVER_MIST("cover_mist", "封面雾化", "当前封面柔焦雾化铺底，沉浸专辑氛围"),
    MINIMAL("minimal", "极简浅深", "纯净浅纸与深墨底板，跟随系统浅深模式"),
    ;

    companion object {
        fun fromId(raw: String?): WidgetStyle = entries.firstOrNull { it.id == raw } ?: COVER_GLOW
    }
}

/** Supported widget footprints selectable & pinnable from Widget Studio. */
enum class WidgetSizeKind(val id: String, val label: String, val spec: String) {
    COMPACT_4X1("4x1", "4×1 紧凑条", "单行封面、歌名与播控"),
    EXPANDED_4X2("4x2", "4×2 氛围歌词", "大封面、实时歌词与完整播控"),
    SQUARE_2X2("2x2", "2×2 唱片封面", "满幅封面与悬浮播控"),
}

/** Surface opacity level for the widget card backdrop. */
enum class WidgetTransparency(val id: String, val label: String, val alphaFactor: Float) {
    SHEER("sheer", "通透", 0.56f),
    BALANCED("balanced", "适中", 0.78f),
    SOFT("soft", "柔和", 0.94f),
    ;

    companion object {
        fun fromId(raw: String?): WidgetTransparency = entries.firstOrNull { it.id == raw } ?: BALANCED
    }
}

/** Device-local appearance settings shared across all Musxi home-screen widgets. */
data class WidgetAppearanceConfig(
    val style: WidgetStyle = WidgetStyle.COVER_GLOW,
    val transparency: WidgetTransparency = WidgetTransparency.BALANCED,
    val showLyrics: Boolean = true,
)

/**
 * Persists widget style & transparency locally on device and broadcasts reactive updates so edits
 * inside Widget Studio update all placed desktop widgets immediately.
 */
object WidgetAppearanceStore {
    private const val PREFS_NAME = "musxi-widget-style-v1"
    private const val KEY_STYLE = "style"
    private const val KEY_TRANSPARENCY = "transparency"
    private const val KEY_SHOW_LYRICS = "show_lyrics"

    private val lock = Any()
    private val stateFlow = MutableStateFlow<WidgetAppearanceConfig?>(null)
    private var initialized = false

    fun flow(context: Context): StateFlow<WidgetAppearanceConfig> {
        ensureLoaded(context)
        @Suppress("UNCHECKED_CAST")
        return stateFlow as StateFlow<WidgetAppearanceConfig>
    }

    fun load(context: Context): WidgetAppearanceConfig = ensureLoaded(context)

    fun update(context: Context, config: WidgetAppearanceConfig) {
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_STYLE, config.style.id)
                .putString(KEY_TRANSPARENCY, config.transparency.id)
                .putBoolean(KEY_SHOW_LYRICS, config.showLyrics)
                .apply()
            initialized = true
            stateFlow.value = config
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            initialized = false
            stateFlow.value = null
        }
    }

    private fun ensureLoaded(context: Context): WidgetAppearanceConfig {
        stateFlow.value?.takeIf { initialized }?.let { return it }
        val appContext = context.applicationContext ?: context
        return synchronized(lock) {
            stateFlow.value?.takeIf { initialized }?.let { return it }
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val loaded = WidgetAppearanceConfig(
                style = WidgetStyle.fromId(prefs.getString(KEY_STYLE, null)),
                transparency = WidgetTransparency.fromId(prefs.getString(KEY_TRANSPARENCY, null)),
                showLyrics = prefs.getBoolean(KEY_SHOW_LYRICS, true),
            )
            initialized = true
            stateFlow.value = loaded
            loaded
        }
    }
}

internal fun resolveWidgetDark(context: Context, themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.DARK -> true
    ThemeMode.LIGHT -> false
    ThemeMode.SYSTEM -> {
        val mask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        mask == Configuration.UI_MODE_NIGHT_YES
    }
}

internal fun widgetProviderClass(size: WidgetSizeKind): Class<out BaseMusxiWidgetProvider> = when (size) {
    WidgetSizeKind.COMPACT_4X1 -> MusxiCompactWidgetProvider::class.java
    WidgetSizeKind.EXPANDED_4X2 -> MusxiPlaybackWidgetProvider::class.java
    WidgetSizeKind.SQUARE_2X2 -> MusxiSquareWidgetProvider::class.java
}

internal fun musxiWidgetIds(context: Context, size: WidgetSizeKind): Set<Int> {
    val manager = AppWidgetManager.getInstance(context) ?: return emptySet()
    return manager.getAppWidgetIds(ComponentName(context, widgetProviderClass(size))).toSet()
}

/**
 * Triggers the system launcher "Add to Home Screen" confirmation dialog for the requested widget
 * [size]. Returns false if the active launcher does not support programmatic widget pinning.
 *
 * Uses null extras so OEM launchers (including ColorOS) fall back to each provider's declared
 * `android:previewLayout` instead of rejecting a synthesized RemoteViews bundle.
 */
fun requestPinMusxiWidget(context: Context, size: WidgetSizeKind): Boolean {
    val manager = AppWidgetManager.getInstance(context) ?: return false
    if (!manager.isRequestPinAppWidgetSupported) return false
    val providerClass = widgetProviderClass(size)
    return runCatching {
        val callback = PendingIntent.getBroadcast(
            context,
            200 + size.ordinal,
            Intent(context, DesktopPlaybackReceiver::class.java).apply {
                action = DesktopPlaybackReceiver.ACTION_WIDGET_PINNED
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.requestPinAppWidget(ComponentName(context, providerClass), null, callback)
    }.getOrDefault(false)
}
