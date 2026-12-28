package com.dirtywrap.app.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

/** KernelSU / SukiSU-Nova 已安装模块条目（对应 `ksud module list` 输出） */
data class KsuModule(
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val update: Boolean,
    val remove: Boolean,
    val hasActionScript: Boolean,
    val hasWebUi: Boolean,
    val mount: Boolean = true,
    val metamodule: Boolean = false,
    val updateJson: String = "",
    /** 是否为第三方 Zygisk 实现模块（如 ZygiskNext / ReZygisk / NeoZygisk） */
    val zygiskProvider: Boolean = false,
    /** 该第三方 Zygisk 模块当前是否正在运行 */
    val zygiskRunning: Boolean = false,
    /** 是否正被内置 Zygisk 接管并抑制启动 */
    val suppressedByBuiltin: Boolean = false,
) {
    val dirPath: String get() = "/data/adb/modules/$id"
}

/** 单个 Zygote 进程注入状态（来自 `ksud zygisk status` 的 `zygotes` 数组） */
data class ZygoteStatus(
    val abi: String,
    val status: String,
)

/** 内置 Zygisk 正在服务的模块信息（来自 `ksud zygisk modules`） */
data class ZygiskServedModule(
    val id: String,
    val name: String,
    val loaded: Boolean,
    val status: String = "",
    val abis: List<String> = emptyList(),
    val processCount: Int = 0,
)

/** 内置 Zygisk（NyaZygisk）当前运行与配置状态 */
data class BuiltinZygiskState(
    val supported: Boolean = true,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val enabled: Boolean = false,
    val monitorRunning: Boolean = false,
    val daemonRunning: Boolean = false,
    val zygoteInjected: Boolean = false,
    val fullyActive: Boolean = false,
    val version: String = "",
    val versionCode: Int = 0,
    val zygotes: List<ZygoteStatus> = emptyList(),
    val monitorPid: Int? = null,
    val daemonCount: Int = 0,
    /** 当前生效的 Zygisk 实现状态（running / reboot / disabled / none 等） */
    val activeState: String = "",
    /** 当前生效的 Zygisk 实现 ID（builtin 或第三方模块 ID） */
    val activeTarget: String = "",
    val activeName: String = "",
    /** `ksud zygisk config get` 返回的 NyaZygisk config.prop 键值 */
    val config: Map<String, String> = emptyMap(),
    /** `ksud zygisk modules` 返回的已接入 Zygisk 模块 */
    val servedModules: List<ZygiskServedModule> = emptyList(),
    val error: String? = null,
) {
    val customLinkerEnabled: Boolean
        get() = config["custom_linker"]?.trim()?.lowercase() in setOf("1", "true", "yes", "on")

    val pltEngine: String
        get() = config["plt_engine"]?.trim()?.lowercase()?.ifEmpty { "lsplt" } ?: "lsplt"
}

/** 模块安装 / Action 脚本执行的实时输出会话 */
data class ModuleOpSession(
    val visible: Boolean = false,
    val title: String = "",
    val subtitle: String = "",
    val moduleId: String? = null,
    val lines: List<String> = emptyList(),
    val running: Boolean = false,
    val success: Boolean? = null,
    val offerSoftReboot: Boolean = false,
)

/** KSU 模块管理页面状态 */
data class ModuleManagerState(
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val ksudPath: String? = null,
    val modules: List<KsuModule> = emptyList(),
    val busyIds: Set<String> = emptySet(),
    val op: ModuleOpSession = ModuleOpSession(),
    /** 内置 Zygisk 管理状态（SukiSU-Nova / NyaZygisk） */
    val zygisk: BuiltinZygiskState = BuiltinZygiskState(),
    /** 安装、切换启停或标记卸载后提示软重启生效 */
    val needsReload: Boolean = false,
    val softRebooting: Boolean = false,
    val error: String? = null,
)

object KsuModuleManager {

