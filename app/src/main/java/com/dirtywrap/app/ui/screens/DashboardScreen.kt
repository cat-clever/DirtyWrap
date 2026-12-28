package com.dirtywrap.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dirtywrap.app.core.AcquireEngine
import com.dirtywrap.app.core.ChainProgress
import com.dirtywrap.app.core.ExploitAction
import com.dirtywrap.app.core.LogLevel
import com.dirtywrap.app.core.SessionPhase
import com.dirtywrap.app.core.SessionState
import com.dirtywrap.app.ui.components.DwCard
import com.dirtywrap.app.ui.components.GhostButton
import com.dirtywrap.app.ui.components.MonoText
import com.dirtywrap.app.ui.components.PillButton
import com.dirtywrap.app.ui.components.RootStatusCard
import com.dirtywrap.app.ui.components.SectionLabel
import com.dirtywrap.app.ui.components.StatusPill
import com.dirtywrap.app.ui.theme.Amber
import com.dirtywrap.app.ui.theme.Coral
import com.dirtywrap.app.ui.theme.Lime
import com.dirtywrap.app.ui.theme.LocalStatusColors
import com.dirtywrap.app.ui.theme.Mint
import com.dirtywrap.app.ui.theme.Sky
import com.dirtywrap.app.vm.UiState

private data class HeroPalette(
    val c1: Color,
    val c2: Color,
    val accent: Color,
    val icon: ImageVector,
)

private data class ChainStep(
    val title: String,
    val desc: String,
    val done: Boolean,
    val skipped: Boolean = false,
)

/** ROOT_SU 通过管道常驻运行，phase 保持 RUNNING；对用户来说这就是一个已打开的 Root 会话。 */
private fun UiState.inRootSession(): Boolean = session.rootShellActive

private fun heroPalette(state: UiState): HeroPalette {
    val session = state.session
    val device = state.device
    val rootSession = state.inRootSession()
    val working = (session.busy && !rootSession) || state.oneClickActive
    return when {
        rootSession ->
            HeroPalette(Color(0xFF0B5C42), Color(0xFF063B2C), Lime, Icons.Rounded.VerifiedUser)
        working ->
            HeroPalette(Color(0xFF2342A3), Color(0xFF3B2A86), Color(0xFFD6E0FF), Icons.Rounded.Bolt)
        session.phase == SessionPhase.FAILED ->
            HeroPalette(Color(0xFF4A1B1B), Color(0xFF2A1212), Coral, Icons.Rounded.ErrorOutline)
        state.root.available ->
            HeroPalette(Color(0xFF0B5C42), Color(0xFF063B2C), Lime, Icons.Rounded.VerifiedUser)
        !state.shell.ready ->
            HeroPalette(Color(0xFF1B2A24), Color(0xFF111C18), Color(0xFF9FC9B8), Icons.Rounded.LinkOff)
        session.phase == SessionPhase.STOPPED ->
            HeroPalette(Color(0xFF3B3320), Color(0xFF1F1B12), Amber, Icons.Rounded.Restore)
        session.phase == SessionPhase.SUCCESS ->
            HeroPalette(Color(0xFF0C6B4E), Color(0xFF084434), Lime, Icons.Rounded.Check)
        // 页大小 / 受影响内核范围是内置 DirtyWrap 方案的适用条件；选定第三方引擎时由引擎自己的校验负责
        device.loaded && state.acquireEngine == AcquireEngine.BUILTIN && device.pageSize != 4096L ->
            HeroPalette(Color(0xFF4A3512), Color(0xFF2A1F0C), Amber, Icons.Rounded.ErrorOutline)
        device.loaded && state.acquireEngine == AcquireEngine.BUILTIN && device.kernel.inAffectedRange == false ->
            HeroPalette(Color(0xFF31404A), Color(0xFF1B262D), Sky, Icons.Rounded.Shield)
        else ->
            HeroPalette(Color(0xFF0E6B4E), Color(0xFF0A3F30), Lime, Icons.Rounded.Bolt)
    }
}

