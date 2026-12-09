package tech.musxi.player.ui.player

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.roundToInt

/** Visual styles available for exported lyric share cards. */
enum class LyricsCardTheme(val label: String) {
    PAPER("浅纸"),
    INK("深墨"),
    COVER("封面氛围"),
}
/** One selectable lyric line shown in the share sheet and rendered onto the card. */
@Immutable
data class LyricsShareLine(
    val index: Int,
    val text: String,
    val translation: String? = null,
)

/** Complete, self-contained specification for rendering a lyric share card bitmap. */
@Immutable
data class LyricsShareCardSpec(
    val title: String,
    val artist: String,
    val lines: List<LyricsShareLine>,
    val showTranslation: Boolean,
    val theme: LyricsCardTheme,
    val coverTopColor: Color,
    val coverBottomColor: Color,
    val accentColor: Color,
)

internal const val MaxShareLyricLines = 4
internal const val MaxShareOriginalLines = 2
internal const val MaxShareTranslationLines = 1
internal const val MaxLyricsCardHeightPx = 4_096
internal const val MaxLyricsCardBitmapBytes = 16L * 1024L * 1024L
internal const val SharedLyricsRetentionMs = 24L * 60L * 60L * 1_000L

/** Builds selectable non-blank lyric lines from timed lines or plain text fallback. */
internal fun shareableLyricLines(ui: LyricsUi): List<LyricsShareLine> {
    val timed = ui.lines.mapIndexedNotNull { index, line ->
        val text = line.text.trim()
        if (text.isEmpty()) null
        else LyricsShareLine(
            index = index,
            text = text,
            translation = line.translation?.trim()?.takeIf { it.isNotEmpty() },
        )
    }
    if (timed.isNotEmpty()) return timed
    return ui.plainText.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapIndexed { index, text -> LyricsShareLine(index = index, text = text, translation = null) }
        .toList()
}
/** Toggles [lineIndex] inside [selected], keeping song order and clamping at [MaxShareLyricLines]. */
internal fun toggleShareLineSelection(selected: List<Int>, lineIndex: Int): List<Int> {
    if (lineIndex in selected) return selected.filterNot { it == lineIndex }
    if (selected.size >= MaxShareLyricLines) return selected
    return (selected + lineIndex).sorted()
}

internal fun lyricsCardBitmapWithinBudget(width: Int, height: Int): Boolean =
    width > 0 &&
        height in 1..MaxLyricsCardHeightPx &&
        width.toLong() * height.toLong() <= MaxLyricsCardBitmapBytes / 4L

internal data class LyricsCardPalette(
    val topBg: Int,
    val bottomBg: Int,
    val border: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val quoteTint: Int,
    val divider: Int,
    val brandTint: Int,
)

internal fun lyricsCardPalette(spec: LyricsShareCardSpec): LyricsCardPalette = when (spec.theme) {
    LyricsCardTheme.PAPER -> LyricsCardPalette(
        topBg = 0xFFFAF9F6.toInt(),
        bottomBg = 0xFFF3F2EE.toInt(),
        border = 0x1A18191B,
        primaryText = 0xFF191B1E.toInt(),
        secondaryText = 0xFF5D636B.toInt(),
        quoteTint = 0x26191B1E,
        divider = 0x16191B1E,
        brandTint = 0xFF8C929B.toInt(),
    )
    LyricsCardTheme.INK -> LyricsCardPalette(
        topBg = 0xFF1A1C20.toInt(),
        bottomBg = 0xFF111316.toInt(),
        border = 0x22FFFFFF,
        primaryText = 0xFFF3F4F6.toInt(),
        secondaryText = 0xFFA5ABB5.toInt(),
        quoteTint = 0x28FFFFFF,
        divider = 0x1EFFFFFF,
        brandTint = 0xFF7D8490.toInt(),
    )
    LyricsCardTheme.COVER -> {
        val top = spec.coverTopColor.toArgb()
        val bottom = spec.coverBottomColor.toArgb()
        val lum = (0.2126f * spec.coverTopColor.red + 0.7152f * spec.coverTopColor.green + 0.0722f * spec.coverTopColor.blue)
        val dark = lum < 0.5f
        LyricsCardPalette(
            topBg = top,
            bottomBg = bottom,
            border = if (dark) 0x28FFFFFF else 0x1F18191B,
            primaryText = if (dark) 0xFFF6F7F9.toInt() else 0xFF17191C.toInt(),
            secondaryText = if (dark) 0xCCEBEEF2.toInt() else 0xB8252930.toInt(),
            quoteTint = if (dark) 0x33FFFFFF else 0x2417191C,
            divider = if (dark) 0x24FFFFFF else 0x1817191C,
            brandTint = if (dark) 0x99FFFFFF.toInt() else 0x8017191C.toInt(),
        )
    }
}

