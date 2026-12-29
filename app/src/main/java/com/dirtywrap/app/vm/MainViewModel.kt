package com.dirtywrap.app.vm

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dirtywrap.app.BuildConfig
import com.dirtywrap.app.core.AcquireEngine
import com.dirtywrap.app.core.AcquireEngineRunner
import com.dirtywrap.app.core.AppUpdater
import com.dirtywrap.app.core.BuiltinZygiskState
import com.dirtywrap.app.core.ChainProgress
import com.dirtywrap.app.core.DeployResult
import com.dirtywrap.app.core.DeviceInfo
import com.dirtywrap.app.core.DeviceInspector
import com.dirtywrap.app.core.EngineLaunch
import com.dirtywrap.app.core.ExploitAction
import com.dirtywrap.app.core.KsuFeatureIds
import com.dirtywrap.app.core.KsuModule
import com.dirtywrap.app.core.KsuModuleManager
import com.dirtywrap.app.core.KsuNative
import com.dirtywrap.app.core.LocalSuBackend
import com.dirtywrap.app.core.LogEntry
import com.dirtywrap.app.core.LogLevel
import com.dirtywrap.app.core.ManagedApp
import com.dirtywrap.app.core.ModuleManagerState
import com.dirtywrap.app.core.ModuleOpSession
import com.dirtywrap.app.core.PayloadDeployment
import com.dirtywrap.app.core.PayloadStore
import com.dirtywrap.app.core.RestoreDialogState
import com.dirtywrap.app.core.RootInspector
import com.dirtywrap.app.core.RootManagerState
import com.dirtywrap.app.core.RootStatus
import com.dirtywrap.app.core.SessionPhase
import com.dirtywrap.app.core.SessionState
import com.dirtywrap.app.core.ShellBackend
import com.dirtywrap.app.core.ShellChannel
import com.dirtywrap.app.core.ShellResult
import com.dirtywrap.app.core.ShizukuBackend
import com.dirtywrap.app.core.ThemeMode
import com.dirtywrap.app.core.UpdatePhase
import com.dirtywrap.app.core.UpdateState
import com.dirtywrap.app.core.exec
import com.dirtywrap.app.core.isProcessAlive
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.lang.reflect.InvocationTargetException
import java.text.SimpleDateFormat
import java.security.MessageDigest
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class UiState(
    val shell: ShellChannel = ShellChannel(),
    val device: DeviceInfo = DeviceInfo(),
    val scanning: Boolean = false,
    val lastScanAt: Long = 0L,
    val session: SessionState = SessionState(),
    val chain: ChainProgress = ChainProgress(),
    /** 经 su 实测的 root 状态（自动 + 手动刷新） */
    val root: RootStatus = RootStatus(),
    /** 一键提权自动流程进行中（含自动回退 Stage 1 与确认 Root 权限） */
    val oneClickActive: Boolean = false,
    /** 一键提权中检测到 Stage 0 不可用，已自动改用 Stage 1 */
    val stage0Skipped: Boolean = false,
    /** 「一键提权」使用的取 Root 引擎（默认 DirtyWrap 内置方案） */
    val acquireEngine: AcquireEngine = AcquireEngine.BUILTIN,
    val logs: List<LogEntry> = emptyList(),
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = false,
    val keepScreenOn: Boolean = true,
    /** 部署目录与上游运行目录的当前状态（设置 → 本地部署） */
    val deployment: PayloadDeployment = PayloadDeployment(),
    /** 「恢复系统状态」确认弹层：检测中 / 需重启 / 可 restore / 已干净 / 无法判断 */
    val restoreCheck: RestoreDialogState = RestoreDialogState(),
    /** Root 管理（应用授权 / 隐藏痕迹） */
    val rootManager: RootManagerState = RootManagerState(),
    /** KernelSU 模块管理 */
    val modules: ModuleManagerState = ModuleManagerState(),
    /** 应用更新（GitHub Releases + 可选加速代理） */
    val update: UpdateState = UpdateState(),
    /** 无 Root 时等待系统安装器拉起的本地 APK 路径 */
    val pendingSystemInstallApk: String? = null,
    val toast: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        const val REQUEST_CODE = 10031
        const val PREFS = "dirtywrap_prefs"
        const val KEY_THEME = "theme_mode"
        const val KEY_DYNAMIC = "dynamic_color"
        const val KEY_KEEP_SCREEN = "keep_screen_on"
        const val KEY_KSU_REGISTERED = "ksu_manager_registered"
        const val KEY_TAB = "last_tab"
        const val KEY_ROOT_EXCLUDE_SYSTEM = "root_exclude_system"
        const val KEY_UPDATE_PROXY = "update_proxy_url"
        /** 提权进度持久化（同一次开机内跨进程保留；重启后 boot_id 变化自动作废） */
        const val KEY_CHAIN_BOOT = "chain_boot_id"
        const val KEY_CHAIN_STATE = "chain_state"
        const val KEY_STAGE0_SKIPPED = "stage0_skipped"
        const val KEY_ACQUIRE_ENGINE = "acquire_engine"
        const val MAX_LOGS = 4000
        const val SHEVERY_PKG = "com.hamondev.shevery"
        private val ANSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
        val SHIZUKU_PKGS = listOf(
            "moe.shizuku.privileged.api",
            "rikka.shizuku.privileged.api",
        )
    }

    private val prefs = application.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 当前开机的 boot_id；读不到时返回空串（此时不恢复、不保存进度，避免跨重启显示陈旧状态） */
    private fun currentBootId(): String = runCatching {
        java.io.File("/proc/sys/kernel/random/boot_id").readText().trim()
    }.getOrDefault("")

    /** 保存提权进度与本次开机绑定：同一开机内 App 被回收/重启后仍能还原真实进度 */
    private fun saveProgress(chain: ChainProgress, stage0Skipped: Boolean) {
        val boot = currentBootId()
        if (boot.isEmpty()) return
        val bits = listOf(chain.stage0, chain.bridge, chain.hook, chain.permissive, chain.rootShell)
            .joinToString(",") { if (it) "1" else "0" }
        prefs.edit()
            .putString(KEY_CHAIN_BOOT, boot)
            .putString(KEY_CHAIN_STATE, bits)
            .putBoolean(KEY_STAGE0_SKIPPED, stage0Skipped)
            .apply()
    }

    /** 读取本次开机的持久化进度；boot_id 不一致（已重启）或数据损坏时返回初始值 */
    private fun loadProgress(): Pair<ChainProgress, Boolean> {
        val boot = currentBootId()
        if (boot.isEmpty() || prefs.getString(KEY_CHAIN_BOOT, null) != boot) return ChainProgress() to false
        val bits = prefs.getString(KEY_CHAIN_STATE, null)?.split(",") ?: return ChainProgress() to false
        if (bits.size != 5) return ChainProgress() to false
        val chain = ChainProgress(
            stage0 = bits[0] == "1",
            bridge = bits[1] == "1",
            hook = bits[2] == "1",
            permissive = bits[3] == "1",
            rootShell = bits[4] == "1",
        )
        return chain to prefs.getBoolean(KEY_STAGE0_SKIPPED, false)
    }

    private val backend: ShellBackend = ShizukuBackend()
    /** 获取 Root 后使用的本机 su 直连后端（不再依赖 Shizuku / ADB shell） */
    private val localSu = LocalSuBackend()
    private val payloadStore = PayloadStore(application)
    private val logId = AtomicLong(0L)
    private val scanInProgress = AtomicBoolean(false)
    private val rootCheckInProgress = AtomicBoolean(false)
    private val rootCheckPending = AtomicBoolean(false)
    private val rootCheckPendingAnnounce = AtomicBoolean(false)
    private val localSuConfirmed = AtomicBoolean(false)
    private val outputStreamOpened = AtomicBoolean(false)
    private val deploymentChecking = AtomicBoolean(false)
    private val deploymentRefreshPending = AtomicBoolean(false)
    private val rootManagerLoading = AtomicBoolean(false)
    private val rootManagerRefreshPending = AtomicBoolean(false)
    private val rootManagerActivating = AtomicBoolean(false)
    private val restartingApp = AtomicBoolean(false)
    private val moduleLoading = AtomicBoolean(false)
    private val moduleRefreshPending = AtomicBoolean(false)
    private val softRebootRunning = AtomicBoolean(false)
    private val zygiskBusy = AtomicBoolean(false)
    private val inputMutex = Mutex()
    private val rootCheckMutex = Mutex()
    private val deploymentMutex = Mutex()

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    @Volatile
    private var process: Process? = null
    @Volatile
    private var stopRequested = false
    @Volatile
    private var interactiveCommandSent = false
    @Volatile
    private var sawProcessOutput = false
    /** 当前会话是否属于「一键提权」自动流程（full → stage1 → 打开 Root shell） */
    @Volatile
    private var oneClickFlow = false
    /** 本次 full 会话是否因 Stage 0 失败而退出（用于自动回退 Stage 1） */
    @Volatile
    private var stage0FailedInSession = false
    /** 本次 full 会话是否命中非 Stage 0 致命前置错误（如非 4K 页、并发锁冲突、快照损坏），命中时不盲目回退 Stage 1 */
    @Volatile
    private var fatalPreflightFailureInSession = false
    private var sessionJob: Job? = null
    private var pumpJob: Job? = null
    private var restoreJob: Job? = null
    private var verifyJob: Job? = null
    private var moduleOpJob: Job? = null
    private var updateJob: Job? = null

    private val binderReceived = Shizuku.OnBinderReceivedListener {
        viewModelScope.launch(Dispatchers.IO) {
            refreshShell()
            if (_state.value.shell.ready) {
                if (_state.value.device.source != "shell") scanDevice()
                refreshDeployment()
            }
            checkRoot(announce = false)
        }
    }
    private val binderDead = Shizuku.OnBinderDeadListener {
        _state.update { it.copy(shell = it.shell.copy(binding = false, granted = false, uid = -1)) }
        if (_state.value.root.available) {
            // 若 Root 仅经 Shizuku 通道测得、App 进程直连 su 未曾确认，断开后立刻重测本机 su，避免虚假保持「已获取 Root」。
            if (!localSuConfirmed.get()) {
                checkRoot(announce = false)
            }
        } else {
            _state.update {
                it.copy(root = RootStatus(checked = false, detail = "Shizuku 服务已断开，连接后自动检测"))
            }
        }
        if (_state.value.session.busy) {
            appendLog("[通道] Shizuku binder 已断开，会话可能失效", LogLevel.WARN)
        }
    }
    private val permissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQUEST_CODE) {
            viewModelScope.launch(Dispatchers.IO) {
                refreshShell()
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    appendLog("[通道] 已获得 Shizuku shell 权限", LogLevel.SUCCESS)
                    scanDevice()
                    checkRoot(announce = false)
                    refreshDeployment()
                } else {
                    appendLog("[通道] 用户拒绝了 Shizuku 权限", LogLevel.WARN)
                }
            }
        }
    }

    init {
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceived) }
        runCatching { Shizuku.addBinderDeadListener(binderDead) }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }

        val mode = runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, ThemeMode.DARK.name) ?: ThemeMode.DARK.name) }
            .getOrDefault(ThemeMode.DARK)
        val (savedChain, savedSkipped) = loadProgress()
        _state.update {
            it.copy(
                themeMode = mode,
                dynamicColor = prefs.getBoolean(KEY_DYNAMIC, false),
                keepScreenOn = prefs.getBoolean(KEY_KEEP_SCREEN, true),
                chain = savedChain,
                stage0Skipped = savedSkipped,
                acquireEngine = AcquireEngine.fromKey(prefs.getString(KEY_ACQUIRE_ENGINE, AcquireEngine.BUILTIN.key)),
                rootManager = it.rootManager.copy(
                    excludeSystem = prefs.getBoolean(KEY_ROOT_EXCLUDE_SYSTEM, false),
                ),
                update = it.update.copy(
                    proxyUrl = prefs.getString(KEY_UPDATE_PROXY, "") ?: "",
                ),
            )
        }

        viewModelScope.launch(Dispatchers.IO) {
            val local = runCatching { DeviceInspector.localSnapshot() }.getOrDefault(DeviceInfo())
            _state.update { if (it.device.source != "local") it else it.copy(device = local) }
            refreshShell()
            if (backend.ready()) {
                scanDevice()
                refreshDeployment()
            } else {
                // 即使没有 Shizuku，只要本机 su 可用（已获取 Root），也应立即检测出来
                checkRoot(announce = false)
            }
        }
        appendLog("DirtyWrap 就绪 · 参考 DirtyWrap-Android (GPL-2.0) 实现", LogLevel.APP)
    }

    override fun onCleared() {
        super.onCleared()
        restoreJob?.cancel()
        verifyJob?.cancel()
        moduleOpJob?.cancel()
        updateJob?.cancel()
        runCatching { Shizuku.removeBinderReceivedListener(binderReceived) }
        runCatching { Shizuku.removeBinderDeadListener(binderDead) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        sessionJob?.cancel()
        runCatching { process?.destroy() }
    }

    // ───────────────────────── 日志 ─────────────────────────

    private fun appendLog(text: String, level: LogLevel = LogLevel.NORMAL) {
        val entry = LogEntry(id = logId.incrementAndGet(), time = System.currentTimeMillis(), text = text, level = level)
        _state.update { current ->
            val list = if (current.logs.size >= MAX_LOGS) {
                current.logs.subList(current.logs.size - MAX_LOGS + 400, current.logs.size) + entry
            } else {
                current.logs + entry
            }
            current.copy(logs = list)
        }
    }

    private fun classify(line: String): LogLevel {
        val trimmedEnd = line.trimEnd('\r')
        val t = trimmedEnd.trim()
        return when {
            t.startsWith("[+]") || t.startsWith("[✓]") -> LogLevel.SUCCESS
            t.startsWith("[-]") || t.startsWith("[error]", true) || t.startsWith("[x]", true) -> LogLevel.ERROR
            t.startsWith("[!]") || (t.contains("failed", true) && !t.contains("logd", true)) -> LogLevel.WARN
            t.startsWith("[*]") || t.startsWith("===") || t.startsWith("»") || t.startsWith("--->") -> LogLevel.INFO
            t.startsWith("root@") || trimmedEnd.endsWith("# ") || t == "#" -> LogLevel.COMMAND
            t.startsWith("[dirtywrap]") -> LogLevel.APP
            else -> LogLevel.NORMAL
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList()) }
        appendLog("日志已清空", LogLevel.APP)
    }

    fun logsAsText(): String {
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val exportFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
        val snapshot = _state.value
        val sb = StringBuilder()
        sb.appendLine("# DirtyWrap 会话日志")
        sb.appendLine("# device: ${snapshot.device.model} / kernel ${snapshot.device.kernel.release}")
        sb.appendLine("# exported: ${exportFmt.format(Date())}")
        sb.appendLine()
        snapshot.logs.forEach { e ->
            val ts = fmt.format(Date(e.time))
            sb.appendLine("[$ts] ${e.text}")
        }
        return sb.toString()
    }

    fun consumeToast(message: String? = null) = _state.update {
        if (message == null || it.toast == message) it.copy(toast = null) else it
    }

    // ───────────────────────── 本地部署文件状态 ─────────────────────────

    private suspend fun inspectDeploymentSafely(): PayloadDeployment = try {
        if (backend.ready()) {
            payloadStore.inspect(backend)
        } else {
            PayloadDeployment(checked = false)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        PayloadDeployment(checked = true, error = "读取部署状态失败：${t.javaClass.simpleName} ${t.message ?: ""}")
    }

    /** 串行化的只读部署/残留检测：供 refreshDeployment 与 requestRestoreCheck 共用，避免互相覆盖 */
    private suspend fun runFreshDeploymentInspect(): PayloadDeployment = deploymentMutex.withLock {
        if (!_state.value.shell.ready) {
            val empty = PayloadDeployment(checked = false)
            _state.update { it.copy(deployment = empty) }
            return@withLock empty
        }
        _state.update { it.copy(deployment = it.deployment.copy(checking = true, error = null)) }
        try {
            val result = inspectDeploymentSafely()
            val finalState = if (_state.value.shell.ready) {
                result.copy(checking = false)
            } else {
                PayloadDeployment(checked = false)
            }
            _state.update { it.copy(deployment = finalState) }
            finalState
        } finally {
            _state.update { if (it.deployment.checking) it.copy(deployment = it.deployment.copy(checking = false)) else it }
        }
    }

    /** 重新检查内置二进制、应用专属日志与运行目录残留（只读，并发时合并补刷） */
    fun refreshDeployment() {
        if (!deploymentChecking.compareAndSet(false, true)) {
            deploymentRefreshPending.set(true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var rerun = false
            try {
                runFreshDeploymentInspect()
            } finally {
                deploymentChecking.set(false)
                rerun = deploymentRefreshPending.getAndSet(false)
            }
            if (rerun) refreshDeployment()
        }
    }

    // ───────────────────────── 通道 ─────────────────────────

    /**
     * 以 root 身份执行一次性命令：优先使用 App 进程直连的本机 su；
     * 仅在本机 su 不可用或执行失败（非超时）且 Shizuku/Shevery 仍然在线时，回退到 shell 通道。
     */
    private suspend fun execSu(command: String, timeoutMs: Long = 15_000L): ShellResult {
        if (localSu.ready()) {
            val direct = localSu.exec(command, timeoutMs)
            if (direct.exitCode == 0 || direct.timedOut || !_state.value.shell.ready) return direct
        }
        if (_state.value.shell.ready) {
            return backend.exec("exec /system/bin/su -c ${shellQuote(command)}", timeoutMs)
        }
        return localSu.exec(command, timeoutMs)
    }

    fun packageInstalled(pkg: String): Boolean = runCatching {
        val app = getApplication<Application>()
        @Suppress("DEPRECATION")
        app.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    suspend fun refreshShell() = withContext(Dispatchers.IO) {
        val binding = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        var granted = false
        var uid = -1
        if (binding) {
            granted = runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
            // 服务进程 uid：adb/无线调试启动的 Shizuku 为 2000 (shell)；以 root 启动时为 0。
            uid = runCatching { Shizuku.getUid() }.getOrDefault(-1)
        }
        val shevery = packageInstalled(SHEVERY_PKG)
        val shizukuPkg = SHIZUKU_PKGS.firstOrNull { packageInstalled(it) }
        _state.update {
            it.copy(
                shell = ShellChannel(
                    binding = binding,
                    granted = granted,
                    sheveryInstalled = shevery,
                    shizukuInstalled = shizukuPkg != null,
                    shizukuPackage = shizukuPkg,
                    uid = uid,
                )
            )
        }
    }

    /** 相当于 adb 授权：Shizuku 允许应用以 shell 身份运行命令 */
    fun requestShellPermission() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshShell()
            val channel = _state.value.shell
            if (!channel.binding) {
                appendLog("[通道] 未检测到 Shizuku/Shevery 服务，请先启动服务", LogLevel.ERROR)
                _state.update { it.copy(toast = "未检测到 Shizuku 服务，请先启动 Shevery/Shizuku") }
                return@launch
            }
            if (channel.granted) {
                _state.update { it.copy(toast = "Shell 通道已就绪 · ${channel.uidLabel}") }
                return@launch
            }
            runCatching {
                if (Shizuku.shouldShowRequestPermissionRationale()) {
                    appendLog("[通道] 请在系统弹窗中允许 shell 权限", LogLevel.INFO)
                }
                Shizuku.requestPermission(REQUEST_CODE)
            }.onFailure { t ->
                appendLog("[通道] 请求权限失败: ${t.message}", LogLevel.ERROR)
            }
        }
    }

    // ───────────────────────── 设备体检 ─────────────────────────

    fun scanDevice(refreshRoot: Boolean = true) {
        if (!scanInProgress.compareAndSet(false, true)) return
        _state.update { it.copy(scanning = true) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                refreshShell()
                val base = runCatching { DeviceInspector.localSnapshot() }.getOrDefault(DeviceInfo())
                val full = when {
                    _state.value.shell.ready ->
                        runCatching { DeviceInspector.shellSnapshot(backend, base, source = "shell") }.getOrElse { t ->
                            base.copy(error = t.message ?: "shell 读取异常")
                        }
                    _state.value.root.available || localSuConfirmed.get() ->
                        runCatching { DeviceInspector.shellSnapshot(localSu, base, source = "su") }.getOrElse { t ->
                            base.copy(error = t.message ?: "su 读取异常")
                        }
                    else -> base
                }
                _state.update { it.copy(device = full, scanning = false, lastScanAt = System.currentTimeMillis()) }
                val k = full.kernel
                val verdict = when (k.inAffectedRange) {
                    true -> "内核 ${k.display} 处于 DirtyWrap 受影响范围（${k.rangeNote}）"
                    false -> "内核 ${k.display} 不在受影响范围（${k.rangeNote}）"
                    else -> "内核 ${k.display}：${k.rangeNote}"
                }
                appendLog("[体检] $verdict", if (k.inAffectedRange == true) LogLevel.INFO else LogLevel.WARN)
                full.kernel.kmi?.let {
                    appendLog("[体检] 匹配 KMI: $it${if (k.kmiGuessed) "（启发式推断）" else ""}", LogLevel.INFO)
                }
                // 体检顺带刷新 root 实测状态（由 checkRoot 自动触发的补检不再回环调用）
                if (refreshRoot) checkRoot(announce = false)
            } finally {
                _state.update { if (it.scanning) it.copy(scanning = false) else it }
                scanInProgress.set(false)
            }
        }
    }

    // ───────────────────────── root 检测 ─────────────────────────

    /**
     * 实时检测设备当前是否已获取 root：优先让 App 进程直接执行本机 /system/bin/su（不嵌套调用 su），
     * 本机 su 不可用且 shell 通道在线时再通过 Shizuku/Shevery 普通 sh 执行 RootInspector.SCRIPT。
     * 只读探测，不修改系统状态；并发调用时置 pending 并在当前检测结束后自动补刷一次。
     *
     * @param announce true = 用户手动触发，结果写入日志并弹 toast；false = 自动静默刷新
     */
    fun checkRoot(announce: Boolean = true) {
        if (!rootCheckInProgress.compareAndSet(false, true)) {
            if (announce) rootCheckPendingAnnounce.set(true)
            rootCheckPending.set(true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var rerun = false
            var rerunAnnounce = false
            try {
                runFreshRootCheck(announce)
            } finally {
                rootCheckInProgress.set(false)
                rerun = rootCheckPending.getAndSet(false)
                rerunAnnounce = rootCheckPendingAnnounce.getAndSet(false)
            }
            if (rerun) checkRoot(announce = rerunAnnounce)
        }
    }

    /**
     * 串行化的全新 Root 实测：若有旧的检测在执行，会等旧检测结束后再发起一次全新探测，
     * 避免一键提权收尾或恢复检测误读旧的探测结果；检测期间保留上次 Root 状态防止 UI 闪烁。
     */
    private suspend fun runFreshRootCheck(announce: Boolean): RootStatus = rootCheckMutex.withLock {
        val wasAvailable = _state.value.root.available
        _state.update { it.copy(root = it.root.copy(checking = true)) }
        try {
            var directResult: ShellResult? = null
            var status: RootStatus? = null
            val hasLocalSuFile = localSu.ready()
            if (hasLocalSuFile) {
                directResult = try {
                    localSu.exec(RootInspector.DIRECT_SCRIPT, RootInspector.TIMEOUT_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    ShellResult(
                        exitCode = -1,
                        stdout = "",
                        stderr = "su 执行异常: ${t.javaClass.simpleName} ${t.message ?: ""}".trim(),
                    )
                }
                val parsedDirect = RootInspector.parse(directResult)
                if (parsedDirect.available) {
                    localSuConfirmed.set(true)
                    status = parsedDirect.copy(viaLocalSu = true)
                } else {
                    localSuConfirmed.set(false)
                    status = parsedDirect
                }
            } else {
                localSuConfirmed.set(false)
            }

            if (status?.available != true && directResult?.timedOut != true && _state.value.shell.ready) {
                val shellResult = try {
                    backend.exec(RootInspector.SCRIPT, RootInspector.TIMEOUT_MS)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    ShellResult(
                        exitCode = -1,
                        stdout = "",
                        stderr = "su 执行异常: ${t.javaClass.simpleName} ${t.message ?: ""}".trim(),
                    )
                }
                status = RootInspector.parse(shellResult).copy(viaLocalSu = false)
            }

            var finalStatus = status ?: RootStatus(
                checked = true,
                available = false,
                detail = "未获取 Root；首次提权需连接 Shizuku / Shevery 运行通道",
                checkedAt = System.currentTimeMillis(),
            )
            if (!finalStatus.available && !_state.value.shell.ready) {
                finalStatus = finalStatus.copy(
                    detail = if (!hasLocalSuFile) {
                        "未获取 Root；首次提权需连接 Shizuku / Shevery 运行通道"
                    } else {
                        "本机 su 无权限（${finalStatus.detail ?: "被拒绝"}）；首次提权或连接需启动 Shizuku / Shevery"
                    },
                )
            }
            _state.update { it.copy(root = finalStatus) }
            val summary = RootInspector.describe(finalStatus)
            if (announce) {
                appendLog("[Root 检测] $summary", if (finalStatus.available) LogLevel.SUCCESS else LogLevel.WARN)
                _state.update { it.copy(toast = summary) }
            } else if (finalStatus.available && !wasAvailable) {
                // 自动检测从「未获取」变为「已获取」时记一条日志（例如刚跑完 Stage 1）
                appendLog("[Root 检测] $summary", LogLevel.SUCCESS)
            }
            // 仅在 Root 状态首次从不可用变为可用且无 Shizuku 时补一次完整体检，
            // 且不再回环触发 checkRoot，避免 su 体检偶发失败时形成 scanDevice ↔ checkRoot 死循环。
            if (finalStatus.available && !wasAvailable && !_state.value.shell.ready && _state.value.device.source == "local") {
                scanDevice(refreshRoot = false)
            }
            finalStatus
        } finally {
            _state.update { if (it.root.checking) it.copy(root = it.root.copy(checking = false)) else it }
        }
    }

    // ───────────────────────── 执行 ─────────────────────────

    fun runExploit(action: ExploitAction) {
        if (_state.value.deployment.working) {
            _state.update { it.copy(toast = "正在处理本地部署文件，请稍候") }
            return
        }
        if (_state.value.session.busy || _state.value.oneClickActive) {
            _state.update { it.copy(toast = "已有会话正在运行，请先停止或等待完成") }
            return
        }
        val s = _state.value
        val localRootShell = action.isSuShell && (s.root.available || localSuConfirmed.get() || localSu.ready())
        if (!s.shell.ready && !localRootShell) {
            _state.update { it.copy(toast = "Shell 通道未就绪，请先连接 Shizuku/Shevery") }
            return
        }
        // 「full」= 一键提权：选中的引擎不是内置方案时，整条链路交给该引擎，失败不回退内置 Stage 1。
        if (action == ExploitAction.FULL && s.acquireEngine != AcquireEngine.BUILTIN) {
            startEngineSession(s.acquireEngine)
            return
        }
        // 内置方案：自动流程（Stage 0 不可用时由 finishSession 自动回退 Stage 1）
        startSession(action, oneClick = action == ExploitAction.FULL)
    }

    /** 切换「一键提权」使用的取 Root 引擎；会话进行中不允许切换。 */
    fun setAcquireEngine(engine: AcquireEngine) {
        if (_state.value.session.busy || _state.value.oneClickActive) {
            _state.update { it.copy(toast = "会话进行中，请先停止或等待结束后再切换取 Root 引擎") }
            return
        }
        prefs.edit().putString(KEY_ACQUIRE_ENGINE, engine.key).apply()
        _state.update { it.copy(acquireEngine = engine, toast = "取 Root 引擎已切换为：${engine.label}") }
        appendLog("[引擎] 一键提权引擎切换为 ${engine.label}：${engine.summary}", LogLevel.INFO)
    }

    // ───────────────────────── 其他取 Root 引擎 ─────────────────────────

    /**
     * 用选定的第三方引擎执行「一键提权」：准备（选档 + 暂存）→ 启动 → 等待退出码 → 确认 Root → 打开 Root shell。
     * 引擎之间不做自动回退：失败时保留原因并提示用户切换引擎或改用内置方案。
     */
    private fun startEngineSession(engine: AcquireEngine) {
        oneClickFlow = true
        stage0FailedInSession = false
        fatalPreflightFailureInSession = false
        stopRequested = false
        interactiveCommandSent = false
        sawProcessOutput = false
        outputStreamOpened.set(false)
        _state.update {
            it.copy(
                session = SessionState(
                    phase = SessionPhase.PREPARING,
                    action = ExploitAction.FULL,
                    engine = engine,
                    startedAt = System.currentTimeMillis(),
                ),
                chain = ChainProgress(),
                oneClickActive = true,
                stage0Skipped = false,
            )
        }
        appendLog("⏳ 一键提权开始：使用 ${engine.label} 引擎（${engine.summary}），请保持解锁…", LogLevel.INFO)
        sessionJob = viewModelScope.launch(Dispatchers.IO) {
            val launch = try {
                AcquireEngineRunner.prepare(getApplication(), backend, engine, ::appendLog)
            } catch (e: CancellationException) {
                if (stopRequested) finishEngineSession(engine, null, null, null)
                throw e
            } catch (t: Throwable) {
                appendLog("[${engine.label}] 引擎准备异常: ${t.javaClass.simpleName} ${t.message ?: ""}".trim(), LogLevel.ERROR)
                finishEngineSession(engine, null, null, "引擎准备异常")
                return@launch
            }
            if (stopRequested) {
                AcquireEngineRunner.cleanupStaging(getApplication(), backend)
                finishEngineSession(engine, null, null, null)
                return@launch
            }
            if (launch == null) {
                finishEngineSession(engine, null, null, "引擎准备未通过（详情见控制台日志）")
                return@launch
            }
            _state.update { it.copy(session = it.session.copy(phase = SessionPhase.RUNNING)) }
            val p = try {
                backend.open(launch.command)
            } catch (e: CancellationException) {
                AcquireEngineRunner.cleanupStaging(getApplication(), backend)
                if (stopRequested) finishEngineSession(engine, launch, null, null)
                throw e
            } catch (t: Throwable) {
                val cause = (t as? InvocationTargetException)?.targetException ?: t.cause ?: t
                appendLog("[${engine.label}] 无法启动进程: ${cause.javaClass.simpleName} ${cause.message ?: ""}".trim(), LogLevel.ERROR)
                AcquireEngineRunner.cleanupStaging(getApplication(), backend)
                finishEngineSession(engine, launch, null, "无法启动进程")
                return@launch
            }
            process = p
            if (stopRequested || !isActive) {
                runCatching { p.destroy() }
                if (process === p) process = null
                // open() 刚返回时新的 shell 往往还没执行到 trap 那一行，销毁进程后补一次主动清理。
                AcquireEngineRunner.cleanupStaging(getApplication(), backend)
                finishEngineSession(engine, launch, null, null)
                return@launch
            }
            // ShizukuRemoteProcess.getErrorStream() 未做缓存，每次调用都会跨 Binder dup 新 fd；
            // 这里只取一次输入/错误流引用，确保排空超时关闭的是读协程正在阻塞的同一个 fd。
            val outStream = runCatching { p.inputStream }.getOrNull()
            val errStream = runCatching { p.errorStream }.getOrNull()
            val closing = AtomicBoolean(false)
            val readerJob = launch(Dispatchers.IO) { pumpEngine(outStream, errStream, engine, closing) }
            pumpJob = readerJob
            val exit = try {
                runCatching { p.waitFor() }.getOrNull()
            } finally {
                withContext(NonCancellable) {
                    val drained = withTimeoutOrNull(1500L) {
                        readerJob.join()
                        true
                    } ?: false
                    if (!drained) {
                        closing.set(true)
                        readerJob.cancel()
                    }
                    // 无论 readerJob 是否提前取消（如协程取消导致未进入 .use），均无条件关闭流避免 FD 泄漏。
                    runCatching { outStream?.close() }
                    runCatching { errStream?.close() }
                    if (pumpJob === readerJob) pumpJob = null
                    if (outputStreamOpened.getAndSet(false)) {
                        runCatching { p.outputStream.close() }
                    }
                    if (process === p) process = null
                }
            }
            finishEngineSession(engine, launch, exit, null)
        }
    }

    private fun finishEngineSession(engine: AcquireEngine, launch: EngineLaunch?, exit: Int?, error: String?) {
        val current = _state.value.session
        val success = error == null && exit != null && launch != null && exit in launch.successExitCodes
        val phase = when {
            error != null -> SessionPhase.FAILED
            stopRequested -> SessionPhase.STOPPED
            success -> SessionPhase.SUCCESS
            else -> SessionPhase.FAILED
        }
        _state.update {
            it.copy(
                session = current.copy(phase = phase, exitCode = exit, finishedAt = System.currentTimeMillis()),
                chain = if (phase == SessionPhase.SUCCESS) {
                    // 仅推进到「执行内核提权」完成；permissive 留待 openRootShellAfterVerify 实测通过后再置位落盘，
                    // 避免验证期进度提前显示 3/3 或进程被回收后误触 hasRootBefore。
                    ChainProgress(stage0 = true, bridge = true, hook = true, permissive = false, rootShell = false)
                } else {
                    it.chain
                },
            )
        }
        if (phase != SessionPhase.SUCCESS) {
            _state.value.let { saveProgress(it.chain, it.stage0Skipped) }
        }
        when (phase) {
            SessionPhase.SUCCESS -> {
                appendLog("[${engine.label}] 引擎执行成功 (exit $exit)", LogLevel.SUCCESS)
                if (oneClickFlow && !stopRequested) {
                    appendLog("[${engine.label}] 提权步骤已完成，正在确认 Root 权限…", LogLevel.INFO)
                    _state.update { it.copy(toast = "步骤已完成，正在确认 Root 权限…", oneClickActive = true) }
                    verifyJob?.cancel()
                    verifyJob = viewModelScope.launch(Dispatchers.IO) { openRootShellAfterVerify(engine) }
                } else {
                    oneClickFlow = false
                    _state.update { it.copy(oneClickActive = false) }
                }
            }
            SessionPhase.STOPPED -> {
                appendLog("■ 会话已停止", LogLevel.WARN)
                appendLog("⚠ 监督器已停止，但后台提权进程可能仍在运行；请勿立刻并发启动第二次提权，如需彻底清理请重启手机。", LogLevel.WARN)
                if (oneClickFlow) {
                    oneClickFlow = false
                    _state.update { it.copy(oneClickActive = false) }
                }
                checkRoot(announce = false)
            }
            else -> {
                appendLog("✗ [${engine.label}] 提权未完成 (exit ${exit ?: "?"}) ${error ?: ""}".trim(), LogLevel.ERROR)
                appendLog("ℹ 可在控制台切换其他取 Root 引擎后重试，或改用内置方案；不会自动回退内置 Stage 1。", LogLevel.WARN)
                oneClickFlow = false
                _state.update {
                    it.copy(
                        oneClickActive = false,
                        toast = "${engine.label} 引擎未完成：${error ?: "exit ${exit ?: "?"}"}，可查看日志或切换引擎",
                    )
                }
                checkRoot(announce = false)
            }
        }
    }

    // ───────────────────────── 恢复系统状态（自动判断 + 确认后重启） ─────────────────────────

    /**
     * 打开「恢复系统状态」确认弹层：先重新实测 Root 并检查运行目录，
     * 再决定是提示重启手机、直接执行 restore，还是告知系统已经干净。
     * 只负责检测与展示，不会在这里直接重启或修改系统。
     */
    fun requestRestoreCheck() {
        val s = _state.value
        if (s.restoreCheck.rebooting) return
        if (s.deployment.working) {
            _state.update { it.copy(toast = "正在处理本地部署文件，请稍候") }
            return
        }
        // 已经打开的 Root shell 允许直接进入「恢复系统状态」：reboot 直接生效，
        // restore 会先自动关闭 Root shell 再执行；真正运行中的提权/攻击链会话仍禁止恢复。
        if ((s.session.busy && !s.session.rootShellActive) || s.oneClickActive) {
            _state.update { it.copy(toast = "会话进行中，请先停止或等待完成后再恢复") }
            return
        }
        // Root 生效后即使 Shizuku/Shevery 已断开，也应能打开恢复流程并通过本机 su 重启手机；
        // 离线但本地外部目录已存在 UHIDRoot PARKED / KernelSU Preload 尝试护栏文件时也允许打开弹层提示用户手动重启。
        val hasLocalPark = AcquireEngineRunner.hasLocalUhidParkFile(getApplication())
        val hasLocalKsupGuard = AcquireEngineRunner.hasLocalKsupGuardFile(getApplication())
        if (!s.shell.ready && !backend.ready() && !s.root.available && !localSu.ready() && !hasLocalPark && !hasLocalKsupGuard) {
            _state.update { it.copy(toast = "恢复需要先连接 Shell 通道：请启动并授权 Shevery / Shizuku") }
            return
        }
        if (s.restoreCheck.visible && s.restoreCheck.preparing) return
        restoreJob?.cancel()
        _state.update {
            it.copy(
                toast = null,
                restoreCheck = RestoreDialogState(visible = true, preparing = true),
            )
        }
        restoreJob = viewModelScope.launch(Dispatchers.IO) {
            refreshShell()
            if (!_state.value.restoreCheck.visible) return@launch
            val rootStatus = withTimeoutOrNull(12_000L) { runFreshRootCheck(announce = false) }
            if (!_state.value.restoreCheck.visible) return@launch

            val shellReady = _state.value.shell.ready
            val dep: PayloadDeployment? = if (shellReady) {
                val inspected = withTimeoutOrNull(15_000L) { runFreshDeploymentInspect() }
                if (inspected == null) {
                    _state.update { it.copy(deployment = it.deployment.copy(checking = false, error = "读取运行残留超时")) }
                }
                inspected
            } else {
                runFreshDeploymentInspect()
                null
            }
            if (!_state.value.restoreCheck.visible) return@launch

            val parkVerdict = withTimeoutOrNull(12_000L) {
                AcquireEngineRunner.checkUhidParkState(getApplication(), backend, shellReady)
            }
            if (!_state.value.restoreCheck.visible) return@launch

            val ksupVerdict = withTimeoutOrNull(12_000L) {
                AcquireEngineRunner.checkKsupGuardState(getApplication(), backend, shellReady)
            }
            if (!_state.value.restoreCheck.visible) return@launch

            val rebootNeeded = rootStatus?.available == true
            val uhidParked = !rebootNeeded && parkVerdict == AcquireEngineRunner.ParkVerdict.BLOCKED_PARKED
            val ksupAttempted = !rebootNeeded && ksupVerdict == AcquireEngineRunner.KsupGuardVerdict.BLOCKED_ATTEMPTED
            val uncertain = when {
                rootStatus == null -> true
                rebootNeeded || uhidParked || ksupAttempted -> false
                // 未获取到 Root 且无 Shell 通道时，无法检测 /data/local/tmp/dwroot 与 uid 2000 侧 Root，
                // 必须判为无法判断，避免误报「系统已是干净状态」。
                !shellReady -> true
                parkVerdict == null || parkVerdict == AcquireEngineRunner.ParkVerdict.BLOCKED_CHECK_ERROR -> true
                ksupVerdict == null || ksupVerdict == AcquireEngineRunner.KsupGuardVerdict.BLOCKED_CHECK_ERROR -> true
                else -> dep == null || dep.error != null
            }
            val runtimePresent = !uncertain && shellReady && dep?.runtimePresent == true
            val stage0Orphan = !uncertain && !rebootNeeded && !uhidParked && !ksupAttempted && shellReady && dep?.stage0Orphan == true
            val canAutoReboot = shellReady || rebootNeeded || localSu.ready()
            _state.update { st ->
                if (!st.restoreCheck.visible) st else st.copy(
                    restoreCheck = st.restoreCheck.copy(
                        preparing = false,
                        uncertain = uncertain,
                        rebootNeeded = rebootNeeded,
                        runtimePresent = runtimePresent,
                        stage0Orphan = stage0Orphan,
                        uhidParked = uhidParked,
                        ksupAttempted = ksupAttempted,
                        canAutoReboot = canAutoReboot,
                    ),
                )
            }
        }
    }

    /** 关闭恢复确认弹层（重启请求进行中不允许关闭） */
    fun dismissRestoreCheck() {
        if (_state.value.restoreCheck.rebooting) return
        restoreJob?.cancel()
        _state.update { it.copy(restoreCheck = RestoreDialogState()) }
    }

    /** 不重启，只执行原始 restore：关闭标准方案临时通道并写回 iptables 原始快照 */
    fun confirmRestoreOnly() {
        val s = _state.value
        if (s.restoreCheck.rebooting) return
        if ((s.session.busy && !s.session.rootShellActive) || s.oneClickActive) {
            _state.update { it.copy(toast = "会话进行中，请先停止或等待完成后再恢复") }
            return
        }
        restoreJob?.cancel()
        _state.update { it.copy(restoreCheck = RestoreDialogState(), toast = null) }
        if (!s.shell.ready) {
            // 已获取 Root 但运行通道断开时，reboot 仍可通过本机 su 完成；仅 restore 仍需要运行通道
            _state.update {
                it.copy(
                    toast = if (s.root.available) "仅执行 restore 需要运行通道；请直接点「恢复并重启手机」彻底恢复"
                    else "Shell 通道未就绪，请先连接 Shevery / Shizuku",
                )
            }
            return
        }
        if (s.session.busy && s.session.rootShellActive) {
            // restore 需要以独立子进程执行，先温和地退出当前 Root shell，等会话结束后再运行。
            appendLog("ℹ 正在先关闭 Root shell，随后执行 restore…", LogLevel.INFO)
            stopSession()
            viewModelScope.launch {
                val deadline = System.currentTimeMillis() + 6_000L
                while (System.currentTimeMillis() < deadline && _state.value.session.busy) {
                    delay(120)
                }
                val cur = _state.value
                when {
                    cur.session.busy ->
                        _state.update { it.copy(toast = "Root shell 尚未退出，请稍后再试") }
                    !cur.shell.ready ->
                        _state.update {
                            it.copy(
                                toast = if (cur.root.available) "仅执行 restore 需要运行通道；请直接点「恢复并重启手机」彻底恢复"
                                else "Shell 通道未就绪，请重新连接后再试",
                            )
                        }
                    else -> runExploit(ExploitAction.RESTORE)
                }
            }
            return
        }
        runExploit(ExploitAction.RESTORE)
    }

    /**
     * 确认后的重启操作：Root 在内核内存中时，重启是唯一能彻底清除 Root、su 与内核修改的方式。
     * 由调用方（已确认的弹层）触发；先尝试 su，再回退到 shell 的 svc power reboot / reboot。
     */
    fun rebootDeviceFromSheet() {
        val s = _state.value
        if (s.restoreCheck.rebooting) return
        // 已打开的 Root shell 不阻止重启：重启指令通过独立的 Shizuku 子进程发出，设备重启后会话自然结束。
        if ((s.session.busy && !s.session.rootShellActive) || s.oneClickActive) {
            _state.update { it.copy(toast = "会话进行中，请先停止或等待完成后再重启") }
            return
        }
        // 本机 su 可用时无需 Shizuku/Shevery 也可以重启手机
        if (!s.shell.ready && !s.root.available && !localSu.ready()) {
            _state.update { it.copy(toast = "Shell 通道未就绪，无法自动重启；请长按电源键手动重启手机") }
            return
        }
        _state.update {
            it.copy(
                toast = "正在请求重启手机…",
                restoreCheck = it.restoreCheck.copy(visible = true, rebooting = true),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            appendLog("[恢复] 正在请求重启手机…（重启后 Root、su 与内核内存修改会全部还原）", LogLevel.INFO)
            // 第一优先：App 进程本机 su 直连；只有直连不可用且 shell 在线时才回退到 Shizuku。
            val commands = buildList<Pair<Boolean, String>> {
                if (_state.value.root.available || localSu.ready()) {
                    add(true to "svc power reboot")
                    add(true to "reboot")
                }
                if (_state.value.shell.ready) {
                    if (_state.value.shell.uid == 0) {
                        add(false to "svc power reboot")
                        add(false to "reboot")
                    } else {
                        add(false to "/system/bin/su -c reboot")
                        add(false to "svc power reboot")
                        add(false to "reboot")
                    }
                }
            }
            var lastFailure = ""
            for ((viaLocalSu, cmd) in commands) {
                val r = try {
                    if (viaLocalSu) localSu.exec(cmd, 12_000L) else backend.exec(cmd, 12_000L)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    ShellResult(exitCode = -1, stdout = "", stderr = "${t.javaClass.simpleName} ${t.message ?: ""}".trim())
                }
                if (r.exitCode == 0) {
                    appendLog("[恢复] 已发送重启指令，手机即将重启；开机后 Root 会失效，系统恢复到本次开机前的状态。", LogLevel.SUCCESS)
                    _state.update {
                        it.copy(
                            toast = "手机即将重启，开机后需要重新提权",
                            restoreCheck = RestoreDialogState(),
                        )
                    }
                    return@launch
                }
                lastFailure = (r.stderr.ifBlank { r.stdout }).trim().take(160)
                appendLog(
                    "[恢复] 重启命令未成功（${if (viaLocalSu) "su -c " else ""}${cmd.substringBefore(' ')} exit ${r.exitCode}），尝试下一种方式…",
                    LogLevel.WARN,
                )
            }
            appendLog(
                "[恢复] 无法自动重启${if (lastFailure.isNotBlank()) "：$lastFailure" else ""}。请长按电源键手动重启手机。",
                LogLevel.ERROR,
            )
            _state.update {
                it.copy(
                    toast = "无法自动重启，请长按电源键手动重启手机",
                    restoreCheck = it.restoreCheck.copy(rebooting = false),
                )
            }
        }
    }

    /**
     * 启动一个会话。oneClick=true 表示这是「一键提权」自动流程的一环：
     * FULL 失败于 Stage 0 时自动回退 STAGE1；STAGE1 成功后自动确认 root 并打开 Root shell。
     */
    private fun startSession(action: ExploitAction, oneClick: Boolean, stage0Skipped: Boolean = false) {
        oneClickFlow = oneClick
        stage0FailedInSession = false
        fatalPreflightFailureInSession = false
        stopRequested = false
        interactiveCommandSent = false
        sawProcessOutput = false
        outputStreamOpened.set(false)
        _state.update {
            val keepRootProgress = action == ExploitAction.ROOT_SU
            // 仅在 Root 已实测可用时才在打开 Root shell 时保留/补全进度；
            // 未获取 Root 时手动点 ROOT_SU 不可提前把进度写满，避免 su 失败后残留虚假 3/3 并落盘。
            val nextChain = when {
                keepRootProgress && it.root.available -> it.chain.copy(
                    bridge = true,
                    hook = true,
                    permissive = true,
                    rootShell = true,
                )
                keepRootProgress -> it.chain
                else -> ChainProgress()
            }
            it.copy(
                session = SessionState(
                    phase = SessionPhase.PREPARING,
                    action = action,
                    engine = if (action == ExploitAction.FULL) AcquireEngine.BUILTIN else null,
                    startedAt = System.currentTimeMillis(),
                ),
                chain = nextChain,
                oneClickActive = oneClick,
                stage0Skipped = if (keepRootProgress) it.stage0Skipped else stage0Skipped,
            )
        }
        val stateAfterStart = _state.value
        if (action != ExploitAction.ROOT_SU || stateAfterStart.root.available) {
            saveProgress(stateAfterStart.chain, stateAfterStart.stage0Skipped)
        }
        sessionJob = viewModelScope.launch(Dispatchers.IO) {
            if (oneClick && action == ExploitAction.FULL) {
                appendLog("⏳ 一键提权开始：先尝试标准方案；若本机不适用会自动切换备用方案，请保持解锁…", LogLevel.INFO)
            } else if (oneClick && action == ExploitAction.STAGE1 && stage0Skipped) {
                appendLog("⏳ 标准方案不适用，已自动切换备用方案继续提权（无需手动操作）…", LogLevel.INFO)
            }
            appendLog("▶ 开始执行 `${action.commandLine}`", LogLevel.COMMAND)
            val deploy = if (action.isSuShell) {
                appendLog("[su] 正在打开 Root shell（需已获取 Root 且未重启设备）", LogLevel.INFO)
                DeployResult(true, "su", false)
            } else {
                try {
                    payloadStore.deploy(backend, ::appendLog)
                } catch (e: CancellationException) {
                    if (stopRequested) {
                        finishSession(null, null)
                    }
                    throw e
                } catch (t: Throwable) {
                    appendLog("部署异常: ${t.javaClass.simpleName} ${t.message ?: ""}", LogLevel.ERROR)
                    DeployResult(false, "部署异常", false)
                }
            }
            if (!action.isSuShell) refreshDeployment()
            if (stopRequested) {
                finishSession(null, null)
                return@launch
            }
            if (!deploy.ok) {
                finishSession(null, "二进制部署失败：${deploy.message}")
                return@launch
            }
            val cmd = if (action.isSuShell) {
                "exec /system/bin/su"
            } else {
                val nativeDir = payloadStore.nativeDirPath
                val bin = payloadStore.binPath
                val logDir = payloadStore.ensureLogDir()?.absolutePath
                val env = if (logDir != null) "DW_LOG_DIR=${shellQuote(logDir)} " else ""
                "cd ${shellQuote(nativeDir)} && ${env}exec ${shellQuote(bin)} ${action.cli}"
            }
            val p = try {
                if (action.isSuShell) {
                    // 已确认 App 本机 su 可用或运行通道未连接时直连本机 su；
                    // 若已知本机 su 未授权且 Shizuku 在线，则直接走运行通道避免立刻 Permission denied。
                    if (localSuConfirmed.get() || !_state.value.shell.ready) {
                        try {
                            localSu.openRootShell()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (localError: Throwable) {
                            if (!_state.value.shell.ready) throw localError
                            appendLog(
                                "[su] 本机直连失败（${localError.message ?: localError.javaClass.simpleName}），回退到运行通道打开 Root shell",
                                LogLevel.WARN,
                            )
                            backend.open(cmd)
                        }
                    } else {
                        backend.open(cmd)
                    }
                } else {
                    backend.open(cmd)
                }
            } catch (e: CancellationException) {
                if (stopRequested) {
                    finishSession(null, null)
                }
                throw e
            } catch (t: Throwable) {
                val cause = (t as? InvocationTargetException)?.targetException ?: t.cause ?: t
                appendLog("无法启动进程: ${cause.javaClass.simpleName} ${cause.message ?: ""}".trim(), LogLevel.ERROR)
                finishSession(null, "无法启动进程")
                return@launch
            }
            process = p
            // 取消可能与 open() 完成的瞬间错开（stopSession 看到 process == null 只取消了 Job），
            // 这里补一次检查，保证刚启动的远程进程不会漏杀。
            if (stopRequested || !isActive) {
                runCatching { p.destroy() }
                if (process === p) process = null
                finishSession(null, null)
                return@launch
            }
            _state.update { it.copy(session = it.session.copy(phase = SessionPhase.RUNNING)) }
            val outStream = runCatching { p.inputStream }.getOrNull()
            val errStream = runCatching { p.errorStream }.getOrNull()
            val readerJob = launch(Dispatchers.IO) {
                pump(outStream, errStream, action)
            }
            pumpJob = readerJob
            val exit = try {
                runCatching { p.waitFor() }.getOrNull()
            } finally {
                // 使用 NonCancellable，确保协程取消时依然完成读协程清理、关流与 process 置空。
                withContext(NonCancellable) {
                    // 若子进程继承了 stdout/stderr 管道未关闭，readLine()/read() 会一直等 EOF；
                    // 给足 1.5s 排空残余输出，超时后主动关流并取消读协程，避免 UI 永久卡在 RUNNING。
                    val drained = withTimeoutOrNull(1500L) {
                        readerJob.join()
                        true
                    } ?: false
                    if (!drained) {
                        readerJob.cancel()
                    }
                    runCatching { outStream?.close() }
                    runCatching { errStream?.close() }
                    if (pumpJob === readerJob) pumpJob = null
                    if (outputStreamOpened.getAndSet(false)) {
                        runCatching { p.outputStream.close() }
                    }
                    if (process === p) process = null
                }
            }
            finishSession(exit, null)
        }
    }

    private suspend fun pump(outStream: InputStream?, errStream: InputStream?, action: ExploitAction) = coroutineScope {
        val outReader = launch(Dispatchers.IO) {
            if (outStream != null) pumpStdout(outStream, action)
        }
        val errReader = launch(Dispatchers.IO) {
            if (errStream == null) return@launch
            runCatching {
                errStream.bufferedReader().use { reader ->
                    while (true) {
                        val line = reader.readLine() ?: break
                        handleProcessLine(line, action)
                    }
                }
            }
        }
        outReader.join()
        errReader.join()
    }

    /**
     * 第三方引擎会话的纯日志读取：与 [pump] 不同，这里只做纯文本着色并追加到控制台，绝不交给 [handleProcessLine]，
     * 避免引擎脚本输出里恰好出现的 `[stage0]`、`[root]` 等字样误触发内置链路的进度/阶段推进或自动回退逻辑。
     */
    private suspend fun pumpEngine(
        outStream: InputStream?,
        errStream: InputStream?,
        engine: AcquireEngine,
        closing: AtomicBoolean,
    ) = coroutineScope {
        val outReader = launch(Dispatchers.IO) { drainEngineStream(outStream, engine, "stdout", closing) }
        val errReader = launch(Dispatchers.IO) { drainEngineStream(errStream, engine, "stderr", closing) }
        outReader.join()
        errReader.join()
    }

    private fun classifyEngineLine(line: String): LogLevel {
        val t = line.trim()
        return when {
            t.startsWith("[done]", true) -> LogLevel.SUCCESS
            t.startsWith("[fail]", true) -> LogLevel.ERROR
            t.startsWith("[warn]", true) -> LogLevel.WARN
            t.startsWith("[i]", true) -> LogLevel.INFO
            else -> classify(line)
        }
    }

    private fun drainEngineStream(stream: InputStream?, engine: AcquireEngine, name: String, closing: AtomicBoolean) {
        if (stream == null) return
        runCatching {
            stream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    val text = stripAnsi(line).trimEnd('\r')
                    if (text.isNotEmpty()) appendLog(text, classifyEngineLine(text))
                }
            }
        }.onFailure { t ->
            if (!stopRequested && !closing.get()) appendLog("[${engine.label}] $name 读取异常: ${t.message}", LogLevel.WARN)
        }
    }

    /**
     * 读取 stdout。交互式 root shell（full）的提示符如 ":/ # " 不带换行，
     * 用 readLine() 会一直憋到用户输入下一条命令才显示，所以这里按块读取：
     * 完整行按换行切分；若残留片段以 "# " / "$ " 结尾则视为提示符立即输出。
     * 通过管道启动的 su（ROOT_SU）没有 tty，不会打印提示符，但命令输出仍按行返回。
     */
    private fun pumpStdout(outStream: InputStream, action: ExploitAction) {
        runCatching {
            outStream.bufferedReader().use { reader ->
                val buf = CharArray(2048)
                val pending = StringBuilder()
                while (true) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    pending.append(buf, 0, n)
                    var idx = pending.indexOf("\n")
                    while (idx >= 0) {
                        val line = pending.substring(0, idx)
                        pending.delete(0, idx + 1)
                        handleProcessLine(line, action)
                        idx = pending.indexOf("\n")
                    }
                    if (pending.isNotEmpty() && (looksLikePrompt(pending) || pending.length >= 16_384)) {
                        handleProcessLine(pending.toString(), action)
                        pending.setLength(0)
                    }
                }
                if (pending.isNotEmpty()) handleProcessLine(pending.toString(), action)
            }
        }.onFailure { t ->
            if (!stopRequested) {
                appendLog("[读取] stdout 异常: ${t.message}", LogLevel.WARN)
            }
        }
    }

    private fun looksLikePrompt(pending: CharSequence): Boolean {
        if (pending.length > 240) return false
        val s = stripAnsi(pending.toString()).trimEnd('\r')
        if (s.isEmpty()) return false
        return s.endsWith("# ") || s.endsWith("$ ") || s == "#" || s == "$"
    }

    private fun stripAnsi(text: String): String = ANSI_REGEX.replace(text, "")

    private fun handleProcessLine(raw: String, action: ExploitAction) {
        val line = stripAnsi(raw).trimEnd('\r')
        if (line.isEmpty()) return
        sawProcessOutput = true
        val level = classify(line)
        appendLog(line, level)
        val lower = line.lowercase()
        // 上游 full 在 Stage 0 建链失败时会打印 "[-] listener did not come up" / "[-] stage 0 (netd shell) failed" 等；
        // 明确命中 Stage 0 失败特征时标记 stage0FailedInSession。
        val mentionsStage0 = lower.contains("stage 0") || lower.contains("stage0")
        val stage0Bad = lower.contains("fail") || lower.contains("not come up") ||
            lower.contains("timed out") || lower.contains("timeout") ||
            lower.contains("unavailable") || lower.contains("unsupported") || lower.contains("not supported")
        val explicitStage0Fail = (mentionsStage0 && stage0Bad) ||
            lower.contains("listener did not come up") ||
            (lower.contains("netd") && stage0Bad)
        if (action == ExploitAction.FULL && explicitStage0Fail) {
            stage0FailedInSession = true
        }
        // 非 Stage 0 兼容类的前置/环境致命错误：不应误当成「Stage 0 不兼容」继续回退 Stage 1。
        val fatalPreflight = lower.contains("requires 4k kernel pages") ||
            lower.contains("another setup/full/restore instance is active") ||
            lower.contains("snapshot is missing/invalid") ||
            lower.contains("target bytes match neither payload nor saved snapshot") ||
            lower.contains("no restore snapshot exists") ||
            lower.contains("no valid restore snapshot")
        if (action == ExploitAction.FULL && fatalPreflight) {
            fatalPreflightFailureInSession = true
        }
        if (level == LogLevel.ERROR) return

        if (lower.contains("failed") || lower.contains("error -")) return

        var enteredRootShell = false
        var chainChanged = false
        _state.update { current ->
            enteredRootShell = false
            chainChanged = false
            var chain = current.chain
            var phase = current.session.phase
            val usesStage0 = action == ExploitAction.FULL || action == ExploitAction.SETUP ||
                action == ExploitAction.SHELL_ID || action == ExploitAction.SHELL_INTERACTIVE
            val usesStage1 = action == ExploitAction.FULL || action == ExploitAction.STAGE1

            if (usesStage0 && (lower.contains("netd root shell is up") ||
                    lower.contains("listening on 127.0.0.1:45678") || lower.contains("target already patched"))
            ) {
                if (!chain.stage0) chain = chain.copy(stage0 = true)
            }
            if (usesStage1 && (lower.contains("stage files written") || lower.contains("crash_dump64 <-") ||
                    lower.contains("splicehelper") || lower.contains("<- dfroot.ko") ||
                    lower.contains("exploit (patching files)"))
            ) {
                if (!chain.bridge) chain = chain.copy(bridge = true)
            }
            if (usesStage1 && (lower.contains("finding symbol offsets") || lower.contains("triggering hook") ||
                    lower.contains("launching bootstrap") || lower.contains("libc++ hook") ||
                    lower.contains("hook=0x") || lower.contains("<- trampoline") || lower.contains("<- shellcode"))
            ) {
                if (!chain.bridge) chain = chain.copy(bridge = true)
                if (!chain.hook) chain = chain.copy(hook = true)
            }
            if (usesStage1 && (lower.contains("selinux should be permissive") || lower.contains("selinux enforce=0") ||
                    lower.contains("stage 1 done") || lower.contains("selinux is now permissive") ||
                    lower.contains("dropping into root shell") || lower.contains("verify: su grants uid=0") ||
                    lower.contains("root shell available via su"))
            ) {
                if (!chain.bridge) chain = chain.copy(bridge = true)
                if (!chain.hook) chain = chain.copy(hook = true)
                if (!chain.permissive) chain = chain.copy(permissive = true)
            }
            // 注意：上游 full 在连接 127.0.0.1:45678 之前就会打印 "full chain complete"，
            // 此时终端尚未交给 root shell；以 root 运行服务时 full 更是打印该行后直接退出。
            // 因此只有 "dropping into root shell" 才代表真正进入交互式 su 域 shell。
            val dropping = action == ExploitAction.FULL && lower.contains("dropping into root shell")
            if (dropping) {
                chain = ChainProgress(stage0 = true, bridge = true, hook = true, permissive = true, rootShell = true)
                if (phase == SessionPhase.RUNNING) {
                    phase = SessionPhase.ROOT_SHELL
                    enteredRootShell = true
                }
            }
            if (action == ExploitAction.SHELL_ID && (lower.contains("uid=0") || lower.contains("context=u:"))) {
                if (!chain.stage0) chain = chain.copy(stage0 = true)
            }
            if (chain != current.chain || phase != current.session.phase) {
                chainChanged = chain != current.chain
                current.copy(chain = chain, session = current.session.copy(phase = phase))
            } else {
                current
            }
        }
        if (chainChanged) {
            _state.value.let { saveProgress(it.chain, it.stage0Skipped) }
        }
        if (enteredRootShell) {
            appendLog("✓ Root 会话已就绪 (su 域 shell)。切勿在 su 域执行 `setenforce 1`，重启设备即可恢复 Enforcing。", LogLevel.SUCCESS)
        }
        if (action == ExploitAction.FULL && lower.contains("already uid 0; skipping stage 0")) {
            appendLog(
                "ℹ 运行通道已是 Root 身份：将跳过标准方案的第一步，直接完成剩余提权步骤并打开 Root shell。",
                LogLevel.INFO,
            )
        }
    }

    private fun finishSession(exit: Int?, error: String?) {
        val current = _state.value.session
        val action = current.action
        val autoFlow = oneClickFlow
        val wasRootShell = current.phase == SessionPhase.ROOT_SHELL
        val wasSuShell = action == ExploitAction.ROOT_SU && current.phase == SessionPhase.RUNNING
        val wasInteractiveShell = action == ExploitAction.SHELL_INTERACTIVE && current.phase == SessionPhase.RUNNING
        // 交互式 shell 正常使用过之后（或已进入 ROOT_SHELL），用户输入 exit 时可能携带上一条命令的非零退出码，
        // 应按正常退出（STOPPED）处理，避免误报「会话失败 / 无法启动 su」。
        val normalInteractiveExit = wasRootShell || ((wasSuShell || wasInteractiveShell) && interactiveCommandSent)
        val phase = when {
            error != null -> SessionPhase.FAILED
            stopRequested -> SessionPhase.STOPPED
            (exit == 0 && (wasRootShell || wasSuShell)) || normalInteractiveExit -> SessionPhase.STOPPED
            exit == 0 -> SessionPhase.SUCCESS
            else -> SessionPhase.FAILED
        }
        // 一键提权：区分「明确命中 Stage 0 失败特征」与「有正常输出且非信号终止的早期失败」，
        // 避免把进程被杀（exit >= 126）、无输出崩溃、binder 断开等异常误判为「Stage 0 不兼容」。
        val chainNow = _state.value.chain
        val confirmedStage0Fail = stage0FailedInSession
        val ambiguousEarlyExit = !confirmedStage0Fail && !chainNow.stage0 && !chainNow.bridge &&
            sawProcessOutput && exit != null && exit in 1..125
        val fallbackToStage1 = autoFlow && action == ExploitAction.FULL && phase == SessionPhase.FAILED &&
            !fatalPreflightFailureInSession &&
            (confirmedStage0Fail || ambiguousEarlyExit) && !stopRequested && error == null && _state.value.shell.ready
        _state.update {
            it.copy(
                session = current.copy(phase = phase, exitCode = exit, finishedAt = System.currentTimeMillis()),
                chain = if (phase == SessionPhase.SUCCESS && action == ExploitAction.FULL)
                    // 以 root 服务运行时 full 跳过 Stage 0，这里不把 stage0 标成已完成
                    it.chain.copy(bridge = true, hook = true, permissive = true)
                else it.chain,
            )
        }
        _state.value.let { saveProgress(it.chain, it.stage0Skipped) }
        when (phase) {
            SessionPhase.SUCCESS -> appendLog("✓ 命令执行完成 (exit ${exit ?: "?"})", LogLevel.SUCCESS)
            SessionPhase.STOPPED -> appendLog(
                when {
                    action == ExploitAction.ROOT_SU ->
                        "■ Root 会话已退出 (exit ${exit ?: 0})。如需再次进入请重新运行「Root shell」，或重启设备恢复 Enforcing。"
                    action == ExploitAction.FULL && wasRootShell ->
                        "■ Root 会话已退出 (exit ${exit ?: 0})。可在首页点「打开 Root shell」再次进入；重启设备后需重新提权。"
                    else -> "■ 会话已停止" + if (exit != null) " (exit $exit)" else ""
                },
                LogLevel.WARN,
            )
            SessionPhase.FAILED -> {
                appendLog("✗ 会话结束异常 (exit ${exit ?: "?"}) ${error ?: ""}".trim(), LogLevel.ERROR)
                when (action) {
                    ExploitAction.ROOT_SU -> appendLog(
                        "ℹ 无法启动 su：请先在首页点「一键提权」获取 Root 且尚未重启设备；若仍失败，" +
                            "可在电脑 adb shell 或 Termux 中直接执行 su。",
                        LogLevel.WARN,
                    )
                    ExploitAction.SHELL_INTERACTIVE, ExploitAction.SHELL_ID -> appendLog(
                        "ℹ 这是 Stage 0 的 netd shell，需要先成功执行 setup 并保持同一开机周期。" +
                            "日常使用请直接回首页点「一键提权」，App 会自动选择可用方案。",
                        LogLevel.WARN,
                    )
                    else -> Unit
                }
            }
            else -> Unit
        }

        // ① Stage 0 失败或早期未完成 → 自动回退 Stage 1（按是否命中 Stage 0 特征给出准确文案）
        if (fallbackToStage1) {
            if (confirmedStage0Fail) {
                appendLog("↻ 标准方案（Stage 0）在本机不可用，正在自动切换备用方案（Stage 1）继续提权，无需你手动操作…", LogLevel.WARN)
                appendLog("ℹ 这是正常的兼容切换，上面的失败不影响后续步骤，请保持解锁。", LogLevel.INFO)
                _state.update { it.copy(toast = "标准方案不适用，已自动切换备用方案继续提权", oneClickActive = true, stage0Skipped = true) }
            } else {
                appendLog("↻ 标准方案未能完成（exit ${exit ?: "?"}），正在尝试改用备用方案（Stage 1）继续；上方日志保留了原始输出。", LogLevel.WARN)
                _state.update { it.copy(toast = "标准方案未完成，正在尝试备用方案继续提权", oneClickActive = true, stage0Skipped = true) }
            }
            startSession(ExploitAction.STAGE1, oneClick = true, stage0Skipped = true)
            return
        }

        // ② Stage 1 成功（或非交互的 full 成功）→ 自动确认 root，再打开 Root shell
        val reachedStage1 = action == ExploitAction.STAGE1 || action == ExploitAction.FULL
        if (autoFlow && reachedStage1 && phase == SessionPhase.SUCCESS && !stopRequested) {
            appendLog("ℹ 提权步骤已执行完成，正在确认 Root 权限…", LogLevel.INFO)
            _state.update { it.copy(toast = "步骤已完成，正在确认 Root 权限…", oneClickActive = true) }
            verifyJob?.cancel()
            verifyJob = viewModelScope.launch(Dispatchers.IO) { openRootShellAfterVerify(AcquireEngine.BUILTIN) }
            return
        }

        // 提权链 / root shell 结束后立即刷新 root 实测状态（例如 stage1 成功后自动变为「已获取」）
        if (action == ExploitAction.STAGE1 || action == ExploitAction.FULL || action == ExploitAction.ROOT_SU) {
            checkRoot(announce = false)
        }
        // restore 可能清理掉标准方案留下的临时通道 / 快照，结束后刷新运行目录状态
        if (action == ExploitAction.RESTORE) {
            refreshDeployment()
        }

        // ③ 一键流程结束但未进入 Root shell：复位标记并给出友好指引（覆盖 FULL 与自动回退的 STAGE1）
        if (autoFlow) {
            oneClickFlow = false
            _state.update { it.copy(oneClickActive = false) }
            val isOneClickAction = action == ExploitAction.FULL || action == ExploitAction.STAGE1
            when {
                action == ExploitAction.FULL && wasRootShell -> Unit
                isOneClickAction && phase == SessionPhase.FAILED && !stopRequested -> {
                    appendLog("ℹ 一键提权未完成。请保持手机解锁后再点一次「一键提权」重试；详细原因已保留在控制台日志中。", LogLevel.WARN)
                    _state.update { it.copy(toast = "提权未完成，可再点一次「一键提权」重试") }
                }
                isOneClickAction && phase == SessionPhase.STOPPED -> {
                    appendLog("ℹ 一键提权已停止，需要时可随时重新点「一键提权」。", LogLevel.INFO)
                }
            }
        }
    }

    /**
     * 一键流程的收尾：发起全新的串行化 root 实测；确认可用则自动打开 Root shell，
     * 否则给出明确提示并把整个流程标记为未完成。
     */
    private suspend fun openRootShellAfterVerify(engine: AcquireEngine = AcquireEngine.BUILTIN) {
        fun cancelled(): Boolean = !oneClickFlow || stopRequested
        if (cancelled()) {
            _state.update { it.copy(oneClickActive = false) }
            return
        }
        val root = withTimeoutOrNull(12_000L) { runFreshRootCheck(announce = false) } ?: _state.value.root
        if (cancelled()) {
            _state.update { it.copy(oneClickActive = false) }
            return
        }
        if (root.available) {
            _state.update {
                it.copy(
                    chain = it.chain.copy(bridge = true, hook = true, permissive = true),
                )
            }
            _state.value.let { saveProgress(it.chain, it.stage0Skipped) }
            val uidLabel = root.uidLine?.takeIf { it.isNotBlank() } ?: "uid=0(root)"
            appendLog("✓ Root 权限已确认：$uidLabel · SELinux ${root.selinuxLabel}", LogLevel.SUCCESS)
            appendLog("✓ 正在打开 Root shell…（输入 exit 或点停止按钮结束）", LogLevel.SUCCESS)
            _state.update { it.copy(toast = "提权成功，正在打开 Root shell") }
            delay(350)
            if (cancelled() || _state.value.session.busy) {
                oneClickFlow = false
                _state.update { it.copy(oneClickActive = false) }
                return
            }
            oneClickFlow = false
            startSession(ExploitAction.ROOT_SU, oneClick = false)
        } else {
            appendLog("⚠ 提权步骤已执行完成，但 Root 检测未通过：${root.detail ?: "未获取 root"}", LogLevel.WARN)
            val hint = when (engine) {
                AcquireEngine.UHIDROOT ->
                    "ℹ 请查看上方日志。UHIDRoot 本次开机可能已写入 PARKED 护栏，请重启手机后再试，或切换其他取 Root 引擎。"
                AcquireEngine.KSUPRELOAD ->
                    "ℹ 请查看上方日志。KernelSU Preload 本次开机已记录尝试（失败可能残留污染内核状态，禁止同开机重复触发），请重启手机后再试，或切换其他取 Root 引擎。"
                AcquireEngine.BUILTIN ->
                    "ℹ 请查看上方日志。保持手机解锁后可再点一次「一键提权」重试。"
                else ->
                    "ℹ 请查看上方日志，按提示处理后重试，或切换其他取 Root 引擎。"
            }
            appendLog(hint, LogLevel.WARN)
            _state.update { it.copy(toast = "Root 检测未通过，请查看控制台日志", oneClickActive = false) }
            oneClickFlow = false
            // 整个一键流程判定为未完成，避免首页显示「任务完成」造成误解
            // 同时回滚已落盘的 4/4 进度：引擎退出码成功但 Root 实测没过时，首页/控制台不能继续显示全部达成
            _state.update {
                it.copy(
                    session = it.session.copy(phase = SessionPhase.FAILED),
                    chain = ChainProgress(),
                )
            }
            _state.value.let { saveProgress(it.chain, it.stage0Skipped) }
        }
    }

    /** 向交互会话写入一行（自动追加 \n，互斥串行化防止交错） */
    fun sendInput(text: String) {
        val p = process ?: return
        if (!_state.value.session.canInput || stopRequested) return
        if (text.isBlank()) return
        val act = _state.value.session.action
        interactiveCommandSent = true
        appendLog(if (act == ExploitAction.FULL || act == ExploitAction.ROOT_SU) ":/ # $text" else text, LogLevel.COMMAND)
        viewModelScope.launch(Dispatchers.IO) {
            inputMutex.withLock {
                if (process !== p) return@withLock
                runCatching {
                    outputStreamOpened.set(true)
                    p.outputStream.write((text + "\n").toByteArray())
                    p.outputStream.flush()
                }.onFailure { t ->
                    appendLog("写入失败: ${t.message}", LogLevel.ERROR)
                }
            }
        }
    }

    /** 停止当前会话（包括一键提权确认阶段；部署阶段直接取消；交互式先发 exit，再销毁进程） */
    fun stopSession() {
        val current = _state.value.session
        val oneClickPending = _state.value.oneClickActive
        if (!current.busy && !oneClickPending) return
        if (!current.busy && oneClickPending) {
            stopRequested = true
            oneClickFlow = false
            verifyJob?.cancel()
            appendLog("■ 一键提权已停止，需要时可随时重新点「一键提权」。", LogLevel.WARN)
            _state.update {
                it.copy(
                    oneClickActive = false,
                    session = it.session.copy(phase = SessionPhase.STOPPED, finishedAt = System.currentTimeMillis()),
                    chain = if (it.root.available) it.chain else ChainProgress(),
                )
            }
            _state.value.let { saveProgress(it.chain, it.stage0Skipped) }
            return
        }
        if (stopRequested) return
        stopRequested = true
        oneClickFlow = false
        verifyJob?.cancel()
        appendLog("正在停止会话…", LogLevel.WARN)
        val targetStartedAt = current.startedAt
        val p = process
        if (p == null) {
            sessionJob?.cancel()
            // 取消可能与 runExploit 刚拿到进程的瞬间错开：补一次延迟清理，并校验 startedAt 防止误杀新会话
            viewModelScope.launch(Dispatchers.IO) {
                val q = process ?: run {
                    delay(500)
                    process
                }
                if (q != null && stopRequested && _state.value.session.startedAt == targetStartedAt && q.isProcessAlive()) {
                    runCatching { q.destroy() }
                    delay(1200)
                    if (q.isProcessAlive()) runCatching { q.destroyForcibly() }
                }
            }
            return
        }
        val interactive = current.canInput
        viewModelScope.launch(Dispatchers.IO) {
            if (interactive) {
                inputMutex.withLock {
                    runCatching {
                        outputStreamOpened.set(true)
                        p.outputStream.write("exit\n".toByteArray())
                        p.outputStream.flush()
                    }
                }
                delay(2500)
            }
            if (p.isProcessAlive()) {
                runCatching { p.destroy() }
                delay(1200)
                if (p.isProcessAlive()) {
                    runCatching { p.destroyForcibly() }
                }
            }
        }
    }

    // ───────────────────────── Root 管理（KernelSU 动态管理器） ─────────────────────────

    /**
     * 刷新 Root 管理页：在 IO 线程读取当前进程是否已加载 ksu_driver、已安装应用、授权/隐藏列表与特性开关。
     * 刷新期间若收到新请求，会置 pending 并在本轮结束后自动补刷，避免连续切换开关时旧快照覆盖新状态。
     */
    fun refreshRootManager() {
        if (!rootManagerLoading.compareAndSet(false, true)) {
            rootManagerRefreshPending.set(true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var rerun = false
            try {
                val info = KsuNative.info()
                if (info == null) {
                    val registered = prefs.getBoolean(KEY_KSU_REGISTERED, false)
                    _state.update {
                        it.copy(
                            rootManager = it.rootManager.copy(
                                active = false,
                                loading = false,
                                registered = registered,
                                needRestart = registered,
                                kernelLabel = null,
                            ),
                        )
                    }
                    return@launch
                }
                _state.update { it.copy(rootManager = it.rootManager.copy(loading = true, error = null)) }
                val app = getApplication<Application>()
                val pm = app.packageManager
                val selfPkg = app.packageName
                val apps = pm.getInstalledApplications(0).asSequence()
                    .filter { it.uid >= 10000 && it.packageName != selfPkg }
                    .map { entry ->
                        ManagedApp(
                            packageName = entry.packageName,
                            label = runCatching { pm.getApplicationLabel(entry).toString() }.getOrElse { entry.packageName },
                            uid = entry.uid,
                            system = (entry.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                        )
                    }
                    .sortedWith(compareBy<ManagedApp> { it.label.lowercase() }.thenBy { it.packageName })
                    .toList()
                val uidToPkgs = apps.groupBy({ it.uid }, { it.packageName })
                val rawGrants = KsuNative.allowList()
                val rawDenies = KsuNative.denyList()
                val listReadError = when {
                    rawGrants == null && rawDenies == null -> "读取授权与隐藏列表失败（内核接口未返回数据）"
                    rawGrants == null -> "读取 Root 授权列表失败（内核接口未返回数据）"
                    rawDenies == null -> "读取隐藏列表失败（内核接口未返回数据）"
                    else -> null
                }
                val computedHidden = rawDenies?.filter { uid ->
                    val pkgs = uidToPkgs[uid] ?: return@filter false
                    pkgs.any { pkg ->
                        val prof = KsuNative.getAppProfile(pkg, uid)
                        prof != null && prof.exists && !prof.allowSu && prof.hidden
                    }
                }?.toSet()
                val feats = KsuFeatureIds.STEALTH_IDS.mapNotNull { id ->
                    KsuNative.getFeature(id)?.takeIf { it.supported }?.let { id to it }
                }.toMap()
                val label = String.format(
                    Locale.US,
                    "%d.%d.%d · uapi %d",
                    info.version / 10000, info.version / 100 % 100, info.version % 100, info.uapi,
                )
                _state.update { st ->
                    st.copy(
                        rootManager = st.rootManager.copy(
                            active = true,
                            loading = false,
                            initializing = false,
                            registered = true,
                            needRestart = false,
                            kernelLabel = label,
                            apps = apps,
                            grants = rawGrants ?: st.rootManager.grants,
                            hidden = computedHidden ?: st.rootManager.hidden,
                            features = feats,
                            error = listReadError,
                        ),
                    )
                }
            } catch (t: Throwable) {
                _state.update {
                    it.copy(rootManager = it.rootManager.copy(loading = false, error = t.message ?: t.javaClass.simpleName))
                }
            } finally {
                rootManagerLoading.set(false)
                rerun = rootManagerRefreshPending.getAndSet(false)
            }
            if (rerun) refreshRootManager()
        }
    }

    /**
     * 首次激活：通过 root shell 把本 App 注册进 ksud 动态管理器并启用。
     * 注册完成后当前进程仍没有 ksu_driver fd，需要重启一次 App 才能加载管理接口。
     */
    fun activateRootManager() {
        if (!rootManagerActivating.compareAndSet(false, true)) return
        val st = _state.value
        if (!st.root.available) {
            rootManagerActivating.set(false)
            _state.update { it.copy(toast = "请先获取 Root 权限，再激活 Root 管理") }
            return
        }
        _state.update { it.copy(rootManager = it.rootManager.copy(initializing = true, error = null)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val app = getApplication<Application>()
                val cert = signingCert(app) ?: error("读取应用签名证书失败")
                val pkg = app.packageName
                // 优先 App 进程直连本机 su；只有直连失败且 Shizuku 在线时才由 execSu 回退。
                val cmd = "/data/adb/ksud manager add $pkg ${cert.second} ${cert.first} " +
                    "&& /data/adb/ksud manager set-enabled true && /data/adb/ksud manager list"
                appendLog("▶ 注册 Root 管理器：ksud manager add $pkg ${cert.second} ${cert.first.take(12)}…", LogLevel.INFO)
                val res = execSu(cmd, 20_000L)
                val out = res.stdout.trim()
                out.lineSequence().filter { it.isNotBlank() }.take(8).forEach { appendLog("  $it", LogLevel.APP) }
                val ok = res.exitCode == 0 && out.contains("enabled: true", ignoreCase = true) && out.contains(pkg)
                if (!ok) {
                    val err = res.stderr.trim().ifEmpty { "exit ${res.exitCode}" }
                    val msg = "激活失败：ksud 未接受注册（$err）"
                    appendLog("✗ $msg", LogLevel.ERROR)
                    _state.update {
                        it.copy(
                            rootManager = it.rootManager.copy(initializing = false, error = msg),
                            toast = "Root 管理激活失败，请查看日志",
                        )
                    }
                } else {
                    prefs.edit().putBoolean(KEY_KSU_REGISTERED, true).apply()
                    appendLog("✓ 已注册为 Root 管理器；请点「重启应用并激活」加载管理接口", LogLevel.SUCCESS)
                    _state.update {
                        it.copy(
                            rootManager = it.rootManager.copy(
                                active = false, initializing = false, registered = true, needRestart = true, error = null,
                            ),
                            toast = "Root 管理已注册，重启应用后生效",
                        )
                    }
                }
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                appendLog("✗ Root 管理激活异常：$msg", LogLevel.ERROR)
                _state.update {
                    it.copy(
                        rootManager = it.rootManager.copy(initializing = false, error = msg),
                        toast = "Root 管理激活失败",
                    )
                }
            } finally {
                rootManagerActivating.set(false)
            }
        }
    }

    /** 重启一次应用进程，让内核在 setresuid 时安装 ksu_driver fd；重启后留在 Root 管理页 */
    fun restartAppForKsu() {
        if (!restartingApp.compareAndSet(false, true)) return
        val app = getApplication<Application>()
        appendLog("↻ 正在重启应用以加载 Root 管理接口…", LogLevel.INFO)
        viewModelScope.launch(Dispatchers.IO) {
            // 同步落盘，避免 Process.killProcess 时异步 apply() 尚未写入磁盘
            prefs.edit().putString(KEY_TAB, "MANAGE").commit()
            // Android 12+ 会拦截后台 PendingIntent 启动 Activity（BAL_BLOCK），所以不能用 AlarmManager 拉起自己。
            // 改由本机 su 起一个 setsid 脱离会话的延迟子进程：本进程退出约 1.8 秒后执行 am start 重新打开应用。
            // setsid 让子进程不随 App / su 退出而被回收；本机 su 失败且 Shizuku 在线时由 execSu 回退。
            val pkg = app.packageName
            val relaunch = "setsid sh -c 'sleep 1.8; am start -n $pkg/.MainActivity >/dev/null 2>&1' </dev/null >/dev/null 2>&1 &"
            val scheduled = runCatching { execSu(relaunch, 5_000L).exitCode == 0 }.getOrDefault(false)
            if (!scheduled) {
                restartingApp.set(false)
                appendLog("⚠ 自动重启调度失败，请手动重新打开应用", LogLevel.WARN)
                _state.update { it.copy(toast = "请手动重新打开应用以激活 Root 管理") }
                return@launch
            }
            delay(600)
            android.os.Process.killProcess(android.os.Process.myPid())
        }
    }

    /** 上次停留的页面（重启应用激活 Root 管理后自动回到管理页） */
    fun initialTabName(): String = prefs.getString(KEY_TAB, null) ?: ""

    fun saveTab(name: String) {
        if (prefs.getString(KEY_TAB, null) != name) prefs.edit().putString(KEY_TAB, name).apply()
    }

    /**
     * 对目标应用及同 UID 下已存在内核 profile 的兄弟包同步写入配置，
     * 避免 sharedUserId 应用从另一个包名取消隐藏或撤销授权时旧包名残留生效。
     */
    private fun setUidProfileSync(target: ManagedApp, allowSu: Boolean, hide: Boolean): Int {
        var rc = KsuNative.setAppProfile(target.packageName, target.uid, allowSu = allowSu, hide = hide)
        if (rc != 0) return rc
        val siblings = _state.value.rootManager.apps
            .asSequence()
            .filter { it.uid == target.uid && it.packageName != target.packageName }
            .map { it.packageName }
            .toList()
        for (pkg in siblings) {
            val existing = KsuNative.getAppProfile(pkg, target.uid)
            if (existing != null && existing.exists) {
                val sibRc = KsuNative.setAppProfile(pkg, target.uid, allowSu = allowSu, hide = hide)
                if (sibRc != 0 && rc == 0) rc = sibRc
            }
        }
        return rc
    }

    /** 切换某应用的 Root 授权（allow_su）。授权时自动取消隐藏标记。 */
    fun toggleRootGrant(target: ManagedApp) {
        val rm = _state.value.rootManager
        if (!rm.active) {
            _state.update { it.copy(toast = "Root 管理尚未激活") }
            return
        }
        if (target.uid in rm.busyUids) return
        val grant = target.uid !in rm.grants
        _state.update { it.copy(rootManager = it.rootManager.copy(busyUids = it.rootManager.busyUids + target.uid)) }
        viewModelScope.launch(Dispatchers.IO) {
            val rc = setUidProfileSync(target, allowSu = grant, hide = false)
            if (rc == 0) {
                appendLog(
                    if (grant) "✓ 已允许「${target.label}」使用 Root（下次启动生效）"
                    else "✓ 已撤销「${target.label}」的 Root 授权",
                    LogLevel.SUCCESS,
                )
                _state.update { st ->
                    val rmNow = st.rootManager
                    st.copy(
                        rootManager = rmNow.copy(
                            grants = if (grant) rmNow.grants + target.uid else rmNow.grants - target.uid,
                            hidden = rmNow.hidden - target.uid,
                            busyUids = rmNow.busyUids - target.uid,
                        ),
                        toast = if (grant) "已允许「${target.label}」使用 Root，下次启动生效"
                        else "已撤销「${target.label}」的 Root 授权",
                    )
                }
            } else {
                val msg = KsuNative.errnoText(rc)
                appendLog("✗ 更新「${target.label}」Root 授权失败：$msg", LogLevel.ERROR)
                _state.update { st ->
                    st.copy(
                        rootManager = st.rootManager.copy(busyUids = st.rootManager.busyUids - target.uid),
                        toast = "操作失败：$msg",
                    )
                }
            }
            refreshRootManager()
        }
    }

    /**
     * 切换某应用的 Root 痕迹隐藏：
     *  - 开启：先确保 4 个全局隐藏增强特性已启用（内核支持的前提下），再写入非 root profile + umount_modules=true；
     *  - 关闭：写回 umount_modules=false 的普通非 root profile。
     * 已获得 Root 授权的应用需要先撤销授权才能开启隐藏。
     */
    fun toggleRootHide(target: ManagedApp) {
        val rm = _state.value.rootManager
        if (!rm.active) {
            _state.update { it.copy(toast = "Root 管理尚未激活") }
            return
        }
        if (target.uid in rm.busyUids) return
        if (target.uid in rm.grants) {
            _state.update { it.copy(toast = "「${target.label}」已有 Root 授权，请先关闭授权再隐藏") }
            return
        }
        val hide = target.uid !in rm.hidden
        _state.update { it.copy(rootManager = it.rootManager.copy(busyUids = it.rootManager.busyUids + target.uid)) }
        viewModelScope.launch(Dispatchers.IO) {
            var warning: String? = null
            val enabledStealth = mutableSetOf<Int>()
            if (hide) {
                val failed = mutableListOf<String>()
                KsuFeatureIds.STEALTH_IDS.forEach { id ->
                    val cur = KsuNative.getFeature(id) ?: return@forEach
                    if (!cur.supported || cur.enabled) return@forEach
                    val rc = KsuNative.setFeature(id, true)
                    if (rc == 0) {
                        enabledStealth += id
                        appendLog("✓ 已开启隐藏增强：${rootFeatureName(id)}", LogLevel.SUCCESS)
                    } else {
                        failed += "${rootFeatureName(id)}（${KsuNative.errnoText(rc)}）"
                    }
                }
                if (failed.isNotEmpty()) {
                    warning = failed.joinToString("；")
                    appendLog("⚠ 部分隐藏增强未能开启：$warning", LogLevel.WARN)
                }
            }
            val rc = setUidProfileSync(target, allowSu = false, hide = hide)
            if (rc == 0) {
                appendLog(
                    if (hide) "✓ 已对「${target.label}」启用隐藏（卸载模块挂载 + 全局隐藏增强），重新打开该应用后生效"
                    else "✓ 已关闭「${target.label}」的隐藏",
                    LogLevel.SUCCESS,
                )
                _state.update { st ->
                    val rmNow = st.rootManager
                    val nextFeatures = if (enabledStealth.isEmpty()) rmNow.features else {
                        rmNow.features.toMutableMap().apply {
                            enabledStealth.forEach { id -> this[id] = KsuNative.FeatureState(supported = true, enabled = true) }
                        }
                    }
                    st.copy(
                        rootManager = rmNow.copy(
                            hidden = if (hide) rmNow.hidden + target.uid else rmNow.hidden - target.uid,
                            features = nextFeatures,
                            busyUids = rmNow.busyUids - target.uid,
                        ),
                        toast = when {
                            !hide -> "已关闭「${target.label}」的隐藏"
                            warning != null -> "已隐藏「${target.label}」，部分增强未开启"
                            else -> "已对「${target.label}」隐藏 Root 痕迹，重新打开后生效"
                        },
                    )
                }
            } else {
                val msg = KsuNative.errnoText(rc)
                appendLog("✗ 更新「${target.label}」隐藏设置失败：$msg", LogLevel.ERROR)
                _state.update { st ->
                    val rmNow = st.rootManager
                    val nextFeatures = if (enabledStealth.isEmpty()) rmNow.features else {
                        rmNow.features.toMutableMap().apply {
                            enabledStealth.forEach { id -> this[id] = KsuNative.FeatureState(supported = true, enabled = true) }
                        }
                    }
                    st.copy(
                        rootManager = rmNow.copy(
                            features = nextFeatures,
                            busyUids = rmNow.busyUids - target.uid,
                        ),
                        toast = "操作失败：$msg",
                    )
                }
            }
            refreshRootManager()
        }
    }

    /** 切换全局隐藏增强特性（KERNEL_UMOUNT / MOUNT_HIDE / SELINUX_HIDE / AVC_SPOOF） */
    fun toggleRootFeature(id: Int, enabled: Boolean) {
        val rm = _state.value.rootManager
        if (!rm.active || rm.featureBusy) return
        _state.update { it.copy(rootManager = it.rootManager.copy(featureBusy = true)) }
        viewModelScope.launch(Dispatchers.IO) {
            val rc = KsuNative.setFeature(id, enabled)
            if (rc == 0) {
                appendLog("✓ 已${if (enabled) "开启" else "关闭"}隐藏增强：${rootFeatureName(id)}", LogLevel.SUCCESS)
                _state.update { st ->
                    val rmNow = st.rootManager
                    st.copy(
                        rootManager = rmNow.copy(
                            features = rmNow.features + (id to KsuNative.FeatureState(supported = true, enabled = enabled)),
                            featureBusy = false,
                        ),
                        toast = "已${if (enabled) "开启" else "关闭"} ${rootFeatureName(id)}",
                    )
                }
            } else {
                val msg = KsuNative.errnoText(rc)
                appendLog("✗ 设置 ${rootFeatureName(id)} 失败：$msg", LogLevel.ERROR)
                _state.update { st ->
                    st.copy(
                        rootManager = st.rootManager.copy(featureBusy = false),
                        toast = "设置失败：$msg",
                    )
                }
            }
            refreshRootManager()
        }
    }

    /** 「排除系统应用」只是管理页的本地显示开关，不改授权/隐藏配置；随 SharedPreferences 持久化 */
    fun setRootExcludeSystem(enabled: Boolean) {
        if (_state.value.rootManager.excludeSystem == enabled) return
        prefs.edit().putBoolean(KEY_ROOT_EXCLUDE_SYSTEM, enabled).apply()
        _state.update { it.copy(rootManager = it.rootManager.copy(excludeSystem = enabled)) }
    }

    private fun rootFeatureName(id: Int): String = when (id) {
        KsuFeatureIds.KERNEL_UMOUNT -> "卸载模块挂载"
        KsuFeatureIds.MOUNT_HIDE -> "隐藏挂载点"
        KsuFeatureIds.SELINUX_HIDE -> "隐藏 SELinux 修改"
        KsuFeatureIds.AVC_SPOOF -> "伪装 AVC 日志"
        else -> "特性 $id"
    }

    /** 应用自身的签名证书（DER）的 SHA-256 与字节长度，用于 ksud 动态管理器注册 */
    @Suppress("DEPRECATION")
    private fun signingCert(app: Application): Pair<String, Int>? {
        val pm = app.packageManager
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            info.signingInfo?.apkContentsSigners
        } else {
            pm.getPackageInfo(app.packageName, PackageManager.GET_SIGNATURES).signatures
        }
        val der = sigs?.firstOrNull()?.toByteArray() ?: return null
        val hash = MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
        return hash to der.size
    }

    // ───────────────────────── KernelSU 模块管理 ─────────────────────────

    private suspend fun resolveKsudPath(): String? {
        val res = execSu(KsuModuleManager.LOCATE_KSUD_SCRIPT, 10_000L)
        if (res.exitCode != 0 || res.timedOut) return null
        return res.stdout.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
    }

    private fun openSuStreamProcess(command: String): Process {
        if (localSu.ready() && (localSuConfirmed.get() || !_state.value.shell.ready)) {
            return runCatching { localSu.open(command) }.getOrElse { localErr ->
                if (_state.value.shell.ready) {
                    backend.open("exec /system/bin/su -c ${shellQuote(command)}")
                } else {
                    throw localErr
                }
            }
        }
        if (_state.value.shell.ready) {
            return backend.open("exec /system/bin/su -c ${shellQuote(command)}")
        }
        return localSu.open(command)
    }

    /** 将 App 私有缓存文件暴露给 Root 命令（优先直接读取，若因命名空间不可见则通过 su 管道复制到 /data/local/tmp） */
    private suspend fun stageFileForRoot(localFile: File, remoteFallbackPath: String): Pair<String, Boolean> =
        withContext(Dispatchers.IO) {
            val check = execSu("test -r ${shellQuote(localFile.absolutePath)}", 6_000L)
            if (check.exitCode == 0) {
                return@withContext localFile.absolutePath to false
            }
            val proc = openSuStreamProcess("cat > ${shellQuote(remoteFallbackPath)} && chmod 644 ${shellQuote(remoteFallbackPath)}")
            try {
                localFile.inputStream().use { input ->
                    proc.outputStream.use { out ->
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                    }
                }
                val rc = runCatching { proc.waitFor() }.getOrDefault(-1)
                if (rc != 0) {
                    error("向临时路径写入文件失败 (exit $rc)")
                }
            } finally {
                runCatching { proc.destroy() }
            }
            remoteFallbackPath to true
        }

    /** 刷新 KernelSU 模块列表（通过 `ksud module list`） */
    fun refreshModules() {
        if (!moduleLoading.compareAndSet(false, true)) {
            moduleRefreshPending.set(true)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            var rerun = false
            try {
                if (!_state.value.root.available) {
                    _state.update {
                        it.copy(modules = it.modules.copy(loading = false, loaded = false, error = null))
                    }
                    return@launch
                }
                _state.update { it.copy(modules = it.modules.copy(loading = true, error = null)) }
                val ksud = resolveKsudPath()
                if (ksud == null) {
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                loading = false,
                                loaded = true,
                                ksudPath = null,
                                modules = emptyList(),
                                error = "未找到可执行的 ksud（/data/adb/ksud），请先确认临时 Root 提权完整",
                            ),
                        )
                    }
                    return@launch
                }
                val res = execSu(KsuModuleManager.listCmd(ksud), 15_000L)
                if (res.timedOut) {
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                loading = false,
                                loaded = true,
                                ksudPath = ksud,
                                error = "读取模块列表超时",
                            ),
                        )
                    }
                    return@launch
                }
                if (res.exitCode != 0 && res.stdout.isBlank()) {
                    val detail = res.stderr.trim().ifEmpty { "exit ${res.exitCode}" }
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                loading = false,
                                loaded = true,
                                ksudPath = ksud,
                                error = "读取模块列表失败：$detail",
                            ),
                        )
                    }
                    return@launch
                }
                val parsed = KsuModuleManager.parseModuleListJson(res.stdout)
                val zygiskRes = execSu(KsuModuleManager.zygiskInspectScript(ksud), 15_000L)
                val zygiskState = if (zygiskRes.timedOut) {
                    _state.value.modules.zygisk.copy(loading = false, loaded = true, error = "读取内置 Zygisk 状态超时")
                } else {
                    KsuModuleManager.parseZygiskInspectOutput(zygiskRes.stdout)
                }
                parsed.onSuccess { list ->
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                loading = false,
                                loaded = true,
                                ksudPath = ksud,
                                modules = list,
                                zygisk = zygiskState.copy(busy = it.modules.zygisk.busy),
                                error = null,
                            ),
                        )
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                loading = false,
                                loaded = true,
                                ksudPath = ksud,
                                zygisk = zygiskState.copy(busy = it.modules.zygisk.busy),
                                error = err.message ?: "解析模块列表失败",
                            ),
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        modules = it.modules.copy(
                            loading = false,
                            loaded = true,
                            error = t.message ?: t.javaClass.simpleName,
                        ),
                    )
                }
            } finally {
                moduleLoading.set(false)
                rerun = moduleRefreshPending.getAndSet(false)
            }
            if (rerun) refreshModules()
        }
    }

    /** 启用或禁用单个 KSU 模块 */
    fun setModuleEnabled(module: KsuModule, enabled: Boolean) {
        val ms = _state.value.modules
        if (!_state.value.root.available || module.id in ms.busyIds || module.remove) return
        _state.update { it.copy(modules = it.modules.copy(busyIds = it.modules.busyIds + module.id)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = ms.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud，无法操作模块") }
                    return@launch
                }
                val cmd = if (enabled) KsuModuleManager.enableCmd(ksud, module.id) else KsuModuleManager.disableCmd(ksud, module.id)
                val res = execSu(cmd, 15_000L)
                if (res.exitCode == 0 && !res.timedOut) {
                    val msg = if (enabled) "已启用模块「${module.name}」，软重启后生效" else "已禁用模块「${module.name}」，软重启后生效"
                    appendLog("[模块] ✓ $msg", LogLevel.SUCCESS)
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(needsReload = true),
                            toast = msg,
                        )
                    }
                } else {
                    val detail = res.stderr.trim().ifEmpty { res.stdout.trim() }.ifEmpty { "exit ${res.exitCode}" }
                    appendLog("[模块] ✗ ${if (enabled) "启用" else "禁用"}「${module.name}」失败：$detail", LogLevel.ERROR)
                    _state.update { it.copy(toast = "操作失败：${detail.take(80)}") }
                }
            } finally {
                _state.update { it.copy(modules = it.modules.copy(busyIds = it.modules.busyIds - module.id)) }
                refreshModules()
            }
        }
    }

    /** 标记卸载模块（软重启/重启后生效） */
    fun uninstallModule(module: KsuModule) {
        val ms = _state.value.modules
        if (!_state.value.root.available || module.id in ms.busyIds) return
        _state.update { it.copy(modules = it.modules.copy(busyIds = it.modules.busyIds + module.id)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = ms.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud，无法卸载模块") }
                    return@launch
                }
                val res = execSu(KsuModuleManager.uninstallCmd(ksud, module.id), 15_000L)
                if (res.exitCode == 0 && !res.timedOut) {
                    val msg = "已标记卸载「${module.name}」，软重启或重启后彻底删除"
                    appendLog("[模块] ✓ $msg", LogLevel.SUCCESS)
                    _state.update { it.copy(modules = it.modules.copy(needsReload = true), toast = msg) }
                } else {
                    val detail = res.stderr.trim().ifEmpty { res.stdout.trim() }.ifEmpty { "exit ${res.exitCode}" }
                    appendLog("[模块] ✗ 卸载「${module.name}」失败：$detail", LogLevel.ERROR)
                    _state.update { it.copy(toast = "卸载失败：${detail.take(80)}") }
                }
            } finally {
                _state.update { it.copy(modules = it.modules.copy(busyIds = it.modules.busyIds - module.id)) }
                refreshModules()
            }
        }
    }

    /** 撤销待卸载标记 */
    fun undoUninstallModule(module: KsuModule) {
        val ms = _state.value.modules
        if (!_state.value.root.available || module.id in ms.busyIds) return
        _state.update { it.copy(modules = it.modules.copy(busyIds = it.modules.busyIds + module.id)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = ms.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud") }
                    return@launch
                }
                val res = execSu(KsuModuleManager.undoUninstallCmd(ksud, module.id), 15_000L)
                if (res.exitCode == 0 && !res.timedOut) {
                    val msg = "已撤销卸载「${module.name}」"
                    appendLog("[模块] ✓ $msg", LogLevel.SUCCESS)
                    _state.update { it.copy(toast = msg) }
                } else {
                    val detail = res.stderr.trim().ifEmpty { res.stdout.trim() }.ifEmpty { "exit ${res.exitCode}" }
                    appendLog("[模块] ✗ 撤销卸载「${module.name}」失败：$detail", LogLevel.ERROR)
                    _state.update { it.copy(toast = "撤销失败：${detail.take(80)}") }
                }
            } finally {
                _state.update { it.copy(modules = it.modules.copy(busyIds = it.modules.busyIds - module.id)) }
                refreshModules()
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String {
        val app = getApplication<Application>()
        return runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "module.zip"
    }

    private fun appendModuleOpLine(line: String) {
        _state.update { st ->
            val cur = st.modules.op
            val nextLines = if (cur.lines.size >= 1200) cur.lines.takeLast(1000) + line else cur.lines + line
            st.copy(modules = st.modules.copy(op = cur.copy(lines = nextLines)))
        }
    }

    /** 从用户选择的 .zip URI 安装 KernelSU 模块，实时流式输出刷入日志 */
    fun installModuleFromUri(uri: Uri) {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "请先获取 Root 权限再安装模块") }
            return
        }
        if (_state.value.modules.op.running) {
            _state.update { it.copy(toast = "已有模块操作正在进行，请稍候") }
            return
        }
        moduleOpJob?.cancel()
        moduleOpJob = viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val displayName = queryDisplayName(uri)
            val cacheDir = File(app.cacheDir, "module_install").apply { mkdirs() }
            val tempZip = File(cacheDir, "mod_${System.currentTimeMillis()}.zip")
            var stagedRemotePath: String? = null
            _state.update {
                it.copy(
                    modules = it.modules.copy(
                        op = ModuleOpSession(
                            visible = true,
                            title = "安装模块",
                            subtitle = "正在读取 $displayName…",
                            lines = listOf("* 正在准备安装包：$displayName"),
                            running = true,
                        ),
                    ),
                )
            }
            try {
                val inputStream = app.contentResolver.openInputStream(uri)
                    ?: error("无法读取所选文件，请重新选择")
                inputStream.use { input ->
                    val head = ByteArray(4)
                    var headRead = 0
                    while (headRead < 4) {
                        val n = input.read(head, headRead, 4 - headRead)
                        if (n <= 0) break
                        headRead += n
                    }
                    if (headRead < 4 || !KsuModuleManager.hasZipMagic(head)) {
                        error("所选文件不是有效的 ZIP 模块压缩包")
                    }
                    FileOutputStream(tempZip).use { out ->
                        out.write(head, 0, headRead)
                        input.copyTo(out, 64 * 1024)
                        out.flush()
                    }
                }
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                    ?: error("未找到可执行的 ksud（/data/adb/ksud）")
                val (installPath, copiedToTmp) = stageFileForRoot(tempZip, "/data/local/tmp/dw_mod_install.zip")
                if (copiedToTmp) stagedRemotePath = installPath

                _state.update {
                    it.copy(
                        modules = it.modules.copy(
                            op = it.modules.op.copy(subtitle = "正在安装 $displayName…"),
                        ),
                    )
                }
                appendLog("▶ [模块] ksud module install $displayName", LogLevel.COMMAND)
                appendModuleOpLine("* 执行：ksud module install $displayName")
                val proc = openSuStreamProcess(KsuModuleManager.installCmd(ksud, installPath))
                val exit = KsuModuleManager.streamProcess(proc) { line ->
                    appendModuleOpLine(line)
                    if (line.isNotBlank()) appendLog("[模块] $line", classify(line))
                }
                if (exit == 0) {
                    appendLog("✓ [模块] $displayName 安装完成", LogLevel.SUCCESS)
                    appendModuleOpLine("✓ 安装完成，软重启后模块生效")
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                needsReload = true,
                                op = it.modules.op.copy(
                                    running = false,
                                    success = true,
                                    subtitle = "安装完成 · 软重启后生效",
                                    offerSoftReboot = true,
                                ),
                            ),
                            toast = "模块安装完成，请软重启使其生效",
                        )
                    }
                } else {
                    appendLog("✗ [模块] $displayName 安装失败 (exit $exit)", LogLevel.ERROR)
                    appendModuleOpLine("! 安装失败 (exit $exit)")
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                op = it.modules.op.copy(
                                    running = false,
                                    success = false,
                                    subtitle = "安装失败 (exit $exit)",
                                    offerSoftReboot = false,
                                ),
                            ),
                            toast = "模块安装失败 (exit $exit)",
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                appendLog("✗ [模块] 安装异常：$msg", LogLevel.ERROR)
                appendModuleOpLine("! 错误：$msg")
                _state.update {
                    it.copy(
                        modules = it.modules.copy(
                            op = it.modules.op.copy(
                                running = false,
                                success = false,
                                subtitle = "安装失败",
                                offerSoftReboot = false,
                            ),
                        ),
                        toast = "安装失败：$msg",
                    )
                }
            } finally {
                runCatching { tempZip.delete() }
                stagedRemotePath?.let { remote ->
                    runCatching { execSu("rm -f ${shellQuote(remote)}", 5_000L) }
                }
                refreshModules()
            }
        }
    }

    /** 执行模块的 action.sh 脚本并实时流式展示输出 */
    fun runModuleAction(module: KsuModule) {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "请先获取 Root 权限") }
            return
        }
        if (_state.value.modules.op.running) {
            _state.update { it.copy(toast = "已有模块操作正在进行，请稍候") }
            return
        }
        moduleOpJob?.cancel()
        moduleOpJob = viewModelScope.launch(Dispatchers.IO) {
            _state.update {
                it.copy(
                    modules = it.modules.copy(
                        op = ModuleOpSession(
                            visible = true,
                            title = "运行模块脚本",
                            subtitle = "${module.name} · 执行中…",
                            moduleId = module.id,
                            lines = listOf("* 执行：ksud module action ${module.id}"),
                            running = true,
                        ),
                    ),
                )
            }
            try {
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                    ?: error("未找到可执行的 ksud")
                appendLog("▶ [模块] ksud module action ${module.id}", LogLevel.COMMAND)
                val proc = openSuStreamProcess(KsuModuleManager.actionCmd(ksud, module.id))
                val exit = KsuModuleManager.streamProcess(proc) { line ->
                    appendModuleOpLine(line)
                    if (line.isNotBlank()) appendLog("[模块:${module.id}] $line", classify(line))
                }
                val ok = exit == 0
                appendLog(
                    if (ok) "✓ [模块] ${module.name} 脚本执行完成" else "✗ [模块] ${module.name} 脚本退出 (exit $exit)",
                    if (ok) LogLevel.SUCCESS else LogLevel.WARN,
                )
                appendModuleOpLine(if (ok) "✓ 脚本执行完成 (exit 0)" else "! 脚本退出 (exit $exit)")
                _state.update {
                    it.copy(
                        modules = it.modules.copy(
                            op = it.modules.op.copy(
                                running = false,
                                success = ok,
                                subtitle = if (ok) "执行完成" else "退出码 $exit",
                            ),
                        ),
                        toast = if (ok) "「${module.name}」脚本执行完成" else "脚本退出 (exit $exit)",
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = t.message ?: t.javaClass.simpleName
                appendModuleOpLine("! 执行异常：$msg")
                _state.update {
                    it.copy(
                        modules = it.modules.copy(
                            op = it.modules.op.copy(running = false, success = false, subtitle = "执行异常"),
                        ),
                        toast = "脚本执行失败：$msg",
                    )
                }
            } finally {
                refreshModules()
            }
        }
    }

    fun dismissModuleOp() {
        if (_state.value.modules.op.running) return
        _state.update { it.copy(modules = it.modules.copy(op = ModuleOpSession())) }
    }

    /** 开关 KSU 内置 Zygisk（`ksud zygisk on` / `ksud zygisk off`） */
    fun setBuiltinZygiskEnabled(enabled: Boolean) {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "需要 Root 权限才能管理内置 Zygisk") }
            return
        }
        if (!zygiskBusy.compareAndSet(false, true)) return
        _state.update {
            it.copy(
                modules = it.modules.copy(
                    zygisk = it.modules.zygisk.copy(busy = true, error = null),
                ),
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud，无法操作内置 Zygisk") }
                    return@launch
                }
                val cmd = if (enabled) KsuModuleManager.zygiskOnCmd(ksud) else KsuModuleManager.zygiskOffCmd(ksud)
                appendLog("▶ [Zygisk] ksud zygisk ${if (enabled) "on" else "off"}", LogLevel.COMMAND)
                val res = execSu(cmd, 35_000L)
                val combined = listOf(res.stdout.trim(), res.stderr.trim()).filter { it.isNotBlank() }.joinToString("\n")
                combined.lineSequence().take(12).forEach { line ->
                    appendLog("[Zygisk] $line", classify(line))
                }
                if (res.exitCode == 0 && !res.timedOut) {
                    val needRebootHint = combined.contains("reboot", ignoreCase = true)
                    val msg = when {
                        enabled -> "已开启并启动内置 Zygisk"
                        needRebootHint -> "已关闭内置 Zygisk（相关进程将在重启/软重启后停止）"
                        else -> "已关闭内置 Zygisk"
                    }
                    appendLog("✓ [Zygisk] $msg", LogLevel.SUCCESS)
                    _state.update { it.copy(toast = msg) }
                } else {
                    val detail = combined.ifBlank { if (res.timedOut) "命令超时" else "exit ${res.exitCode}" }
                    appendLog("✗ [Zygisk] 操作失败：$detail", LogLevel.ERROR)
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(
                                zygisk = it.modules.zygisk.copy(error = detail.take(160)),
                            ),
                            toast = "内置 Zygisk 操作失败：${detail.take(80)}",
                        )
                    }
                }
            } finally {
                zygiskBusy.set(false)
                _state.update {
                    it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = false)))
                }
                refreshModules()
            }
        }
    }

    /** 热重载内置 Zygisk（`ksud zygisk rearm`），无需重启即可重新注入并刷新模块 */
    fun rearmBuiltinZygisk() {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "需要 Root 权限") }
            return
        }
        if (!zygiskBusy.compareAndSet(false, true)) return
        _state.update {
            it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = true, error = null)))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud") }
                    return@launch
                }
                appendLog("▶ [Zygisk] ksud zygisk rearm", LogLevel.COMMAND)
                val res = execSu(KsuModuleManager.zygiskRearmCmd(ksud), 35_000L)
                val combined = listOf(res.stdout.trim(), res.stderr.trim()).filter { it.isNotBlank() }.joinToString("\n")
                combined.lineSequence().take(12).forEach { line ->
                    appendLog("[Zygisk] $line", classify(line))
                }
                if (res.exitCode == 0 && !res.timedOut) {
                    appendLog("✓ [Zygisk] 内置 Zygisk 已重载", LogLevel.SUCCESS)
                    _state.update { it.copy(toast = "内置 Zygisk 重载完成") }
                } else {
                    val detail = combined.ifBlank { if (res.timedOut) "命令超时" else "exit ${res.exitCode}" }
                    appendLog("✗ [Zygisk] 重载失败：$detail", LogLevel.ERROR)
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(zygisk = it.modules.zygisk.copy(error = detail.take(160))),
                            toast = "重载失败：${detail.take(80)}",
                        )
                    }
                }
            } finally {
                zygiskBusy.set(false)
                _state.update {
                    it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = false)))
                }
                refreshModules()
            }
        }
    }

    /** 在内置 Zygisk（`builtin`）与已安装的第三方 Zygisk 提供者模块之间热切换 */
    fun switchZygiskProvider(target: String, displayName: String) {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "需要 Root 权限") }
            return
        }
        if (!zygiskBusy.compareAndSet(false, true)) return
        _state.update {
            it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = true, error = null)))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud") }
                    return@launch
                }
                appendLog("▶ [Zygisk] ksud zygisk switch $target", LogLevel.COMMAND)
                val res = execSu(KsuModuleManager.zygiskSwitchCmd(ksud, target), 35_000L)
                val combined = listOf(res.stdout.trim(), res.stderr.trim()).filter { it.isNotBlank() }.joinToString("\n")
                combined.lineSequence().take(12).forEach { line ->
                    appendLog("[Zygisk] $line", classify(line))
                }
                if (res.exitCode == 0 && !res.timedOut) {
                    val msg = "已切换 Zygisk 实现为「$displayName」"
                    appendLog("✓ [Zygisk] $msg", LogLevel.SUCCESS)
                    _state.update { it.copy(toast = msg) }
                } else {
                    val detail = combined.ifBlank { if (res.timedOut) "命令超时" else "exit ${res.exitCode}" }
                    appendLog("✗ [Zygisk] 切换失败：$detail", LogLevel.ERROR)
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(zygisk = it.modules.zygisk.copy(error = detail.take(160))),
                            toast = "切换失败：${detail.take(80)}",
                        )
                    }
                }
            } finally {
                zygiskBusy.set(false)
                _state.update {
                    it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = false)))
                }
                refreshModules()
            }
        }
    }

    /** 修改内置 Zygisk（NyaZygisk `config.prop`）配置项，如 `custom_linker`、`plt_engine` */
    fun setBuiltinZygiskConfig(key: String, value: String) {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "需要 Root 权限") }
            return
        }
        if (!zygiskBusy.compareAndSet(false, true)) return
        _state.update {
            it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = true, error = null)))
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未检测到 ksud") }
                    return@launch
                }
                appendLog("▶ [Zygisk] ksud zygisk config set $key $value", LogLevel.COMMAND)
                val res = execSu(KsuModuleManager.zygiskConfigSetCmd(ksud, key, value), 15_000L)
                val combined = listOf(res.stdout.trim(), res.stderr.trim()).filter { it.isNotBlank() }.joinToString("\n")
                if (res.exitCode == 0 && !res.timedOut) {
                    val msg = "已保存 $key = $value，点「重载」后生效"
                    appendLog("✓ [Zygisk] $msg", LogLevel.SUCCESS)
                    _state.update { it.copy(toast = msg) }
                } else {
                    val detail = combined.ifBlank { if (res.timedOut) "命令超时" else "exit ${res.exitCode}" }
                    appendLog("✗ [Zygisk] 修改配置失败：$detail", LogLevel.ERROR)
                    _state.update {
                        it.copy(
                            modules = it.modules.copy(zygisk = it.modules.zygisk.copy(error = detail.take(160))),
                            toast = "设置失败：${detail.take(80)}",
                        )
                    }
                }
            } finally {
                zygiskBusy.set(false)
                _state.update {
                    it.copy(modules = it.modules.copy(zygisk = it.modules.zygisk.copy(busy = false)))
                }
                refreshModules()
            }
        }
    }

    /** 调用 `ksud soft-reboot` 软重启用户空间，使模块变更生效同时保留临时 Root */
    fun softRebootForModules() {
        if (!_state.value.root.available) {
            _state.update { it.copy(toast = "需要 Root 权限才能执行软重启") }
            return
        }
        if (!softRebootRunning.compareAndSet(false, true)) return
        _state.update { it.copy(modules = it.modules.copy(softRebooting = true)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val ksud = _state.value.modules.ksudPath ?: resolveKsudPath()
                if (ksud == null) {
                    _state.update { it.copy(toast = "未找到 ksud，无法软重启") }
                    return@launch
                }
                appendLog("[模块] ↻ 正在执行 ksud soft-reboot…", LogLevel.INFO)
                val cmd = "setsid ${KsuModuleManager.shellQuote(ksud)} soft-reboot </dev/null >/dev/null 2>&1 &"
                val res = execSu(cmd, 8_000L)
                if (res.exitCode == 0 && !res.timedOut) {
                    _state.update { it.copy(toast = "已发起软重启，系统界面即将重新加载") }
                    delay(12_000L)
                } else {
                    val detail = res.stderr.trim().ifEmpty { "exit ${res.exitCode}" }
                    appendLog("[模块] ✗ 软重启启动失败：$detail", LogLevel.ERROR)
                    _state.update { it.copy(toast = "软重启失败：${detail.take(80)}") }
                }
            } finally {
                softRebootRunning.set(false)
                _state.update { it.copy(modules = it.modules.copy(softRebooting = false)) }
            }
        }
    }

    // ───────────────────────── 应用更新 ─────────────────────────

    /** 保存更新软件加速下载地址（空串表示恢复默认直连） */
    fun setUpdateProxy(raw: String, announce: Boolean = true) {
        val norm = AppUpdater.normalizeProxyPrefix(raw)
        val stored = if (norm.isEmpty()) "" else norm.trimEnd('/')
        prefs.edit().putString(KEY_UPDATE_PROXY, stored).apply()
        val msg = if (stored.isEmpty()) "已切换为默认直连" else "已保存加速地址：$stored"
        _state.update {
            it.copy(
                update = it.update.copy(proxyUrl = stored),
                toast = if (announce) msg else it.toast,
            )
        }
    }

    /**
     * 检查 GitHub Releases 最新版本。
     * @param autoDownloadIfNewer true 时若发现新版本则立即下载并安装（对应「立即更新」一键操作）
     * @param proxyOverride 若用户在输入框填写了尚未手动点保存的新地址，先静默保存并生效
     */
    fun checkAppUpdate(autoDownloadIfNewer: Boolean = false, proxyOverride: String? = null) {
        val phase = _state.value.update.phase
        if (phase == UpdatePhase.DOWNLOADING || phase == UpdatePhase.INSTALLING_ROOT) return
        if (proxyOverride != null) {
            val normOverride = AppUpdater.normalizeProxyPrefix(proxyOverride)
            val normCur = AppUpdater.normalizeProxyPrefix(_state.value.update.proxyUrl)
            if (normOverride != normCur) setUpdateProxy(proxyOverride, announce = false)
        }
        updateJob?.cancel()
        val proxy = _state.value.update.proxyUrl
        val isDirect = AppUpdater.normalizeProxyPrefix(proxy).isEmpty()
        _state.update {
            it.copy(
                update = it.update.copy(
                    phase = UpdatePhase.CHECKING,
                    error = null,
                    lastErrorWasDirect = false,
                    lastErrorWasDownload = false,
                ),
            )
        }
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            appendLog("[更新] 正在检查最新版本（${if (isDirect) "直连" else "加速：$proxy"}）…", LogLevel.INFO)
            val result = AppUpdater.checkLatestRelease(proxy)
            result.onSuccess { release ->
                val cmp = AppUpdater.compareVersions(release.versionName, BuildConfig.VERSION_NAME)
                val nextPhase = if (cmp > 0) UpdatePhase.AVAILABLE else UpdatePhase.UP_TO_DATE
                val msg = if (cmp > 0) {
                    "发现新版本 ${release.tagName}（当前 v${BuildConfig.VERSION_NAME}）"
                } else {
                    "当前已是最新版本 (${release.tagName})"
                }
                appendLog("[更新] ✓ $msg", LogLevel.SUCCESS)
                _state.update {
                    it.copy(
                        update = it.update.copy(
                            phase = nextPhase,
                            release = release,
                            lastCheckedAt = System.currentTimeMillis(),
                            error = null,
                            lastErrorWasDirect = false,
                            lastErrorWasDownload = false,
                        ),
                        toast = msg,
                    )
                }
                if (autoDownloadIfNewer && cmp > 0) {
                    downloadAndInstallUpdate()
                }
            }.onFailure { err ->
                val msg = err.message ?: "检查更新失败"
                appendLog("[更新] ✗ $msg", LogLevel.ERROR)
                _state.update {
                    it.copy(
                        update = it.update.copy(
                            phase = UpdatePhase.ERROR,
                            error = msg,
                            lastErrorWasDirect = isDirect,
                            lastErrorWasDownload = false,
                        ),
                        toast = msg.take(80),
                    )
                }
            }
        }
    }

    /** 直连失败时一键切换到优先加速地址 https://gh-proxy.com 并重试 */
    fun retryUpdateWithPreferredProxy() {
        val preferred = AppUpdater.PREFERRED_PROXY
        val retryDownload = _state.value.update.lastErrorWasDownload && _state.value.update.release != null
        prefs.edit().putString(KEY_UPDATE_PROXY, preferred).apply()
        _state.update {
            it.copy(
                update = it.update.copy(
                    proxyUrl = preferred,
                    error = null,
                    lastErrorWasDirect = false,
                    lastErrorWasDownload = false,
                ),
                toast = "已切换为 $preferred 加速并重试",
            )
        }
        if (retryDownload) downloadAndInstallUpdate() else checkAppUpdate()
    }

    /** 下载最新版 APK 并自动安装（有 Root 走 Root 安装，无 Root 走系统默认安装） */
    fun downloadAndInstallUpdate(proxyOverride: String? = null) {
        val cur = _state.value.update
        if (cur.phase == UpdatePhase.DOWNLOADING || cur.phase == UpdatePhase.INSTALLING_ROOT) return
        if (proxyOverride != null) {
            val normOverride = AppUpdater.normalizeProxyPrefix(proxyOverride)
            val normCur = AppUpdater.normalizeProxyPrefix(cur.proxyUrl)
            if (normOverride != normCur) setUpdateProxy(proxyOverride, announce = false)
        }
        val release = _state.value.update.release
        if (release == null) {
            checkAppUpdate(autoDownloadIfNewer = true)
            return
        }
        updateJob?.cancel()
        val proxy = _state.value.update.proxyUrl
        val isDirect = AppUpdater.normalizeProxyPrefix(proxy).isEmpty()
        val downloadUrl = AppUpdater.buildAcceleratedUrl(release.downloadUrl, proxy)
        _state.update {
            it.copy(
                update = it.update.copy(
                    phase = UpdatePhase.DOWNLOADING,
                    downloadedBytes = 0L,
                    totalBytes = release.assetSize,
                    activeDownloadUrl = downloadUrl,
                    error = null,
                    lastErrorWasDirect = false,
                    lastErrorWasDownload = false,
                ),
            )
        }
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val dest = AppUpdater.apkDestination(app, release.versionName)
            appendLog("[更新] ▶ 开始下载 ${release.tagName}：$downloadUrl", LogLevel.INFO)
            val dl = AppUpdater.downloadApk(downloadUrl, dest) { bytes, total ->
                _state.update { st ->
                    st.copy(
                        update = st.update.copy(
                            downloadedBytes = bytes,
                            totalBytes = if (total > 0L) total else st.update.totalBytes,
                        ),
                    )
                }
            }
            dl.onFailure { err ->
                val msg = err.message ?: "下载失败"
                appendLog("[更新] ✗ $msg", LogLevel.ERROR)
                _state.update {
                    it.copy(
                        update = it.update.copy(
                            phase = UpdatePhase.ERROR,
                            error = msg,
                            lastErrorWasDirect = isDirect,
                            lastErrorWasDownload = true,
                        ),
                        toast = msg.take(80),
                    )
                }
                return@launch
            }
            val apkFile = dl.getOrThrow()
            val verifyErr = AppUpdater.verifyApkForSelf(app, apkFile)
            if (verifyErr != null) {
                runCatching { apkFile.delete() }
                appendLog("[更新] ✗ 安装包校验失败：$verifyErr", LogLevel.ERROR)
                _state.update {
                    it.copy(
                        update = it.update.copy(
                            phase = UpdatePhase.ERROR,
                            error = verifyErr,
                            lastErrorWasDirect = isDirect,
                            lastErrorWasDownload = true,
                        ),
                        toast = verifyErr,
                    )
                }
                return@launch
            }
            appendLog("[更新] ✓ 下载并校验完成：${apkFile.name} (${apkFile.length()} bytes)", LogLevel.SUCCESS)
            _state.update {
                it.copy(
                    update = it.update.copy(
                        phase = UpdatePhase.READY_TO_INSTALL,
                        downloadedApkPath = apkFile.absolutePath,
                        downloadedVersion = release.versionName,
                        error = null,
                    ),
                )
            }
            installDownloadedApkInternal(apkFile)
        }
    }

    fun cancelUpdateDownload() {
        if (_state.value.update.phase != UpdatePhase.DOWNLOADING) return
        updateJob?.cancel()
        val rel = _state.value.update.release
        val fallbackPhase = when {
            rel == null -> UpdatePhase.IDLE
            AppUpdater.compareVersions(rel.versionName, BuildConfig.VERSION_NAME) > 0 -> UpdatePhase.AVAILABLE
            else -> UpdatePhase.UP_TO_DATE
        }
        appendLog("[更新] ■ 已取消下载", LogLevel.WARN)
        _state.update {
            it.copy(
                update = it.update.copy(phase = fallbackPhase, activeDownloadUrl = null),
                toast = "已取消下载",
            )
        }
    }

    /** 安装已下载到本地缓存的更新 APK（按当前 Root 状态自动选择安装方式） */
    fun installDownloadedUpdate() {
        val path = _state.value.update.downloadedApkPath ?: return
        val file = File(path)
        val app = getApplication<Application>()
        val verifyErr = AppUpdater.verifyApkForSelf(app, file)
        if (verifyErr != null) {
            _state.update {
                it.copy(
                    update = it.update.copy(phase = UpdatePhase.ERROR, error = verifyErr, downloadedApkPath = null),
                    toast = verifyErr,
                )
            }
            return
        }
        updateJob?.cancel()
        updateJob = viewModelScope.launch(Dispatchers.IO) {
            installDownloadedApkInternal(file)
        }
    }

    fun consumePendingSystemInstall() {
        _state.update { it.copy(pendingSystemInstallApk = null) }
    }

    private suspend fun installDownloadedApkInternal(apkFile: File) {
        val app = getApplication<Application>()
        val hasRoot = _state.value.root.available ||
            (localSu.ready() && (withTimeoutOrNull(8_000L) { runFreshRootCheck(announce = false) }?.available == true))
        if (!hasRoot) {
            appendLog("[更新] 未检测到 Root，改用系统默认安装器安装 ${apkFile.name}", LogLevel.INFO)
            _state.update {
                it.copy(
                    update = it.update.copy(phase = UpdatePhase.READY_TO_INSTALL),
                    pendingSystemInstallApk = apkFile.absolutePath,
                    toast = "正在拉起系统安装器…",
                )
            }
            return
        }
        // ── 有 Root：直接走 Root 静默覆盖安装，成功后自动重启新版本 App ──
        _state.update {
            it.copy(
                update = it.update.copy(phase = UpdatePhase.INSTALLING_ROOT, error = null),
                toast = "检测到 Root，正在直接安装更新…",
            )
        }
        appendLog("[更新] 检测到 Root，正在通过 pm install 静默安装 ${apkFile.name}…", LogLevel.INFO)
        val remoteApk = "/data/local/tmp/dw_update.apk"
        val remoteOut = "/data/local/tmp/dw_update.out"
        val remoteDone = "/data/local/tmp/dw_update.done"
        try {
            val (stagedPath, copiedViaStream) = stageFileForRoot(apkFile, remoteApk)
            if (!copiedViaStream) {
                val cpRes = execSu("cp ${shellQuote(stagedPath)} '$remoteApk' && chmod 644 '$remoteApk'", 20_000L)
                if (cpRes.exitCode != 0 || cpRes.timedOut) {
                    error("复制安装包到临时目录失败：${cpRes.stderr.trim().ifEmpty { "exit ${cpRes.exitCode}" }}")
                }
            }
            execSu("rm -f '$remoteOut' '$remoteDone'", 5_000L)
            val size = apkFile.length()
            val pkg = app.packageName
            val installScript = """
                out=${'$'}(pm install -r -S $size < '$remoteApk' 2>&1)
                rc=${'$'}?
                if [ "${'$'}rc" -ne 0 ] || ! printf '%s' "${'$'}out" | grep -q 'Success'; then
                  out2=${'$'}(pm install -r '$remoteApk' 2>&1)
                  rc2=${'$'}?
                  if [ "${'$'}rc2" -eq 0 ] && printf '%s' "${'$'}out2" | grep -q 'Success'; then
                    out="${'$'}out2"
                    rc="${'$'}rc2"
                  elif [ -n "${'$'}out2" ]; then
                    out="${'$'}out / ${'$'}out2"
                    rc="${'$'}rc2"
                  fi
                fi
                rm -f '$remoteApk'
                printf '%s\n' "${'$'}out" > '$remoteOut'
                echo "${'$'}rc" > '$remoteDone'
                if [ "${'$'}rc" -eq 0 ] && printf '%s' "${'$'}out" | grep -q 'Success'; then
                  sleep 1.2
                  am start -n $pkg/.MainActivity >/dev/null 2>&1
                  rm -f '$remoteOut' '$remoteDone'
                fi
            """.trimIndent()
            val launchCmd = "setsid sh -c ${shellQuote(installScript)} </dev/null >/dev/null 2>&1 &"
            val launched = execSu(launchCmd, 8_000L)
            if (launched.exitCode != 0 || launched.timedOut) {
                error("启动 Root 安装进程失败：${launched.stderr.trim().ifEmpty { "exit ${launched.exitCode}" }}")
            }
            // 等待安装结果；若成功，系统会杀掉当前旧进程并由上面 setsid 脚本重新拉起新版 App
            val deadline = System.currentTimeMillis() + 90_000L
            while (System.currentTimeMillis() < deadline) {
                delay(500)
                val poll = execSu("if [ -f '$remoteDone' ]; then echo DONE; cat '$remoteDone'; echo '---OUT---'; cat '$remoteOut' 2>/dev/null; fi", 6_000L)
                if (poll.stdout.startsWith("DONE")) {
                    val body = poll.stdout.removePrefix("DONE").trim()
                    val rcStr = body.substringBefore("---OUT---").trim()
                    val outStr = body.substringAfter("---OUT---", "").trim()
                    val rc = rcStr.toIntOrNull() ?: -1
                    execSu("rm -f '$remoteOut' '$remoteDone' '$remoteApk'", 5_000L)
                    if (rc == 0 && outStr.contains("Success")) {
                        appendLog("[更新] ✓ Root 安装成功", LogLevel.SUCCESS)
                        _state.update {
                            it.copy(
                                update = it.update.copy(phase = UpdatePhase.UP_TO_DATE),
                                toast = "更新安装成功",
                            )
                        }
                        return
                    } else {
                        val reason = outStr.ifBlank { "pm install exit $rc" }
                        appendLog("[更新] ✗ Root 安装失败：$reason，尝试回退系统默认安装器", LogLevel.WARN)
                        _state.update {
                            it.copy(
                                update = it.update.copy(phase = UpdatePhase.READY_TO_INSTALL, error = "Root 安装失败：$reason"),
                                pendingSystemInstallApk = apkFile.absolutePath,
                                toast = "Root 安装未成功，已改用系统安装器",
                            )
                        }
                        return
                    }
                }
            }
            error("Root 安装等待超时，可尝试改用系统默认安装")
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            val msg = t.message ?: t.javaClass.simpleName
            appendLog("[更新] ✗ Root 安装异常：$msg，改用系统默认安装器", LogLevel.WARN)
            runCatching { execSu("rm -f '$remoteApk' '$remoteOut' '$remoteDone'", 5_000L) }
            _state.update {
                it.copy(
                    update = it.update.copy(phase = UpdatePhase.READY_TO_INSTALL, error = msg),
                    pendingSystemInstallApk = apkFile.absolutePath,
                    toast = "Root 安装异常，已切换系统默认安装器",
                )
            }
        }
    }

    // ───────────────────────── 设置 ─────────────────────────

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _state.update { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DYNAMIC, enabled).apply()
        _state.update { it.copy(dynamicColor = enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_SCREEN, enabled).apply()
        _state.update { it.copy(keepScreenOn = enabled) }
    }

    fun onResume() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshShell()
            // 即使 Shizuku 不在线，也尝试用本机 su 直连确认 Root 状态
            checkRoot(announce = false)
            if (_state.value.shell.ready) refreshDeployment()
        }
    }
}

/** 单引号包裹参数，供 shell 命令安全传递路径 */
private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
