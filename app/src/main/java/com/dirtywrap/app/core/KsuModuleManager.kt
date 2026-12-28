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
) {
    val dirPath: String get() = "/data/adb/modules/$id"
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
    /** 安装、切换启停或标记卸载后提示软重启生效 */
    val needsReload: Boolean = false,
    val softRebooting: Boolean = false,
    val error: String? = null,
)

object KsuModuleManager {

    const val DEFAULT_KSUD_PATH = "/data/adb/ksud"
    const val FALLBACK_KSUD_PATH = "/data/local/tmp/dwroot/ksud"
    private val MODULE_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$")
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
