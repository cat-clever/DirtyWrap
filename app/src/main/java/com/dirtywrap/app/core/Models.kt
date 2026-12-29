package com.dirtywrap.app.core

import android.os.Build

data class PathCheck(
    val path: String,
    val role: String,
    val exists: Boolean,
)

data class DeviceInfo(
    val loaded: Boolean = false,
    val kernel: KernelInfo = KernelInfo(),
    val model: String = Build.MODEL ?: "Unknown",
    val brand: String = Build.BRAND ?: "Unknown",
    val release: String = Build.VERSION.RELEASE ?: "?",
    val sdk: Int = Build.VERSION.SDK_INT,
    val fingerprint: String = "",
    val abi: String = "",
    val pageSize: Long = 4096L,
    val selinuxEnforcing: Boolean? = null,
    val selinuxContext: String? = null,
    val uidLine: String = "",
    val ktlsLoaded: Boolean? = null,
    val paths: List<PathCheck> = emptyList(),
    val source: String = "local",
    val error: String? = null,
)

/** DirtyWrap-Android 单文件二进制的子命令 */
enum class ExploitAction(
    val cli: String,
    val title: String,
    val short: String,
    val description: String,
) {
    FULL(
        cli = "full",
        title = "一键提权",
        short = "一键提权",
        description = "自动尝试可用方案；标准方案不适用时会自动切换备用方案，成功后自动确认 Root 并打开 Root shell。失败原因会完整记录在控制台。",
    ),
    SETUP(
        cli = "setup",
        title = "标准方案 · 仅建立通道",
        short = "setup",
        description = "高级排障：只尝试标准方案的第一步（建立临时通道并保存恢复快照），不继续提权。",
    ),
    STAGE1(
        cli = "stage1",
        title = "备用方案 · 内核提权",
        short = "stage1",
        description = "高级排障：跳过第一步，直接进行内核提权；成功后请回首页点「打开 Root shell」。日常使用请直接点「一键提权」。",
    ),
    RESTORE(
        cli = "restore",
        title = "恢复系统状态",
        short = "restore",
        description = "先检查当前状态：有 Root 时提示重启手机，标准方案有残留时执行 restore，已干净时不做任何操作。",
    ),
    SHELL_ID(
        cli = "shell id",
        title = "检测临时通道权限",
        short = "shell id",
        description = "高级排障：在标准方案建立的临时通道里执行 `id`，检查是否成功。",
    ),
    SHELL_INTERACTIVE(
        cli = "shell",
        title = "临时通道交互 shell",
        short = "shell",
        description = "高级排障：进入标准方案建立的临时通道命令行。日常提权后的命令请用「打开 Root shell」。",
    ),
    ROOT_SU(
        cli = "su",
        title = "打开 Root shell",
        short = "root shell",
        description = "打开 Root 命令行，可执行需要 Root 权限的命令。提权只在本次开机有效，重启手机后需重新提权。",
    ),
    ;

    val interactive: Boolean get() = this == FULL || this == SHELL_INTERACTIVE || this == ROOT_SU

    /** 直接启动系统 su，不经过 DirtyWrap 内置二进制 */
    val isSuShell: Boolean get() = this == ROOT_SU

    /** 日志与界面展示用的命令行 */
    val commandLine: String get() = if (isSuShell) "su" else "dw_netd_root_full $cli"
}

enum class SessionPhase {
    IDLE,
    PREPARING,
    RUNNING,
    ROOT_SHELL,
    SUCCESS,
    FAILED,
    STOPPED,
}

data class SessionState(
    val phase: SessionPhase = SessionPhase.IDLE,
    val action: ExploitAction? = null,
    /** 本次会话实际使用的取 Root 引擎（仅一键提权 FULL 会话赋值；避免后续切换下拉或运行其他命令时首页文案张冠李戴） */
    val engine: AcquireEngine? = null,
    val exitCode: Int? = null,
    val startedAt: Long = 0L,
    val finishedAt: Long = 0L,
) {
    val busy: Boolean
        get() = phase == SessionPhase.PREPARING ||
            phase == SessionPhase.RUNNING ||
            phase == SessionPhase.ROOT_SHELL

    val canInput: Boolean
        get() = (phase == SessionPhase.ROOT_SHELL && action == ExploitAction.FULL) ||
            (phase == SessionPhase.RUNNING && action == ExploitAction.SHELL_INTERACTIVE) ||
            (phase == SessionPhase.RUNNING && action == ExploitAction.ROOT_SU)

    /**
     * 当前是否停留在已打开的 Root 会话中：`su` 常驻（ROOT_SU）或 `full` 成功后的 Root shell。
     * 这类会话可以安全地先被关闭，再执行「恢复系统状态 / 重启」，因此不应阻止恢复入口。
     */
    val rootShellActive: Boolean
        get() = phase == SessionPhase.ROOT_SHELL ||
            (action == ExploitAction.ROOT_SU && phase == SessionPhase.RUNNING)
}

/** 攻击链 4 个可观察阶段（由日志关键字推进） */
data class ChainProgress(
    val stage0: Boolean = false,
    val bridge: Boolean = false,
    val hook: Boolean = false,
    val permissive: Boolean = false,
    val rootShell: Boolean = false,
)