private fun heroHeadline(state: UiState): String {
    val s = state.session
    val d = state.device
    return when {
        state.inRootSession() -> "Root 会话已激活"
        s.phase == SessionPhase.SUCCESS && state.oneClickActive -> "正在确认 Root 权限…"
        s.phase == SessionPhase.PREPARING && s.action == ExploitAction.FULL -> "正在准备一键提权…"
        s.phase == SessionPhase.PREPARING -> "正在准备…"
        s.phase == SessionPhase.RUNNING && s.action == ExploitAction.FULL ->
            if (state.stage0Skipped) "正在使用备用方案提权…" else "正在为你获取 Root…"
        s.phase == SessionPhase.RUNNING && s.action == ExploitAction.STAGE1 && state.oneClickActive -> "正在继续提权…"
        s.phase == SessionPhase.RUNNING -> "正在执行：${s.action?.title ?: "任务"}"
        s.phase == SessionPhase.FAILED ->
            if (s.action == ExploitAction.FULL || s.action == ExploitAction.STAGE1) "提权未完成" else "操作未完成"
        state.root.available && (s.phase == SessionPhase.STOPPED || s.phase == SessionPhase.SUCCESS) -> "Root 权限已就绪"
        s.phase == SessionPhase.STOPPED -> "操作已停止"
        s.phase == SessionPhase.SUCCESS -> "步骤已完成"
        state.root.available -> "Root 权限已就绪"
        !state.shell.ready -> "请先连接运行通道"
        d.loaded && state.acquireEngine == AcquireEngine.BUILTIN && d.pageSize != 4096L -> "本机内核暂不支持"
        d.loaded && state.acquireEngine == AcquireEngine.BUILTIN && d.kernel.inAffectedRange == false -> "本机内核可能不适用"
        else -> "一键获取 Root 权限"
    }
}

private fun heroSubline(state: UiState): String {
    val s = state.session
    val d = state.device
    val rootSession = state.inRootSession()
    val working = (s.busy && !rootSession) || state.oneClickActive
    val sessionEngine = s.engine
    return when {
        rootSession ->
            "已进入 Root 命令行，输入命令即可使用。重启手机后会恢复原状，需要重新提权。"
        working -> when {
            s.action == ExploitAction.FULL && state.stage0Skipped ->
                "已自动切换到备用方案，正在继续提权；请保持手机解锁，成功后会自动打开 Root shell。"
            s.action == ExploitAction.FULL && sessionEngine != null && sessionEngine != AcquireEngine.BUILTIN ->
                "正在使用 ${sessionEngine.label} 引擎提权；请保持手机解锁，成功后会自动确认 Root 并打开 Root shell。"
            s.action == ExploitAction.FULL ->
                "正在自动尝试可用方案；若标准方案不适用，会自动切换备用方案，全程无需手动操作。"
            s.action == ExploitAction.STAGE1 && state.oneClickActive ->
                "备用方案执行中，完成后会自动确认 Root 并打开 Root shell，请保持手机解锁。"
            else -> "正在执行「${s.action?.title ?: "任务"}」，可在控制台查看实时进度。"
        }
        s.phase == SessionPhase.FAILED && s.action == ExploitAction.FULL && sessionEngine != null && sessionEngine != AcquireEngine.BUILTIN ->
            "本次 ${sessionEngine.label} 引擎未完成；具体原因已记录在控制台日志中，按日志提示处理后重试或切换引擎。"
        s.phase == SessionPhase.FAILED ->
            "别担心，保持手机解锁后再试一次即可；具体原因已记录在控制台日志中。"
        state.root.available && (s.phase == SessionPhase.STOPPED || s.phase == SessionPhase.SUCCESS) ->
            "本次开机内 Root 权限仍然有效。点「打开 Root shell」即可再次进入；重启手机后需要重新提权。"
        s.phase == SessionPhase.STOPPED ->
            if (s.action == ExploitAction.ROOT_SU) {
                "Root 命令行已退出。需要时可重新检测或重新提权。"
            } else {
                "操作已停止，需要时可以重新发起。"
            }
        s.phase == SessionPhase.SUCCESS ->
            if (state.oneClickActive) "步骤已完成，正在确认 Root 权限，马上为你打开 Root shell…" else "操作已完成。"
        state.root.available -> "点「打开 Root shell」即可使用 Root 权限。提权只在本次开机有效，重启手机后需要重新提权。"
        !state.shell.ready -> "请先启动并授权 Shizuku 或 Shevery，App 需要它来执行提权。"
        state.acquireEngine != AcquireEngine.BUILTIN ->
            "当前引擎：${state.acquireEngine.label}（${state.acquireEngine.summary}）点「一键提权」按所选引擎执行，成功后直接打开 Root shell。"
        d.loaded && d.pageSize != 4096L -> "当前需要 4K 内核页，本机为 ${d.pageSize}，暂不支持自动提权。"
        d.loaded && d.kernel.inAffectedRange == false -> "内核 ${d.kernel.display}：${d.kernel.rangeNote}。仍可尝试一键提权，但不保证成功。"
        else -> "点「一键提权」就行：自动尝试可用方案，必要时无缝切换备用方案，成功后直接打开 Root shell。"
    }
}

