package com.dirtywrap.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.RootInspector
import com.dirtywrap.app.core.RootStatus
import com.dirtywrap.app.ui.theme.LocalStatusColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Root 实测状态卡片：首页与设备体检页共用。
 * 整张卡片可点按重新检测（检测中不重复触发）。
 */
@Composable
fun RootStatusCard(
    root: RootStatus,
    channelReady: Boolean,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = LocalStatusColors.current
    val tint = when {
        root.checking -> status.info
        root.available -> status.ok
        root.checked -> status.warn
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    DwCard(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        onClick = { if (!root.checking) onCheck() },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(15.dp)).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (root.available) Icons.Rounded.VerifiedUser else Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(23.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "ROOT 权限",
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    letterSpacing = 1.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    when {
                        root.checking -> "正在确认 Root…"
                        root.available -> "已获取 Root"
                        root.checked -> "尚未获取 Root"
                        else -> "尚未检测"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            StatusPill(text = root.badge, color = tint)
        }
        Spacer(Modifier.height(12.dp))
        when {
            root.checking -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = status.info)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "正在确认 Root 权限与系统状态，请稍候…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            root.available -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        root.uidLine ?: "uid=0(root)",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(text = "su 可用", color = status.ok, dot = false)
                        root.context?.let { ctx ->
                            Text(
                                ctx,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                color = status.ok,
                            )
                        }
                    }
                    Text(
                        "SELinux ${root.selinuxLabel} · ${if (root.viaLocalSu) "App 直连" else "经 Shell 通道调用"} ${root.suPath ?: RootInspector.SU_PATH} · 内核内存态，重启后需重新提权",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> {
                Text(
                    root.detail ?: if (!channelReady) "首次提权需连接运行通道" else "点按卡片立即检测",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (root.checked) status.warn else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    if (!channelReady) "首次提权需要 Shizuku / Shevery 运行通道；获取 Root 后 App 直接调用本机 su，不再依赖外部 Shell。"
                    else "回首页点「一键提权」即可：App 会自动选择可用方案，并在成功后打开 Root shell。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when {
                    root.checking -> "检测中…"
                    root.checkedAt > 0 -> (if (root.available) "实测于 " else "上次检测 ") + timeFmt.format(Date(root.checkedAt))
                    else -> "启动 / 回到前台 / 提权完成后自动检测"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    if (root.checking) "检测中" else "重新检测",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