/**
 * Renders a crisp high-resolution lyric share card PNG bitmap purely on Android Canvas +
 * StaticLayout, avoiding hardware-bitmap or Compose offscreen host dependencies across API 26-36.
 */
internal fun renderLyricsCardBitmap(
    spec: LyricsShareCardSpec,
    coverBitmap: Bitmap? = null,
    widthPx: Int = 1080,
): Bitmap {
    val w = widthPx.coerceIn(540, 1440)
    val scale = w / 1080f
    val padX = (88f * scale).roundToInt()
    val padTop = (84f * scale).roundToInt()
    val padBottom = (78f * scale).roundToInt()
    val contentWidth = (w - padX * 2).coerceAtLeast(200)
    val palette = lyricsCardPalette(spec)

    val mainPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.primaryText
        textSize = 48f * scale
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val transPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textSize = 31f * scale
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
    }
    val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.primaryText
        textSize = 34f * scale
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val artistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textSize = 27f * scale
    }
    val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.brandTint
        textSize = 24f * scale
        letterSpacing = 0.08f
        textAlign = Paint.Align.RIGHT
    }

    val safeLines = spec.lines.take(MaxShareLyricLines)
        .ifEmpty { listOf(LyricsShareLine(0, spec.title.ifBlank { "Musxi" })) }
    val layouts = safeLines.map { line ->
        val main = buildLayout(
            line.text,
            mainPaint,
            contentWidth,
            lineSpacingMult = 1.28f,
            maxLines = MaxShareOriginalLines,
        )
        val trans = if (spec.showTranslation && !line.translation.isNullOrBlank()) {
            buildLayout(
                line.translation,
                transPaint,
                contentWidth,
                lineSpacingMult = 1.24f,
                maxLines = MaxShareTranslationLines,
            )
        } else null
        main to trans
    }

    val quoteHeight = (74f * scale).roundToInt()
    val lineGap = (32f * scale).roundToInt()
    val transGap = (10f * scale).roundToInt()
    val lyricsHeight = layouts.sumOf { (main, trans) ->
        main.height.toLong() + (trans?.let { transGap.toLong() + it.height } ?: 0L)
    } + (layouts.size - 1).coerceAtLeast(0).toLong() * lineGap

    val dividerGapTop = (56f * scale).roundToInt()
    val dividerGapBottom = (44f * scale).roundToInt()
    val coverSize = (108f * scale).roundToInt()
    val footerTextWidth = (contentWidth - coverSize - (28f * scale).roundToInt() - (110f * scale).roundToInt()).coerceAtLeast(160)
    val titleLayout = buildLayout(spec.title.ifBlank { "未知歌曲" }, titlePaint, footerTextWidth, maxLines = 2)
    val artistLayout = spec.artist.takeIf { it.isNotBlank() }?.let {
        buildLayout(it, artistPaint, footerTextWidth, maxLines = 1)
    }
    val footerHeight = maxOf(coverSize, titleLayout.height + (artistLayout?.let { (8f * scale).roundToInt() + it.height } ?: 0))

    val minHeight = (w * 0.92f).roundToInt()
    val rawHeight = padTop.toLong() + quoteHeight + lyricsHeight + dividerGapTop +
        dividerGapBottom + footerHeight + padBottom
    val heightLong = maxOf(minHeight.toLong(), rawHeight)
    check(heightLong in 1..MaxLyricsCardHeightPx.toLong()) {
        "歌词卡片超出位图预算"
    }
    val height = heightLong.toInt()
    check(lyricsCardBitmapWithinBudget(w, height)) { "歌词卡片超出位图预算" }
    val extraAir = (heightLong - rawHeight).coerceAtLeast(0L).toFloat()

    val bitmap = Bitmap.createBitmap(w, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)

    // Full-bleed smooth background gradient
    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = LinearGradient(
            0f, 0f, w * 0.35f, height.toFloat(),
            palette.topBg, palette.bottomBg,
            Shader.TileMode.CLAMP,
        )
    }
    canvas.drawRect(0f, 0f, w.toFloat(), height.toFloat(), bgPaint)

    // Subtle inset hairline frame
    val inset = 24f * scale
    val frameRect = RectF(inset, inset, w - inset, height - inset)
    val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * scale
        color = palette.border
    }
    canvas.drawRoundRect(frameRect, 42f * scale, 42f * scale, framePaint)

    // Opening quotation mark
    var cursorY = padTop + extraAir * 0.38f
    val quotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.quoteTint
        textSize = 96f * scale
        typeface = Typeface.SERIF
    }
    canvas.drawText("“", padX - 6f * scale, cursorY + 64f * scale, quotePaint)
    cursorY += quoteHeight

    // Lyrics block
    layouts.forEachIndexed { idx, (main, trans) ->
        canvas.save()
        canvas.translate(padX.toFloat(), cursorY)
        main.draw(canvas)
        canvas.restore()
        cursorY += main.height
        if (trans != null) {
            cursorY += transGap
            canvas.save()
            canvas.translate(padX.toFloat(), cursorY)
            trans.draw(canvas)
            canvas.restore()
            cursorY += trans.height
        }
        if (idx < layouts.lastIndex) cursorY += lineGap
    }

    // Divider + Footer pinned cleanly toward bottom
    val footerTop = (height - padBottom - footerHeight).toFloat()
    val dividerY = footerTop - dividerGapBottom
    val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.divider
        strokeWidth = 2f * scale
    }
    canvas.drawLine(padX.toFloat(), dividerY, (w - padX).toFloat(), dividerY, dividerPaint)

    // Cover thumbnail (rounded)
    val coverRect = RectF(
        padX.toFloat(),
        footerTop + (footerHeight - coverSize) * 0.5f,
        padX + coverSize.toFloat(),
        footerTop + (footerHeight + coverSize) * 0.5f,
    )
    val coverCorner = 24f * scale
    canvas.save()
    val clipPath = Path().apply { addRoundRect(coverRect, coverCorner, coverCorner, Path.Direction.CW) }
    canvas.clipPath(clipPath)
    if (coverBitmap != null && !coverBitmap.isRecycled && coverBitmap.width > 0 && coverBitmap.height > 0) {
        val src = centerCropSrcRect(coverBitmap.width, coverBitmap.height)
        canvas.drawBitmap(coverBitmap, src, coverRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    } else {
        val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                coverRect.left, coverRect.top, coverRect.right, coverRect.bottom,
                spec.coverTopColor.toArgb(), spec.accentColor.toArgb(),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(coverRect, placeholderPaint)
    }
    canvas.restore()
    canvas.drawRoundRect(coverRect, coverCorner, coverCorner, framePaint)

    // Song title & artist
    val metaX = coverRect.right + 28f * scale
    val textBlockH = titleLayout.height + (artistLayout?.let { (8f * scale).roundToInt() + it.height } ?: 0)
    var metaY = footerTop + (footerHeight - textBlockH) * 0.5f
    canvas.save()
    canvas.translate(metaX, metaY)
    titleLayout.draw(canvas)
    canvas.restore()
    if (artistLayout != null) {
        metaY += titleLayout.height + 8f * scale
        canvas.save()
        canvas.translate(metaX, metaY)
        artistLayout.draw(canvas)
        canvas.restore()
    }

    // Quiet Musxi signature on the right
    canvas.drawText("Musxi", (w - padX).toFloat(), footerTop + footerHeight * 0.5f + 8f * scale, brandPaint)
    return bitmap
}