@Composable
private fun PulseDot(color: Color, size: Int = 9) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(700), repeatMode = RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Box(Modifier.size(size.dp).alpha(alpha).clip(CircleShape).background(color))
}

@Composable
private fun HeroCard(
    state: UiState,
    onConnect: () -> Unit,
    onOneClick: () -> Unit,
    onOpenRootShell: () -> Unit,
    onOpenConsole: () -> Unit,
) {
    val palette = heroPalette(state)
    val shape = RoundedCornerShape(32.dp)
    val s = state.session
    val rootSession = state.inRootSession()
    val working = (s.busy && !rootSession) || state.oneClickActive
    val primaryLabel = when {
        rootSession -> "打开交互控制台"
        working -> "查看进度与日志"
        state.root.available -> "打开 Root shell"
        !state.shell.ready -> "连接运行通道"
        else -> "一键提权"
    }
    val primaryIcon = when {
        rootSession || working -> Icons.Rounded.Terminal
        state.root.available -> Icons.Rounded.Terminal
        !state.shell.ready -> Icons.Rounded.LinkOff
        else -> Icons.Rounded.Bolt
    }
    val primaryAction: () -> Unit = when {
        rootSession || working -> onOpenConsole
        state.root.available -> onOpenRootShell
        !state.shell.ready -> onConnect
        else -> onOneClick
    }
    val eyebrow = when {
        rootSession -> "ROOT 会话进行中"
        working -> "正在执行 · ${s.action?.short ?: "一键提权"}"
        s.phase == SessionPhase.FAILED -> "操作未完成"
        state.root.available -> if (state.root.viaLocalSu) "ROOT 已就绪 · 本机 su" else "ROOT 已就绪 · Shell 通道"
        s.phase == SessionPhase.SUCCESS -> "操作完成"
        s.phase == SessionPhase.STOPPED -> "已停止"
        !state.shell.ready -> "等待连接运行通道"
        else -> if (state.acquireEngine == AcquireEngine.BUILTIN) "DIRTYWRAP · 一键提权"
        else "${state.acquireEngine.label} · 一键提权"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(palette.c1, palette.c2)))
            .border(1.dp, Color.White.copy(alpha = 0.10f), shape)
            .padding(22.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(46.dp).clip(RoundedCornerShape(15.dp)).background(Color.White.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(palette.icon, contentDescription = null, tint = palette.accent, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    eyebrow,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.accent.copy(alpha = 0.9f),
                    letterSpacing = 1.6.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    heroHeadline(state),
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    maxLines = 2,
                )
            }
            if (working) {
                PulseDot(palette.accent, 11)
            }
        }
        Spacer(Modifier.height(14.dp))
        Text(
            heroSubline(state),
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.82f),
        )
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                text = primaryLabel,
                icon = primaryIcon,
                onClick = primaryAction,
                container = palette.accent,
                contentColor = Color(0xFF06231A),
                modifier = Modifier.weight(1f),
                height = 54.dp,
            )
            if (!rootSession && !working) {
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.12f))
                        .clickable(onClick = onOpenConsole),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = "控制台", tint = Color.White, modifier = Modifier.size(22.dp))
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.acquireEngine == AcquireEngine.BUILTIN) {
                    "自动选择方案  ·  自动打开 Root shell  ·  重启后恢复原状"
                } else {
                    "使用 ${state.acquireEngine.label} 引擎  ·  自动打开 Root shell  ·  重启后恢复原状"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.55f),
            )
        }
    }
}

