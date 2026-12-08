package tech.musxi.player.ui.me

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tech.musxi.player.ui.components.ALL_LINES
import tech.musxi.player.ui.components.CardRow
import tech.musxi.player.ui.components.RowChevron
import tech.musxi.player.ui.components.RowDivider
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.components.RowText
import tech.musxi.player.ui.components.SectionCard
import tech.musxi.player.ui.components.SectionGroup
import tech.musxi.player.ui.components.isLargeFont
import tech.musxi.player.ui.theme.Space

/**
 * Grouped open-source acknowledgments page behind "我的 → 关于 → 开源致谢".
 * Tapping any entry navigates to [OpenSourceLicenseDetailPage] with its bundled license text.
 */
@Composable
fun OpenSourceLicensesPage(
    onSelectEntry: (OpenSourceEntry) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
) {
    val cs = MaterialTheme.colorScheme
    MeSubPageScaffold(
        title = "开源致谢",
        onBack = onBack,
        bottomInset = bottomInset,
        modifier = modifier,
    ) {
        Text(
            "感谢以下开源项目与贡献者，本应用的界面、播放与兼容能力均受益于开源社区。",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Spacer(Modifier.height(Space.section))

        val grouped = remember { OpenSourceCatalog.groupBy { it.category } }
        OpenSourceCategory.entries.forEachIndexed { groupIndex, category ->
            val entries = grouped[category].orEmpty()
            if (entries.isEmpty()) return@forEachIndexed
            if (groupIndex > 0) Spacer(Modifier.height(Space.section))
            SectionGroup(title = category.title, footer = category.footer) {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) RowDivider()
                    OpenSourceEntryRow(entry = entry, onClick = { onSelectEntry(entry) })
                }
            }
        }
    }
}

@Composable
private fun OpenSourceEntryRow(entry: OpenSourceEntry, onClick: () -> Unit) {
    val largeFont = isLargeFont()
    CardRow(onClick = onClick) {
        if (largeFont) {
            Column(Modifier.weight(1f)) {
                Text(entry.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    "${entry.summary}\n${entry.author}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                LicensePill(entry.license)
            }
        } else {
            RowText(
                title = entry.name,
                subtitle = "${entry.summary} · ${entry.author}",
                titleLines = ALL_LINES,
                subtitleLines = ALL_LINES,
            )
            Spacer(Modifier.width(RowSpec.trailGap))
            LicensePill(entry.license)
        }
        Spacer(Modifier.width(RowSpec.chevronGap))
        RowChevron()
    }
}

@Composable
private fun LicensePill(label: String) {
    val cs = MaterialTheme.colorScheme
    Box(
        Modifier
            .clip(CircleShape)
            .background(cs.onSurface.copy(alpha = 0.06f))
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Full-page license viewer for one [OpenSourceEntry]. Reads the notice text asynchronously from
 * packaged `assets/` with [OpenSourceEntry.fallbackNotice] as a safe fallback.
 */
@Composable
fun OpenSourceLicenseDetailPage(
    entry: OpenSourceEntry,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var licenseText by remember(entry.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(entry, context) {
        licenseText = withContext(Dispatchers.IO) {
            fun readAsset(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { assetPath ->
                try {
                    context.assets.open(assetPath).bufferedReader().use { it.readText() }.trim().takeIf { it.isNotBlank() }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
            listOfNotNull(readAsset(entry.noticeAssetPath), readAsset(entry.licenseAssetPath) ?: entry.fallbackNotice)
                .joinToString("\n\n")
        }
    }

    val openHomepage: ((String) -> Unit) = onOpenUrl ?: { url ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
        }
    }

    MeSubPageScaffold(
        title = entry.name,
        onBack = onBack,
        bottomInset = bottomInset,
        modifier = modifier,
    ) {
        SectionCard {
            Column(Modifier.fillMaxWidth().padding(vertical = Space.inner)) {
                Text(
                    text = entry.author,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = entry.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                LicensePill(entry.license)
            }
            val url = entry.homepageUrl
            if (url != null && isTrustedOpenSourceUrl(url)) {
                RowDivider()
                CardRow(onClick = { openHomepage(url) }) {
                    RowText(title = "访问项目主页", subtitle = url, titleLines = ALL_LINES, subtitleLines = 2)
                    Spacer(Modifier.width(RowSpec.chevronGap))
                    RowChevron()
                }
            }
        }

        Spacer(Modifier.height(Space.section))

        SectionGroup(title = if (entry.noticeAssetPath != null) "许可与声明" else "许可原文") {
            SelectionContainer {
                Text(
                    text = licenseText ?: "正在读取许可文本…",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(vertical = Space.inner),
                )
            }
        }
    }
}
