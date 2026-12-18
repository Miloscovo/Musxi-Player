package tech.musxi.player.ui.player

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.RuntimeShader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import kotlin.math.PI
import tech.musxi.player.ui.components.LocalLiveIndicators

/**
 * Pure decision gate for the Android 13+ AGSL ambient cover-glow shader.
 *
 * Disabled below API 33, in battery saver, with reduced motion, when live indicators are paused
 * (screenshot tests), or while a custom player wallpaper owns the backdrop.
 */
internal fun shouldUseFluidCoverShader(
    sdkInt: Int,
    hasWallpaper: Boolean,
    powerSave: Boolean,
    reducedMotion: Boolean,
    liveIndicators: Boolean,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU &&
    !hasWallpaper &&
    !powerSave &&
    !reducedMotion &&
    liveIndicators

/**
 * Serene, ultra-slow two-lobe AGSL mesh gradient derived from the cover's top, bottom, and accent
 * tones. Kept intentionally restrained so lyric legibility and glass contrast stay rock-solid.
 */
private const val FluidCoverAgsl = """
uniform float2 resolution;
uniform float phase;
uniform half4 colorTop;
uniform half4 colorBottom;
uniform half4 colorGlow;
uniform float darkMode;

half4 main(float2 fragCoord) {
    float2 uv = fragCoord / max(resolution, float2(1.0));
    float t = phase;

    // Base vertical wash matches the static cover palette so transitions never jump.
    half3 base = mix(colorTop.rgb, colorBottom.rgb, clamp(uv.y, 0.0, 1.0));

    // Three gentle slow-drifting watercolor lobes for richer depth and crisp light-mode clarity.
    float2 c1 = float2(0.24 + 0.16 * sin(t), 0.20 + 0.12 * cos(t * 0.7));
    float2 c2 = float2(0.78 + 0.14 * cos(t * 0.8), 0.64 + 0.14 * sin(t * 0.6));
    float2 c3 = float2(0.52 + 0.12 * sin(t * 0.5 + 1.4), 0.36 + 0.10 * cos(t * 0.9));

    float d1 = length((uv - c1) * float2(1.0, 1.15));
    float d2 = length((uv - c2) * float2(1.0, 1.15));
    float d3 = length((uv - c3) * float2(1.05, 1.0));

    float lobe1 = smoothstep(0.95, 0.0, d1);
    float lobe2 = smoothstep(0.90, 0.0, d2);
    float lobe3 = smoothstep(0.82, 0.0, d3);

    float glowStrength = darkMode > 0.5 ? 0.28 : 0.22;
    float liftStrength = darkMode > 0.5 ? 0.12 : 0.12;

    half3 blended = mix(base, colorGlow.rgb, clamp(lobe1 * glowStrength + lobe3 * glowStrength * 0.45, 0.0, 0.34));
    blended = mix(blended, colorTop.rgb, clamp(lobe2 * liftStrength, 0.0, 0.20));
    return half4(blended, 1.0);
}
"""

private const val FluidCycleMs = 24_000L

@Composable
internal fun rememberFluidBackdropPhase(
    enabled: Boolean,
    running: Boolean,
): State<Float> {
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(enabled, running) {
        if (!enabled || !running) return@LaunchedEffect
        var lastFrameMs = -1L
        val radPerMs = (2f * PI.toFloat()) / FluidCycleMs.toFloat()
        while (true) {
            withFrameMillis { now ->
                if (lastFrameMs >= 0L) {
                    val delta = (now - lastFrameMs).coerceIn(0L, 64L)
                    phase.floatValue = (phase.floatValue + delta * radPerMs) % (2f * PI.toFloat())
                }
                lastFrameMs = now
            }
        }
    }
    return phase
}

@Composable
private fun rememberPowerSaveMode(observe: Boolean): Boolean {
    if (!observe) return false
    val context = LocalContext.current
    val powerManager = remember(context) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    var powerSave by remember(powerManager) {
        mutableStateOf(powerManager?.isPowerSaveMode == true)
    }
    DisposableEffect(context, powerManager) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    powerSave = powerManager?.isPowerSaveMode == true
                }
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        powerSave = powerManager?.isPowerSaveMode == true
        onDispose { context.unregisterReceiver(receiver) }
    }
    return powerSave
}

@Composable
private fun rememberReactiveReducedMotion(observe: Boolean): Boolean {
    if (!observe) return false
    val resolver = LocalContext.current.contentResolver
    fun read() = Settings.Global.getFloat(
        resolver,
        Settings.Global.ANIMATOR_DURATION_SCALE,
        1f,
    ) == 0f
    var reduced by remember(resolver) { mutableStateOf(read()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced = read()
            }
        }
        resolver.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            false,
            observer,
        )
        reduced = read()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced
}

@Composable
internal fun rememberFluidShaderEnabled(hasWallpaper: Boolean): Boolean {
    val live = LocalLiveIndicators.current
    val observePolicy = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        !hasWallpaper &&
        live
    val powerSave = rememberPowerSaveMode(observePolicy)
    val reduced = rememberReactiveReducedMotion(observePolicy)
    return shouldUseFluidCoverShader(
        sdkInt = Build.VERSION.SDK_INT,
        hasWallpaper = hasWallpaper,
        powerSave = powerSave,
        reducedMotion = reduced,
        liveIndicators = live,
    )
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class FluidBackdropShaderHolder {
    private val shader: RuntimeShader? = runCatching { RuntimeShader(FluidCoverAgsl) }.getOrNull()

    val isAvailable: Boolean
        get() = shader != null

    fun draw(
        scope: DrawScope,
        top: Color,
        bottom: Color,
        glow: Color,
        dark: Boolean,
        phase: Float,
        alpha: Float,
    ): Boolean {
        val active = shader ?: return false
        val w = scope.size.width
        val h = scope.size.height
        if (w <= 0f || h <= 0f) return false
        active.setFloatUniform("resolution", w, h)
        active.setFloatUniform("phase", phase)
        active.setFloatUniform("colorTop", top.red, top.green, top.blue, top.alpha)
        active.setFloatUniform("colorBottom", bottom.red, bottom.green, bottom.blue, bottom.alpha)
        active.setFloatUniform("colorGlow", glow.red, glow.green, glow.blue, glow.alpha)
        active.setFloatUniform("darkMode", if (dark) 1f else 0f)
        scope.drawRect(brush = ShaderBrush(active), alpha = alpha)
        return true
    }
}

/** Draws either the Android 13+ AGSL cover glow or the crisp static vertical gradient fallback. */
internal fun DrawScope.drawCoverBackdrop(
    top: Color,
    bottom: Color,
    glow: Color,
    dark: Boolean,
    alpha: Float,
    fluidEnabled: Boolean,
    fluidPhase: Float,
    shaderHolder: Any?,
) {
    if (fluidEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shaderHolder is FluidBackdropShaderHolder) {
        if (shaderHolder.draw(this, top, bottom, glow, dark, fluidPhase, alpha)) return
    }
    drawRect(Brush.verticalGradient(listOf(top, bottom)), alpha = alpha)
}
