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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.KsuFeatureIds
import com.dirtywrap.app.core.KsuNative
import com.dirtywrap.app.core.ManagedApp
import com.dirtywrap.app.ui.components.DwCard
import com.dirtywrap.app.ui.components.GhostButton
import com.dirtywrap.app.ui.components.PillButton
import com.dirtywrap.app.ui.components.SectionLabel
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.vm.UiState

private data class FeatureMeta(
    val id: Int,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
)

@Composable
private fun featureMetas(): List<FeatureMeta> = listOf(
    FeatureMeta(KsuFeatureIds.KERNEL_UMOUNT, "隐藏模块挂载", "对隐藏应用卸载 KernelSU / 模块挂载", Icons.Rounded.Layers),
    FeatureMeta(KsuFeatureIds.MOUNT_HIDE, "隐藏挂载点", "过滤 /proc/mounts 中带 KSU 标记的挂载", Icons.Rounded.VisibilityOff),
    FeatureMeta(KsuFeatureIds.SELINUX_HIDE, "隐藏 SELinux 修改", "伪装 SELinux 状态与策略读取痕迹", Icons.Rounded.Policy),
    FeatureMeta(KsuFeatureIds.AVC_SPOOF, "伪装 AVC 日志", "对检测应用伪造 SELinux 拒绝记录", Icons.Rounded.BugReport),
)

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
)

