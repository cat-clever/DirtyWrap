package com.dirtywrap.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.DeviceInfo
import com.dirtywrap.app.ui.components.DwCard
import com.dirtywrap.app.ui.components.GhostButton
import com.dirtywrap.app.ui.components.RootStatusCard
import com.dirtywrap.app.ui.components.SectionLabel
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.Amber
import com.dirtywrap.app.ui.theme.Lime
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.ui.theme.Sky
import com.dirtywrap.app.vm.UiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class CheckState { OK, WARN, UNKNOWN }

private data class CheckItem(val title: String, val detail: String, val state: CheckState)

private fun checks(d: DeviceInfo): List<CheckItem> = listOf(
    CheckItem(
        title = "4K 内核页",
        detail = if (d.pageSize == 4096L) "PAGESIZE = 4096" else "当前 ${d.pageSize}，需要 4096",
        state = if (d.pageSize == 4096L) CheckState.OK else CheckState.WARN,
    ),
    CheckItem(
        title = "内核处于受影响范围",
        detail = d.kernel.rangeNote.ifEmpty { "未知内核" },
        state = when (d.kernel.inAffectedRange) {
            true -> CheckState.OK
            false -> CheckState.WARN
            null -> CheckState.UNKNOWN
        },
    ),
    CheckItem(
        title = "KMI 匹配内置 dfroot.ko",
        detail = d.kernel.kmi?.let { "$it${if (d.kernel.kmiGuessed) " · 启发式推断" else ""}" } ?: "9 个内置 KMI 变体中未找到匹配",
        state = if (d.kernel.kmi != null) CheckState.OK else CheckState.WARN,
    ),
    CheckItem(
        title = "aarch64 架构",
        detail = d.abi.ifEmpty { "未知" },
        state = if (d.abi.contains("arm64-v8a")) CheckState.OK else CheckState.WARN,
    ),
    CheckItem(
        title = "kTLS 已加载",
        detail = when (d.ktlsLoaded) {
            true -> "内核已启用 tls (kTLS)"
            false -> "未检测到 tls (kTLS) 模块或内置支持"
            null -> if (d.source != "local") "权限受限，无法探测 kTLS" else "连接 Shell 通道或获取 Root 后检测"
        },
        state = when (d.ktlsLoaded) {
            true -> CheckState.OK
            false -> CheckState.WARN
            null -> CheckState.UNKNOWN
        },
    ),
    CheckItem(
        title = "SELinux 为 Enforcing",
        detail = when (d.selinuxEnforcing) {
            true -> "enforce = 1，攻击链初始状态"
            false -> "当前 Permissive，可能已执行过提权或处于调试模式"
            null -> "无法读取 SELinux 状态"
        },
        state = when (d.selinuxEnforcing) {
            true -> CheckState.OK
            false -> CheckState.UNKNOWN
            null -> CheckState.UNKNOWN
        },
    ),
    CheckItem(
        title = "Log buffer 未禁用",
        detail = "Stage 1 依赖 logd 触发，请确认开发者选项中日志缓冲区未关闭",
        state = CheckState.UNKNOWN,
    ),
)