    const val DEFAULT_KSUD_PATH = "/data/adb/ksud"
    const val FALLBACK_KSUD_PATH = "/data/local/tmp/dwroot/ksud"
    val PLT_ENGINES = listOf("lsplt", "yukiplt", "bytehook")
    private val MODULE_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
    private val CONFIG_KEY_REGEX = Regex("^[A-Za-z0-9_.-]{1,64}$")
    private val ANSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

    /** 在 Root 环境下查找可执行的 ksud 路径 */
    val LOCATE_KSUD_SCRIPT: String = """
        for p in '$DEFAULT_KSUD_PATH' '$FALLBACK_KSUD_PATH'; do
          if [ -x "${'$'}p" ]; then
            echo "${'$'}p"
            exit 0
          fi
        done
        if command -v ksud >/dev/null 2>&1; then
          command -v ksud
          exit 0
        fi
        exit 1
    """.trimIndent()

    fun isValidModuleId(id: String): Boolean =
        id.isNotEmpty() && !id.contains("..") && MODULE_ID_REGEX.matches(id)

    fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun stripAnsi(text: String): String = ANSI_REGEX.replace(text, "")

    fun listCmd(ksud: String): String = "${shellQuote(ksud)} module list"

    fun enableCmd(ksud: String, id: String): String {
        require(isValidModuleId(id)) { "非法模块 ID: $id" }
        return "${shellQuote(ksud)} module enable ${shellQuote(id)}"
    }

    fun disableCmd(ksud: String, id: String): String {
        require(isValidModuleId(id)) { "非法模块 ID: $id" }
        return "${shellQuote(ksud)} module disable ${shellQuote(id)}"
    }

    fun uninstallCmd(ksud: String, id: String): String {
        require(isValidModuleId(id)) { "非法模块 ID: $id" }
        return "${shellQuote(ksud)} module uninstall ${shellQuote(id)}"
    }

    fun undoUninstallCmd(ksud: String, id: String): String {
        require(isValidModuleId(id)) { "非法模块 ID: $id" }
        val removeFlag = shellQuote("/data/adb/modules/$id/remove")
        return "${shellQuote(ksud)} module undo-uninstall ${shellQuote(id)} || rm -f $removeFlag"
    }

    fun installCmd(ksud: String, zipPath: String): String =
        "${shellQuote(ksud)} module install ${shellQuote(zipPath)}"

    fun actionCmd(ksud: String, id: String): String {
        require(isValidModuleId(id)) { "非法模块 ID: $id" }
        return "${shellQuote(ksud)} module action ${shellQuote(id)}"
    }

    fun softRebootCmd(ksud: String): String = "${shellQuote(ksud)} soft-reboot"

    // ── 内置 Zygisk（ksud zygisk ...）命令 ──

    fun zygiskStatusCmd(ksud: String): String = "${shellQuote(ksud)} zygisk status"

    fun zygiskActiveCmd(ksud: String): String = "${shellQuote(ksud)} zygisk active"

    fun zygiskOnCmd(ksud: String): String = "${shellQuote(ksud)} zygisk on"

    fun zygiskOffCmd(ksud: String): String = "${shellQuote(ksud)} zygisk off"

    fun zygiskRearmCmd(ksud: String): String = "${shellQuote(ksud)} zygisk rearm"

    fun zygiskSwitchCmd(ksud: String, target: String): String {
        require(target == "builtin" || isValidModuleId(target)) { "非法 Zygisk 目标: $target" }
        return "${shellQuote(ksud)} zygisk switch ${shellQuote(target)}"
    }

    fun zygiskModulesCmd(ksud: String): String = "${shellQuote(ksud)} zygisk modules"

    fun zygiskConfigGetCmd(ksud: String): String = "${shellQuote(ksud)} zygisk config get"

    fun zygiskConfigSetCmd(ksud: String, key: String, value: String): String {
        require(CONFIG_KEY_REGEX.matches(key)) { "非法配置键: $key" }
        return "${shellQuote(ksud)} zygisk config set ${shellQuote(key)} ${shellQuote(value)}"
    }

