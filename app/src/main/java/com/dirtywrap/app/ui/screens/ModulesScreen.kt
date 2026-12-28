package com.dirtywrap.app.ui.screens

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.BuiltinZygiskState
import com.dirtywrap.app.core.KsuModule
import com.dirtywrap.app.core.KsuModuleManager
import com.dirtywrap.app.core.ModuleOpSession
import com.dirtywrap.app.ui.components.DwCard
import com.dirtywrap.app.ui.components.GhostButton
import com.dirtywrap.app.ui.components.MonoText
import com.dirtywrap.app.ui.components.PillButton
import com.dirtywrap.app.ui.components.SectionLabel
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.ui.theme.Mint
import com.dirtywrap.app.vm.UiState
import kotlinx.coroutines.launch

@Composable
private fun moduleSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
    checkedTrackColor = MaterialTheme.colorScheme.primary,
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
    uncheckedBorderColor = MaterialTheme.colorScheme.outline,
)

@Composable
private fun ModStatChip(
    icon: ImageVector,
    tint: Color,
    value: Int,
    label: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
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
private fun ModFilterPill(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .clip(shape)
            .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
            .border(1.dp, if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.65f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) scheme.onPrimary else scheme.onSurfaceVariant)
        Spacer(Modifier.width(5.dp))
        Text(
            count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) scheme.onPrimary.copy(alpha = 0.82f) else scheme.onSurfaceVariant.copy(alpha = 0.8f),
        )
    }
}

