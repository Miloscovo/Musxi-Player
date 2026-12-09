package tech.musxi.player.ui.me

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import tech.musxi.core.settings.LyricsAlignment
import tech.musxi.player.ui.components.SectionGroup
import tech.musxi.player.ui.player.lyricsTextSizes
import tech.musxi.player.ui.theme.MusxiShapes
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.nowPlayingAccent

internal const val MeLyricsPreviewTag = "me-lyrics-preview"
internal const val MeLyricsPreviewPrevTag = "me-lyrics-preview-prev"
internal const val MeLyricsPreviewActiveTag = "me-lyrics-preview-active"
internal const val MeLyricsPreviewTranslationTag = "me-lyrics-preview-translation"
internal const val MeLyricsPreviewNextTag = "me-lyrics-preview-next"

/**
 * Live preview card at the top of "我的 → 歌词与锁屏", reflecting font size, alignment,
 * main/translation font weights, translation visibility, cover-accent coloring and inactive blur
 * in real time so adjustments never require switching back to the player.
 */
@Composable
fun LyricsLivePreviewCard(
    lyrics: MeLyricsUi,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val sizes = lyricsTextSizes(lyrics.fontSize)
    val columnAlignment = when (lyrics.alignment) {
        LyricsAlignment.CENTER -> Alignment.CenterHorizontally
        LyricsAlignment.START -> Alignment.Start
    }
    val textAlign = when (lyrics.alignment) {
        LyricsAlignment.CENTER -> TextAlign.Center
        LyricsAlignment.START -> TextAlign.Start
    }
    val mainWeight = FontWeight(lyrics.mainFontWeight.coerceIn(100, 900))
    val activeWeight = FontWeight((lyrics.mainFontWeight + 100).coerceIn(100, 900))
    val translationWeight = FontWeight(lyrics.translationFontWeight.coerceIn(100, 900))

    val activeColor = if (lyrics.followCover) nowPlayingAccent() else cs.onSurface
    val inactiveColor = cs.onSurfaceVariant.copy(alpha = 0.56f)
    val translationColor = cs.onSurfaceVariant.copy(alpha = 0.80f)
    val blurModifier = if (lyrics.inactiveBlur && Build.VERSION.SDK_INT >= 31) {
        Modifier.blur(1.2.dp, BlurredEdgeTreatment.Unbounded)
    } else {
        Modifier
    }

    val inactiveStyle = TextStyle(
        fontSize = sizes.line,
        lineHeight = sizes.lineHeight,
        fontWeight = mainWeight,
    )
    val activeStyle = TextStyle(
        fontSize = sizes.line * 1.06f,
        lineHeight = sizes.lineHeight * 1.06f,
        fontWeight = activeWeight,
    )
    val translationStyle = TextStyle(
        fontSize = sizes.translation,
        lineHeight = sizes.translationLineHeight,
        fontWeight = translationWeight,
    )

    SectionGroup(
        title = "效果预览",
        modifier = modifier.testTag(MeLyricsPreviewTag),
        padded = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Space.inner, vertical = 14.dp)
                .clip(MusxiShapes.medium)
                .background(cs.surfaceContainerLow)
                .padding(horizontal = Space.inner, vertical = 18.dp),
            horizontalAlignment = columnAlignment,
        ) {
            Text(
                text = "Soft wind through the quiet midnight",
                style = inactiveStyle,
                color = inactiveColor,
                textAlign = textAlign,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(blurModifier)
                    .semantics { testTag = MeLyricsPreviewPrevTag },
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Every melody drifts gently in the light",
                style = activeStyle,
                color = activeColor,
                textAlign = textAlign,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { testTag = MeLyricsPreviewActiveTag },
            )
            if (lyrics.showTranslation) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "每一段旋律都在光影里缓缓流动",
                    style = translationStyle,
                    color = translationColor,
                    textAlign = textAlign,
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { testTag = MeLyricsPreviewTranslationTag },
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Leave the noise outside the door",
                style = inactiveStyle,
                color = inactiveColor,
                textAlign = textAlign,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(blurModifier)
                    .semantics { testTag = MeLyricsPreviewNextTag },
            )
        }
    }
}
