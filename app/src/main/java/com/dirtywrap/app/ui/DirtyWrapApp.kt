package com.dirtywrap.app.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dirtywrap.app.core.AcquireEngine
import com.dirtywrap.app.core.ExploitAction
import com.dirtywrap.app.core.RestoreDialogState
import com.dirtywrap.app.core.RootInspector
import com.dirtywrap.app.core.SessionPhase
import com.dirtywrap.app.ui.components.AppBackdrop
import com.dirtywrap.app.ui.components.PillButton
import com.dirtywrap.app.ui.screens.ConsoleScreen
import com.dirtywrap.app.ui.screens.DashboardScreen
import com.dirtywrap.app.ui.screens.DeviceScreen
import com.dirtywrap.app.ui.screens.ModulesScreen
import com.dirtywrap.app.ui.screens.RootManagerScreen
import com.dirtywrap.app.ui.screens.SettingsScreen
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.vm.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private enum class DwTab(val label: String, val icon: ImageVector) {
    HOME("首页", Icons.Rounded.Home),
    DEVICE("设备", Icons.Rounded.Smartphone),
    MANAGE("管理", Icons.Rounded.Security),
    MODULES("模块", Icons.Rounded.Extension),
    CONSOLE("控制台", Icons.Rounded.Terminal),
    SETTINGS("设置", Icons.Rounded.Settings),
}