@Composable
private fun SafetyWarningCard() {
    val status = LocalStatusColors.current
    DwCard(
        contentPadding = PaddingValues(14.dp),
        container = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.30f),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = status.warn,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "危险警告",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "仅限自有或明确授权测试的设备。切勿修改 SELinux（setenforce、策略、restorecon），不要动系统/vendor/boot 分区或原厂文件，否则可能变砖；异常时直接重启，Root 期间不要打开银行或支付类 App。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChannelStrip(state: UiState, onConnect: () -> Unit) {
    val shell = state.shell
    val status = LocalStatusColors.current
    val localRoot = state.root.available
    val operational = shell.ready || localRoot
    val (label, color, desc) = when {
        localRoot && !shell.ready ->
            Triple("Root 已生效", status.ok, "App 直连本机 su · 已脱离 Shizuku / ADB")
        localRoot && shell.ready ->
            Triple(
                "已连接",
                status.ok,
                if (state.root.viaLocalSu) "Root 已生效 · 本机 su 直连（Shizuku 在线）"
                else "Root 已生效 · 经 Shizuku 通道（${shell.uidLabel}）",
            )
        shell.ready -> Triple("已连接", status.ok, "Shizuku 服务在线 · 命令身份：${shell.uidLabel}")
        shell.binding -> Triple("待授权", status.warn, "已发现 Shizuku 服务，点击授予 shell 权限")
        else -> Triple("未连接", MaterialTheme.colorScheme.onSurfaceVariant, "未发现运行中的 Shizuku/Shevery 服务")
    }
    DwCard(contentPadding = PaddingValues(16.dp), onClick = if (operational) null else onConnect) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(color.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (operational) Icons.Rounded.VerifiedUser else Icons.Rounded.LinkOff,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (localRoot && !shell.ready) "Root 直连" else "Shell 通道",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(8.dp))
                    StatusPill(text = label, color = color)
                }
                Spacer(Modifier.height(3.dp))
                Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!operational) {
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "连接", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}

