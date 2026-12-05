package tech.musxi.player.ui.me

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import tech.musxi.core.settings.AppSettings
import tech.musxi.core.settings.LyricsFontSize
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.MenuAlign
import tech.musxi.player.ui.components.MenuItem
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.player.lyricsTextSizes
import tech.musxi.player.ui.theme.Accent
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.LocalMusxi
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.rememberHaptics
import tech.musxi.player.ui.theme.tabular
import tech.musxi.player.ui.theme.tones

/**
 * The page's one-of-a-few settings. Each opens a small menu beside its row instead of a page of its
 * own: there are only a handful of choices, and the user stays where they were in the list.
 */
internal enum class MePicker { QUALITY, FONT_SIZE, LYRICS_ALIGNMENT, THEME_MODE, ACCENT, LIBRARY_LOCK }

/** Tag of each "歌词" sample in the 字号 menu; the sample is hidden from accessibility, so tests find it by this. */
internal const val MeFontSampleTag = "me-font-size-sample"

/**
 * A value row whose value is picked from a menu anchored to it: the same floating card as the
 * player's "更多" menu. The row keeps the value row's look without the chevron, since nothing is
 * pushed. Picking closes the menu and only a real change is reported, so tapping the value already
 * chosen just closes it.
 */
@Composable
internal fun <T> MePickerRow(
    title: String,
    choices: List<T>,
    selected: T,
    label: (T) -> String,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (T) -> Unit,
    /** Mark just before the row's value, such as the accent's dot. */
    rowLeading: (@Composable () -> Unit)? = null,
    /** Mark before each choice's label. */
    choiceLeading: (@Composable (T) -> Unit)? = null,
    /** Shown at the end of each choice, ahead of the check (the font size's sample). */
    choiceSample: (@Composable (T) -> Unit)? = null,
) {
    val haptic = rememberHaptics()
    // AnchoredMenu anchors to the bounds of the Box it is in, which is then exactly the row.
    Box {
        MeValueRow(title, label(selected), onClick = onExpand, chevron = false, leading = rowLeading)
        AnchoredMenu(
            expanded = expanded,
            onDismiss = onDismiss,
            align = MenuAlign.END,
            // Drops below the row like a pull-down; a row near the bottom of the window gets it above.
            preferAbove = false,
        ) {
            for (choice in choices) {
                val chosen = choice == selected
                MenuItem(
                    label = label(choice),
                    onClick = {
                        onDismiss()
                        if (!chosen) {
                            haptic(Haptic.TICK)
                            onSelect(choice)
                        }
                    },
                    selected = chosen,
                    leading = choiceLeading?.let { lead -> @Composable { lead(choice) } },
                    trailing = choiceSample?.let { sample ->
                        @Composable { SampleAndCheck(chosen) { sample(choice) } }
                    },
                )
            }
        }
    }
}

/**
 * MenuItem drops its own check when given a trailing slot, so the check is drawn here. Its room is
 * kept on every row, otherwise the chosen row's sample would sit further left than the others.
 */
@Composable
private fun SampleAndCheck(chosen: Boolean, sample: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        sample()
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            if (chosen) {
                Icon(
                    Icons.Filled.Check, contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/** The accent as it looks in the current brightness, so the dot matches the page it sits on. */
@Composable
internal fun AccentDot(accent: Accent, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(accent.tones(LocalMusxi.current.dark).primary))
}

/**
 * "歌词" in the lyrics page's line style at [size], so the menu shows the difference instead of
 * only naming it. The setting is for the lyrics alone, hence lyrics sizes, not the app's type scale.
 */
@Composable
internal fun LyricsSizeSample(size: LyricsFontSize) {
    val sizes = lyricsTextSizes(size)
    Text(
        "歌词",
        style = MaterialTheme.typography.bodyLarge.copy(
            fontSize = sizes.line, lineHeight = sizes.lineHeight, fontWeight = FontWeight.Medium,
        ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        // The label beside it already says the size; read aloud, the sample would only add noise.
        modifier = Modifier.clearAndSetSemantics { testTag = MeFontSampleTag },
    )
}

private fun snapLyricsFontWeight(value: Int): Int {
    val min = AppSettings.MIN_LYRICS_FONT_WEIGHT
    val max = AppSettings.MAX_LYRICS_FONT_WEIGHT
    val step = AppSettings.LYRICS_FONT_WEIGHT_STEP
    val clamped = value.coerceIn(min, max)
    val index = ((clamped - min) + step / 2) / step
    return (min + index * step).coerceIn(min, max)
}

/**
 * Monochrome weight slider row with a live [FontWeight] sample preview and tabular numeric value.
 * Snaps to 100..900 step 100 notches and commits only on release when changed.
 */
@Composable
internal fun MeWeightSliderRow(
    title: String,
    weight: Int,
    sampleText: String,
    onCommit: (Int) -> Unit,
    testTagPrefix: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val haptic = rememberHaptics()
    val initial = snapLyricsFontWeight(weight)
    var sliderValue by remember(weight) { mutableFloatStateOf(initial.toFloat()) }
    val snapped = snapLyricsFontWeight(sliderValue.roundToInt())

    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = RowSpec.vertical, bottom = 2.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = sampleText,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight(snapped)),
                color = cs.onSurface,
                maxLines = 1,
                modifier = if (testTagPrefix != null) Modifier.testTag("$testTagPrefix-sample") else Modifier,
            )
            Spacer(Modifier.width(Space.sibling))
            Text(
                text = "$snapped",
                style = MaterialTheme.typography.labelLarge.tabular,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.End,
                maxLines = 1,
                modifier = Modifier
                    .widthIn(min = 32.dp)
                    .then(if (testTagPrefix != null) Modifier.testTag("$testTagPrefix-value") else Modifier),
            )
        }
        Slider(
            value = sliderValue,
            onValueChange = { raw ->
                val prev = snapLyricsFontWeight(sliderValue.roundToInt())
                val next = snapLyricsFontWeight(raw.roundToInt())
                if (next != prev) {
                    haptic(Haptic.TICK)
                }
                sliderValue = next.toFloat()
            },
            onValueChangeFinished = {
                val finalWeight = snapLyricsFontWeight(sliderValue.roundToInt())
                if (finalWeight != weight) {
                    onCommit(finalWeight)
                }
            },
            valueRange = AppSettings.MIN_LYRICS_FONT_WEIGHT.toFloat()..AppSettings.MAX_LYRICS_FONT_WEIGHT.toFloat(),
            steps = ((AppSettings.MAX_LYRICS_FONT_WEIGHT - AppSettings.MIN_LYRICS_FONT_WEIGHT) / AppSettings.LYRICS_FONT_WEIGHT_STEP) - 1,
            colors = SliderDefaults.colors(
                thumbColor = cs.onSurface,
                activeTrackColor = cs.onSurface,
                inactiveTrackColor = cs.onSurface.copy(alpha = 0.16f),
                activeTickColor = cs.surface.copy(alpha = 0.6f),
                inactiveTickColor = cs.onSurface.copy(alpha = 0.35f),
            ),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { stateDescription = "$title $snapped" }
                .then(if (testTagPrefix != null) Modifier.testTag("$testTagPrefix-slider") else Modifier),
        )
    }
}