@Composable
private fun VerdictCard(state: UiState) {
    val d = state.device
    val k = d.kernel
    val accent: Color
    val c1: Color
    val c2: Color
    val title: String
    val body: String
    when (k.inAffectedRange) {
        true -> {
            accent = Lime; c1 = Color(0xFF0D5E45); c2 = Color(0xFF093A2C)
            title = "处于 DirtyWrap 受影响范围"
            body = "内核 ${k.display} · ${k.rangeNote}"
        }
        false -> {
            accent = Sky; c1 = Color(0xFF23455A); c2 = Color(0xFF162C3A)
            title = "可能不受影响"
            body = "内核 ${k.display} · ${k.rangeNote}"
        }
        else -> {
            accent = Amber; c1 = Color(0xFF4A3512); c2 = Color(0xFF2A1F0C)
            title = "需要实测确认"
            body = "内核 ${k.display} · ${k.rangeNote}"
        }
    }
    val shape = RoundedCornerShape(30.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(c1, c2)))
            .border(1.dp, Color.White.copy(alpha = 0.1f), shape)
            .padding(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = accent, modifier = Modifier.size(23.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("DIRTYWRAP VERDICT", style = MaterialTheme.typography.labelSmall, color = accent, letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
                Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.84f))
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(text = "KMI ${k.kmi ?: "未匹配"}", color = accent)
            Pill(text = "${d.pageSize / 1024}K page", color = accent)
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "依据 DirtyWrap-Android 文档：修复点 6.1.195 / 6.6.165 / 6.12.122 / 6.18.68 / 7.3.9 / 7.4-rc6。仅 android15-6.6 真机验证过，其余 KMI 未测。",
            style = MaterialTheme.typography.bodySmall,
            color = Color.White.copy(alpha = 0.62f),
        )
    }
}

