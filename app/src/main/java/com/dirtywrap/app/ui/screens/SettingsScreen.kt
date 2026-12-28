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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.BuildConfig
import com.dirtywrap.app.core.AcquireEngine
import com.dirtywrap.app.core.AppUpdater
import com.dirtywrap.app.core.ExploitAction
import com.dirtywrap.app.core.ThemeMode
import com.dirtywrap.app.core.UpdatePhase
import com.dirtywrap.app.ui.components.DwCard
import com.dirtywrap.app.ui.components.GhostButton
import com.dirtywrap.app.ui.components.MonoText
import com.dirtywrap.app.ui.components.PillButton
import com.dirtywrap.app.ui.components.SectionLabel
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.vm.MainViewModel
import com.dirtywrap.app.vm.UiState
import java.util.Locale

private const val REPO_APP = AppUpdater.REPO_URL
private const val REPO_DIRTYWRAP = "https://github.com/HoneyWhiteCloud/DirtyWrap-Android"
private const val REPO_SHEVERY = "https://github.com/HmnDev-Tech/shevery"
private const val SITE_DIRTYWRAP = "https://agus.red/DirtyWrap"

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    bytes >= 0L -> "$bytes B"
    else -> "未知大小"
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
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
private fun RowScope.ThemePill(
    mode: ThemeMode,
    current: ThemeMode,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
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
private fun ProxyPresetChip(
    label: String,
    selected: Boolean,
    recommended: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val shape = RoundedCornerShape(13.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(if (selected) scheme.primary else scheme.surfaceContainerHigh)
            .border(
                1.dp,
                when {
                    selected -> scheme.primary
                    recommended -> status.info.copy(alpha = 0.4f)
                    else -> scheme.outlineVariant.copy(alpha = 0.7f)
                },
                shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) scheme.onPrimary else scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AppUpdateCard(
    state: UiState,
    onCheckUpdate: (String?) -> Unit,
    onDownloadAndInstall: (String?) -> Unit,
    onInstallDownloaded: () -> Unit,
    onCancelDownload: () -> Unit,
    onSaveProxy: (String) -> Unit,
    onRetryWithPreferredProxy: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val focusManager = LocalFocusManager.current
    val upd = state.update
    val release = upd.release

    var proxyInput by rememberSaveable { mutableStateOf(upd.proxyUrl) }
    LaunchedEffect(upd.proxyUrl) {
        if (proxyInput != upd.proxyUrl) {
            proxyInput = upd.proxyUrl
        }
    }

    val normalizedSaved = AppUpdater.normalizeProxyPrefix(upd.proxyUrl)
    val normalizedDraft = AppUpdater.normalizeProxyPrefix(proxyInput)
    val draftDirty = normalizedDraft != normalizedSaved
    val busyDownloading = upd.phase == UpdatePhase.DOWNLOADING
    val busyInstalling = upd.phase == UpdatePhase.INSTALLING_ROOT
    val busyChecking = upd.phase == UpdatePhase.CHECKING
    val installModeLabel = if (state.root.available) "Root 安装" else "系统安装"

    DwCard(contentPadding = PaddingValues(16.dp)) {
        // 顶部标题与安装方式
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(status.ok.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = status.ok, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("检查更新", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    "当前 v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            StatusPill(
                text = installModeLabel,
                color = if (state.root.available) status.ok else status.info,
                dot = false,
            )
        }

        Spacer(Modifier.height(12.dp))

        // 更新状态框
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(scheme.surfaceContainerHigh.copy(alpha = 0.65f))
                .border(1.dp, scheme.outlineVariant.copy(alpha = 0.65f), RoundedCornerShape(18.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (upd.phase) {
                UpdatePhase.IDLE -> {
                    Text(
                        "从 GitHub Releases 检查最新版本。下载完成后，有 Root 时自动走 Root 直接安装，无 Root 时调用系统默认安装器。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                UpdatePhase.CHECKING -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = scheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (normalizedSaved.isEmpty()) "正在直连 GitHub 检查最新版本…" else "正在通过加速地址检查最新版本…",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface,
                        )
                    }
                }
                UpdatePhase.UP_TO_DATE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = status.ok, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "已是最新版本 (${release?.tagName ?: "v${BuildConfig.VERSION_NAME}"})",
                            style = MaterialTheme.typography.titleSmall,
                            color = status.ok,
                        )
                    }
                    if (!release?.notes.isNullOrBlank()) {
                        Text(
                            release!!.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                UpdatePhase.AVAILABLE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null, tint = status.ok, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "发现新版本 ${release?.tagName ?: ""}",
                            style = MaterialTheme.typography.titleSmall,
                            color = status.ok,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.weight(1f))
                        if (release != null && release.assetSize > 0L) {
                            MonoText(formatBytes(release.assetSize), size = 11.sp)
                        }
                    }
                    if (!release?.notes.isNullOrBlank()) {
                        Text(
                            release!!.notes,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 6,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        if (state.root.available) "点击「立即更新」将下载最新版并通过 Root 直接覆盖安装。"
                        else "点击「立即更新」将下载最新版并拉起系统默认安装界面。",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                UpdatePhase.DOWNLOADING -> {
                    val pct = upd.progress?.let { (it * 100).toInt() }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "正在下载 ${release?.tagName ?: ""}…",
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                        )
                        Spacer(Modifier.weight(1f))
                        MonoText(
                            text = if (upd.totalBytes > 0L) {
                                "${formatBytes(upd.downloadedBytes)} / ${formatBytes(upd.totalBytes)} (${pct ?: 0}%)"
                            } else {
                                formatBytes(upd.downloadedBytes)
                            },
                            size = 11.sp,
                            color = status.ok,
                        )
                    }
                    if (upd.progress != null) {
                        LinearProgressIndicator(
                            progress = { upd.progress!! },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = scheme.primary,
                            trackColor = scheme.surfaceContainerHighest,
                        )
                    } else {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = scheme.primary,
                            trackColor = scheme.surfaceContainerHighest,
                        )
                    }
                    upd.activeDownloadUrl?.let { url ->
                        Text(
                            url,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                            color = scheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                UpdatePhase.READY_TO_INSTALL -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = status.ok, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "安装包已下载就绪 (${upd.downloadedVersion?.let { "v$it" } ?: release?.tagName ?: "APK"})",
                            style = MaterialTheme.typography.titleSmall,
                            color = status.ok,
                        )
                    }
                    Text(
                        if (state.root.available) "点击下方按钮通过 Root 静默安装；如失败可再点按钮尝试或授权系统安装器。"
                        else "若刚才授权了「安装未知应用」，点下方按钮即可立即调起系统安装器。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                UpdatePhase.INSTALLING_ROOT -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = status.ok)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "正在通过 Root 安装更新，完成后应用将自动重启…",
                            style = MaterialTheme.typography.bodySmall,
                            color = status.ok,
                        )
                    }
                }
                UpdatePhase.ERROR -> {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = status.error, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            upd.error ?: "操作失败，请稍后重试",
                            style = MaterialTheme.typography.bodySmall,
                            color = status.error,
                        )
                    }
                    if (upd.lastErrorWasDirect) {
                        TextButton(
                            onClick = onRetryWithPreferredProxy,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                        ) {
                            Text(
                                "使用 ${AppUpdater.PREFERRED_PROXY} 加速重试 →",
                                style = MaterialTheme.typography.labelMedium,
                                color = status.info,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // 主操作按钮区
        when (upd.phase) {
            UpdatePhase.DOWNLOADING -> {
                GhostButton(
                    text = "取消下载",
                    icon = Icons.Rounded.Close,
                    onClick = onCancelDownload,
                    modifier = Modifier.fillMaxWidth(),
                    tint = status.error,
                    height = 46.dp,
                )
            }
            UpdatePhase.INSTALLING_ROOT -> {
                PillButton(
                    text = "正在 Root 安装…",
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth(),
                    height = 48.dp,
                )
            }
            UpdatePhase.AVAILABLE -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    GhostButton(
                        text = "检查更新",
                        icon = Icons.Rounded.Refresh,
                        onClick = {
                            focusManager.clearFocus()
                            onCheckUpdate(proxyInput)
                        },
                        modifier = Modifier.weight(0.9f),
                        height = 48.dp,
                    )
                    PillButton(
                        text = "立即更新",
                        icon = Icons.Rounded.Download,
                        onClick = {
                            focusManager.clearFocus()
                            onDownloadAndInstall(proxyInput)
                        },
                        modifier = Modifier.weight(1.3f),
                        height = 48.dp,
                    )
                }
            }
            UpdatePhase.READY_TO_INSTALL -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    GhostButton(
                        text = "检查更新",
                        icon = Icons.Rounded.Refresh,
                        onClick = {
                            focusManager.clearFocus()
                            onCheckUpdate(proxyInput)
                        },
                        modifier = Modifier.weight(0.9f),
                        height = 48.dp,
                    )
                    PillButton(
                        text = if (state.root.available) "Root 安装" else "系统安装",
                        icon = Icons.Rounded.SystemUpdate,
                        onClick = onInstallDownloaded,
                        modifier = Modifier.weight(1.3f),
                        height = 48.dp,
                    )
                }
            }
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    GhostButton(
                        text = if (busyChecking) "检查中…" else "检查更新",
                        icon = Icons.Rounded.Refresh,
                        onClick = {
                            focusManager.clearFocus()
                            onCheckUpdate(proxyInput)
                        },
                        enabled = !busyChecking,
                        modifier = Modifier.weight(1f),
                        height = 48.dp,
                    )
                    PillButton(
                        text = if (upd.phase == UpdatePhase.UP_TO_DATE) "重装最新版" else "更新",
                        icon = Icons.Rounded.Download,
                        onClick = {
                            focusManager.clearFocus()
                            onDownloadAndInstall(proxyInput)
                        },
                        enabled = !busyChecking,
                        modifier = Modifier.weight(1.1f),
                        height = 48.dp,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(scheme.outlineVariant.copy(alpha = 0.55f)))
        Spacer(Modifier.height(14.dp))

        // 更新加速下载地址配置
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Speed, contentDescription = null, tint = status.info, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("更新软件加速下载地址", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
            Spacer(Modifier.weight(1f))
            Text(
                if (normalizedSaved.isEmpty()) "默认直连" else "已启用加速",
                style = MaterialTheme.typography.labelSmall,
                color = if (normalizedSaved.isEmpty()) scheme.onSurfaceVariant else status.info,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "默认直连 GitHub；如需加速优先推荐 ${AppUpdater.PREFERRED_PROXY}，也可填写自定义前缀（如 https://gh.dpik.top）。",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))

        // 预设快捷切换
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            AppUpdater.PROXY_PRESETS.forEachIndexed { idx, preset ->
                val presetNorm = AppUpdater.normalizeProxyPrefix(preset.url)
                val selected = normalizedSaved == presetNorm && !draftDirty
                ProxyPresetChip(
                    label = if (idx == 1) "${preset.label} (优先)" else preset.label,
                    selected = selected,
                    recommended = idx == 1,
                    onClick = {
                        if (!busyDownloading && !busyInstalling) {
                            proxyInput = preset.url
                            onSaveProxy(preset.url)
                            focusManager.clearFocus()
                        }
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // 自定义输入框 + 保存按钮
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val inputShape = RoundedCornerShape(14.dp)
            Row(
                Modifier
                    .weight(1f)
                    .clip(inputShape)
                    .background(scheme.surfaceContainerHigh)
                    .border(
                        1.dp,
                        if (draftDirty) scheme.primary.copy(alpha = 0.6f) else scheme.outlineVariant.copy(alpha = 0.7f),
                        inputShape,
                    )
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (proxyInput.isEmpty()) {
                        Text(
                            "留空直连，优先 ${AppUpdater.PREFERRED_PROXY}",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = proxyInput,
                        onValueChange = { proxyInput = it },
                        enabled = !busyDownloading && !busyInstalling,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = scheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                        ),
                        cursorBrush = SolidColor(scheme.primary),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                onSaveProxy(proxyInput)
                                focusManager.clearFocus()
                            },
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (proxyInput.isNotEmpty() && !busyDownloading && !busyInstalling) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(scheme.surface)
                            .clickable {
                                proxyInput = ""
                                onSaveProxy("")
                                focusManager.clearFocus()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "恢复直连", tint = scheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                    }
                }
            }
            Box(
                Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (draftDirty) scheme.primary else scheme.surfaceContainerHighest)
                    .clickable(enabled = !busyDownloading && !busyInstalling && draftDirty) {
                        onSaveProxy(proxyInput)
                        focusManager.clearFocus()
                    }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "保存",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (draftDirty) scheme.onPrimary else scheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        val sampleTag = release?.tagName ?: "v${BuildConfig.VERSION_NAME}"
        val sampleOrigin = "${AppUpdater.REPO_URL}/releases/download/$sampleTag/${AppUpdater.DEFAULT_APK_NAME}"
        val previewUrl = AppUpdater.buildAcceleratedUrl(sampleOrigin, proxyInput)
        MonoText(
            text = (if (normalizedDraft.isEmpty()) "直连预览：" else "加速预览：") + previewUrl,
            size = 10.5.sp,
            color = scheme.onSurfaceVariant.copy(alpha = 0.85f),
        )
    }
}

@Composable
fun SettingsScreen(
    state: UiState,
    onTheme: (ThemeMode) -> Unit,
    onDynamic: (Boolean) -> Unit,
    onKeepScreen: (Boolean) -> Unit,
    onCheckUpdate: (String?) -> Unit,
    onDownloadAndInstall: (String?) -> Unit,
    onInstallDownloaded: () -> Unit,
    onCancelDownload: () -> Unit,
    onSaveProxy: (String) -> Unit,
    onRetryWithPreferredProxy: () -> Unit,
    onRunAction: (ExploitAction) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenApp: (String?) -> Unit,
    onConnect: () -> Unit,
) {
    val busy = state.session.busy || state.oneClickActive
    val ready = state.shell.ready && !busy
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
                Text("设置", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
                Text("应用更新、外观、高级选项与关于", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item { SectionLabel("应用更新", trailing = "GitHub Releases") }
        item {
            AppUpdateCard(
                state = state,
                onCheckUpdate = onCheckUpdate,
                onDownloadAndInstall = onDownloadAndInstall,
                onInstallDownloaded = onInstallDownloaded,
                onCancelDownload = onCancelDownload,
                onSaveProxy = onSaveProxy,
                onRetryWithPreferredProxy = onRetryWithPreferredProxy,
            )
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
                            val isThirdPartyFull = action == ExploitAction.FULL && state.acquireEngine != AcquireEngine.BUILTIN
                            val displayTitle = if (isThirdPartyFull) "${action.title}（${state.acquireEngine.label}）" else action.title
                            val displayDesc = if (isThirdPartyFull) "${state.acquireEngine.summary}（不会自动回退内置方案）" else action.description
                            val displayCmd = if (isThirdPartyFull) "engine:${state.acquireEngine.key}" else action.commandLine
                            Text(displayTitle, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(displayDesc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            MonoText("$ $displayCmd", color = status.ok.copy(alpha = 0.85f), size = 11.sp)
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
                LinkRow(Icons.Rounded.Code, status.ok, "DirtyWrap（本应用仓库）", REPO_APP, onClick = { onOpenUrl(REPO_APP) })
                LinkRow(Icons.Rounded.Code, status.info, "DirtyWrap-Android", "HoneyWhiteCloud/DirtyWrap-Android · GPL-2.0", onClick = { onOpenUrl(REPO_DIRTYWRAP) })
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
                    "基于 Compose + Material 3 的本地 root 研究控制台：首次提权通过 Shizuku/Shevery 运行 DirtyWrap 攻击链；获取 Root 后 App 直接调用本机 su，支持 KernelSU 授权管理、模块管理与在线更新。",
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
