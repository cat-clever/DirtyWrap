package com.dirtywrap.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.AcquireEngine
import com.dirtywrap.app.core.ExploitAction
import com.dirtywrap.app.core.LogEntry
import com.dirtywrap.app.core.LogLevel
import com.dirtywrap.app.core.SessionPhase
import com.dirtywrap.app.ui.components.PillButton
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.Amber
import com.dirtywrap.app.ui.theme.Coral
import com.dirtywrap.app.ui.theme.DwStatusColors
import com.dirtywrap.app.ui.theme.Lime
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.ui.theme.Mint
import com.dirtywrap.app.ui.theme.Sky
import com.dirtywrap.app.vm.UiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TerminalBg = Color(0xFF06100C)
private val TerminalDim = Color(0xFF4F6459)

private fun logColor(level: LogLevel): Color = when (level) {
    LogLevel.SUCCESS -> Mint
    LogLevel.WARN -> Amber
    LogLevel.ERROR -> Coral
    LogLevel.INFO -> Sky
    LogLevel.COMMAND -> Lime
    LogLevel.APP -> Color(0xFFB7C7BF)
    LogLevel.NORMAL -> Color(0xFFDCE8E1)
}

private fun isRootSession(state: UiState): Boolean {
    val s = state.session
    return s.phase == SessionPhase.ROOT_SHELL ||
        (s.phase == SessionPhase.RUNNING && s.action == ExploitAction.ROOT_SU)
}

private fun sessionLabel(state: UiState): String = if (isRootSession(state)) "Root 会话" else when (state.session.phase) {
    SessionPhase.IDLE -> "空闲"
    SessionPhase.PREPARING -> "准备中"
    SessionPhase.RUNNING -> "运行中"
    SessionPhase.ROOT_SHELL -> "Root 会话"
    SessionPhase.SUCCESS -> if (state.oneClickActive) "确认中" else "已完成"
    SessionPhase.FAILED -> "未完成"
    SessionPhase.STOPPED -> "已停止"
}

private fun sessionColor(state: UiState, status: DwStatusColors, idle: Color): Color = if (isRootSession(state)) status.ok else when (state.session.phase) {
    SessionPhase.IDLE -> idle
    SessionPhase.PREPARING, SessionPhase.RUNNING -> status.info
    SessionPhase.ROOT_SHELL, SessionPhase.SUCCESS -> status.ok
    SessionPhase.FAILED -> status.error
    SessionPhase.STOPPED -> status.warn
}

@Composable
private fun RoundIconButton(icon: ImageVector, desc: String, tint: Color, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(tint.copy(alpha = if (enabled) 0.12f else 0.05f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = desc, tint = tint.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(19.dp))
    }
}

