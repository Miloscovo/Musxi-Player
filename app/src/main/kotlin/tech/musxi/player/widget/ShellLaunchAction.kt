package tech.musxi.player.widget

import android.content.Context
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import tech.musxi.player.R

/** Launch route requested by a home-screen widget tap or Launcher long-press shortcut. */
enum class ShellLaunchAction(val actionId: String) {
    OPEN_PLAYER("open_player"),
    RESUME_PLAYER("resume_player"),
    OPEN_SEARCH("open_search"),
    OPEN_LOCAL_AUDIO("open_local_audio"),
    SCAN_PC_LOGIN("scan_pc_login"),
    ;

    companion object {
        const val EXTRA_LAUNCH_ACTION = "tech.musxi.player.extra.LAUNCH_ACTION"

        fun fromId(raw: String?): ShellLaunchAction? = entries.firstOrNull { it.actionId == raw }
    }
}

private fun desktopLaunchComponent(context: Context) = ComponentName(context.packageName, "tech.musxi.player.widget.DesktopLaunch")

/** The launcher shortcut and app-owned PendingIntent enter through a private alias of MainActivity. */
fun createShellLaunchIntent(context: Context, action: ShellLaunchAction): Intent =
    Intent(Intent.ACTION_MAIN).apply {
        component = desktopLaunchComponent(context)
        this.action = Intent.ACTION_MAIN
        putExtra(ShellLaunchAction.EXTRA_LAUNCH_ACTION, action.actionId)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

/** Reads and validates a [ShellLaunchAction] from an incoming Activity intent. */
fun parseShellLaunchAction(intent: Intent?): ShellLaunchAction? =
    ShellLaunchAction.fromId(intent?.getStringExtra(ShellLaunchAction.EXTRA_LAUNCH_ACTION))

internal fun readDesktopLaunch(context: Context, intent: Intent?): ShellLaunchAction? =
    parseShellLaunchAction(intent?.takeIf { it.action == Intent.ACTION_MAIN && it.component == desktopLaunchComponent(context) })

/**
 * Publishes Musxi's dynamic Launcher App Shortcuts using [Context.getPackageName] so both debug
 * (`.dev`) and release packages launch the right application ID cleanly.
 */
object MusxiShortcuts {
    private const val ID_RESUME = "musxi_shortcut_resume"
    private const val ID_SEARCH = "musxi_shortcut_search"
    private const val ID_LOCAL = "musxi_shortcut_local"
    private const val ID_SCAN_PC = "musxi_shortcut_scan_pc"

    fun publish(context: Context) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        runCatching {
            val shortcuts = listOf(
                ShortcutInfo.Builder(context, ID_RESUME)
                    .setShortLabel(context.getString(R.string.shortcut_resume_short))
                    .setLongLabel(context.getString(R.string.shortcut_resume_long))
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_resume))
                    .setIntent(createShellLaunchIntent(context, ShellLaunchAction.RESUME_PLAYER))
                    .setRank(0)
                    .build(),
                ShortcutInfo.Builder(context, ID_SEARCH)
                    .setShortLabel(context.getString(R.string.shortcut_search_short))
                    .setLongLabel(context.getString(R.string.shortcut_search_long))
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_search))
                    .setIntent(createShellLaunchIntent(context, ShellLaunchAction.OPEN_SEARCH))
                    .setRank(1)
                    .build(),
                ShortcutInfo.Builder(context, ID_LOCAL)
                    .setShortLabel(context.getString(R.string.shortcut_local_short))
                    .setLongLabel(context.getString(R.string.shortcut_local_long))
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_local))
                    .setIntent(createShellLaunchIntent(context, ShellLaunchAction.OPEN_LOCAL_AUDIO))
                    .setRank(2)
                    .build(),
                ShortcutInfo.Builder(context, ID_SCAN_PC)
                    .setShortLabel(context.getString(R.string.shortcut_scan_pc_short))
                    .setLongLabel(context.getString(R.string.shortcut_scan_pc_long))
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_scan_pc))
                    .setIntent(createShellLaunchIntent(context, ShellLaunchAction.SCAN_PC_LOGIN))
                    .setRank(3)
                    .build(),
            )
            manager.dynamicShortcuts = shortcuts
        }
    }
}