    private const val MARK_Z_STATUS = "@@Z_STATUS@@"
    private const val MARK_Z_STATUS_RC = "@@Z_STATUS_RC="
    private const val MARK_Z_ACTIVE = "@@Z_ACTIVE@@"
    private const val MARK_Z_CONFIG = "@@Z_CONFIG@@"
    private const val MARK_Z_MODULES = "@@Z_MODULES@@"

    /** 单次 Root 调用同时采集内置 Zygisk 的 status / active / config / modules */
    fun zygiskInspectScript(ksud: String): String {
        val q = shellQuote(ksud)
        return """
            echo '$MARK_Z_STATUS'
            $q zygisk status 2>&1
            rc=${'$'}?
            echo ''
            echo "$MARK_Z_STATUS_RC${'$'}rc"
            echo '$MARK_Z_ACTIVE'
            $q zygisk active 2>/dev/null
            echo ''
            echo '$MARK_Z_CONFIG'
            $q zygisk config get 2>/dev/null
            echo ''
            echo '$MARK_Z_MODULES'
            $q zygisk modules 2>/dev/null
            echo ''
            true
        """.trimIndent()
    }

    /** 解析 `zygiskInspectScript` 的分段输出 */
    fun parseZygiskInspectOutput(rawStdout: String): BuiltinZygiskState {
        fun section(startMarker: String, endMarker: String?): String {
            val sIdx = rawStdout.indexOf(startMarker)
            if (sIdx < 0) return ""
            val contentStart = sIdx + startMarker.length
            val eIdx = if (endMarker != null) rawStdout.indexOf(endMarker, contentStart) else -1
            return (if (eIdx >= 0) rawStdout.substring(contentStart, eIdx) else rawStdout.substring(contentStart)).trim()
        }

        val statusRaw = section(MARK_Z_STATUS, MARK_Z_STATUS_RC)
        val activeRaw = section(MARK_Z_ACTIVE, MARK_Z_CONFIG)
        val configRaw = section(MARK_Z_CONFIG, MARK_Z_MODULES)
        val modulesRaw = section(MARK_Z_MODULES, null)

        if (isZygiskUnsupportedError(statusRaw, "")) {
            return BuiltinZygiskState(supported = false, loaded = true)
        }

        val base = parseZygiskStatusJson(statusRaw).getOrElse { err ->
            val rcLine = rawStdout.lineSequence().firstOrNull { it.startsWith(MARK_Z_STATUS_RC) }
            val rc = rcLine?.removePrefix(MARK_Z_STATUS_RC)?.trim()?.toIntOrNull()
            return BuiltinZygiskState(
                supported = true,
                loaded = true,
                error = if (statusRaw.isNotBlank()) statusRaw.take(160)
                else err.message ?: "读取内置 Zygisk 状态失败 (exit ${rc ?: "?"})",
            )
        }
        val (activeState, activeTarget, activeName) = parseZygiskActiveOutput(activeRaw)
        val config = parseZygiskConfigJson(configRaw)
        val served = parseZygiskModulesJson(modulesRaw)
        return base.copy(
            activeState = activeState,
            activeTarget = activeTarget,
            activeName = activeName,
            config = config,
            servedModules = served,
            error = null,
        )
    }

    /** 判断 ksud 错误输出是否表明当前版本不含 `zygisk` 子命令 */
    fun isZygiskUnsupportedError(stderr: String, stdout: String): Boolean {
        val combined = (stderr + "\n" + stdout).lowercase()
        return combined.contains("unrecognized subcommand") ||
            combined.contains("invalid subcommand") ||
            combined.contains("unknown subcommand") ||
            combined.contains("unexpected argument 'zygisk'")
    }