@Composable
private fun LogRow(entry: LogEntry, timeFmt: SimpleDateFormat) {
    val color = logColor(entry.level)
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
        Text(
            text = timeFmt.format(Date(entry.time)),
            color = TerminalDim,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            lineHeight = 17.sp,
            modifier = Modifier.width(54.dp).padding(top = 1.dp),
        )
        Text(
            text = entry.text,
            color = color,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.5.sp,
            lineHeight = 17.sp,
            fontWeight = if (entry.level == LogLevel.COMMAND) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun QuickCommandChip(label: String, enabled: Boolean, onClick: () -> Unit) {
    val accent = LocalStatusColors.current.ok
    Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontFamily = FontFamily.Monospace,
        fontSize = 11.5.sp,
        color = if (enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (enabled) accent.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surface)
            .border(1.dp, if (enabled) accent.copy(alpha = 0.30f) else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    )
}

@Composable
fun ConsoleScreen(
    state: UiState,
    onSend: (String) -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onClear: () -> Unit,
    onStop: () -> Unit,
    onRunAction: (ExploitAction) -> Unit,
    onConnect: () -> Unit,
    onCheckRoot: () -> Unit,
    onSelectEngine: (AcquireEngine) -> Unit,
) {
    val session = state.session
    val logs = state.logs
    val listState = rememberLazyListState()
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    var input by rememberSaveable { mutableStateOf("") }
    var engineMenu by remember { mutableStateOf(false) }
    val engineLocked = session.busy || state.oneClickActive
    var forceScrollSeq by remember { mutableIntStateOf(0) }
    val canInput = session.canInput
    val status = LocalStatusColors.current
    val sColor = sessionColor(state, status, MaterialTheme.colorScheme.onSurfaceVariant)
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0

    LaunchedEffect(engineLocked) {
        if (engineLocked) engineMenu = false
    }

    val isNearBottom by remember {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total == 0 || lastVisible >= total - 2
        }
    }

    val lastLogId = logs.lastOrNull()?.id

    LaunchedEffect(lastLogId) {
        if (logs.isNotEmpty() && isNearBottom) {
            runCatching { listState.scrollToItem(logs.lastIndex) }
        }
    }

    LaunchedEffect(session.startedAt, forceScrollSeq) {
        if (logs.isNotEmpty()) {
            runCatching { listState.scrollToItem(logs.lastIndex) }
        }
    }

    fun submitInput() {
        if (canInput && input.isNotBlank()) {
            onSend(input)
            input = ""
            forceScrollSeq++
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
            .padding(horizontal = 18.dp)
            .then(
                if (imeVisible) Modifier.padding(bottom = 8.dp)
                else Modifier.navigationBarsPadding().padding(bottom = 96.dp)
            ),
    ) {
        // ── 标题与操作 ──
        Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text("控制台", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(Modifier.width(10.dp))
                    StatusPill(text = sessionLabel(state), color = sColor)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (session.busy || state.oneClickActive) {
                        RoundIconButton(Icons.Rounded.Stop, if (isRootSession(state)) "关闭 Root 会话" else "停止会话", status.error, onClick = onStop)
                    }
                    RoundIconButton(Icons.Rounded.ContentCopy, "复制日志", MaterialTheme.colorScheme.onSurfaceVariant, enabled = logs.isNotEmpty(), onClick = onCopy)
                    RoundIconButton(Icons.Rounded.Share, "分享日志", MaterialTheme.colorScheme.onSurfaceVariant, enabled = logs.isNotEmpty(), onClick = onShare)
                    // 会话进行中不提供清空，避免误触丢失排障日志；也把标题行空间留给状态胶囊。
                    if (!session.busy && !state.oneClickActive) {
                        RoundIconButton(Icons.Rounded.DeleteSweep, "清空日志", MaterialTheme.colorScheme.onSurfaceVariant, onClick = onClear)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = when {
                    session.busy && session.action == ExploitAction.ROOT_SU ->
                        "Root 会话进行中 · 直接输入命令"
                    session.busy && session.action == ExploitAction.FULL ->
                        "一键提权进行中 · 请保持解锁，完成后会自动打开 Root shell"
                    session.busy && session.action == ExploitAction.STAGE1 && state.oneClickActive ->
                        "备用方案进行中 · 请保持解锁，完成后会自动打开 Root shell"
                    session.busy -> "正在执行：${session.action?.title ?: "任务"}"
                    session.action != null -> "上次操作：${session.action.title}" + when {
                        state.oneClickActive -> " · 正在确认 Root"
                        session.phase == SessionPhase.FAILED -> " · 未完成"
                        session.phase == SessionPhase.STOPPED -> " · 已停止"
                        else -> ""
                    }
                    else -> "提权过程与命令输出会实时显示在这里"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // ── 取 Root 引擎选择（仅「一键提权」使用；会话进行中锁定） ──
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "取 Root 引擎",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            Box {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(
                            if (engineLocked) MaterialTheme.colorScheme.surfaceContainerHigh
                            else MaterialTheme.colorScheme.primaryContainer
                        )
                        .clickable(enabled = !engineLocked) { engineMenu = true }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        state.acquireEngine.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (engineLocked) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Icon(
                        Icons.Rounded.ArrowDropDown,
                        contentDescription = "切换取 Root 引擎",
                        tint = if (engineLocked) MaterialTheme.colorScheme.onSurfaceVariant
                        else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(
                    expanded = engineMenu && !engineLocked,
                    onDismissRequest = { engineMenu = false },
                ) {
                    AcquireEngine.entries.forEach { e ->
                        val selected = e == state.acquireEngine
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        e.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        e.summary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            trailingIcon = if (selected) {
                                {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = "当前选中",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                engineMenu = false
                                onSelectEngine(e)
                            },
                        )
                    }
                }
            }
        }

        // ── 终端窗口 ──
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(TerminalBg)
                .border(1.dp, Color(0xFF163024), RoundedCornerShape(26.dp)),
        ) {
            // 顶部标题栏
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0A1812))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(Coral.copy(alpha = 0.8f)))
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(8.dp).clip(CircleShape).background(Amber.copy(alpha = 0.8f)))
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(8.dp).clip(CircleShape).background(Mint.copy(alpha = 0.8f)))
                Spacer(Modifier.width(10.dp))
                Text(
                    "dirtywrap@${state.device.model.take(18)}: ${if (state.root.available) "root" else "shell"}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = Color(0xFF7E968A),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text("${logs.size} lines", fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = TerminalDim)
            }
            Column(Modifier.fillMaxSize().padding(top = 34.dp)) {
                if (logs.isEmpty()) {
                    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(">_", fontFamily = FontFamily.Monospace, fontSize = 26.sp, color = Mint.copy(alpha = 0.8f), fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        Text("等待会话", style = MaterialTheme.typography.titleSmall, color = Color(0xFFB7C7BF))
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "点首页「一键提权」开始，\n提权日志会实时显示在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = TerminalDim,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        items(count = logs.size, key = { logs[it].id }) { index ->
                            LogRow(logs[index], timeFmt)
                        }
                    }
                }
            }
        }

        // ── 快捷命令（仅 Root shell 可输入时显示） ──
        if (canInput) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val quick = listOf("id", "getenforce", "uname -a", "cat /proc/self/attr/current", "ls /data/local/tmp/dwroot", "exit")
                quick.forEach { cmd ->
                    QuickCommandChip(label = cmd, enabled = true) {
                        if (cmd == "exit") onStop() else input = cmd
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        } else {
            Spacer(Modifier.height(10.dp))
        }

        // ── 输入行 ──
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(if (canInput) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface)
                    .border(1.dp, if (canInput) status.ok.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant, CircleShape)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (session.phase == SessionPhase.ROOT_SHELL || session.action == ExploitAction.ROOT_SU) ":/ #" else "$",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = if (canInput) status.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (input.isEmpty()) {
                        Text(
                            when {
                                canInput -> "输入命令，回车发送…"
                                session.busy -> "请稍候，进入 Root 命令行后即可输入…"
                                state.root.available -> "点下方「打开 Root shell」后即可输入命令"
                                else -> "先点下方「一键提权」获取 Root"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = input,
                        onValueChange = { input = it },
                        enabled = canInput,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = MaterialTheme.colorScheme.onSurface,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitInput() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(if (canInput) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable(enabled = canInput) { submitInput() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "发送",
                    tint = if (canInput) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // ── 无会话时的快捷启动 ──
        if (!session.busy) {
            when {
                state.oneClickActive -> {
                    PillButton(
                        text = "正在确认 Root 权限…",
                        icon = Icons.Rounded.Bolt,
                        enabled = false,
                        onClick = {},
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        container = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        height = 48.dp,
                    )
                }
                state.root.available -> {
                    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(
                            text = "重新检测",
                            onClick = onCheckRoot,
                            modifier = Modifier.weight(1f),
                            container = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            height = 48.dp,
                        )
                        PillButton(
                            text = "打开 Root shell",
                            icon = Icons.Rounded.Terminal,
                            onClick = { onRunAction(ExploitAction.ROOT_SU) },
                            modifier = Modifier.weight(1.6f),
                            height = 48.dp,
                        )
                    }
                }
                !state.shell.ready -> {
                    PillButton(
                        text = "连接运行通道",
                        icon = Icons.Rounded.Terminal,
                        onClick = onConnect,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        height = 48.dp,
                    )
                }
                else -> {
                    Text(
                        if (state.acquireEngine == AcquireEngine.BUILTIN) {
                            "自动尝试可用方案，成功后直接打开 Root shell"
                        } else {
                            "使用「${state.acquireEngine.label}」引擎提权，成功后直接打开 Root shell"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
                    )
                    PillButton(
                        text = "一键提权",
                        icon = Icons.Rounded.Bolt,
                        onClick = { onRunAction(ExploitAction.FULL) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        height = 48.dp,
                    )
                }
            }
        }
    }
}