private fun centerCropSrcRect(width: Int, height: Int): Rect {
    val side = minOf(width, height)
    val left = (width - side) / 2
    val top = (height - side) / 2
    return Rect(left, top, left + side, top + side)
}

private fun buildLayout(
    text: String,
    paint: TextPaint,
    width: Int,
    lineSpacingMult: Float = 1.15f,
    maxLines: Int = Int.MAX_VALUE,
): StaticLayout = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).run {
    setAlignment(Layout.Alignment.ALIGN_NORMAL)
    setLineSpacing(0f, lineSpacingMult)
    setIncludePad(false)
    setMaxLines(maxLines)
    if (maxLines != Int.MAX_VALUE) setEllipsize(TextUtils.TruncateAt.END)
    build()
}

/** Saves a rendered lyric card PNG to Pictures/Musxi via MediaStore (API 29+, no storage permission). */
internal fun saveLyricsCardToGallery(
    context: Context,
    bitmap: Bitmap,
    title: String,
    beforePublish: () -> Unit = {},
): Result<Unit> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return Result.failure(UnsupportedOperationException("当前系统版本请点击「分享卡片」保存图片"))
    }
    return runCatching {
        val safeTitle = title.replace(Regex("""[^\p{L}\p{N}_-]+"""), "_").trim('_').take(24).ifEmpty { "lyrics" }
        val fileName = "Musxi_${safeTitle}_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Musxi")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("未能创建相册文件")
        try {
            resolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                    throw IOException("图片编码失败")
                }
            } ?: throw IOException("未能写入相册文件")
            beforePublish()
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            val updated = resolver.update(uri, values, null, null)
            if (updated != 1) throw IOException("未能完成相册文件写入")
        } catch (t: Throwable) {
            resolver.delete(uri, null, null)
            throw t
        }
    }
}