data class ShellChannel(
    val binding: Boolean = false,
    val granted: Boolean = false,
    val sheveryInstalled: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuPackage: String? = null,
    /** Shizuku / Shevery 服务进程自身的 uid：2000 = shell，0 = root，-1 = 未知 */
    val uid: Int = -1,
) {
    val ready: Boolean get() = binding && granted

    /** 通道身份的展示文案，避免把 root 模式的服务误标成 uid 2000 */
    val uidLabel: String
        get() = when (uid) {
            0 -> "uid 0 (root)"
            2000 -> "uid 2000 (shell)"
            -1 -> "Shizuku 服务进程"
            else -> "uid $uid"
        }
}

enum class LogLevel { NORMAL, INFO, SUCCESS, WARN, ERROR, COMMAND, APP }

data class LogEntry(
    val id: Long,
    val time: Long,
    val text: String,
    val level: LogLevel,
)

/**
 * 本地部署文件状态。
 * - DIR：App 释放二进制的目录 `/data/local/tmp/dwroot_app`（二进制 + 运行日志）
 * - RUNTIME_DIR：上游二进制运行时生成的 `/data/local/tmp/dwroot`（iptables 快照、bootstrap、ksud 等）
 * 两者都在应用私有目录之外，卸载 App 时系统不会清理。
 */
data class PayloadDeployment(
    val checked: Boolean = false,
    val checking: Boolean = false,
    /** 正在执行校验/清理操作 */
    val working: Boolean = false,
    /** 应用安装目录中存在内置二进制 libdwroot.so */
    val deployed: Boolean = false,
    /** 内置二进制的 sha256 与校验值一致 */
    val verified: Boolean = false,
    val sizeBytes: Long = 0L,
    /** 内置二进制的实际安装路径（applicationInfo.nativeLibraryDir/libdwroot.so） */
    val binPath: String = "",
    /** 应用专属日志目录的实际路径，供界面展示 */
    val logDir: String? = null,
    /** 应用专属日志目录（getExternalFilesDir("logs")）中的日志数量与大小，随 App 卸载自动删除 */
    val logCount: Int = 0,
    val logBytes: Long = 0L,
    /** 旧版本遗留的 /data/local/tmp/dwroot_app 目录（二进制、旧日志等） */
    val legacyCount: Int = 0,
    val legacyBytes: Long = 0L,
    /** 上游运行目录 /data/local/tmp/dwroot 中的标准方案（Stage 0）有效快照是否完整存在（可执行 restore） */
    val runtimePresent: Boolean = false,
    /** 是否检测到标准方案监听器或认证 token 残留但缺少完整快照（需重启恢复） */
    val stage0Orphan: Boolean = false,
    val runtimeBytes: Long = 0L,
    val error: String? = null,
)

/**
 * root 实测状态：经 Shizuku/Shevery 的 shell 通道执行 /system/bin/su，
 * 解析 id / getenforce 的真实输出。每次检测都会重新执行 su，不复用旧结果。
 */
data class RootStatus(
    val checking: Boolean = false,
    val checked: Boolean = false,
    val available: Boolean = false,
    val uid: Int? = null,
    val uidLine: String? = null,
    val context: String? = null,
    val selinuxEnforcing: Boolean? = null,
    val suPath: String? = null,
    /** 本次 Root 是否由 App 进程直连本机 /system/bin/su 确认（false 表示经 Shizuku Shell 通道或未确认） */
    val viaLocalSu: Boolean = false,
    val detail: String? = null,
    val checkedAt: Long = 0L,
) {
    val selinuxLabel: String
        get() = when (selinuxEnforcing) {
            true -> "Enforcing"
            false -> "Permissive"
            null -> "未知"
        }

    /** 卡片右上角的短状态 */
    val badge: String
        get() = when {
            checking -> "检测中"
            available -> "已获取"
            checked -> "未获取"
            else -> "未检测"
        }
}

/**
 * 「恢复系统状态」确认弹层的状态。
 * 点击恢复入口后会重新检测 Root 与运行目录，再按结果给出不同建议：
 * - rebootNeeded：Root 仍在内核内存中，restore 无法彻底清除，只有重启才能完全恢复；
 * - runtimePresent：未检测到 Root，但标准方案的临时通道 / iptables 快照仍在，直接 restore 即可；
 * - 两者都为 false 且 uncertain 为 false：系统已是干净状态，无需恢复或重启；
 * - uncertain：Shell 通道断开、检测超时或读取失败，无法判断。
 */
data class RestoreDialogState(
    val visible: Boolean = false,
    val preparing: Boolean = false,
    val rebootNeeded: Boolean = false,
    val runtimePresent: Boolean = false,
    val stage0Orphan: Boolean = false,
    /** UHIDRoot 在本次开机写下了 PARKED 护栏（内核可能仍有驻留 anchor/holder），需重启清理 */
    val uhidParked: Boolean = false,
    /** KernelSU Preload（CVE-2026-43499）在本次开机尝试过触发（失败尝试可能残留污染内核状态，同一开机禁止再次触发） */
    val ksupAttempted: Boolean = false,
    /** 当前是否具备自动下发重启指令的通道（Shell 通道或本机 su）；离线命中本地 PARKED 时为 false，提示手动重启 */
    val canAutoReboot: Boolean = true,
    val uncertain: Boolean = false,
    val rebooting: Boolean = false,
)

enum class ThemeMode { SYSTEM, DARK, LIGHT }