@Composable
private fun Pill(text: String, color: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun CheckRow(item: CheckItem) {
    val status = LocalStatusColors.current
    val color = when (item.state) {
        CheckState.OK -> status.ok
        CheckState.WARN -> status.warn
        CheckState.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon: ImageVector = when (item.state) {
        CheckState.OK -> Icons.Rounded.Check
        CheckState.WARN -> Icons.Rounded.Warning
        CheckState.UNKNOWN -> Icons.Rounded.Info
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(item.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        when (item.state) {
            CheckState.OK -> StatusPill(text = "通过", color = status.ok, dot = false)
            CheckState.WARN -> StatusPill(text = "注意", color = status.warn, dot = false)
            CheckState.UNKNOWN -> StatusPill(text = "待测", color = MaterialTheme.colorScheme.onSurfaceVariant, dot = false)
        }
    }
}

@Composable
private fun KeyValueRow(key: String, value: String, mono: Boolean = false, valueColor: Color? = null) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.Top) {
        Text(key, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(96.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            fontSize = if (mono) 12.5.sp else 13.5.sp,
            lineHeight = if (mono) 18.sp else 20.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun DeviceScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onCheckRoot: () -> Unit,
    onConnectShell: () -> Unit,
) {
    val d = state.device
    val k = d.kernel
    val status = LocalStatusColors.current
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("设备体检", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
                    Text(
                        "${d.brand} ${d.model} · Android ${d.release} (SDK ${d.sdk})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f))
                        .clickable(enabled = !state.scanning, onClick = onRefresh),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.scanning) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.primary)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "重新体检", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
        item { VerdictCard(state) }
        item { SectionLabel("Root 状态", trailing = "经 su 实测") }
        item {
            RootStatusCard(
                root = state.root,
                channelReady = state.shell.ready || state.root.available,
                onCheck = onCheckRoot,
            )
        }
        if (!state.shell.ready && !state.root.available) {
            item {
                DwCard(
                    contentPadding = PaddingValues(16.dp),
                    onClick = onConnectShell,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("仅显示本地读取结果", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                            Text("连接 Shell 通道后可精确读取 KMI、kTLS 与关键路径存在性。点击连接 →", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(10.dp))
                        StatusPill(text = "连接", color = status.ok, dot = false)
                    }
                }
            }
        }
        d.error?.let { err ->
            item {
                DwCard(contentPadding = PaddingValues(16.dp)) {
                    Text("采集提示", style = MaterialTheme.typography.titleSmall, color = status.warn)
                    Spacer(Modifier.height(4.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item { SectionLabel("兼容性检查", trailing = if (state.lastScanAt > 0) "更新于 " + timeFmt.format(Date(state.lastScanAt)) else null) }
        item {
            DwCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                checks(d).forEach { item -> CheckRow(item) }
            }
        }
        item { SectionLabel("内核与 KMI") }
        item {
            DwCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                KeyValueRow("内核版本", d.kernel.display.ifEmpty { "—" }, mono = true)
                KeyValueRow("主版本号", if (k.major >= 0) "${k.major}.${k.minor}.${k.patch}" else "—", mono = true)
                KeyValueRow("Android 标签", k.androidTag?.let { "android$it" } ?: "未标注")
                KeyValueRow("匹配 KMI", k.kmi ?: "无匹配", mono = true, valueColor = if (k.kmi != null) status.ok else status.warn)
                KeyValueRow("受影响", when (k.inAffectedRange) { true -> "是"; false -> "否"; null -> "待实测" }, valueColor = when (k.inAffectedRange) { true -> status.warn; false -> status.info; null -> null })
                KeyValueRow("说明", k.rangeNote.ifEmpty { "—" })
            }
        }
        item { SectionLabel("内置 dfroot.ko KMI 变体", trailing = "9 个") }
        item {
            DwCard(contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.dirtywrap.app.core.KernelCompat.KMI_LIST.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { kmi ->
                                val match = k.kmi == kmi
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (match) status.ok.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .border(1.dp, if (match) status.ok.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(kmi, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = if (match) status.ok else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                                    if (match) Icon(Icons.Rounded.Check, contentDescription = null, tint = status.ok, modifier = Modifier.size(13.dp))
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        item { SectionLabel("系统") }
        item {
            DwCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                KeyValueRow("品牌", d.brand)
                KeyValueRow("型号", d.model)
                KeyValueRow("Android", "${d.release} · SDK ${d.sdk}")
                KeyValueRow("ABI", d.abi.ifEmpty { "—" }, mono = true)
                KeyValueRow("指纹", d.fingerprint.ifEmpty { "—" }, mono = true)
            }
        }
        item { SectionLabel("安全与模块") }
        item {
            DwCard(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)) {
                KeyValueRow("SELinux", when (d.selinuxEnforcing) { true -> "Enforcing (1)"; false -> "Permissive (0)"; null -> "未知" }, mono = true, valueColor = when (d.selinuxEnforcing) { true -> status.ok; false -> status.warn; null -> null })
                KeyValueRow("进程上下文", d.selinuxContext ?: "—", mono = true)
                KeyValueRow(if (d.source == "su") "su id" else "shell id", d.uidLine.ifEmpty { "—" }, mono = true)
                KeyValueRow("kTLS", when (d.ktlsLoaded) { true -> "已加载 (tls)"; false -> "未加载"; null -> "未知" })
                KeyValueRow(
                    "数据来源",
                    when (d.source) {
                        "shell" -> "Shell 实测 · ${state.shell.uidLabel}"
                        "su" -> "本机 su 实测 · uid 0 (root)"
                        else -> "应用本地读取"
                    },
                )
                KeyValueRow("内核页", "${d.pageSize} bytes")
            }
        }
        item { SectionLabel("关键路径", trailing = if (d.paths.isEmpty()) "未核对" else "${d.paths.count { it.exists }}/${d.paths.size} 存在") }
        item {
            DwCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                if (d.paths.isEmpty()) {
                    Text("连接 Shell 通道或获取 Root 后刷新体检，将逐一核对 Stage 0 / Stage 1 的覆写与落点路径。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    d.paths.forEach { p ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(8.dp).clip(CircleShape).background(if (p.exists) status.ok else status.error.copy(alpha = 0.8f))
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.path, fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(p.role, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(if (p.exists) "存在" else "缺失", style = MaterialTheme.typography.labelSmall, color = if (p.exists) status.ok else status.error)
                        }
                    }
                }
            }
        }
        item {
            GhostButton(
                text = if (state.scanning) "正在体检…" else "重新体检",
                icon = Icons.Rounded.Refresh,
                onClick = onRefresh,
                enabled = !state.scanning,
                modifier = Modifier.fillMaxWidth(),
                height = 50.dp,
            )
        }
    }
}