@Composable
private fun ChainCard(
    chain: ChainProgress,
    session: SessionState,
    skippedStage0: Boolean,
    rootAvailable: Boolean,
    engine: AcquireEngine,
) {
    val status = LocalStatusColors.current
    // 以 RootInspector 的实测结果为准：只要本次开机已经确认拿到 Root（哪怕 App 进程被系统回收后重新打开、
    // 或 Root 是设备上原本就有的），提权步骤就应显示为完成，不能停在 0/4。
    val rootDone = rootAvailable
    val isThirdPartyEngine = engine != AcquireEngine.BUILTIN &&
        (session.action == null || session.action == ExploitAction.FULL || session.action == ExploitAction.ROOT_SU)
    val steps = if (isThirdPartyEngine) {
        val staged = rootDone || chain.bridge ||
            (session.action == ExploitAction.FULL && session.engine == engine &&
                (session.phase == SessionPhase.RUNNING || session.phase == SessionPhase.SUCCESS || session.phase == SessionPhase.ROOT_SHELL))
        listOf(
            ChainStep("选档与暂存", "匹配本机内核配置档并暂存 ${engine.label} 引擎", staged),
            ChainStep("执行内核提权", "运行 ${engine.label} 引擎并加载 KernelSU", rootDone || chain.hook),
            ChainStep("确认 Root 权限", "确认 Root 权限并打开 Root shell", rootDone || chain.permissive || chain.rootShell),
        )
    } else {
        listOf(
            ChainStep(
                title = "建立临时通道",
                desc = if (skippedStage0) "本步骤在本机不适用，已自动跳过" else "标准方案的第一步，为后续提权做准备",
                done = if (rootDone) !skippedStage0 else chain.stage0 && !skippedStage0,
                skipped = skippedStage0,
            ),
            ChainStep("写入提权组件", "临时加载所需组件，不改动系统分区", rootDone || chain.bridge),
            ChainStep("触发内核提权", "通过系统进程加载内核模块", rootDone || chain.hook),
            ChainStep("完成 Root 提权", "确认 Root 权限并打开 Root shell", rootDone || chain.permissive || chain.rootShell),
        )
    }
    val activeSteps = steps.filter { !it.skipped }
    val activeIndex = when {
        rootDone -> -1
        !session.busy -> -1
        session.action == ExploitAction.SETUP -> if (!chain.stage0) 0 else -1
        session.action == ExploitAction.FULL || session.action == ExploitAction.STAGE1 || session.action == ExploitAction.ROOT_SU ->
            steps.indexOfFirst { !it.skipped && !it.done }
        else -> -1
    }
    val doneCount = activeSteps.count { it.done }
    DwCard(contentPadding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("提权进度", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            if (session.busy && activeIndex >= 0) {
                PulseDot(status.ok, 8)
                Spacer(Modifier.width(6.dp))
                val ordinal = activeSteps.indexOfFirst { it == steps[activeIndex] } + 1
                Text("第 $ordinal 步 / 共 ${activeSteps.size} 步", style = MaterialTheme.typography.labelSmall, color = status.ok)
            } else {
                Text(
                    "$doneCount/${activeSteps.size} 步完成",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (rootDone) status.ok else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        steps.forEachIndexed { index, step ->
            val skipped = step.skipped
            val done = step.done
            val active = session.busy && index == activeIndex
            Row(Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(24.dp)) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    done -> MaterialTheme.colorScheme.primary
                                    active -> status.ok.copy(alpha = 0.16f)
                                    else -> Color.Transparent
                                }
                            )
                            .border(
                                1.5.dp,
                                when {
                                    done -> MaterialTheme.colorScheme.primary
                                    active -> status.ok
                                    skipped -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                                    else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                                },
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            done -> Icon(Icons.Rounded.Check, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                            active -> PulseDot(status.ok, 8)
                            skipped -> Text("–", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            else -> Text("${index + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 10.sp)
                        }
                    }
                    if (index < steps.lastIndex) {
                        Box(
                            Modifier
                                .width(2.dp)
                                .height(26.dp)
                                .background(if (done) status.ok.copy(alpha = 0.7f) else MaterialTheme.colorScheme.outlineVariant)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(bottom = if (index < steps.lastIndex) 10.dp else 0.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            step.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = when {
                                done -> MaterialTheme.colorScheme.onSurface
                                active -> status.ok
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        )
                        if (skipped) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "已跳过",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(step.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ActionTile(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    DwCard(
        modifier = modifier.alpha(if (enabled) 1f else 0.5f),
        contentPadding = PaddingValues(15.dp),
        shape = RoundedCornerShape(24.dp),
        onClick = if (enabled) onClick else null,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.weight(1f))
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f), modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Spacer(Modifier.height(2.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun EnvironmentChips(state: UiState) {
    val d = state.device
    val k = d.kernel
    val status = LocalStatusColors.current
    val chips = buildList {
        add("KMI" to (k.kmi ?: "未匹配"))
        add("内核" to k.kernelShort)
        add("SELinux" to when (d.selinuxEnforcing) { true -> "Enforcing"; false -> "Permissive"; null -> "—" })
        add("页大小" to "${d.pageSize / 1024}K")
        add("kTLS" to when (d.ktlsLoaded) { true -> "已加载"; false -> "未加载"; null -> "—" })
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { (k1, v1) ->
                    val warn = (k1 == "页大小" && v1 != "4K") || (k1 == "KMI" && v1 == "未匹配") ||
                        (k1 == "SELinux" && v1 == "Permissive") || (k1 == "kTLS" && v1 == "未加载")
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(k1, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            v1,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (warn) status.warn else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (row.size < 3) repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun RecentLogs(state: UiState, onOpenConsole: () -> Unit) {
    val logs = state.logs.takeLast(4)
    DwCard(contentPadding = PaddingValues(16.dp), onClick = onOpenConsole) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("实时日志", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.weight(1f))
            Text("全部日志", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.height(10.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF06100C))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Column {
                if (logs.isEmpty()) {
                    MonoText("// 暂无日志", color = Color(0xFF6F8479), size = 11.sp)
                } else {
                    logs.forEach { entry ->
                        val color = when (entry.level) {
                            LogLevel.SUCCESS -> Mint
                            LogLevel.WARN -> Amber
                            LogLevel.ERROR -> Coral
                            LogLevel.INFO -> Sky
                            LogLevel.COMMAND -> Lime
                            LogLevel.APP -> Color(0xFFB7C7BF)
                            LogLevel.NORMAL -> Color(0xFFD7E4DC)
                        }
                        Text(
                            entry.text,
                            color = color,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DashboardScreen(
    state: UiState,
    onOpenConsole: () -> Unit,
    onOpenDevice: () -> Unit,
    onInputAction: () -> Unit,
    onConnectShell: () -> Unit,
    onRequestFull: () -> Unit,
    onCheckRoot: () -> Unit,
    onRunAction: (ExploitAction) -> Unit,
) {
    // 已经打开的 Root shell 不应锁死「恢复系统状态」：真正需要阻止恢复的是正在运行的提权 / 攻击链会话。
    val restoreBusy = (state.session.busy && !state.session.rootShellActive) || state.oneClickActive
    val skippedStage0 = state.stage0Skipped || state.shell.uid == 0 ||
        state.session.action == ExploitAction.STAGE1 ||
        (state.session.action == ExploitAction.ROOT_SU && !state.chain.stage0)
    val status = LocalStatusColors.current
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            HeroCard(
                state = state,
                onConnect = onConnectShell,
                onOneClick = onRequestFull,
                onOpenRootShell = { onRunAction(ExploitAction.ROOT_SU) },
                onOpenConsole = onOpenConsole,
            )
        }
        item { ChannelStrip(state, onConnect = onConnectShell) }
        item { SafetyWarningCard() }
        item {
            RootStatusCard(
                root = state.root,
                channelReady = state.shell.ready || state.root.available,
                onCheck = onCheckRoot,
            )
        }
        item {
            SectionLabel("快捷工具", trailing = "日常操作")
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionTile(
                    icon = Icons.Rounded.MonitorHeart,
                    tint = status.info,
                    title = "设备体检",
                    subtitle = "内核 / KMI / 环境",
                    enabled = true,
                    modifier = Modifier.weight(1f),
                    onClick = onOpenDevice,
                )
                ActionTile(
                    icon = Icons.Rounded.Restore,
                    tint = status.warn,
                    title = "恢复系统状态",
                    subtitle = when {
                        state.deployment.working -> "正在处理本地部署文件…"
                        restoreBusy -> "会话进行中 · 请先停止"
                        state.root.available && !state.shell.ready -> "可直接重启恢复"
                        !state.shell.ready -> "首次恢复需连接 Shell 通道"
                        else -> "恢复 / 重启 · 自动判断"
                    },
                    // Root shell 已打开时仍可进入恢复流程；只有提权/攻击链会话运行中、部署处理中或正在重启时禁用。
                    // 通道未连接也可以点，弹层会提示如何连接。
                    enabled = !restoreBusy && !state.deployment.working && !state.restoreCheck.rebooting,
                    modifier = Modifier.weight(1f),
                    onClick = { onRunAction(ExploitAction.RESTORE) },
                )
            }
        }
        item {
            SectionLabel("提权进度", trailing = if (state.oneClickActive) "自动流程进行中" else "自动适配")
        }
        item {
            val displayEngine = if ((state.session.busy || state.oneClickActive) && state.session.action == ExploitAction.FULL) {
                state.session.engine ?: state.acquireEngine
            } else {
                state.acquireEngine
            }
            ChainCard(
                chain = state.chain,
                session = state.session,
                skippedStage0 = skippedStage0,
                rootAvailable = state.root.available,
                engine = displayEngine,
            )
        }
        item {
            SectionLabel(
                "运行环境",
                trailing = when (state.device.source) {
                    "shell" -> "shell 实测"
                    "su" -> "本机 su 实测"
                    else -> "本地读取"
                },
            )
        }
        item { EnvironmentChips(state) }
        item {
            SectionLabel("最近日志")
        }
        item { RecentLogs(state, onOpenConsole) }
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "仅限自有设备与授权研究。内核漏洞利用可能导致设备崩溃或数据丢失，重启可恢复 SELinux。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                )
            }
        }
        item {
            GhostButton(text = "设置、更新与高级选项", onClick = onInputAction, modifier = Modifier.fillMaxWidth(), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