private fun formatByteSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun FloatingNavBar(current: DwTab, onSelect: (DwTab) -> Unit) {
    Row(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp)
            .padding(bottom = 14.dp)
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.97f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f), CircleShape)
            .padding(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        DwTab.entries.forEach { tab ->
            val selected = tab == current
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
                    .clickable { onSelect(tab) }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    tab.icon,
                    contentDescription = tab.label,
                    tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    tab.label,
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConfirmFullSheet(
    hasRootBefore: Boolean,
    serviceIsRoot: Boolean,
    rootAvailable: Boolean,
    engine: AcquireEngine,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val status = LocalStatusColors.current
    // 运行通道本身已是 root 且选了 KernelSU Preload 时，引擎会在准备阶段直接拒绝（避免无意义地触发内核利用），
    // 这里直接禁用「开始提权」，避免用户点了才报错。
    val ksupBlockedByRoot = serviceIsRoot && engine == AcquireEngine.KSUPRELOAD
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(status.ok.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Bolt, contentDescription = null, tint = status.ok, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("一键获取 Root 权限", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        if (engine == AcquireEngine.BUILTIN) "自动选择可用方案 · 无需手动操作" else "当前引擎：${engine.label}",
                        style = MaterialTheme.typography.labelMedium,
                        color = status.ok,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (engine == AcquireEngine.BUILTIN) {
                    SheetBullet("尝试", "自动使用标准方案，为本机建立提权所需的环境。")
                    SheetBullet("兼容", "如果标准方案在本机不适用，会自动切换到备用方案继续，全程不需要你手动处理。")
                    SheetBullet("完成", "自动加载内核模块、确认 Root 权限，并打开 Root 命令行。提权只在本次开机有效，重启后自动恢复。")
                } else {
                    SheetBullet(
                        "引擎",
                        if (engine == AcquireEngine.KSUPRELOAD)
                            "使用「${engine.label}」引擎：按本机 ro.build.fingerprint 精确匹配随包预编译的目标库（仅内置已知指纹的机型，不按设备代号盲跑），经 Shell 通道暂存后以 LD_PRELOAD 触发 KernelSU late-load；同一开机仅可尝试一次，失败后需重启手机再试。"
                        else
                            "使用「${engine.label}」引擎：按本机内核挑选随包内置的配置档与二进制，经 Shell 通道暂存后运行。",
                    )
                    SheetBullet("注意", "该引擎不会自动切换到其他方案；失败时请查看日志，或回到控制台切换引擎 / 改回 DirtyWrap 内置重试。")
                    SheetBullet("完成", "成功后自动确认 Root 权限，并打开 Root 命令行。提权只在本次开机有效，重启后自动恢复。")
                }
            }
            if (hasRootBefore) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = status.info, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("检测到你可能已经提权过：直接打开 Root shell 即可；如果之前失败或环境有残留，建议先重启手机再试。", style = MaterialTheme.typography.bodySmall, color = status.info)
                }
            }
            if (serviceIsRoot) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = status.info, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when (engine) {
                            AcquireEngine.BUILTIN ->
                                "运行通道已经是 Root 身份：会自动跳过第一步，直接完成剩余提权，然后为你打开 Root shell。"
                            AcquireEngine.LSPRIVILEGE ->
                                "运行通道已经是 Root 身份：LSPrivilege 检测到当前已是 uid 0 时会跳过利用并直接退出（exit 2）；若系统尚未加载 KernelSU / su，请先改用 DirtyWrap 内置或其它引擎。"
                            AcquireEngine.KSUPRELOAD ->
                                if (rootAvailable)
                                    "运行通道已经是 Root 身份：KernelSU Preload 只在非 Root 的 Shell 通道（uid 2000）下触发内核利用，检测到 Shell 已是 uid 0 会直接拒绝启动，以免造成无意义的内核风险；请直接使用现有 Root shell，或改用 DirtyWrap 内置等引擎。"
                                else
                                    "运行通道已经是 Root 身份：KernelSU Preload 只在非 Root 的 Shell 通道（uid 2000）下触发内核利用，检测到 Shell 已是 uid 0 会直接拒绝启动，以免造成无意义的内核风险；当前未检测到可用的 Root shell，请关闭本弹层后改用 DirtyWrap 内置或其它引擎。"
                            else ->
                                "运行通道已经是 Root 身份：将直接使用「${engine.label}」引擎执行提权，然后为你打开 Root shell。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = status.info,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(
                "提权会临时修改系统运行状态，存在崩溃、数据丢失或无法开机的风险。请仅在自有/授权设备上使用；不要修改 SELinux、系统/vendor/boot 分区或原厂文件；保持解锁和电量充足、提前备份，提权过程中不要中途退出。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                PillButton(
                    text = "取消",
                    onClick = {
                        scope.launch {
                            runCatching { sheetState.hide() }
                            onDismiss()
                        }
                    },
                    modifier = Modifier.weight(1f),
                    container = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    height = 52.dp,
                )
                PillButton(
                    text = if (ksupBlockedByRoot) "请切换其他引擎" else "开始提权",
                    icon = Icons.Rounded.Bolt,
                    onClick = {
                        scope.launch {
                            runCatching { sheetState.hide() }
                            onConfirm()
                        }
                    },
                    modifier = Modifier.weight(1.4f),
                    enabled = !ksupBlockedByRoot,
                    container = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    height = 52.dp,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RestoreSheet(
    check: RestoreDialogState,
    rootSummary: String,
    runtimeBytes: Long,
    deploymentError: String?,
    rootSessionActive: Boolean,
    canRunRestore: Boolean,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onRunRestore: () -> Unit,
    onReboot: () -> Unit,
) {
    val isRebooting by rememberUpdatedState(check.rebooting)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target -> !isRebooting || target != SheetValue.Hidden },
    )
    val scope = rememberCoroutineScope()
    val status = LocalStatusColors.current
    val scheme = MaterialTheme.colorScheme
    // 固定弹层内容高度：detect 完成时只替换内容、不改变弹层高度，避免 ModalBottomSheet 再次展开造成“弹两下”。
    val sheetHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.72f).coerceIn(440.dp, 520.dp)
    // 重启是高风险且不可撤销的操作：点任何「重启」按钮后先进入二次确认页，确认后才真正请求重启。
    var confirmReboot by remember { mutableStateOf(false) }
    val confirmingReboot = confirmReboot && !check.preparing && !check.rebooting && !check.uncertain

    fun hideThen(action: () -> Unit) {
        scope.launch {
            runCatching { sheetState.hide() }
            action()
        }
    }

    val accent = when {
        check.preparing -> status.info
        check.uncertain -> status.warn
        check.rebootNeeded -> status.warn
        check.uhidParked -> status.warn
        check.ksupAttempted -> status.warn
        check.stage0Orphan -> status.warn
        check.runtimePresent -> status.info
        else -> status.ok
    }
    val subtitle = when {
        check.preparing -> "正在检测 Root 权限与临时文件，请稍候"
        check.uncertain -> "检测未完成，暂时无法判断是否需要重启"
        check.rebootNeeded -> "检测到 Root 权限仍然有效"
        check.uhidParked -> "检测到 UHIDRoot PARKED 护栏标记"
        check.ksupAttempted -> "检测到 KernelSU Preload 本次开机尝试记录"
        check.stage0Orphan -> "检测到标准方案通道残留，但缺少有效快照"
        check.runtimePresent -> "检测到标准方案的 iptables 快照残留"
        else -> "未检测到 Root 或残留状态"
    }

    ModalBottomSheet(
        onDismissRequest = { if (!check.rebooting) onDismiss() },
        sheetState = sheetState,
        containerColor = scheme.surfaceContainerHigh,
        dragHandle = { BottomSheetDefaults.DragHandle(color = scheme.outline) },
    ) {
        Box(Modifier.fillMaxWidth().height(sheetHeight)) {
        if (confirmingReboot) {
            RebootConfirmContent(
                check = check,
                rootSummary = rootSummary,
                rootSessionActive = rootSessionActive,
                onBack = { confirmReboot = false },
                onConfirm = {
                    confirmReboot = false
                    onReboot()
                },
            )
        } else Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp)
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        check.preparing -> CircularProgressIndicator(
                            modifier = Modifier.size(22.dp),
                            color = accent,
                            strokeWidth = 2.dp,
                        )
                        check.rebootNeeded || check.uhidParked || check.ksupAttempted || check.stage0Orphan -> Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
                        check.uncertain -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
                        check.runtimePresent -> Icon(Icons.Rounded.Restore, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
                        else -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = accent, modifier = Modifier.size(24.dp))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("恢复系统状态", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                    Text(subtitle, style = MaterialTheme.typography.labelMedium, color = accent)
                }
            }
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(scheme.surface)
                    .border(1.dp, scheme.outlineVariant, RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    check.preparing -> {
                        Text("正在检查系统状态…", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "正在重新实测 Root 权限，并检查标准方案留下的临时通道、iptables 快照等文件。检测完成后这里会显示是否可以恢复、是否需要重启。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    check.uncertain -> {
                        Text("暂时无法确认系统状态", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "可能原因：Shell 通道断开、检测超时，或读取运行目录失败。为避免误操作，本次不提供恢复或重启按钮；请确认通道正常后重新检测。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        if (!deploymentError.isNullOrBlank()) {
                            Text("检测信息：${deploymentError.take(160)}", style = MaterialTheme.typography.bodySmall, color = status.warn)
                        }
                    }
                    check.rebootNeeded -> {
                        Text("需要重启手机才能完全恢复", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "Root 是在本次开机时加载到内核内存中的，重启前无法彻底卸载。restore 只能关闭标准方案建立的临时通道并还原 iptables 快照，不能清除 Root / su，也不能把 SELinux 恢复为 Enforcing。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        if (rootSummary.isNotBlank()) {
                            Text("当前 Root：$rootSummary", style = MaterialTheme.typography.bodySmall, color = status.warn)
                        }
                        Text(
                            "点击「恢复并重启手机」后会再请你确认一次；确认后手机会立即重启，未保存的内容可能丢失。重启后 Root 与 su 失效，系统恢复到本次开机前的状态；需要时可以重新提权。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    check.uhidParked -> {
                        Text("建议重启手机以恢复系统状态", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "当前没有检测到 Root，但检测到 UHIDRoot 在本次开机写下了 PARKED 护栏标记（说明已运行过或中途停止，可能仍有驻留状态）。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            if (check.canAutoReboot) {
                                "同一次开机内再次运行 UHIDRoot 会被护栏拒绝。重启手机后系统会恢复原状，护栏标记也会自动失效。"
                            } else {
                                "同一次开机内再次运行 UHIDRoot 会被护栏拒绝。当前未连接 Shell 通道且无 Root，无法自动重启；请长按电源键手动重启手机，重启后护栏标记会自动失效。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                        if (check.ksupAttempted) {
                            Text(
                                "另外，检测到本次开机曾尝试运行 KernelSU Preload；该引擎在同一次开机内同样禁止再次触发，重启后一并清除。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                    check.ksupAttempted -> {
                        Text("建议重启手机以恢复内核状态", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "当前没有检测到 Root，但检测到本应用在本次开机曾尝试触发 KernelSU Preload（CVE-2026-43499）。该引擎说明指出：一次失败尝试可能在内核状态中留下驻留对象/污染，同一次开机内再次触发可能引发内核崩溃。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            if (check.canAutoReboot) {
                                "为避免误操作，本次不提供 restore；同一次开机内该引擎同样禁止再次触发。请重启手机后再试，重启后尝试记录会自动清除。"
                            } else {
                                "为避免误操作，本次不提供 restore；同一次开机内该引擎同样禁止再次触发。当前未连接 Shell 通道且无 Root，无法自动重启；请长按电源键手动重启手机，重启后尝试记录会自动清除。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    check.stage0Orphan -> {
                        Text("建议重启手机以彻底恢复", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "当前没有检测到 Root，但检测到标准方案的本地监听或认证文件仍在，且缺少完整的 iptables 恢复快照，无法通过 restore 自动还原。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            "重启手机会自动重置内存中的页缓存补丁并结束残留通道，恢复到本次开机前的状态。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    check.runtimePresent -> {
                        Text("可以直接恢复，无需重启", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "当前没有检测到 Root，但标准方案的 iptables 恢复快照与认证文件仍然存在（约 ${formatByteSize(runtimeBytes)}）。可以先执行 restore 关闭临时通道并还原 iptables 快照，正常情况下不需要重启手机。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            "如果 restore 提示没有有效快照或执行失败，直接重启手机即可彻底恢复。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    else -> {
                        Text("系统已是干净状态", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                        Text(
                            "当前没有检测到 Root 权限，也没有标准方案留下的临时通道或 iptables 快照残留。系统不需要 restore，也不必为了恢复而重启。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                        )
                        Text(
                            "如果手机有其他异常，仍然可以重启；重启不会改变这里的检测结果。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            when {
                check.preparing -> {
                    PillButton(
                        text = "取消",
                        onClick = { hideThen(onDismiss) },
                        modifier = Modifier.fillMaxWidth(),
                        container = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurface,
                        height = 52.dp,
                    )
                }
                check.rebooting -> {
                    PillButton(
                        text = "正在请求重启…",
                        icon = Icons.Rounded.RestartAlt,
                        onClick = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                        container = scheme.primary,
                        contentColor = scheme.onPrimary,
                        height = 52.dp,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "已发出重启请求，手机会在几秒内重启；如果长时间没有反应，请长按电源键手动重启。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                check.uncertain -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        PillButton(
                            text = "取消",
                            onClick = { hideThen(onDismiss) },
                            modifier = Modifier.weight(1f),
                            container = scheme.surfaceContainerHighest,
                            contentColor = scheme.onSurface,
                            height = 52.dp,
                        )
                        PillButton(
                            text = "重新检测",
                            icon = Icons.Rounded.Restore,
                            onClick = onRetry,
                            modifier = Modifier.weight(1.4f),
                            container = scheme.primary,
                            contentColor = scheme.onPrimary,
                            height = 52.dp,
                        )
                    }
                }
                check.rebootNeeded -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        PillButton(
                            text = "取消",
                            onClick = { hideThen(onDismiss) },
                            modifier = Modifier.weight(1f),
                            container = scheme.surfaceContainerHighest,
                            contentColor = scheme.onSurface,
                            height = 52.dp,
                        )
                        PillButton(
                            text = "恢复并重启手机",
                            icon = Icons.Rounded.RestartAlt,
                            onClick = { confirmReboot = true },
                            modifier = Modifier.weight(1.5f),
                            container = scheme.primary,
                            contentColor = scheme.onPrimary,
                            height = 52.dp,
                        )
                    }
                    if (canRunRestore && check.runtimePresent) {
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = { hideThen(onRunRestore) }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                "仅执行 restore，不重启（Root 仍有效）",
                                style = MaterialTheme.typography.labelLarge,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    } else if (!canRunRestore) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Shizuku / Shevery 未连接：可直接重启手机彻底恢复，无需先执行 restore。",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
                (check.uhidParked || check.ksupAttempted) && !check.canAutoReboot -> {
                    PillButton(
                        text = "知道了（请手动重启）",
                        onClick = { hideThen(onDismiss) },
                        modifier = Modifier.fillMaxWidth(),
                        container = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurface,
                        height = 52.dp,
                    )
                }
                check.uhidParked || check.ksupAttempted || check.stage0Orphan -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        PillButton(
                            text = "取消",
                            onClick = { hideThen(onDismiss) },
                            modifier = Modifier.weight(1f),
                            container = scheme.surfaceContainerHighest,
                            contentColor = scheme.onSurface,
                            height = 52.dp,
                        )
                        PillButton(
                            text = "重启手机恢复",
                            icon = Icons.Rounded.RestartAlt,
                            onClick = { confirmReboot = true },
                            modifier = Modifier.weight(1.5f),
                            container = scheme.primary,
                            contentColor = scheme.onPrimary,
                            height = 52.dp,
                        )
                    }
                }
                check.runtimePresent -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        PillButton(
                            text = "取消",
                            onClick = { hideThen(onDismiss) },
                            modifier = Modifier.weight(1f),
                            container = scheme.surfaceContainerHighest,
                            contentColor = scheme.onSurface,
                            height = 52.dp,
                        )
                        PillButton(
                            text = "执行 restore",
                            icon = Icons.Rounded.Restore,
                            onClick = { hideThen(onRunRestore) },
                            modifier = Modifier.weight(1.4f),
                            container = scheme.primary,
                            contentColor = scheme.onPrimary,
                            height = 52.dp,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { confirmReboot = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "或直接重启手机",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
                else -> {
                    PillButton(
                        text = "知道了",
                        onClick = { hideThen(onDismiss) },
                        modifier = Modifier.fillMaxWidth(),
                        container = scheme.surfaceContainerHighest,
                        contentColor = scheme.onSurface,
                        height = 52.dp,
                    )
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = { confirmReboot = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "仍要重启手机",
                            style = MaterialTheme.typography.labelLarge,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        }
    }
}

/**
 * 重启前的二次确认页（复用「恢复系统状态」弹层，不再叠加新的窗口）。
 * 只有在这一页点击「确认重启」才会真正调用 vm.rebootDeviceFromSheet()。
 */
@Composable
private fun RebootConfirmContent(
    check: RestoreDialogState,
    rootSummary: String,
    rootSessionActive: Boolean,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val accent = status.error
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp)
            .padding(bottom = 28.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.3f), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.RestartAlt, contentDescription = null, tint = accent, modifier = Modifier.size(25.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("确认重启手机？", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(2.dp))
                Text("这是重启前的最后一步确认", style = MaterialTheme.typography.labelMedium, color = accent)
            }
        }
        Spacer(Modifier.height(16.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(scheme.surface)
                .border(1.dp, scheme.outlineVariant, RoundedCornerShape(22.dp))
                .padding(16.dp),
        ) {
            Text("重启会立即生效，且无法撤销", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
            Spacer(Modifier.height(6.dp))
            Text(
                "确认后手机会立刻重启，不会再有下一次确认。",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerHighest.copy(alpha = 0.55f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RebootNote(Icons.Rounded.WarningAmber, status.warn, "可能丢失", "未保存的编辑内容、下载或正在进行的操作会被立即中断。")
                RebootNote(
                    Icons.Rounded.Terminal,
                    status.info,
                    "会话关闭",
                    if (rootSessionActive) "当前打开的 Root shell 会随重启一起断开。" else "所有正在进行的会话都会被结束。",
                )
                RebootNote(Icons.Rounded.Shield, status.ok, "恢复原状", "本次开机内获取的 Root 与 su 会失效，重启后需要重新提权。")
            }
            if (check.rebootNeeded && rootSummary.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text("当前 Root：$rootSummary", style = MaterialTheme.typography.bodySmall, color = status.warn)
            }
            if (check.uhidParked) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "重启后本次开机的 UHIDRoot PARKED 护栏与驻留状态会一并清除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (check.ksupAttempted) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "重启后会清除本次开机的 KernelSU Preload 尝试记录，并重置内核内存中的残留污染状态。",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (check.runtimePresent) {
                Spacer(Modifier.height(6.dp))
                Text(
                    "标准方案留下的临时通道与 iptables 快照无需单独 restore：重启会一并清除。",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            PillButton(
                text = "先不重启",
                onClick = onBack,
                modifier = Modifier.weight(1f),
                container = scheme.surfaceContainerHighest,
                contentColor = scheme.onSurface,
                height = 52.dp,
            )
            PillButton(
                text = "确认重启",
                icon = Icons.Rounded.RestartAlt,
                onClick = onConfirm,
                modifier = Modifier.weight(1.45f),
                container = scheme.error,
                contentColor = scheme.onError,
                height = 52.dp,
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "点「先不重启」会回到上一页，不会重启手机。",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RebootNote(icon: ImageVector, tint: Color, title: String, body: String) {
    Row(verticalAlignment = Alignment.Top) {
        Box(
            Modifier
                .padding(top = 1.dp)
                .size(26.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(tint.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(1.dp))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SheetBullet(title: String, body: String) {
    val status = LocalStatusColors.current
    Row {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = status.ok,
            modifier = Modifier.width(42.dp),
        )
        Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
    }
}

@Composable
fun DirtyWrapApp(vm: MainViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable {
        val saved = vm.initialTabName()
        val restored = when (saved) {
            "MORE" -> DwTab.SETTINGS
            else -> DwTab.entries.firstOrNull { it.name == saved } ?: DwTab.HOME
        }
        mutableStateOf(restored)
    }
    var showConfirm by remember { mutableStateOf(false) }
    var awaitingInstallPermApk by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    val pickModuleZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            vm.installModuleFromUri(uri)
        }
    }

    fun startSystemApkInstaller(apkPath: String) {
        val file = File(apkPath)
        if (!file.isFile) {
            scope.launch { snackbarHostState.showSnackbar("安装包不存在，请重新下载", duration = SnackbarDuration.Short) }
            return
        }
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
        if (uri == null) {
            scope.launch { snackbarHostState.showSnackbar("无法生成安装包 URI", duration = SnackbarDuration.Short) }
            return
        }
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(installIntent) }
            .onFailure {
                scope.launch { snackbarHostState.showSnackbar("无法拉起系统安装器：${it.message ?: "未知错误"}", duration = SnackbarDuration.Short) }
            }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        val pending = awaitingInstallPermApk
        awaitingInstallPermApk = null
        if (pending != null) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()) {
                startSystemApkInstaller(pending)
            } else {
                scope.launch { snackbarHostState.showSnackbar("未授予安装未知应用权限，请在设置中允许后再点安装", duration = SnackbarDuration.Short) }
            }
        }
    }

    fun requestSystemInstall(apkPath: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            awaitingInstallPermApk = apkPath
            scope.launch {
                snackbarHostState.showSnackbar("请先允许「安装未知应用」，返回后自动继续安装", duration = SnackbarDuration.Short)
            }
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            )
            runCatching { unknownSourcesLauncher.launch(permIntent) }
                .onFailure {
                    awaitingInstallPermApk = null
                    startSystemApkInstaller(apkPath)
                }
        } else {
            startSystemApkInstaller(apkPath)
        }
    }

    LaunchedEffect(state.pendingSystemInstallApk) {
        val path = state.pendingSystemInstallApk
        if (path != null) {
            vm.consumePendingSystemInstall()
            requestSystemInstall(path)
        }
    }

    LaunchedEffect(state.toast) {
        val msg = state.toast
        if (msg != null) {
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
            vm.consumeToast(msg)
        }
    }

    LaunchedEffect(state.session.startedAt) {
        if (state.session.startedAt > 0L && state.session.busy) {
            tab = DwTab.CONSOLE
        }
    }

    LaunchedEffect(tab) { vm.saveTab(tab.name) }

    fun copyLogs() {
        val full = vm.logsAsText()
        val maxCopyChars = 200_000
        val truncated = full.length > maxCopyChars
        val text = if (truncated) full.takeLast(maxCopyChars) else full
        scope.launch {
            val ok = runCatching {
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("DirtyWrap Logs", text)))
            }.isSuccess
            val msg = when {
                !ok -> "复制失败，日志过长请改用分享导出"
                truncated -> "日志较长，已复制最近部分到剪贴板；完整日志请用分享"
                else -> "日志已复制到剪贴板"
            }
            snackbarHostState.showSnackbar(msg, duration = SnackbarDuration.Short)
        }
    }

    fun shareLogs() {
        val text = vm.logsAsText()
        scope.launch {
            val fileUri = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "shared_logs").apply { mkdirs() }
                    val file = File(dir, "dirtywrap-logs.txt")
                    file.writeText(text)
                    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }.getOrNull()
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "DirtyWrap 会话日志")
                if (fileUri != null) {
                    putExtra(Intent.EXTRA_STREAM, fileUri)
                    clipData = ClipData.newRawUri("DirtyWrap Logs", fileUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    // 回退路径截断超长文本，避免 Binder TransactionTooLargeException
                    putExtra(Intent.EXTRA_TEXT, text.takeLast(128_000))
                }
            }
            val chooser = Intent.createChooser(intent, "分享日志").apply {
                if (fileUri != null) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { context.startActivity(chooser) }
                .onFailure { snackbarHostState.showSnackbar("没有可用的分享目标", duration = SnackbarDuration.Short) }
        }
    }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { scope.launch { snackbarHostState.showSnackbar("无法打开链接", duration = SnackbarDuration.Short) } }
    }

    fun launchApp(pkg: String?) {
        if (pkg == null) return
        runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            if (intent == null) {
                scope.launch { snackbarHostState.showSnackbar("无法启动该应用", duration = SnackbarDuration.Short) }
            } else {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }.onFailure { scope.launch { snackbarHostState.showSnackbar("无法启动该应用", duration = SnackbarDuration.Short) } }
    }

    fun triggerAction(action: ExploitAction) {
        when {
            action == ExploitAction.RESTORE -> vm.requestRestoreCheck()
            action == ExploitAction.FULL && state.root.available -> vm.runExploit(ExploitAction.ROOT_SU)
            action == ExploitAction.FULL -> showConfirm = true
            else -> vm.runExploit(action)
        }
    }

    Box(Modifier.fillMaxSize()) {
        AppBackdrop {
            when (tab) {
                DwTab.HOME -> DashboardScreen(
                    state = state,
                    onOpenConsole = { tab = DwTab.CONSOLE },
                    onOpenDevice = { tab = DwTab.DEVICE },
                    onInputAction = { tab = DwTab.SETTINGS },
                    onConnectShell = { vm.requestShellPermission() },
                    onRequestFull = { triggerAction(ExploitAction.FULL) },
                    onCheckRoot = { vm.checkRoot() },
                    onRunAction = { triggerAction(it) },
                )
                DwTab.DEVICE -> DeviceScreen(
                    state = state,
                    onRefresh = { vm.scanDevice() },
                    onCheckRoot = { vm.checkRoot() },
                    onConnectShell = { vm.requestShellPermission() },
                )
                DwTab.MANAGE -> RootManagerScreen(
                    state = state,
                    onRefresh = { vm.refreshRootManager() },
                    onCheckRoot = { vm.checkRoot() },
                    onActivate = { vm.activateRootManager() },
                    onRestartApp = { vm.restartAppForKsu() },
                    onToggleGrant = { vm.toggleRootGrant(it) },
                    onToggleHide = { vm.toggleRootHide(it) },
                    onToggleFeature = { id, enabled -> vm.toggleRootFeature(id, enabled) },
                    onToggleExcludeSystem = { vm.setRootExcludeSystem(it) },
                    onGoHome = { tab = DwTab.HOME },
                )
                DwTab.MODULES -> ModulesScreen(
                    state = state,
                    onRefresh = { vm.refreshModules() },
                    onCheckRoot = { vm.checkRoot() },
                    onGoHome = { tab = DwTab.HOME },
                    onPickInstallZip = {
                        pickModuleZipLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/octet-stream",
                                "*/*",
                            ),
                        )
                    },
                    onToggleEnabled = { mod, enabled -> vm.setModuleEnabled(mod, enabled) },
                    onUninstall = { vm.uninstallModule(it) },
                    onUndoUninstall = { vm.undoUninstallModule(it) },
                    onRunAction = { vm.runModuleAction(it) },
                    onOpenWebUi = { mod ->
                        runCatching {
                            context.startActivity(
                                ModuleWebUiActivity.createIntent(context, mod.id, mod.name, mod.version),
                            )
                        }.onFailure {
                            scope.launch { snackbarHostState.showSnackbar("无法打开模块 WebUI", duration = SnackbarDuration.Short) }
                        }
                    },
                    onToggleBuiltinZygisk = { enabled -> vm.setBuiltinZygiskEnabled(enabled) },
                    onRearmZygisk = { vm.rearmBuiltinZygisk() },
                    onSwitchZygiskProvider = { target, label -> vm.switchZygiskProvider(target, label) },
                    onSetZygiskConfig = { key, value -> vm.setBuiltinZygiskConfig(key, value) },
                    onDismissOp = { vm.dismissModuleOp() },
                    onSoftReboot = { vm.softRebootForModules() },
                )
                DwTab.CONSOLE -> ConsoleScreen(
                    state = state,
                    onSend = { vm.sendInput(it) },
                    onCopy = { copyLogs() },
                    onShare = { shareLogs() },
                    onClear = { vm.clearLogs() },
                    onStop = { vm.stopSession() },
                    onRunAction = { triggerAction(it) },
                    onConnect = { vm.requestShellPermission() },
                    onCheckRoot = { vm.checkRoot() },
                    onSelectEngine = { vm.setAcquireEngine(it) },
                )
                DwTab.SETTINGS -> SettingsScreen(
                    state = state,
                    onTheme = { vm.setTheme(it) },
                    onDynamic = { vm.setDynamicColor(it) },
                    onKeepScreen = { vm.setKeepScreenOn(it) },
                    onCheckUpdate = { proxyDraft -> vm.checkAppUpdate(autoDownloadIfNewer = false, proxyOverride = proxyDraft) },
                    onDownloadAndInstall = { proxyDraft -> vm.downloadAndInstallUpdate(proxyOverride = proxyDraft) },
                    onInstallDownloaded = { vm.installDownloadedUpdate() },
                    onCancelDownload = { vm.cancelUpdateDownload() },
                    onSaveProxy = { vm.setUpdateProxy(it) },
                    onRetryWithPreferredProxy = { vm.retryUpdateWithPreferredProxy() },
                    onRunAction = { triggerAction(it) },
                    onOpenUrl = { openUrl(it) },
                    onOpenApp = { launchApp(it) },
                    onConnect = { vm.requestShellPermission() },
                )
            }

            if (!imeVisible) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    FloatingNavBar(current = tab, onSelect = { tab = it })
                }
            }
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(bottom = if (imeVisible) 16.dp else 100.dp, start = 16.dp, end = 16.dp),
            ) { data -> DwSnackbar(data) }
        }
    }

    if (showConfirm) {
        ConfirmFullSheet(
            hasRootBefore = state.session.phase == SessionPhase.ROOT_SHELL ||
                state.chain.permissive ||
                state.device.selinuxEnforcing == false,
            serviceIsRoot = state.shell.uid == 0,
            rootAvailable = state.root.available,
            engine = state.acquireEngine,
            onDismiss = { showConfirm = false },
            onConfirm = {
                showConfirm = false
                vm.runExploit(ExploitAction.FULL)
            },
        )
    }

    if (state.restoreCheck.visible) {
        RestoreSheet(
            check = state.restoreCheck,
            rootSummary = RootInspector.describe(state.root),
            runtimeBytes = state.deployment.runtimeBytes,
            deploymentError = state.deployment.error,
            rootSessionActive = state.session.rootShellActive,
            canRunRestore = state.shell.ready,
            onDismiss = { vm.dismissRestoreCheck() },
            onRetry = { vm.requestRestoreCheck() },
            onRunRestore = { vm.confirmRestoreOnly() },
            onReboot = { vm.rebootDeviceFromSheet() },
        )
    }
}

/**
 * 应用内轻提示：替换 M3 默认 Snackbar（深色主题下 inverseSurface 接近纯白，和整体风格割裂）。
 * 主题卡片 + 状态色图标/描边，按文案自动区分「成功 / 提醒 / 失败 / 普通提示」，点击整条即可关闭。
 */
@Composable
private fun DwSnackbar(data: SnackbarData) {
    val message = data.visuals.message
    val status = LocalStatusColors.current
    val colors = MaterialTheme.colorScheme
    val errorWords = listOf("失败", "异常", "错误", "无法", "不可用", "不支持", "拒绝", "断开", "超时", "不足", "未就绪", "未通过", "未完成", "未成功")
    val okWords = listOf("成功", "已复制", "已重启", "已连接", "已获取", "已完成", "安装完成", "执行完成", "重载完成", "操作完成", "就绪", "已校验", "已部署", "已删除", "已恢复", "已保存", "已释放", "已开启", "已关闭", "已隐藏", "已清理", "已注册", "已允许", "已撤销", "已启用", "已禁用", "已标记", "已切换", "已是最新", "发现新版本", "已发起")
    val warnWords = listOf("请", "需要", "先", "稍候", "建议", "注意", "只能", "取消", "未")
    val (label, accent, icon) = when {
        message.contains("正在") && !message.contains("成功") && !message.contains("失败") ->
            Triple("处理中", status.info, Icons.Rounded.Info)
        errorWords.any { message.contains(it) } -> Triple("操作未完成", status.error, Icons.Rounded.ErrorOutline)
        okWords.any { message.contains(it) } -> Triple("操作成功", status.ok, Icons.Rounded.CheckCircle)
        warnWords.any { message.contains(it) } -> Triple("请注意", status.warn, Icons.Rounded.WarningAmber)
        else -> Triple("提示", status.info, Icons.Rounded.Info)
    }
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(elevation = 18.dp, shape = shape, clip = false, ambientColor = Color.Black, spotColor = Color.Black)
            .clip(shape)
            .background(
                Brush.horizontalGradient(
                    listOf(
                        colors.surfaceContainerHighest,
                        colors.surfaceContainerHigh,
                    )
                )
            )
            .border(1.dp, accent.copy(alpha = 0.55f), shape)
            .clickable(onClickLabel = "关闭提示") { data.dismiss() }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(accent.copy(alpha = 0.16f))
                .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(21.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = accent,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(colors.onSurface.copy(alpha = 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = "关闭提示",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}