internal data class LyricsCardShareExport(
    val intent: Intent,
    val file: File,
)

/** A new file per share prevents a later export from replacing an earlier receiver's URI. */
internal fun uniqueSharedLyricsFile(cacheDir: File): File {
    val dir = File(cacheDir, "shared-lyrics").apply { mkdirs() }
    return File.createTempFile("musxi-lyrics-card-", ".png", dir)
}

/** Removes only recipients that had a full day to read; a just-created share is never collected. */
internal fun cleanupStaleSharedLyrics(
    dir: File,
    nowMs: Long = System.currentTimeMillis(),
    retentionMs: Long = SharedLyricsRetentionMs,
) {
    val cutoff = nowMs - retentionMs.coerceAtLeast(1L)
    dir.listFiles { file -> file.isFile && file.lastModified() <= cutoff }?.forEach { it.delete() }
}

internal fun discardLyricsCardShare(export: LyricsCardShareExport) {
    export.file.delete()
}

/** Writes a unique lyric card PNG to private cache. */
internal fun writeLyricsCardShareFile(
    context: Context,
    bitmap: Bitmap,
): Result<File> {
    val dir = File(context.cacheDir, "shared-lyrics").apply { mkdirs() }
    cleanupStaleSharedLyrics(dir)
    val outFile = uniqueSharedLyricsFile(context.cacheDir)
    return try {
        FileOutputStream(outFile).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IOException("图片编码失败")
            }
        }
        Result.success(outFile)
    } catch (t: Throwable) {
        outFile.delete()
        Result.failure(t)
    }
}

/** Builds a chooser after the file is closed, granting read access through both URI fields. */
internal fun createLyricsCardShareIntent(
    context: Context,
    outFile: File,
    title: String,
): LyricsCardShareExport {
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
        val share = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, title.takeIf { it.isNotBlank() }?.let { "《$it》" } ?: "Musxi 歌词")
            clipData = ClipData.newRawUri("Musxi lyric card", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return LyricsCardShareExport(Intent.createChooser(share, "分享歌词卡片"), outFile)
    } catch (t: Throwable) {
        outFile.delete()
        throw t
    }
}
