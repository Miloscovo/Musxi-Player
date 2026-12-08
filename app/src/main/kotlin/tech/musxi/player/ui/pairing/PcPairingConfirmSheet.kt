package tech.musxi.player.ui.pairing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import tech.musxi.core.account.Platform
import tech.musxi.core.pairing.PcPairingMode
import tech.musxi.core.pairing.PcPairingOutcome
import tech.musxi.core.pairing.PcPairingRequest
import tech.musxi.player.ui.components.MusxiSheet
import tech.musxi.player.ui.components.SheetDetent
import tech.musxi.player.ui.me.MeAccountRow
import tech.musxi.player.ui.theme.ContinuousRoundedShape
import tech.musxi.player.ui.theme.Haptic
import tech.musxi.player.ui.theme.Space
import tech.musxi.player.ui.theme.displayName
import tech.musxi.player.ui.theme.rememberHaptics

/**
 * Confirmation sheet for LAN PC pairing. Displays target computer name, 4-digit verification code,
 * and platform selection/status without ever handling raw credentials in the UI layer.
 */
@Composable
fun PcPairingConfirmSheet(
    request: PcPairingRequest?,
    accountRows: List<MeAccountRow>,
    submitting: Boolean,
    outcome: PcPairingOutcome?,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (Set<Platform>) -> Unit,
    onDone: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    val signedInByPlatform = remember(accountRows) {
        accountRows.associateBy { it.platform }
    }
    var selected by remember(request?.sessionId) {
        mutableStateOf(
            if (request == null) emptySet()
            else request.platforms.filter { signedInByPlatform[it]?.signedIn == true }.toSet()
        )
    }

    LaunchedEffect(request?.sessionId, accountRows) {
        if (request != null && outcome == null && selected.isEmpty()) {
            selected = request.platforms.filter { signedInByPlatform[it]?.signedIn == true }.toSet()
        }
    }

    MusxiSheet(
        visible = request != null,
        onDismiss = { if (!submitting) onDismiss() },
        initialDetent = SheetDetent.MEDIUM,
    ) {
        if (request == null) return@MusxiSheet
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = Space.page, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Computer,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (outcome?.ok == true) "已同步到电脑端" else "确认登录电脑端",
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                    )
                    Text(
                        text = request.computerName,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(ContinuousRoundedShape(16.dp))
                    .background(cs.surfaceVariant.copy(alpha = 0.5f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "核对码（请确认与电脑屏幕显示一致）",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = request.code.toCharArray().joinToString(" "),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 4.sp,
                    ),
                    color = cs.onSurface,
                )
            }

            Spacer(Modifier.height(14.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (outcome != null) {
                    outcome.results.forEach { res ->
                        ResultItemRow(
                            platform = res.platform,
                            ok = res.ok,
                            detail = if (res.ok) res.user.ifEmpty { "已登录" } else res.error.ifEmpty { "验证未通过" },
                        )
                    }
                } else {
                    Text(
                        text = if (request.mode == PcPairingMode.MULTI) "选择要同步到电脑端的已登录账号" else "即将同步以下账号到电脑端",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    request.platforms.forEach { platform ->
                        val row = signedInByPlatform[platform]
                        val signedIn = row?.signedIn == true
                        val checked = platform in selected
                        val toggleable = request.mode == PcPairingMode.MULTI && signedIn && !submitting
                        val cardShape = ContinuousRoundedShape(14.dp)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(cardShape)
                                .border(
                                    width = 1.dp,
                                    color = if (checked) cs.primary.copy(alpha = 0.45f) else cs.outlineVariant.copy(alpha = 0.5f),
                                    shape = cardShape,
                                )
                                .clickable(
                                    enabled = toggleable,
                                    role = Role.Checkbox,
                                ) {
                                    haptics(Haptic.TICK)
                                    selected = if (checked) selected - platform else selected + platform
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = platform.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (signedIn) cs.onSurface else cs.onSurfaceVariant,
                                )
                                Text(
                                    text = if (signedIn) (row.name ?: "已登录") else "手机尚未登录此平台",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (request.mode == PcPairingMode.MULTI) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = if (toggleable) {
                                        { next ->
                                            haptics(Haptic.TICK)
                                            selected = if (next) selected + platform else selected - platform
                                        }
                                    } else null,
                                    enabled = toggleable,
                                )
                            } else {
                                Icon(
                                    imageVector = if (signedIn) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (signedIn) cs.primary else cs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (!errorMessage.isNullOrBlank()) {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                )
            }

            Spacer(Modifier.height(14.dp))

            val hasReadyTarget = selected.isNotEmpty() &&
                (request.mode == PcPairingMode.MULTI || request.platforms.all { signedInByPlatform[it]?.signedIn == true })
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (outcome?.ok == true) {
                    Button(
                        onClick = {
                            onDone()
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = ContinuousRoundedShape(14.dp),
                    ) {
                        Text("完成")
                    }
                } else {
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                        },
                        enabled = !submitting,
                        modifier = Modifier.weight(1f),
                        shape = ContinuousRoundedShape(14.dp),
                    ) {
                        Text(if (outcome != null) "重新扫码" else "取消")
                    }
                    Button(
                        onClick = {
                            haptics(Haptic.CONFIRM)
                            onConfirm(selected)
                        },
                        enabled = !submitting && hasReadyTarget,
                        modifier = Modifier.weight(1f),
                        shape = ContinuousRoundedShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = cs.primary),
                    ) {
                        Text(if (submitting) "正在核对并登录…" else if (outcome != null) "重试" else "确认登录电脑端")
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ResultItemRow(platform: Platform, ok: Boolean, detail: String) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ContinuousRoundedShape(14.dp))
            .background(cs.surfaceVariant.copy(alpha = 0.4f))
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
            contentDescription = null,
            tint = if (ok) cs.primary else cs.error,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(platform.displayName, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = if (ok) cs.onSurfaceVariant else cs.error)
        }
    }
}