@Composable
private fun PageHeader(subtitle: String) {
    Column(Modifier.padding(horizontal = 4.dp)) {
        Text("Root 管理", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun FeatureRow(meta: FeatureMeta, state: KsuNative.FeatureState, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint = when (meta.id) {
        KsuFeatureIds.KERNEL_UMOUNT -> scheme.primary
        KsuFeatureIds.MOUNT_HIDE -> LocalStatusColors.current.info
        KsuFeatureIds.SELINUX_HIDE -> scheme.tertiary
        else -> LocalStatusColors.current.warn
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(meta.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(meta.title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            Text(meta.subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = state.enabled, onCheckedChange = onChange, enabled = enabled, colors = switchColors())
    }
}

@Composable
private fun StatChip(icon: ImageVector, tint: Color, value: Int, label: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh).padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(8.dp))
        Column {
            Text(value.toString(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = scheme.onSurface)
            Text(label, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
private fun StepRow(index: String, text: String, tint: Color, last: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth()) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Text(index, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = tint)
            }
            if (!last) {
                Box(Modifier.width(1.5.dp).height(22.dp).background(scheme.outlineVariant.copy(alpha = 0.7f)))
            }
        }
        Spacer(Modifier.width(11.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(top = 2.dp, bottom = if (last) 0.dp else 8.dp))
    }
}

@Composable
private fun ToggleBox(
    modifier: Modifier,
    icon: ImageVector,
    label: String,
    checked: Boolean,
    enabled: Boolean,
    tint: Color,
    onChange: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(15.dp)
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(if (checked) tint.copy(alpha = 0.11f) else scheme.surfaceContainerHigh)
            .border(1.dp, if (checked) tint.copy(alpha = 0.38f) else Color.Transparent, shape)
            .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (checked) tint else scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (checked) scheme.onSurface else scheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            modifier = Modifier.scale(0.78f),
            colors = switchColors(),
        )
    }
}

@Composable
private fun AppCard(
    app: ManagedApp,
    granted: Boolean,
    hidden: Boolean,
    busy: Boolean,
    onToggleGrant: (Boolean) -> Unit,
    onToggleHide: (Boolean) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val accent = when {
        granted -> scheme.primary
        hidden -> status.warn
        else -> scheme.onSurfaceVariant
    }
    val shape = RoundedCornerShape(24.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(scheme.surface)
            .border(
                1.dp,
                if (granted || hidden) accent.copy(alpha = 0.42f) else scheme.outlineVariant.copy(alpha = 0.7f),
                shape,
            )
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(42.dp).clip(RoundedCornerShape(14.dp))
                    .background(if (granted || hidden) accent.copy(alpha = 0.15f) else scheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    app.label.take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (granted || hidden) accent else scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        app.label,
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (app.system) {
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.clip(RoundedCornerShape(6.dp)).background(scheme.surfaceContainerHigh).padding(horizontal = 6.dp, vertical = 1.dp)) {
                            Text("系统", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    app.packageName,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            when {
                busy -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
                granted -> StatusPill("已授权", scheme.primary, dot = false)
                hidden -> StatusPill("已隐藏", status.warn, dot = false)
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToggleBox(
                modifier = Modifier.weight(1f),
                icon = if (granted) Icons.Rounded.LockOpen else Icons.Rounded.Lock,
                label = "允许 Root",
                checked = granted,
                enabled = !busy,
                tint = scheme.primary,
                onChange = onToggleGrant,
            )
            ToggleBox(
                modifier = Modifier.weight(1f),
                icon = Icons.Rounded.VisibilityOff,
                label = "隐藏痕迹",
                checked = hidden,
                enabled = !busy && !granted,
                tint = status.warn,
                onChange = onToggleHide,
            )
        }
        if (granted) {
            Spacer(Modifier.height(7.dp))
            Text("已授权 Root 的应用不能同时隐藏；先关闭 Root 授权后再开启隐藏。", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun FilterPill(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier.clip(shape)
            .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
            .border(1.dp, if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.65f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant)
        Spacer(Modifier.width(5.dp))
        Text(count.toString(), style = MaterialTheme.typography.labelSmall, color = if (selected) scheme.onPrimary.copy(alpha = 0.8f) else scheme.onSurfaceVariant.copy(alpha = 0.8f))
    }
}

@Composable
fun RootManagerScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onCheckRoot: () -> Unit,
    onActivate: () -> Unit,
    onRestartApp: () -> Unit,
    onToggleGrant: (ManagedApp) -> Unit,
    onToggleHide: (ManagedApp) -> Unit,
    onToggleFeature: (Int, Boolean) -> Unit,
    onToggleExcludeSystem: (Boolean) -> Unit,
    onGoHome: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val rm = state.rootManager
    val root = state.root
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(root.available, root.checked) { onRefresh() }

    val actions = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
    val metas = featureMetas().filter { rm.features.containsKey(it.id) }
    val scopedApps = remember(rm.apps, rm.excludeSystem) {
        if (rm.excludeSystem) rm.apps.filterNot { it.system } else rm.apps
    }
    val scopedGrants = remember(scopedApps, rm.grants) { scopedApps.count { it.uid in rm.grants } }
    val scopedHidden = remember(scopedApps, rm.hidden) { scopedApps.count { it.uid in rm.hidden } }
    val filtered = remember(query, filter, scopedApps, rm.grants, rm.hidden) {
        val q = query.trim().lowercase()
        scopedApps.asSequence()
            .filter { q.isEmpty() || it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q) }
            .filter {
                when (filter) {
                    1 -> it.uid in rm.grants
                    2 -> it.uid in rm.hidden
                    else -> true
                }
            }
            .sortedWith(
                compareBy<ManagedApp>(
                    { if (it.uid in rm.grants) 0 else if (it.uid in rm.hidden) 1 else 2 },
                    { it.label.lowercase() },
                    { it.packageName },
                ),
            )
            .toList()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { PageHeader("为应用授权 Root，隐藏指定应用的 Root 痕迹") }

        if (!rm.active) {
            if (root.checking && !root.checked) {
                item {
                    DwCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = scheme.primary)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text("正在检测 Root 状态…", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                                Text("请稍候", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else if (!root.available) {
                item {
                    DwCard(contentPadding = PaddingValues(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Lock, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text("先获取临时 Root", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                                Text("当前未检测到 Root 权限", style = MaterialTheme.typography.bodySmall, color = status.warn)
                            }
                            StatusPill("未获取", status.warn)
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "Root 管理依赖当前设备上的临时 Root。请先回首页点「一键提权」，成功后再回到这里激活管理能力。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "若刚提权完成，可点下方按钮重新检测。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                        )
                        Spacer(Modifier.height(16.dp))
                        PillButton("回首页一键提权", onGoHome, actions, icon = Icons.Rounded.Bolt)
                        Spacer(Modifier.height(8.dp))
                        GhostButton(
                            text = if (root.checking) "正在检测 Root…" else "重新检测 Root 状态",
                            onClick = onCheckRoot,
                            modifier = actions,
                            icon = Icons.Rounded.Refresh,
                            enabled = !root.checking,
                        )
                    }
                }
            } else if (rm.needRestart) {
                item {
                    DwCard(contentPadding = PaddingValues(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(scheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(26.dp))
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text("已注册，重启应用以激活", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                                Text("还差最后一步", style = MaterialTheme.typography.bodySmall, color = scheme.primary)
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                        Text(
                            "已将本应用登记为 Root 动态管理器。内核只会在应用进程启动时分配管理接口，因此需要重启一次应用（约 1 秒），不会重启手机，临时 Root 也会保留。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "若重启应用后仍停留在此页（例如设备重启后配置失效），可点击下方「重新注册管理器」再试。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
                        )
                        if (rm.error != null) {
                            Spacer(Modifier.height(10.dp))
                            Text("上次错误：${rm.error}", style = MaterialTheme.typography.bodySmall, color = status.error)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (rm.initializing) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = scheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text("正在重新注册 Root 管理器…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        } else {
                            PillButton("重启应用并激活", onRestartApp, actions, icon = Icons.Rounded.RestartAlt)
                            Spacer(Modifier.height(8.dp))
                            GhostButton("重新注册管理器", onActivate, actions, icon = Icons.Rounded.Security)
                        }
                    }
                }
            } else {
                item {
                    DwCard(contentPadding = PaddingValues(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(scheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Security, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(26.dp))
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f)) {
                                Text("激活 Root 管理", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                                Text("已检测到 Root，管理接口尚未加载", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        StepRow("1", "将本应用注册为临时 Root 的动态管理器（写入 ksud 配置）", scheme.primary)
                        StepRow("2", "自动重启一次应用进程，加载内核管理接口", scheme.primary)
                        StepRow("3", "管理应用的 Root 授权，并为指定应用隐藏 Root 痕迹", scheme.primary, last = true)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "仅首次需要激活。激活不会改变其他应用的状态；设备重启后临时 Root 失效，重新提权后再次回到此页按提示操作即可。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        if (rm.error != null) {
                            Spacer(Modifier.height(10.dp))
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(Icons.Rounded.Warning, contentDescription = null, tint = status.error, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(rm.error, style = MaterialTheme.typography.bodySmall, color = status.error, modifier = Modifier.weight(1f))
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (rm.initializing) {
                                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = scheme.primary)
                                Spacer(Modifier.width(12.dp))
                                Text("正在注册 Root 管理器…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                        if (!rm.initializing) {
                            PillButton("激活 Root 管理", onActivate, actions, icon = Icons.Rounded.Security)
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "请保持手机解锁。激活完成后应用会自动提示重启一次。",
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                }
            }
            return@LazyColumn
        }

        // ── 已激活：管理界面 ──────────────────────────────
        item {
            DwCard(contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(scheme.primary.copy(alpha = 0.15f)), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("管理接口已连接", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text("KernelSU ${rm.kernelLabel ?: "内核"}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    StatusPill("运行中", status.ok)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatChip(Icons.Rounded.LockOpen, scheme.primary, scopedGrants, "已授权", Modifier.weight(1f))
                    StatChip(Icons.Rounded.VisibilityOff, status.warn, scopedHidden, "已隐藏", Modifier.weight(1f))
                    StatChip(Icons.Rounded.Shield, status.info, scopedApps.size, "可管理", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                Text("修改会立即写入内核，对应应用下次启动时生效。", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }

        item {
            DwCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(scheme.primary.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Security, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(19.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("排除系统应用", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                        Text(
                            if (rm.excludeSystem && rm.apps.size != scopedApps.size) {
                                "已从列表隐藏 ${rm.apps.size - scopedApps.size} 个系统应用；不会撤销其授权或隐藏配置"
                            } else {
                                "仅在列表中隐藏系统应用，不改变授权与隐藏配置"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = rm.excludeSystem, onCheckedChange = onToggleExcludeSystem, colors = switchColors())
                }
            }
        }

        if (metas.isNotEmpty()) {
            item { SectionLabel("隐藏增强", trailing = "全局生效") }
            item {
                DwCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        "以下为内核级全局隐藏能力；对某个应用开启「隐藏痕迹」时，会自动尝试打开尚未开启的项目。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    metas.forEach { meta ->
                        val fs = rm.features[meta.id] ?: KsuNative.FeatureState(false, false)
                        FeatureRow(meta, fs, enabled = !rm.featureBusy && !state.session.busy, onChange = { onToggleFeature(meta.id, it) })
                    }
                }
            }
        }

        item { SectionLabel("应用管理", trailing = "已选 ${filtered.size} / ${scopedApps.size}") }
        item {
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier.fillMaxWidth().clip(shape).background(scheme.surface)
                    .border(1.dp, scheme.outlineVariant.copy(alpha = 0.7f), shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("搜索应用名称或包名", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant.copy(alpha = 0.65f))
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = scheme.onSurface, fontSize = 14.sp),
                        cursorBrush = SolidColor(scheme.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier.size(24.dp).clip(CircleShape).background(scheme.surfaceContainerHigh).clickable { query = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "清空搜索", tint = scheme.onSurfaceVariant, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterPill("全部", scopedApps.size, filter == 0) { filter = 0 }
                FilterPill("已授权", scopedGrants, filter == 1) { filter = 1 }
                FilterPill("已隐藏", scopedHidden, filter == 2) { filter = 2 }
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerHigh)
                        .clickable(enabled = !rm.loading) { onRefresh() }
                        .padding(horizontal = 11.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (rm.loading) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = scheme.primary)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "刷新", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        item {
            Text(
                "「Root 授权」允许应用通过 su 获取根权限；「隐藏痕迹」会卸载该应用看到的模块挂载，并配合全局隐藏增强。已授权 Root 的应用需先关闭授权，才能开启隐藏。",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }

        if (rm.loading && rm.apps.isEmpty()) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 28.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = scheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text("正在读取应用列表…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                DwCard(contentPadding = PaddingValues(22.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            if (filter == 1) Icons.Rounded.LockOpen else if (filter == 2) Icons.Rounded.VisibilityOff else Icons.Rounded.Search,
                            contentDescription = null,
                            tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(30.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            when {
                                query.isNotEmpty() -> "没有匹配「$query」的应用"
                                filter == 1 -> "还没有应用获得 Root 授权"
                                filter == 2 -> "还没有隐藏任何应用"
                                else -> "没有可管理的应用"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            items(filtered, key = { it.uid.toString() + ":" + it.packageName }) { app ->
                AppCard(
                    app = app,
                    granted = app.uid in rm.grants,
                    hidden = app.uid in rm.hidden,
                    busy = app.uid in rm.busyUids,
                    onToggleGrant = { onToggleGrant(app) },
                    onToggleHide = { onToggleHide(app) },
                )
            }
        }

        rm.error?.let { err ->
            item {
                Text("读取状态时出错：$err", style = MaterialTheme.typography.bodySmall, color = status.error, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
    }
}