    /** 解析 `ksud zygisk status` 输出的 JSON 状态对象 */
    fun parseZygiskStatusJson(rawStdout: String): Result<BuiltinZygiskState> {
        val obj = extractJsonObject(rawStdout.trim())
            ?: return Result.failure(IllegalArgumentException("无法解析 zygisk status 输出：${rawStdout.trim().take(120)}"))
        return runCatching {
            val zygotes = mutableListOf<ZygoteStatus>()
            val zArr = obj.optJSONArray("zygotes")
            if (zArr != null) {
                for (i in 0 until zArr.length()) {
                    val z = zArr.optJSONObject(i) ?: continue
                    val abi = z.optString("abi", "").trim().ifEmpty { "?" }
                    val st = z.optString("status", "").trim().ifEmpty { z.optString("state", "").trim() }
                    zygotes.add(ZygoteStatus(abi = abi, status = st))
                }
            }
            val monitorObj = obj.optJSONObject("monitor")
            val monitorPid = monitorObj?.optIntFlex("pid", -1)?.takeIf { it > 0 }
            val daemonsArr = obj.optJSONArray("daemons")
            val daemonCount = daemonsArr?.length() ?: 0
            BuiltinZygiskState(
                supported = true,
                loaded = true,
                enabled = obj.optBoolFlex("enabled", default = false),
                monitorRunning = obj.optBoolFlex("monitor_running", default = monitorPid != null),
                daemonRunning = obj.optBoolFlex("daemon_running", default = daemonCount > 0),
                zygoteInjected = obj.optBoolFlex("zygote_injected", default = false),
                fullyActive = obj.optBoolFlex("fully_active", default = false),
                version = obj.optString("version", "").trim(),
                versionCode = obj.optIntFlex("version_code", 0),
                zygotes = zygotes,
                monitorPid = monitorPid,
                daemonCount = daemonCount,
            )
        }
    }

    /**
     * 解析 `ksud zygisk active` 输出（兼容 JSON 对象或纯文本行，如 `builtin running` / `none`）。
     * 返回 Triple(state, targetId, displayName)。
     */
    fun parseZygiskActiveOutput(rawStdout: String): Triple<String, String, String> {
        val trimmed = rawStdout.trim()
        if (trimmed.isEmpty()) return Triple("", "", "")
        val obj = extractJsonObject(trimmed)
        if (obj != null) {
            val state = obj.optString("state", "").trim()
                .ifEmpty { obj.optString("status", "").trim() }
            val id = obj.optString("id", "").trim()
                .ifEmpty { obj.optString("target", "").trim() }
            val name = obj.optString("name", "").trim().ifEmpty { id }
            return Triple(state, id, name)
        }
        val firstLine = trimmed.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        val parts = firstLine.split(Regex("\\s+"))
        return when {
            parts.size >= 2 -> Triple(parts[0], parts[1], parts.drop(1).joinToString(" "))
            firstLine.equals("none", ignoreCase = true) ||
                firstLine.equals("disabled", ignoreCase = true) ||
                firstLine.equals("running", ignoreCase = true) ||
                firstLine.equals("reboot", ignoreCase = true) -> Triple(firstLine.lowercase(), "", "")
            else -> Triple("", firstLine, firstLine)
        }
    }

