package tech.musxi.player.ui.player

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.runtime.Composable
import tech.musxi.player.ui.components.AnchoredMenu
import tech.musxi.player.ui.components.MenuAlign
import tech.musxi.player.ui.components.MenuHeader
import tech.musxi.player.ui.components.MenuItem

/**
 * What a long press on the playing cover offers, for a local recording only: pick another picture,
 * apply one picture across the entire folder / CUE album (Plan C), or drop custom covers back to
 * embedded art / the translucent acrylic sleeve. Null on platform songs.
 */
class CoverActions(
    /** The cover is a picture the user picked, so it can be restored. */
    val custom: Boolean,
    val onChange: () -> Unit,
    val onRestore: () -> Unit,
    val folderName: String? = null,
    val folderHasCustom: Boolean = false,
    val onChangeFolder: (() -> Unit)? = null,
    val onApplyCurrentToFolder: (() -> Unit)? = null,
    val onRestoreFolder: (() -> Unit)? = null,
)

/** The cover's long-press menu; anchor it in a Box around the cover. */
@Composable
internal fun CoverActionsMenu(
    expanded: Boolean,
    actions: CoverActions,
    onDismiss: () -> Unit,
    align: MenuAlign = MenuAlign.START,
    preferAbove: Boolean = false,
) {
    AnchoredMenu(expanded = expanded, onDismiss = onDismiss, align = align, preferAbove = preferAbove) {
        MenuHeader("封面", if (actions.custom) "这一条用的是你选的图片" else "这一条用的是文件自带或默认封面")
        MenuItem("更换封面", icon = Icons.Outlined.Image, onClick = { onDismiss(); actions.onChange() })
        if (actions.custom && actions.onApplyCurrentToFolder != null) {
            MenuItem(
                label = "将此封面应用到整个文件夹",
                icon = Icons.Outlined.Folder,
                onClick = { onDismiss(); actions.onApplyCurrentToFolder.invoke() },
            )
        } else if (actions.onChangeFolder != null) {
            MenuItem(
                label = if (!actions.folderName.isNullOrBlank()) "设为「${actions.folderName}」封面" else "设为整个文件夹封面",
                icon = Icons.Outlined.Folder,
                onClick = { onDismiss(); actions.onChangeFolder.invoke() },
            )
        }
        if (actions.custom) {
            MenuItem("恢复默认封面", icon = Icons.Outlined.HideImage, onClick = { onDismiss(); actions.onRestore() })
        }
        if (actions.folderHasCustom && actions.onRestoreFolder != null) {
            MenuItem(
                label = "恢复整个文件夹默认封面",
                icon = Icons.Outlined.HideImage,
                onClick = { onDismiss(); actions.onRestoreFolder.invoke() },
            )
        }
    }
}
