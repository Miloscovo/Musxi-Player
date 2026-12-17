package tech.musxi.player.ui.me

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import tech.musxi.player.ui.components.ALL_LINES
import tech.musxi.player.ui.components.CardRow
import tech.musxi.player.ui.components.RowChevron
import tech.musxi.player.ui.components.RowDivider
import tech.musxi.player.ui.components.RowSpec
import tech.musxi.player.ui.components.RowText
import tech.musxi.player.ui.components.SectionCard
import tech.musxi.player.ui.components.SectionFooter
import tech.musxi.player.ui.components.SectionGroup
import tech.musxi.player.ui.components.SectionTitle
import tech.musxi.player.ui.components.isLargeFont
import tech.musxi.player.ui.components.pressableRow
import tech.musxi.player.ui.theme.LocalMusxi
import tech.musxi.player.ui.theme.Motion
import tech.musxi.player.ui.theme.Space

/**
 * Grouped open-source acknowledgments page behind "我的 → 关于 → 开源致谢".
 * Tapping an entry expands its plain-Chinese summary and actions inline; choosing "查看许可原文"
 * (or "查看致谢说明" for design references) calls [onSelectEntry] to open [OpenSourceLicenseDetailPage].
 */
@Composable
fun OpenSourceLicensesPage(
    onSelectEntry: (OpenSourceEntry) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 0.dp,
    onOpenUrl: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val largeFont = isLargeFont()
    val openHomepage = rememberUrlOpener(onOpenUrl)
    var expandedId by rememberSaveable { mutableStateOf<String?>(null) }

    MeSubPageScaffold(
        title = "开源致谢",
        onBack = onBack,
        bottomInset = bottomInset,
        modifier = modifier,
    ) {
        SectionCard {
            Column(Modifier.fillMaxWidth().padding(vertical = Space.inner)) {
                Text(
                    text = "感谢开源社区",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Musxi 的界面、播放与兼容能力受益于以下开源项目与贡献者。Musxi 本身是遵循 GNU GPL-3.0-or-later 的自由软件，欢迎查阅、修改与再分发。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                if (largeFont) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LicensePill("GPL-3.0-or-later")
                        Text(
                            text = openSourceCountText(),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LicensePill("GPL-3.0-or-later")
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = openSourceCountText(),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(Space.section))

        val grouped = remember { OpenSourceCatalog.groupBy { it.category } }
        OpenSourceCategory.entries.forEachIndexed { groupIndex, category ->
            val entries = grouped[category].orEmpty()
            if (entries.isEmpty()) return@forEachIndexed
            if (groupIndex > 0) Spacer(Modifier.height(Space.section))
            Column(Modifier.fillMaxWidth()) {
                SectionTitle(
                    title = category.title,
                    trailing = {
                        Text(
                            text = "${entries.size} 项",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                    },
                )
                SectionCard {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) RowDivider()
                        OpenSourceEntryItem(
                            entry = entry,
                            expanded = expandedId == entry.id,
                            onToggle = {
                                expandedId = if (expandedId == entry.id) null else entry.id
                            },
                            onViewLicense = { onSelectEntry(entry) },
                            onOpenUrl = openHomepage,
                        )
                    }
                }
                category.footer?.let { SectionFooter(it) }
            }
        }
    }
}

@Composable
private fun OpenSourceEntryItem(
    entry: OpenSourceEntry,
    expanded: Boolean,
    onToggle: () -> Unit,
    onViewLicense: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val largeFont = isLargeFont()
    val angle by animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        animationSpec = Motion.standard(),
        label = "chevron",
    )

    Column(Modifier.fillMaxWidth()) {
        CardRow(
            onClick = onToggle,
            modifier = Modifier.semantics {
                stateDescription = if (expanded) "已展开" else "已收起"
            },
        ) {
            if (largeFont) {
                Column(Modifier.weight(1f)) {
                    Text(entry.name, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                    Text(entry.summary, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(6.dp))
                    LicensePill(entry.license)
                }
            } else {
                RowText(
                    title = entry.name,
                    subtitle = entry.summary,
                    titleLines = ALL_LINES,
                    subtitleLines = ALL_LINES,
                )
                Spacer(Modifier.width(RowSpec.trailGap))
                LicensePill(entry.license)
            }
            Spacer(Modifier.width(RowSpec.chevronGap))
            Box(Modifier.rotate(angle)) { RowChevron() }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(Motion.enter()) + expandVertically(Motion.standard()),
            exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.standard()),
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 14.dp)) {
                InfoLine("作者", entry.author)
                Spacer(Modifier.height(6.dp))
                InfoLine("作用", entry.category.usageNote)
                Spacer(Modifier.height(6.dp))
                InfoLine("协议", licenseSummaryZh(entry.license))
                Spacer(Modifier.height(12.dp))

                val url = entry.homepageUrl?.takeIf(::isTrustedOpenSourceUrl)
                val licenseLabel =
                    if (entry.category == OpenSourceCategory.DESIGN) "查看致谢说明" else "查看许可原文"
                if (largeFont) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (url != null) {
                            ActionChip("访问主页") { onOpenUrl(url) }
                        }
                        ActionChip(licenseLabel, onClick = onViewLicense)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (url != null) {
                            ActionChip("访问主页") { onOpenUrl(url) }
                        }
                        ActionChip(licenseLabel, onClick = onViewLicense)
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 40.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(CircleShape)
            .background(cs.onSurface.copy(alpha = 0.06f))
            .pressableRow(onClick = onClick, bleed = 0.dp, corner = 18.dp)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun LicensePill(label: String) {
    val cs = MaterialTheme.colorScheme
    val dark = LocalMusxi.current.dark
    val (bg, fg) = when (licenseFamily(label)) {
        LicenseFamily.GPL -> cs.primary.copy(alpha = if (dark) 0.18f else 0.10f) to cs.primary
        LicenseFamily.APACHE, LicenseFamily.OTHER ->
            cs.onSurface.copy(alpha = 0.06f) to cs.onSurfaceVariant
        LicenseFamily.PERMISSIVE -> {
            val teal = if (dark) Color(0xFF8CCBC4) else Color(0xFF2F7A73)
            teal.copy(alpha = if (dark) 0.16f else 0.10f) to teal
        }
    }
    Box(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun rememberUrlOpener(onOpenUrl: ((String) -> Unit)?): (String) -> Unit {
    val context = LocalContext.current
    return onOpenUrl ?: { url ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
        }
    }
}

private data class LoadedNotice(val notice: String?, val license: String?)

/**
 * Full-page license viewer for one [OpenSourceEntry]. Reads project notices and license text
 * asynchronously from packaged `assets/` (splitting them when both exist) with
 * [OpenSourceEntry.fallbackNotice] as a safe fallback. Design references display acknowledgments
 * without loading the full GPL text.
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
    val isDesign = entry.category == OpenSourceCategory.DESIGN
    var loaded by remember(entry.id) { mutableStateOf<LoadedNotice?>(null) }
    var copied by remember(entry.id) { mutableStateOf(false) }

    LaunchedEffect(entry, context) {
        if (isDesign) {
            loaded = LoadedNotice(notice = null, license = null)
            return@LaunchedEffect
        }
        loaded = withContext(Dispatchers.IO) {
            fun readAsset(path: String?): String? = path?.takeIf { it.isNotBlank() }?.let { assetPath ->
                try {
                    context.assets.open(assetPath).bufferedReader().use { it.readText() }.trim().takeIf { it.isNotBlank() }
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                }
            }
            LoadedNotice(
                notice = readAsset(entry.noticeAssetPath),
                license = readAsset(entry.licenseAssetPath) ?: entry.fallbackNotice,
            )
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    val openHomepage = rememberUrlOpener(onOpenUrl)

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
                Spacer(Modifier.height(6.dp))
                Text(
                    text = licenseSummaryZh(entry.license),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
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

        if (isDesign) {
            SectionGroup(title = "致谢说明") {
                Column(Modifier.fillMaxWidth().padding(vertical = Space.inner)) {
                    Text(
                        text = entry.fallbackNotice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = entry.category.usageNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        } else {
            if (entry.noticeAssetPath != null) {
                SectionGroup(title = "项目声明 / NOTICE") {
                    SelectionContainer {
                        Text(
                            text = loaded?.notice ?: (if (loaded == null) "正在读取声明…" else "暂无声明文本"),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(vertical = Space.inner),
                        )
                    }
                }
                Spacer(Modifier.height(Space.section))
            }

            val licenseText = loaded?.license
            Column(Modifier.fillMaxWidth()) {
                SectionTitle(
                    title = "完整许可原文",
                    trailing = {
                        if (licenseText != null) {
                            ActionChip(if (copied) "已复制" else "复制原文") {
                                context.getSystemService(ClipboardManager::class.java)
                                    ?.setPrimaryClip(ClipData.newPlainText("${entry.name} license", licenseText))
                                copied = true
                            }
                        }
                    },
                )
                SectionCard {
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
    }
}