    /** 解析 `ksud zygisk config get` 输出的 JSON 对象（键值对） */
    fun parseZygiskConfigJson(rawStdout: String): Map<String, String> {
        val trimmed = rawStdout.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val obj = extractJsonObject(trimmed)
        if (obj != null) {
            val map = linkedMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.opt(k)
                map[k] = when (v) {
                    null, JSONObject.NULL -> ""
                    else -> v.toString()
                }
            }
            return map
        }
        // 兼容 key=value 文本回退
        val map = linkedMapOf<String, String>()
        trimmed.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty() || t.startsWith("#")) return@forEach
            val eq = t.indexOf('=')
            if (eq > 0) {
                map[t.substring(0, eq).trim()] = t.substring(eq + 1).trim()
            }
        }
        return map
    }

    /** 解析 `ksud zygisk modules` 输出的已服务 Zygisk 模块 JSON 数组 */
    fun parseZygiskModulesJson(rawStdout: String): List<ZygiskServedModule> {
        val trimmed = rawStdout.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return emptyList()
        val arr = extractJsonArray(trimmed) ?: return emptyList()
        val result = ArrayList<ZygiskServedModule>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim().ifEmpty { id }
            if (id.isEmpty() && name.isEmpty()) continue
            val status = obj.optString("status", "").trim()
                .ifEmpty { obj.optString("state", "").trim() }
            val loaded = obj.optBoolFlex("loaded", default = status.equals("loaded", ignoreCase = true) || status.equals("running", ignoreCase = true))
            val abis = mutableListOf<String>()
            val abiArr = obj.optJSONArray("abis") ?: obj.optJSONArray("abi")
            if (abiArr != null) {
                for (j in 0 until abiArr.length()) {
                    val s = abiArr.optString(j).trim()
                    if (s.isNotEmpty()) abis.add(s)
                }
            } else {
                val singleAbi = obj.optString("abi", "").trim()
                if (singleAbi.isNotEmpty()) abis.add(singleAbi)
            }
            val procs = obj.optJSONArray("processes")?.length() ?: 0
            result.add(
                ZygiskServedModule(
                    id = id.ifEmpty { name },
                    name = name,
                    loaded = loaded,
                    status = status,
                    abis = abis,
                    processCount = procs,
                ),
            )
        }
        return result
    }

    /**
     * 解析 `ksud module list` 输出的 JSON 数组。
     * 兼容布尔字段以 JSON boolean 或字符串 `"true"`/`"false"` 形式出现，并容忍前后杂散日志行（含 `[warn]` 等方括号前缀）。
     */
    fun parseModuleListJson(rawStdout: String): Result<List<KsuModule>> {
        val trimmed = rawStdout.trim()
        if (trimmed.isEmpty() || trimmed == "[]") return Result.success(emptyList())
        val array = extractJsonArray(trimmed)
            ?: return Result.failure(IllegalArgumentException("ksud 输出不是有效的 JSON 数组：${trimmed.take(120)}"))
        return runCatching {
            val result = ArrayList<KsuModule>(array.length())
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (!isValidModuleId(id)) continue
                val name = obj.optString("name", "").trim().ifEmpty { id }
                val version = obj.optString("version", "").trim()
                val versionCode = obj.optIntFlex("versionCode", 0)
                val author = obj.optString("author", "").trim()
                val overrideDesc = obj.optString("override.description", "").trim()
                val description = overrideDesc.ifEmpty { obj.optString("description", "").trim() }
                val enabled = obj.optBoolFlex("enabled", default = true)
                val update = obj.optBoolFlex("update", default = false)
                val remove = obj.optBoolFlex("remove", default = false)
                val hasAction = obj.optBoolFlex("action", default = false)
                val hasWeb = obj.optBoolFlex("web", default = false)
                val mount = obj.optBoolFlex("mount", default = true)
                val metamodule = obj.optBoolFlex("metamodule", default = false) ||
                    obj.optString("metamodule", "").trim() == "1"
                val updateJson = obj.optString("updateJson", "").trim()
                val zygiskProvider = obj.optBoolFlex("zygisk_provider", default = false)
                val zygiskRunning = obj.optBoolFlex("zygisk_running", default = false)
                val suppressedByBuiltin = obj.optBoolFlex("suppressed_by_builtin", default = false)
                result.add(
                    KsuModule(
                        id = id,
                        name = name,
                        version = version,
                        versionCode = versionCode,
                        author = author,
                        description = description,
                        enabled = enabled,
                        update = update,
                        remove = remove,
                        hasActionScript = hasAction,
                        hasWebUi = hasWeb,
                        mount = mount,
                        metamodule = metamodule,
                        updateJson = updateJson,
                        zygiskProvider = zygiskProvider,
                        zygiskRunning = zygiskRunning,
                        suppressedByBuiltin = suppressedByBuiltin,
                    ),
                )
            }
            result.sortedWith(
                compareBy<KsuModule>(
                    { if (it.remove) 2 else if (it.enabled) 0 else 1 },
                    { it.name.lowercase() },
                    { it.id },
                ),
            )
        }
    }

    /** 从可能混杂日志的输出中稳健提取 JSON 对象 */
    private fun extractJsonObject(text: String): JSONObject? {
        if (text.isEmpty()) return null
        val starts = mutableListOf<Int>()
        for (i in text.indices) {
            if (text[i] == '{') starts.add(i)
        }
        val ends = mutableListOf<Int>()
        for (i in text.lastIndex downTo 0) {
            if (text[i] == '}') ends.add(i)
        }
        for (s in starts) {
            for (e in ends) {
                if (e <= s) break
                val parsed = runCatching { JSONObject(text.substring(s, e + 1)) }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }

    /** 从可能混杂 `[warn]`/`[info]` 日志的输出中稳健提取模块 JSON 数组 */
    private fun extractJsonArray(text: String): JSONArray? {
        val starts = mutableListOf<Int>()
        for (i in text.indices) {
            if (text[i] == '[') {
                var j = i + 1
                while (j < text.length && text[j].isWhitespace()) j++
                if (j < text.length && (text[j] == '{' || text[j] == ']')) {
                    starts.add(i)
                }
            }
        }
        val ends = mutableListOf<Int>()
        for (i in text.lastIndex downTo 0) {
            if (text[i] == ']') {
                var j = i - 1
                while (j >= 0 && text[j].isWhitespace()) j--
                if (j >= 0 && (text[j] == '}' || text[j] == '[')) {
                    ends.add(i)
                }
            }
        }
        for (s in starts) {
            for (e in ends) {
                if (e <= s) break
                val slice = text.substring(s, e + 1)
                val parsed = runCatching { JSONArray(slice) }.getOrNull() ?: continue
                if (parsed.length() == 0 && slice.all { it == '[' || it == ']' || it.isWhitespace() }) {
                    return parsed
                }
                if (parsed.length() > 0 && parsed.optJSONObject(0) != null) {
                    return parsed
                }
            }
        }
        return null
    }

    /** 校验输入流是否具备 ZIP 魔数（PK\x03\x04 或 PK\x05\x06） */
    fun hasZipMagic(header: ByteArray): Boolean =
        header.size >= 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            ((header[2] == 0x03.toByte() && header[3] == 0x04.toByte()) ||
                (header[2] == 0x05.toByte() && header[3] == 0x06.toByte()))

    /**
     * 运行长时 Root 进程并逐行回调 stdout / stderr，适用于模块安装与 action.sh 执行。
     */
    suspend fun streamProcess(
        process: Process,
        onLine: (String) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        try {
            runCatching {
                if (process !is rikka.shizuku.ShizukuRemoteProcess) {
                    process.outputStream.close()
                }
            }
            coroutineScope {
                val outJob = launch(Dispatchers.IO) { readStreamLines(process.inputStream, onLine) }
                val errJob = launch(Dispatchers.IO) { readStreamLines(process.errorStream, onLine) }
                val exit = runCatching { process.waitFor() }.getOrDefault(-1)
                outJob.join()
                errJob.join()
                exit
            }
        } catch (e: CancellationException) {
            runCatching { process.destroy() }
            if (process.isProcessAlive()) runCatching { process.destroyForcibly() }
            throw e
        } finally {
            if (process.isProcessAlive()) {
                runCatching { process.destroy() }
                if (process.isProcessAlive()) runCatching { process.destroyForcibly() }
            }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
        }
    }

    private fun readStreamLines(stream: InputStream, onLine: (String) -> Unit) {
        runCatching {
            stream.bufferedReader().use { reader ->
                while (true) {
                    val raw = reader.readLine() ?: break
                    val clean = stripAnsi(raw).trimEnd('\r')
                    onLine(clean)
                }
            }
        }
    }

    private fun JSONObject.optBoolFlex(key: String, default: Boolean): Boolean {
        val raw = opt(key) ?: return default
        return when (raw) {
            is Boolean -> raw
            is Number -> raw.toInt() != 0
            is String -> when (raw.trim().lowercase()) {
                "true", "1", "yes" -> true
                "false", "0", "no" -> false
                else -> default
            }
            else -> default
        }
    }

    private fun JSONObject.optIntFlex(key: String, default: Int): Int {
        val raw = opt(key) ?: return default
        return when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull() ?: default
            else -> default
        }
    }
}
