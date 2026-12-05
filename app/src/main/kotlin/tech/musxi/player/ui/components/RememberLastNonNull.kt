package tech.musxi.player.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

private class LastValueRef<T : Any>(var value: T? = null)

/**
 * Retains the most recent non-null [value] across exit transitions so dialogs and bottom sheets can
 * continue rendering their last snapshot while fading or sliding out, without writing during
 * composition.
 */
@Composable
fun <T : Any> rememberLastNonNull(value: T?): T? {
    val ref = remember { LastValueRef<T>() }
    if (value != null) {
        SideEffect { ref.value = value }
        return value
    }
    return ref.value
}