@Composable
private fun ActionChipButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.30f), shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuiltinZygiskCard(
    zygisk: BuiltinZygiskState,
    providerModules: List<KsuModule>,
    onToggleEnabled: (Boolean) -> Unit,
    onRearm: () -> Unit,
    onSwitchProvider: (target: String, label: String) -> Unit,
    onSetConfig: (key: String, value: String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    var showDetails by rememberSaveable { mutableStateOf(false) }

    val runningExternal = providerModules.firstOrNull { it.zygiskRunning }
    val accent = when {
        zygisk.fullyActive -> status.ok
        zygisk.enabled || zygisk.monitorRunning -> status.warn
        runningExternal != null -> status.info
        else -> scheme.onSurfaceVariant
    }
    val statusBadge = when {
        zygisk.busy -> "处理中"
        zygisk.fullyActive -> "运行中"
        zygisk.enabled && (zygisk.monitorRunning || zygisk.daemonRunning) -> "部分运行"
        zygisk.enabled -> "已开启"
        runningExternal != null -> "外部接管"
        else -> "已关闭"
    }
    val subtitle = when {
        zygisk.busy -> "正在执行内置 Zygisk 操作，请稍候…"
        zygisk.fullyActive -> buildString {
            append("Zygote 已注入")
            if (zygisk.version.isNotBlank()) append(" · ${zygisk.version}")
            if (zygisk.servedModules.isNotEmpty()) append(" · 已服务 ${zygisk.servedModules.size} 个模块")
        }
        zygisk.enabled -> "已启用 · 若未注入可点击「重载」立即生效"
        runningExternal != null -> "当前由「${runningExternal.name}」提供 Zygisk，可随时热切换"
        else -> "SukiSU 内置 NyaZygisk · 开启后热启动，无需另装模块"
    }

    DwCard(contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .background(accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Memory, contentDescription = null, tint = accent, modifier = Modifier.size(23.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("内置 Zygisk", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                    Spacer(Modifier.width(8.dp))
                    StatusPill(statusBadge, accent, dot = zygisk.fullyActive)
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (zygisk.busy) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.2.dp, color = scheme.primary)
            } else {
                Switch(
                    checked = zygisk.enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = moduleSwitchColors(),
                )
            }
        }

        if (zygisk.enabled || zygisk.monitorRunning || zygisk.daemonRunning || zygisk.zygoteInjected) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                StatusPill(
                    text = if (zygisk.monitorRunning) "Monitor 正常" else "Monitor 未运行",
                    color = if (zygisk.monitorRunning) status.ok else status.warn,
                    dot = false,
                )
                StatusPill(
                    text = if (zygisk.daemonRunning) "Daemon 正常" else "Daemon 未运行",
                    color = if (zygisk.daemonRunning) status.ok else status.warn,
                    dot = false,
                )
                StatusPill(
                    text = if (zygisk.zygoteInjected) "Zygote 已注入" else "Zygote 未注入",
                    color = if (zygisk.zygoteInjected) status.ok else status.warn,
                    dot = false,
                )
            }
        }

        // 若安装了第三方 Zygisk 提供者模块，支持直接热切换
        if (providerModules.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.65f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, tint = status.info, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Zygisk 实现热切换（无需重启 Zygote）", style = MaterialTheme.typography.labelMedium, color = scheme.onSurface)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    val builtinSelected = zygisk.enabled && runningExternal == null
                    val builtinShape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(builtinShape)
                            .background(if (builtinSelected) scheme.primary else scheme.surface)
                            .border(1.dp, if (builtinSelected) scheme.primary else scheme.outlineVariant, builtinShape)
                            .clickable(enabled = !zygisk.busy && !builtinSelected) {
                                onSwitchProvider("builtin", "内置 Zygisk")
                            }
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            "内置 Zygisk",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (builtinSelected) scheme.onPrimary else scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    providerModules.take(2).forEach { prov ->
                        val provSelected = prov.zygiskRunning
                        val provShape = RoundedCornerShape(12.dp)
                        Box(
                            Modifier
                                .weight(1f)
                                .clip(provShape)
                                .background(if (provSelected) scheme.primary else scheme.surface)
                                .border(1.dp, if (provSelected) scheme.primary else scheme.outlineVariant, provShape)
                                .clickable(enabled = !zygisk.busy && !provSelected && prov.enabled && !prov.remove) {
                                    onSwitchProvider(prov.id, prov.name)
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                prov.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (provSelected) scheme.onPrimary else scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (zygisk.error != null) {
            Spacer(Modifier.height(8.dp))
            Text(zygisk.error, style = MaterialTheme.typography.bodySmall, color = status.error)
        }

        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            GhostButton(
                text = "重载 (Rearm)",
                icon = Icons.Rounded.Refresh,
                onClick = onRearm,
                enabled = !zygisk.busy && (zygisk.enabled || zygisk.monitorRunning),
                modifier = Modifier.weight(1f),
                height = 42.dp,
            )
            GhostButton(
                text = if (showDetails) "收起配置" else "配置与模块",
                icon = Icons.Rounded.Tune,
                onClick = { showDetails = !showDetails },
                modifier = Modifier.weight(1f),
                height = 42.dp,
            )
        }

        if (showDetails) {
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.55f)))
            Spacer(Modifier.height(12.dp))

            // ── NyaZygisk config.prop 配置项 ──
            Text("NyaZygisk 选项（config.prop）", style = MaterialTheme.typography.labelLarge, color = scheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("自定义 Linker (custom_linker)", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                    Text(
                        "使用内置 ELF 加载器绕过系统 linker solist，增强隐藏效果",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = zygisk.customLinkerEnabled,
                    onCheckedChange = { checked -> onSetConfig("custom_linker", if (checked) "1" else "0") },
                    enabled = !zygisk.busy,
                    colors = moduleSwitchColors(),
                )
            }
            Spacer(Modifier.height(6.dp))
            Text("PLT Hook 引擎 (plt_engine)", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                KsuModuleManager.PLT_ENGINES.forEach { engine ->
                    val selected = zygisk.pltEngine.equals(engine, ignoreCase = true)
                    val chipShape = RoundedCornerShape(12.dp)
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(chipShape)
                            .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
                            .border(1.dp, if (selected) scheme.primary else scheme.outlineVariant, chipShape)
                            .clickable(enabled = !zygisk.busy && !selected) {
                                onSetConfig("plt_engine", engine)
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            engine,
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = if (selected) scheme.onPrimary else scheme.onSurface,
                        )
                    }
                }
            }
            val extraConfigs = zygisk.config.filterKeys { it != "custom_linker" && it != "plt_engine" }
            if (extraConfigs.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                extraConfigs.forEach { (k, v) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        MonoText(k, size = 11.sp, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        MonoText(v.ifEmpty { "—" }, size = 11.sp, color = scheme.onSurface)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "修改配置后点击上方「重载 (Rearm)」或软重启即可生效。",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )

            // ── 已接入的 Zygisk 模块 ──
            Spacer(Modifier.height(12.dp))
            Text(
                "已服务的 Zygisk 模块（${zygisk.servedModules.size}）",
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            if (zygisk.servedModules.isEmpty()) {
                Text(
                    if (zygisk.enabled) "当前没有检测到由内置 Zygisk 加载的模块。" else "开启内置 Zygisk 后，这里会显示实际加载的 Zygisk 模块。",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    zygisk.servedModules.forEach { sm ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(scheme.surfaceContainerHigh.copy(alpha = 0.7f))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(if (sm.loaded) status.ok else status.warn),
                            )
                            Spacer(Modifier.width(9.dp))
                            Column(Modifier.weight(1f)) {
                                Text(sm.name, style = MaterialTheme.typography.labelLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val detail = buildString {
                                    append(sm.id)
                                    if (sm.abis.isNotEmpty()) append(" · ${sm.abis.joinToString("/")}")
                                    if (sm.processCount > 0) append(" · ${sm.processCount} 进程")
                                }
                                MonoText(detail, size = 10.5.sp)
                            }
                            Text(
                                when {
                                    sm.status.isNotBlank() -> sm.status
                                    sm.loaded -> "已加载"
                                    else -> "未加载"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (sm.loaded) status.ok else status.warn,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModuleCard(
    module: KsuModule,
    busy: Boolean,
    zygiskBusy: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onRunAction: () -> Unit,
    onOpenWebUi: () -> Unit,
    onSwitchToThisZygisk: () -> Unit,
    onRequestUninstall: () -> Unit,
    onUndoUninstall: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    var expanded by remember(module.id) { mutableStateOf(false) }

    val accent = when {
        module.remove -> status.error
        module.update -> status.info
        module.enabled -> scheme.primary
        else -> scheme.onSurfaceVariant
    }
    val shape = RoundedCornerShape(24.dp)

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surface)
            .border(
                1.dp,
                when {
                    module.remove -> status.error.copy(alpha = 0.45f)
                    module.enabled -> accent.copy(alpha = 0.36f)
                    else -> scheme.outlineVariant.copy(alpha = 0.7f)
                },
                shape,
            )
            .padding(15.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = if (module.enabled || module.remove || module.update) 0.15f else 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Extension, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = module.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (module.remove) scheme.onSurface.copy(alpha = 0.65f) else scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (module.metamodule) {
                        Spacer(Modifier.width(6.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(status.info.copy(alpha = 0.16f))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        ) {
                            Text("元模块", style = MaterialTheme.typography.labelSmall, color = status.info, fontSize = 10.sp)
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                val metaText = buildString {
                    if (module.version.isNotBlank()) append(module.version)
                    if (module.author.isNotBlank()) {
                        if (isNotEmpty()) append(" · ")
                        append(module.author)
                    }
                    if (isNotEmpty()) append(" · ")
                    append(module.id)
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp),
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = scheme.primary)
            } else {
                Switch(
                    checked = module.enabled,
                    onCheckedChange = onToggleEnabled,
                    enabled = !module.remove,
                    colors = moduleSwitchColors(),
                )
            }
        }

        if (module.remove || module.update || !module.enabled || module.zygiskProvider) {
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (module.remove) StatusPill("待卸载（重启/软重启后删除）", status.error, dot = false)
                if (module.update) StatusPill("待更新生效", status.info, dot = false)
                if (!module.enabled && !module.remove) StatusPill("已禁用", status.warn, dot = false)
                if (module.zygiskProvider && module.zygiskRunning) StatusPill("Zygisk 运行中", status.ok, dot = false)
                else if (module.zygiskProvider && module.suppressedByBuiltin) StatusPill("已被内置 Zygisk 接管", status.warn, dot = false)
                else if (module.zygiskProvider) StatusPill("Zygisk 提供者", status.info, dot = false)
            }
        }

        if (module.description.isNotBlank()) {
            Spacer(Modifier.height(9.dp))
            Text(
                text = module.description,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                maxLines = if (expanded) 20 else 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (module.hasWebUi && module.enabled && !module.remove) {
                ActionChipButton(
                    icon = Icons.Rounded.Language,
                    label = "WebUI",
                    tint = status.info,
                    enabled = !busy,
                    onClick = onOpenWebUi,
                )
            }
            if (module.hasActionScript && module.enabled && !module.remove) {
                ActionChipButton(
                    icon = Icons.Rounded.PlayArrow,
                    label = "运行脚本",
                    tint = status.ok,
                    enabled = !busy,
                    onClick = onRunAction,
                )
            }
            if (module.zygiskProvider && !module.zygiskRunning && module.enabled && !module.remove) {
                ActionChipButton(
                    icon = Icons.Rounded.SwapHoriz,
                    label = "切到此 Zygisk",
                    tint = status.info,
                    enabled = !busy && !zygiskBusy,
                    onClick = onSwitchToThisZygisk,
                )
            }
            Spacer(Modifier.weight(1f))
            if (module.remove) {
                ActionChipButton(
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    label = "撤销卸载",
                    tint = status.ok,
                    enabled = !busy,
                    onClick = onUndoUninstall,
                )
            } else {
                ActionChipButton(
                    icon = Icons.Rounded.DeleteOutline,
                    label = "卸载",
                    tint = status.error,
                    enabled = !busy,
                    onClick = onRequestUninstall,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModuleOpSheet(
    op: ModuleOpSession,
    softRebooting: Boolean,
    onDismiss: () -> Unit,
    onRequestSoftReboot: () -> Unit,
) {
    val isRunning by rememberUpdatedState(op.running)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isRunning || target != SheetValue.Hidden },
    )
    val listState = rememberLazyListState()
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(op.lines.size) {
        if (op.lines.isNotEmpty()) {
            runCatching { listState.scrollToItem(op.lines.lastIndex) }
        }
    }

    val accent = when {
        op.running -> status.info
        op.success == true -> status.ok
        else -> status.error
    }

    ModalBottomSheet(
        onDismissRequest = { if (!op.running) onDismiss() },
        sheetState = sheetState,
        containerColor = scheme.surfaceContainerHigh,
        dragHandle = { BottomSheetDefaults.DragHandle(color = scheme.outline) },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 26.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        op.running -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = accent)
                        op.success == true -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                        else -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(op.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                    if (op.subtitle.isNotBlank()) {
                        Text(op.subtitle, style = MaterialTheme.typography.labelMedium, color = accent)
                    }
                }
                if (op.lines.isNotEmpty()) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(scheme.surface)
                            .clickable {
                                val text = op.lines.joinToString("\n")
                                scope.launch {
                                    runCatching {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("KSU Module Output", text)))
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "复制输出", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 180.dp, max = 340.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF06100C))
                    .border(1.dp, Color(0xFF163024), RoundedCornerShape(18.dp))
                    .padding(12.dp),
            ) {
                if (op.lines.isEmpty()) {
                    MonoText("// 等待输出…", color = Color(0xFF6F8479), size = 11.5.sp)
                } else {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
                        items(op.lines.size) { index ->
                            val line = op.lines[index]
                            val color = when {
                                line.startsWith("!") || line.contains("error", true) || line.contains("failed", true) -> status.error
                                line.startsWith("-") || line.startsWith("*") || line.startsWith("✓") -> Mint
                                else -> Color(0xFFDCE8E1)
                            }
                            Text(
                                text = line,
                                color = color,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 17.sp,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                PillButton(
                    text = if (op.running) "执行中…" else "关闭",
                    onClick = onDismiss,
                    enabled = !op.running,
                    modifier = Modifier.weight(1f),
                    container = scheme.surfaceContainerHighest,
                    contentColor = scheme.onSurface,
                    height = 48.dp,
                )
                if (!op.running && op.success == true && op.offerSoftReboot) {
                    PillButton(
                        text = if (softRebooting) "软重启中…" else "软重启生效",
                        icon = Icons.Rounded.RestartAlt,
                        onClick = onRequestSoftReboot,
                        enabled = !softRebooting,
                        modifier = Modifier.weight(1.35f),
                        container = scheme.primary,
                        contentColor = scheme.onPrimary,
                        height = 48.dp,
                    )
                }
            }
        }
    }
}

@Composable
fun ModulesScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onCheckRoot: () -> Unit,
    onGoHome: () -> Unit,
    onPickInstallZip: () -> Unit,
    onToggleEnabled: (KsuModule, Boolean) -> Unit,
    onUninstall: (KsuModule) -> Unit,
    onUndoUninstall: (KsuModule) -> Unit,
    onRunAction: (KsuModule) -> Unit,
    onOpenWebUi: (KsuModule) -> Unit,
    onToggleBuiltinZygisk: (Boolean) -> Unit,
    onRearmZygisk: () -> Unit,
    onSwitchZygiskProvider: (String, String) -> Unit,
    onSetZygiskConfig: (String, String) -> Unit,
    onDismissOp: () -> Unit,
    onSoftReboot: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val root = state.root
    val modState = state.modules

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var pendingUninstall by remember { mutableStateOf<KsuModule?>(null) }
    var confirmSoftReboot by remember { mutableStateOf(false) }

    LaunchedEffect(root.available) {
        if (root.available) {
            onRefresh()
        }
    }

    val enabledCount = remember(modState.modules) { modState.modules.count { it.enabled && !it.remove } }
    val disabledCount = remember(modState.modules) { modState.modules.count { !it.enabled && !it.remove } }
    val pendingCount = remember(modState.modules) { modState.modules.count { it.remove || it.update } }
    val providerModules = remember(modState.modules) { modState.modules.filter { it.zygiskProvider } }
    val showReloadBanner = modState.needsReload || pendingCount > 0

    val filtered = remember(query, filter, modState.modules) {
        val q = query.trim().lowercase()
        modState.modules.filter { m ->
            val matchText = q.isEmpty() ||
                m.name.lowercase().contains(q) ||
                m.id.lowercase().contains(q) ||
                m.author.lowercase().contains(q) ||
                m.description.lowercase().contains(q)
            val matchFilter = when (filter) {
                1 -> m.enabled && !m.remove
                2 -> !m.enabled && !m.remove
                3 -> m.remove || m.update
                else -> true
            }
            matchText && matchFilter
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("模块管理", style = MaterialTheme.typography.headlineMedium, color = scheme.onBackground)
                    Text("KernelSU 模块安装、启停、脚本与 WebUI", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                if (root.available) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(scheme.primary.copy(alpha = 0.14f))
                            .clickable(enabled = !modState.loading) { onRefresh() },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (modState.loading) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "刷新模块列表", tint = scheme.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        if (!root.available) {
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
            } else {
                item {
                    DwCard(contentPadding = PaddingValues(20.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(48.dp).clip(RoundedCornerShape(16.dp)).background(scheme.surfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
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
                            "KernelSU 模块管理需要通过 Root 调用 /data/adb/ksud 读取与管理模块。请先回首页点「一键提权」，成功后再回到这里管理模块。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        PillButton("回首页一键提权", onGoHome, Modifier.fillMaxWidth(), icon = Icons.Rounded.Bolt)
                        Spacer(Modifier.height(8.dp))
                        GhostButton(
                            text = if (root.checking) "正在检测 Root…" else "重新检测 Root 状态",
                            onClick = onCheckRoot,
                            modifier = Modifier.fillMaxWidth(),
                            icon = Icons.Rounded.Refresh,
                            enabled = !root.checking,
                        )
                    }
                }
            }
            return@LazyColumn
        }

        if (modState.loaded && modState.ksudPath == null) {
            item {
                DwCard(contentPadding = PaddingValues(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(46.dp).clip(RoundedCornerShape(16.dp)).background(status.warn.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = status.warn, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("未检测到 ksud", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                            Text("未在 /data/adb/ksud 找到 KernelSU 守护程序", style = MaterialTheme.typography.bodySmall, color = status.warn)
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        modState.error ?: "请确认设备已完成 DirtyWrap 的 KernelSU late-load 提权流程。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(14.dp))
                    PillButton("重新检测 ksud", onRefresh, Modifier.fillMaxWidth(), icon = Icons.Rounded.Refresh, enabled = !modState.loading)
                }
            }
            return@LazyColumn
        }

        // ── 概览与安装卡片 ──────────────────────────────
        item {
            DwCard(contentPadding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(scheme.primary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Extension, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("KernelSU 模块", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        MonoText(modState.ksudPath ?: "/data/adb/ksud", size = 11.sp)
                    }
                    StatusPill("已就绪", status.ok)
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ModStatChip(Icons.Rounded.CheckCircle, scheme.primary, enabledCount, "已启用", Modifier.weight(1f))
                    ModStatChip(Icons.Rounded.Extension, status.warn, disabledCount, "已禁用", Modifier.weight(1f))
                    ModStatChip(Icons.Rounded.RestartAlt, status.info, modState.modules.size, "已安装", Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    PillButton(
                        text = "安装模块 (.zip)",
                        icon = Icons.Rounded.Add,
                        onClick = onPickInstallZip,
                        enabled = !modState.op.running && !modState.softRebooting,
                        modifier = Modifier.weight(1.35f),
                        height = 48.dp,
                    )
                    GhostButton(
                        text = if (modState.softRebooting) "软重启中…" else "软重启",
                        icon = Icons.Rounded.RestartAlt,
                        onClick = { confirmSoftReboot = true },
                        enabled = !modState.op.running && !modState.softRebooting && modState.ksudPath != null,
                        modifier = Modifier.weight(0.95f),
                        tint = if (showReloadBanner) status.warn else scheme.onSurface,
                        height = 48.dp,
                    )
                }
            }
        }

        if (showReloadBanner) {
            item {
                DwCard(
                    contentPadding = PaddingValues(14.dp),
                    container = status.warn.copy(alpha = 0.10f),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = status.warn, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text("模块变更待生效", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                "新安装、启停或标记卸载的模块需要重载后生效。DirtyWrap 为临时 Root：点击「软重启」可重启用户空间以加载模块并保留临时 Root；完整重启手机会清除临时 Root。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        if (modState.zygisk.supported) {
            item { SectionLabel("内置 Zygisk", trailing = if (modState.zygisk.fullyActive) "已激活" else "NyaZygisk") }
            item {
                BuiltinZygiskCard(
                    zygisk = modState.zygisk,
                    providerModules = providerModules,
                    onToggleEnabled = onToggleBuiltinZygisk,
                    onRearm = onRearmZygisk,
                    onSwitchProvider = onSwitchZygiskProvider,
                    onSetConfig = onSetZygiskConfig,
                )
            }
        }

        item { SectionLabel("已安装模块", trailing = "${filtered.size} / ${modState.modules.size}") }

        // ── 搜索栏 ──
        item {
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(scheme.surface)
                    .border(1.dp, scheme.outlineVariant.copy(alpha = 0.7f), shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text("搜索模块名称、ID 或作者", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant.copy(alpha = 0.65f))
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

        // ── 筛选标签 ──
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ModFilterPill("全部", modState.modules.size, filter == 0) { filter = 0 }
                ModFilterPill("已启用", enabledCount, filter == 1) { filter = 1 }
                ModFilterPill("已禁用", disabledCount, filter == 2) { filter = 2 }
                if (pendingCount > 0) {
                    ModFilterPill("待变更", pendingCount, filter == 3) { filter = 3 }
                }
            }
        }

        modState.error?.let { err ->
            item {
                DwCard(contentPadding = PaddingValues(14.dp), container = scheme.errorContainer.copy(alpha = 0.35f)) {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = status.error, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(err, style = MaterialTheme.typography.bodySmall, color = status.error)
                    }
                }
            }
        }

        if (modState.loading && modState.modules.isEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 28.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.5.dp, color = scheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text("正在读取模块列表…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
        } else if (filtered.isEmpty()) {
            item {
                DwCard(contentPadding = PaddingValues(24.dp)) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Extension, contentDescription = null, tint = scheme.onSurfaceVariant.copy(alpha = 0.65f), modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            when {
                                query.isNotEmpty() -> "没有匹配「$query」的模块"
                                modState.modules.isEmpty() -> "尚未安装任何 KernelSU 模块"
                                else -> "当前筛选条件下没有模块"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                        )
                        if (modState.modules.isEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "点击上方「安装模块 (.zip)」可从本地刷入 KernelSU / Magisk 模块包。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { mod ->
                ModuleCard(
                    module = mod,
                    busy = mod.id in modState.busyIds,
                    zygiskBusy = modState.zygisk.busy,
                    onToggleEnabled = { checked -> onToggleEnabled(mod, checked) },
                    onRunAction = { onRunAction(mod) },
                    onOpenWebUi = { onOpenWebUi(mod) },
                    onSwitchToThisZygisk = { onSwitchZygiskProvider(mod.id, mod.name) },
                    onRequestUninstall = { pendingUninstall = mod },
                    onUndoUninstall = { onUndoUninstall(mod) },
                )
            }
        }

        item {
            DwCard(contentPadding = PaddingValues(14.dp), container = scheme.errorContainer.copy(alpha = 0.28f)) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = status.warn, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "请勿安装来源不明或会修改 SELinux 策略、系统/vendor 分区的模块。异常时可直接重启手机，本次开机的临时 Root 会自动失效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    // ── 安装 / Action 实时输出弹层 ──
    if (modState.op.visible) {
        ModuleOpSheet(
            op = modState.op,
            softRebooting = modState.softRebooting,
            onDismiss = onDismissOp,
            onRequestSoftReboot = {
                onDismissOp()
                confirmSoftReboot = true
            },
        )
    }

    // ── 确认卸载弹窗 ──
    pendingUninstall?.let { mod ->
        AlertDialog(
            onDismissRequest = { pendingUninstall = null },
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("卸载模块「${mod.name}」？", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "将调用 ksud 标记该模块为待卸载（ID: ${mod.id}），在下次软重启或重启后彻底删除。生效前你仍可点击「撤销卸载」。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUninstall = null
                        onUninstall(mod)
                    },
                ) {
                    Text("确认卸载", color = status.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstall = null }) {
                    Text("取消", color = scheme.onSurfaceVariant)
                }
            },
        )
    }

    // ── 确认软重启弹窗 ──
    if (confirmSoftReboot) {
        AlertDialog(
            onDismissRequest = { confirmSoftReboot = false },
            containerColor = scheme.surfaceContainerHigh,
            title = { Text("执行软重启（Soft Reboot）？", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "软重启会调用 ksud soft-reboot 重新启动 Android 用户空间并重新挂载/加载 KernelSU 模块，同时尽量保留本次开机的临时 Root；正在运行的前台应用会被关闭，请先保存重要数据。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSoftReboot = false
                        onSoftReboot()
                    },
                ) {
                    Text("确认软重启", color = status.warn, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSoftReboot = false }) {
                    Text("取消", color = scheme.onSurfaceVariant)
                }
            },
        )
    }
}
