package tech.musxi.player

import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.toArgb
import tech.musxi.player.ui.MainShell
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.MusxiTheme
import tech.musxi.player.ui.theme.ThemeMode

/**
 * Real front-end entry point. `DeveloperActivity` stays in the debug source set for fixed-step
 * validation only; it must not be presented as the product UI.
 */
class MainActivity : ComponentActivity() {

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra("officialLoginReturn") == "KUGOU") {
            (application as MusxiApplication).recordOfficialLoginReturn()
            intent.removeExtra("officialLoginReturn")
        }
        if (intent.action == android.content.Intent.ACTION_VIEW &&
            intent.data?.scheme == packageName + ".login" && intent.data?.host == "login-return") {
            (application as MusxiApplication).accounts.checkNow(tech.musxi.core.account.Platform.QQ)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureEdgeToEdge()
        val app = application as MusxiApplication
        setContent {
            val settings by app.settings.collectAsState()
            val dark = when (settings.themeMode) {
                tech.musxi.core.settings.ThemeMode.SYSTEM -> isSystemInDarkTheme()
                tech.musxi.core.settings.ThemeMode.LIGHT -> false
                tech.musxi.core.settings.ThemeMode.DARK -> true
            }
            val mode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT
            // Saved by name; a name this build does not know falls back to the default.
            MusxiTheme(accent = Accent.fromName(settings.accent), mode = mode) {
                val windowBackground = MaterialTheme.colorScheme.background.toArgb()
                SideEffect {
                    window.setBackgroundDrawable(ColorDrawable(windowBackground))
                }
                // On a phone, spinners turn; tests and design sheets leave them still (see ProgressArc).
                androidx.compose.runtime.CompositionLocalProvider(
                    tech.musxi.player.ui.components.LocalLiveIndicators provides true,
                ) {
                    MainShell(app, dark = dark)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun configureEdgeToEdge() {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
    }
}
