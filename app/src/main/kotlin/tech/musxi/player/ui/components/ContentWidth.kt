package tech.musxi.player.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Window width breakpoint where lists and bars cap their width for comfortable reading (P4-2). */
internal val WideWidthBreakpoint: Dp = 600.dp

/** Maximum readable width for list pages, bottom dock, and top bar rows on wide screens (P4-2). */
internal val MaxReadableWidth: Dp = 600.dp

/**
 * Centres its [content] horizontally and caps its width at [maxWidth] on wide windows (tablets,
 * landscape phones, wide split-screen), while remaining edge-to-edge on standard phones (<600dp).
 */
@Composable
internal fun ReadableWidthBox(
    modifier: Modifier = Modifier,
    maxWidth: Dp = MaxReadableWidth,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = maxWidth).fillMaxSize().testTag("readable-content"), content = content)
    }
}

/** Constrains a full-width row or bar to at most [maxWidth]. */
internal fun Modifier.readableWidth(maxWidth: Dp = MaxReadableWidth): Modifier =
    widthIn(max = maxWidth).fillMaxWidth()
