package com.dirtywrap.app.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.BuildConfig
import com.dirtywrap.app.core.ExploitAction
import com.dirtywrap.app.core.ThemeMode
import com.dirtywrap.app.ui.components.DwCard
import com.dirtywrap.app.ui.components.MonoText
import com.dirtywrap.app.ui.components.SectionLabel
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.vm.MainViewModel
import com.dirtywrap.app.vm.UiState

private const val REPO_DIRTYWRAP = "https://github.com/HoneyWhiteCloud/DirtyWrap-Android"
private const val REPO_SHEVERY = "https://github.com/HmnDev-Tech/shevery"
private const val SITE_DIRTYWRAP = "https://agus.red/DirtyWrap"

@Composable
private fun SwitchRow(icon: ImageVector, tint: Color, title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.55f).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                uncheckedBorderColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}

@Composable
private fun RowScope.ThemePill(mode: ThemeMode, current: ThemeMode, label: String, icon: ImageVector, onClick: () -> Unit) {
    val selected = mode == current
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .weight(1f)
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun LinkRow(icon: ImageVector, tint: Color, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
    }
}

@Composable
fun MoreScreen(
    state: UiState,
    onTheme: (ThemeMode) -> Unit,
    onDynamic: (Boolean) -> Unit,
    onKeepScreen: (Boolean) -> Unit,
    onRunAction: (ExploitAction) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenApp: (String?) -> Unit,
    onConnect: () -> Unit,
) {
    val busy = state.session.busy || state.oneClickActive
    val ready = state.shell.ready && !busy
    // Root shell 打开时允许进入恢复流程（restore 前会自动关闭 Root shell，重启则直接生效）。
    val restoreBlocked = state.oneClickActive || state.deployment.working || state.restoreCheck.rebooting ||
        (state.session.busy && !state.session.rootShellActive)
    val status = LocalStatusColors.current
    val supportsDynamic = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text("更多", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
                Text("外观、高级选项与关于", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item { SectionLabel("外观") }
        item {
            DwCard(contentPadding = PaddingValues(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Palette, contentDescription = null, tint = status.ok, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("主题模式", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    ThemePill(ThemeMode.DARK, state.themeMode, "深色", Icons.Rounded.DarkMode) { onTheme(ThemeMode.DARK) }
                    ThemePill(ThemeMode.LIGHT, state.themeMode, "浅色", Icons.Rounded.LightMode) { onTheme(ThemeMode.LIGHT) }
                    ThemePill(ThemeMode.SYSTEM, state.themeMode, "跟随系统", Icons.Rounded.SettingsBrightness) { onTheme(ThemeMode.SYSTEM) }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow(
                    icon = Icons.Rounded.AutoAwesome,
                    tint = status.info,
                    title = "动态取色",
                    subtitle = if (supportsDynamic) "Android 12+ 使用壁纸 Material You 配色" else "需要 Android 12 及以上系统",
                    checked = supportsDynamic && state.dynamicColor,
                    enabled = supportsDynamic,
                    onChange = onDynamic,
                )
                SwitchRow(
                    icon = Icons.Rounded.PlayArrow,
                    tint = status.warn,
                    title = "会话期间常亮",
                    subtitle = "执行攻击链或交互 shell 时保持屏幕开启",
                    checked = state.keepScreenOn,
                    onChange = onKeepScreen,
                )
            }
        }
        item { SectionLabel("Subcommands", trailing = "dw_netd_root_full · su") }
        item {
            DwCard(contentPadding = PaddingValues(14.dp)) {
                ExploitAction.entries.forEach { action ->
                    // 恢复只需要 Root 或 Shell 可用即可进入检测；Root 子命令在 Root 生效或 Shell 就绪时可点。
                    val rowReady = when {
                        action == ExploitAction.RESTORE -> !restoreBlocked && (state.root.available || state.shell.ready)
                        action == ExploitAction.FULL || action == ExploitAction.ROOT_SU ->
                            !busy && (state.root.available || state.shell.ready)
                        else -> ready
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .alpha(if (rowReady) 1f else 0.5f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(enabled = rowReady) { onRunAction(action) }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(status.ok.copy(alpha = 0.12f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Code, contentDescription = null, tint = status.ok, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(action.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(action.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            MonoText("$ ${action.commandLine}", color = status.ok.copy(alpha = 0.85f), size = 11.sp)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (rowReady) 0.7f else 0.35f), modifier = Modifier.size(18.dp))
                    }
                }
                if (!state.shell.ready && !state.root.available) {
                    Spacer(Modifier.height(4.dp))
                    MonoText("// 连接运行通道后可点击任意命令直接执行", color = MaterialTheme.colorScheme.onSurfaceVariant, size = 11.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onConnect).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("连接 Shell 通道", style = MaterialTheme.typography.labelLarge, color = status.ok)
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = status.ok, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        item { SectionLabel("Shell 通道") }
        item {
            DwCard(contentPadding = PaddingValues(16.dp)) {
                LinkRow(
                    icon = Icons.Rounded.PlayArrow,
                    tint = status.ok,
                    title = "启动 Shevery / Shizuku 服务",
                    subtitle = when {
                        state.shell.ready -> "已连接 · ${state.shell.uidLabel}"
                        state.root.available -> if (state.root.viaLocalSu) "Root 已生效 · App 直连本机 su" else "Root 已生效 · 请保持 Shizuku 在线"
                        state.shell.sheveryInstalled -> "Shevery 已安装但服务未运行，点击启动"
                        state.shell.shizukuInstalled -> "Shizuku 已安装但服务未运行，点击启动"
                        else -> "未检测到 Shevery/Shizuku，点击重试"
                    },
                ) {
                    when {
                        state.shell.sheveryInstalled -> onOpenApp(MainViewModel.SHEVERY_PKG)
                        state.shell.shizukuPackage != null -> onOpenApp(state.shell.shizukuPackage)
                        else -> onConnect()
                    }
                }
            }
        }
        item { SectionLabel("关于") }
        item {
            DwCard(contentPadding = PaddingValues(16.dp)) {
                LinkRow(Icons.Rounded.Code, status.ok, "DirtyWrap-Android", "HoneyWhiteCloud/DirtyWrap-Android · GPL-2.0", onClick = { onOpenUrl(REPO_DIRTYWRAP) })
                LinkRow(Icons.Rounded.AutoAwesome, status.info, "Shevery", "HmnDev-Tech/shevery · UI 参考", onClick = { onOpenUrl(REPO_SHEVERY) })
                LinkRow(Icons.AutoMirrored.Rounded.OpenInNew, status.warn, "agus.red/DirtyWrap", "原作者说明与研究员致谢", onClick = { onOpenUrl(SITE_DIRTYWRAP) })
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text("DirtyWrap for Android", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.weight(1f))
                    MonoText("v${BuildConfig.VERSION_NAME} · build ${BuildConfig.VERSION_CODE}", size = 11.sp)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "基于 Compose + Material 3 的本地 root 研究控制台：首次提权通过 Shizuku/Shevery 运行 DirtyWrap 攻击链；获取 Root 后 App 直接调用本机 su，不再依赖外部 Shell。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            DwCard(contentPadding = PaddingValues(16.dp), container = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Info, contentDescription = null, tint = status.warn, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("安全提示", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "• 仅用于你拥有或明确获授权的设备与安全研究；请勿在主力机、银行/支付设备上使用。\n" +
                        "• 利用内核缺陷可能导致内核崩溃、数据丢失或无法开机，请提前备份并保持电量充足。\n" +
                        "• 切勿修改 SELinux：不要执行 setenforce、修改 SELinux 策略/restorecon 或刷入策略模块；也不要改 boot/vendor/system 分区或原厂文件。\n" +
                        "• 提权中不要强杀进程或中途退出；出现异常请直接重启手机，不要连续重试。Root 存活时不要打开银行/支付类 App。\n" +
                        "• 仅 android15-6.6 在真机验证，其余 KMI 变体未经验证。\n" +
                        "• App 原创代码遵循 GPL-3.0；内置的 DirtyWrap 上游二进制与补丁遵循 GPL-2.0，版权归原作者所有。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
