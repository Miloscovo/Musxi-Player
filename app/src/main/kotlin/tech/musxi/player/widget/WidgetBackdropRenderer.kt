package tech.musxi.player.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import tech.musxi.player.ui.components.coverColors

/** Whether foreground text & transport icons should use light ink for readability on this backdrop. */
internal fun widgetUsesLightInk(style: WidgetStyle, dark: Boolean): Boolean = when (style) {
    WidgetStyle.COVER_GLOW, WidgetStyle.COVER_MIST -> true
    WidgetStyle.FROSTED_GLASS, WidgetStyle.MINIMAL -> dark
}

/**
 * Extracts a two-stop harmonic palette from [source] artwork by downsampling to 12×12 pixels,
 * keeping colors rich enough for readable white ink while falling back cleanly to [coverColors].
 */
internal fun extractCoverPalette(source: Bitmap?, seed: String): Pair<Int, Int> {
    if (source == null || source.isRecycled || source.width <= 0 || source.height <= 0) {
        val (a, b) = coverColors(seed.ifBlank { "Musxi" })
        return deepenForBackdrop(a.toArgb()) to deepenForBackdrop(b.toArgb(), darker = true)
    }
    val sample = Bitmap.createScaledBitmap(source, 12, 12, true)
    return try {
        val top = averageRegionColor(sample, startY = 0, endY = 6)
        val bottom = averageRegionColor(sample, startY = 6, endY = 12)
        deepenForBackdrop(top) to deepenForBackdrop(bottom, darker = true)
    } finally {
        if (sample !== source) sample.recycle()
    }
}

private fun averageRegionColor(bitmap: Bitmap, startY: Int, endY: Int): Int {
    var r = 0L
    var g = 0L
    var b = 0L
    var count = 0
    for (y in startY until endY) {
        for (x in 0 until bitmap.width) {
            val px = bitmap.getPixel(x, y)
            if (Color.alpha(px) > 16) {
                r += Color.red(px)
                g += Color.green(px)
                b += Color.blue(px)
                count++
            }
        }
    }
    if (count == 0) return Color.rgb(42, 54, 72)
    return Color.rgb((r / count).toInt(), (g / count).toInt(), (b / count).toInt())
}

private fun deepenForBackdrop(argb: Int, darker: Boolean = false): Int {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(argb, hsl)
    hsl[1] = (hsl[1] * 0.92f).coerceIn(0.18f, 0.72f)
    hsl[2] = if (darker) hsl[2].coerceIn(0.14f, 0.28f) else hsl[2].coerceIn(0.22f, 0.38f)
    return ColorUtils.HSLToColor(hsl)
}

/**
 * Renders the rounded-rectangle backdrop bitmap for 4×1 and 4×2 Musxi widgets matching the chosen
 * [config], keeping Binder payload small (`<= 320×160` px).
 */
internal fun renderWidgetBackdropBitmap(
    config: WidgetAppearanceConfig,
    dark: Boolean,
    source: Bitmap?,
    seed: String,
    widthPx: Int = 320,
    heightPx: Int = 160,
    cornerRadiusPx: Float = 44f,
): Bitmap {
    val w = widthPx.coerceIn(64, 384)
    val h = heightPx.coerceIn(48, 224)
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val bounds = RectF(0f, 0f, w.toFloat(), h.toFloat())
    val path = Path().apply { addRoundRect(bounds, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) }
    val alphaFactor = config.transparency.alphaFactor.coerceIn(0.35f, 1f)

    canvas.save()
    canvas.clipPath(path)

    when (config.style) {
        WidgetStyle.COVER_GLOW -> {
            val (topColor, bottomColor) = extractCoverPalette(source, seed)
            val baseAlpha = (242 * (0.62f + alphaFactor * 0.38f)).toInt().coerceIn(130, 248)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w.toFloat(), h.toFloat(),
                    ColorUtils.setAlphaComponent(topColor, baseAlpha),
                    ColorUtils.setAlphaComponent(bottomColor, baseAlpha),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(bounds, bgPaint)

            val highlight = ColorUtils.blendARGB(topColor, Color.WHITE, 0.24f)
            val lobePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    w * 0.22f, h * 0.18f, w * 0.72f,
                    ColorUtils.setAlphaComponent(highlight, (110 * alphaFactor).toInt().coerceIn(32, 120)),
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(bounds, lobePaint)

            val rimBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = 0x38FFFFFF
            }
            canvas.drawRoundRect(
                RectF(1f, 1f, w - 1f, h - 1f),
                cornerRadiusPx,
                cornerRadiusPx,
                rimBorder,
            )
        }

        WidgetStyle.FROSTED_GLASS -> {
            val fillRgb = if (dark) Color.rgb(20, 24, 32) else Color.WHITE
            val fillAlpha = if (dark) {
                (alphaFactor * 0.74f * 255f).toInt().coerceIn(85, 220)
            } else {
                (alphaFactor * 0.68f * 255f).toInt().coerceIn(75, 210)
            }
            val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ColorUtils.setAlphaComponent(fillRgb, fillAlpha)
            }
            canvas.drawRect(bounds, glassPaint)

            val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, w * 0.75f, h.toFloat(),
                    if (dark) 0x26FFFFFF else 0x52FFFFFF,
                    Color.TRANSPARENT,
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(bounds, sheenPaint)

            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2.2f
                color = if (dark) 0x42FFFFFF else 0x7AFFFFFF
            }
            canvas.drawRoundRect(
                RectF(1f, 1f, w - 1f, h - 1f),
                cornerRadiusPx,
                cornerRadiusPx,
                borderPaint,
            )
        }

        WidgetStyle.COVER_MIST -> {
            if (source != null && !source.isRecycled && source.width > 0 && source.height > 0) {
                val blurred = Bitmap.createScaledBitmap(source, 20, 12, true)
                try {
                    val cropSrc = Rect(0, 0, blurred.width, blurred.height)
                    val mistPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                        alpha = (255 * (0.58f + alphaFactor * 0.42f)).toInt().coerceIn(135, 255)
                    }
                    canvas.drawBitmap(blurred, cropSrc, bounds, mistPaint)
                } finally {
                    if (blurred !== source) blurred.recycle()
                }
            } else {
                val (topColor, bottomColor) = extractCoverPalette(null, seed)
                val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), topColor, bottomColor, Shader.TileMode.CLAMP)
                }
                canvas.drawRect(bounds, fallbackPaint)
            }
            val scrimAlpha = (148 * (0.55f + alphaFactor * 0.45f)).toInt().coerceIn(72, 175)
            val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, h.toFloat(),
                    Color.argb((scrimAlpha * 0.72f).toInt(), 12, 15, 22),
                    Color.argb(scrimAlpha, 10, 12, 18),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(bounds, scrimPaint)

            val rimBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = 0x33FFFFFF
            }
            canvas.drawRoundRect(RectF(1f, 1f, w - 1f, h - 1f), cornerRadiusPx, cornerRadiusPx, rimBorder)
        }

        WidgetStyle.MINIMAL -> {
            val fillRgb = if (dark) Color.rgb(24, 26, 32) else Color.rgb(248, 249, 251)
            val fillAlpha = (255 * (0.68f + alphaFactor * 0.32f)).toInt().coerceIn(160, 252)
            canvas.drawColor(ColorUtils.setAlphaComponent(fillRgb, fillAlpha))
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 2f
                color = if (dark) 0x24FFFFFF else 0x1A18191B
            }
            canvas.drawRoundRect(RectF(1f, 1f, w - 1f, h - 1f), cornerRadiusPx, cornerRadiusPx, borderPaint)
        }
    }

    canvas.restore()
    return bitmap
}

/**
 * Renders the 2×2 vinyl-sleeve artwork card bitmap with soft bottom legibility scrim and subtle
 * glass rim highlight, styled cleanly across all four [WidgetStyle] options.
 */
internal fun renderSquareWidgetArtworkBitmap(
    config: WidgetAppearanceConfig,
    dark: Boolean,
    source: Bitmap?,
    seed: String,
    sidePx: Int = 220,
    cornerRadiusPx: Float = 36f,
): Bitmap {
    val side = sidePx.coerceIn(96, 260)
    val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val bounds = RectF(0f, 0f, side.toFloat(), side.toFloat())
    val path = Path().apply { addRoundRect(bounds, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW) }
    val alphaFactor = config.transparency.alphaFactor.coerceIn(0.35f, 1f)

    canvas.save()
    canvas.clipPath(path)

    val drawSource = if (config.style == WidgetStyle.COVER_MIST && source != null && !source.isRecycled) {
        Bitmap.createScaledBitmap(source, 24, 24, true)
    } else {
        source
    }
    try {
        if (drawSource != null && !drawSource.isRecycled && drawSource.width > 0 && drawSource.height > 0) {
            val minEdge = minOf(drawSource.width, drawSource.height)
            val left = (drawSource.width - minEdge) / 2
            val top = (drawSource.height - minEdge) / 2
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                alpha = if (config.style == WidgetStyle.FROSTED_GLASS) {
                    (255 * (0.64f + alphaFactor * 0.36f)).toInt().coerceIn(150, 255)
                } else {
                    255
                }
            }
            canvas.drawBitmap(
                drawSource,
                Rect(left, top, left + minEdge, top + minEdge),
                bounds,
                paint,
            )
        } else {
            val (topColor, bottomColor) = extractCoverPalette(null, seed)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, side.toFloat(), side.toFloat(), topColor, bottomColor, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(bounds, paint)
        }
    } finally {
        if (drawSource !== source && drawSource != null && !drawSource.isRecycled) {
            drawSource.recycle()
        }
    }

    val bottomTint = when (config.style) {
        WidgetStyle.MINIMAL -> if (dark) Color.argb(200, 16, 18, 24) else Color.argb(190, 14, 18, 24)
        WidgetStyle.FROSTED_GLASS -> Color.argb((178 * (0.7f + alphaFactor * 0.3f)).toInt().coerceIn(120, 210), 14, 18, 26)
        WidgetStyle.COVER_MIST, WidgetStyle.COVER_GLOW -> Color.argb(196, 12, 15, 22)
    }
    val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, side * 0.36f, 0f, side.toFloat(),
            Color.TRANSPARENT,
            bottomTint,
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(bounds, scrim)

    val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = if (config.style == WidgetStyle.FROSTED_GLASS) 0x52FFFFFF else 0x33FFFFFF
    }
    canvas.drawRoundRect(RectF(1f, 1f, side - 1f, side - 1f), cornerRadiusPx, cornerRadiusPx, border)
    canvas.restore()
    return bitmap
}
