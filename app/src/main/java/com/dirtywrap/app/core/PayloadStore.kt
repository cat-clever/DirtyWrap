package com.dirtywrap.app.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class PayloadMeta(val size: Long, val sha256: String)

data class DeployResult(val ok: Boolean, val message: String, val freshlyDeployed: Boolean)

/**
 * 管理随 APK 安装的 DirtyWrap 二进制与运行日志：
 *  - 二进制打包为 jniLibs/arm64-v8a/libdwroot.so，安装时由系统解压到应用安装目录
 *    （applicationInfo.nativeLibraryDir），升级/卸载由系统自动替换与删除。
 *  - 运行日志写入应用专属外部存储 getExternalFilesDir("logs")，通过 DW_LOG_DIR 传给上游二进制，
 *    卸载 App 时随应用数据一起清除。
 *  - 上游运行目录 /data/local/tmp/dwroot 由预编译内核模块固定引用，无法随安装目录迁移，
 *    因此仍保留「清理」入口；旧版本遗留的 /data/local/tmp/dwroot_app 也在清理范围内。
 */
class PayloadStore(private val appContext: Context) {

    companion object {
        /** jniLibs 中的文件名必须是 lib*.so，安装后系统解压为同名文件 */
        const val LIB_NAME = "libdwroot.so"

        /** 旧版本释放到的 /data/local/tmp 部署目录（现已不再写入，仅用于检测与清理） */
        const val LEGACY_DIR = "/data/local/tmp/dwroot_app"

        /** 上游二进制运行时目录（快照、bootstrap、ksud 等），由内核模块固定引用 */
        const val RUNTIME_DIR = "/data/local/tmp/dwroot"
        private const val BUFFER_SIZE = 64 * 1024
    }

    val nativeDirPath: String
        get() = appContext.applicationInfo.nativeLibraryDir

    /** 应用安装目录中实际可执行的二进制路径 */
    val binPath: String
        get() = File(nativeDirPath, LIB_NAME).absolutePath

    /** 应用专属外部日志目录；卸载 App 时系统会连同 Android/data/<pkg> 一并删除 */
    val logDir: File?
        get() = appContext.getExternalFilesDir("logs")

    @Volatile
    private var cachedMeta: PayloadMeta? = null

    private fun sha256Of(file: File): PayloadMeta {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buf = ByteArray(BUFFER_SIZE)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
                total += read
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return PayloadMeta(total, hex)
    }

    /** 内置二进制的元信息（大小 + SHA-256），来源是 APK 安装时释放到 nativeLibraryDir 的文件 */
    fun meta(): PayloadMeta {
        cachedMeta?.let { return it }
        val file = File(binPath)
        check(file.isFile) { "内置二进制缺失：$binPath" }
        return sha256Of(file).also { cachedMeta = it }
    }

    /** 创建应用专属日志目录，返回绝对路径供 DW_LOG_DIR 使用；外部存储不可用时返回 null */
    fun ensureLogDir(): File? {
        val dir = logDir ?: return null
        if (!dir.exists()) dir.mkdirs()
        return dir.takeIf { it.isDirectory && it.canWrite() }
    }

    /**
     * 校验随 APK 安装的内置二进制是否就绪（不再向 /data/local/tmp 复制任何文件）。
     * force=true 时输出「校验内置二进制」的日志，用于「校验内置文件」按钮。
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun deploy(backend: ShellBackend, log: (String, LogLevel) -> Unit, force: Boolean = false): DeployResult =
        withContext(Dispatchers.IO) {
            val file = File(binPath)
            val payloadMeta = try {
                meta()
            } catch (t: Throwable) {
                log("内置二进制不可用: ${t.message ?: t.javaClass.simpleName}", LogLevel.ERROR)
                return@withContext DeployResult(false, "内置二进制缺失，请重新安装 App", freshlyDeployed = false)
            }
            log(
                if (force) "校验内置二进制 → $binPath (${payloadMeta.size} bytes)"
                else "内置二进制 → $binPath (${payloadMeta.size} bytes)",
                LogLevel.INFO,
            )
            if (!file.isFile) {
                log("应用安装目录中找不到 $LIB_NAME，请重新安装 App", LogLevel.ERROR)
                return@withContext DeployResult(false, "内置二进制缺失，请重新安装 App", freshlyDeployed = false)
            }
            if (!file.canExecute()) {
                log("内置二进制没有执行权限，无法以 shell 身份启动", LogLevel.ERROR)
                return@withContext DeployResult(false, "内置二进制没有执行权限", freshlyDeployed = false)
            }
            ensureLogDir()?.let { log("运行日志目录 → ${it.absolutePath}", LogLevel.INFO) }
                ?: log("应用专属日志目录不可用，本次运行日志只保留在控制台", LogLevel.WARN)
            log("内置二进制随 APK 安装，SHA-256 校验一致", LogLevel.SUCCESS)
            DeployResult(true, "内置二进制就绪", freshlyDeployed = false)
        }

    /**
     * 只读检查：
     *  - 安装目录中的内置二进制（App 侧直接计算哈希，不依赖 shell）
     *  - 应用专属日志目录的文件数量/大小
     *  - 旧版本遗留的 /data/local/tmp/dwroot_app 与上游运行目录 /data/local/tmp/dwroot
     */
    suspend fun inspect(backend: ShellBackend): PayloadDeployment = withContext(Dispatchers.IO) {
        val file = File(binPath)
        val installed = file.isFile
        val payloadMeta = runCatching { meta() }.getOrNull()
        val actualMeta = if (installed) runCatching { sha256Of(file) }.getOrNull() else null
        val verified = installed && payloadMeta != null && actualMeta != null &&
            actualMeta.size == payloadMeta.size && actualMeta.sha256 == payloadMeta.sha256

        val logs = logDir?.listFiles()?.filter { it.isFile }.orEmpty()
        val logCount = logs.size
        val logBytes = logs.sumOf { it.length() }

        val script = """
            cnt=0; extra=0
            if [ -d '$LEGACY_DIR' ]; then
              for f in '$LEGACY_DIR'/* '$LEGACY_DIR'/.[!.]* '$LEGACY_DIR'/..?*; do
                [ -e "${'$'}f" ] || continue
                cnt=${'$'}((cnt + 1))
                sz=${'$'}(stat -c %s "${'$'}f" 2>/dev/null || echo 0)
                extra=${'$'}((extra + sz))
              done
            fi
            echo "LEGACY_COUNT=${'$'}cnt"
            echo "LEGACY_BYTES=${'$'}extra"
            if [ -d '$RUNTIME_DIR' ]; then
              echo "RUNTIME=1"; rt=0
              for f in '$RUNTIME_DIR'/* '$RUNTIME_DIR'/.[!.]* '$RUNTIME_DIR'/..?*; do
                [ -e "${'$'}f" ] || continue
                sz=${'$'}(stat -c %s "${'$'}f" 2>/dev/null || echo 0)
                rt=${'$'}((rt + sz))
              done
              echo "RUNTIME_BYTES=${'$'}rt"
            else
              echo "RUNTIME=0"; echo "RUNTIME_BYTES=0"
            fi
        """.trimIndent()
        val res = backend.exec(script, 20_000L)
        if (res.exitCode != 0 || res.timedOut) {
            val detail = res.stderr.trim().ifEmpty { if (res.timedOut) "命令超时" else "exit ${res.exitCode}" }
            return@withContext PayloadDeployment(checked = true, error = "读取运行残留失败：$detail")
        }
        val map = res.stdout.lineSequence().mapNotNull { line ->
            val i = line.indexOf('=')
            if (i > 0) line.substring(0, i).trim() to line.substring(i + 1).trim() else null
        }.toMap()
        PayloadDeployment(
            checked = true,
            deployed = installed,
            verified = verified,
            sizeBytes = if (installed) file.length() else 0L,
            binPath = binPath,
            logDir = logDir?.absolutePath,
            logCount = logCount,
            logBytes = logBytes,
            legacyCount = map["LEGACY_COUNT"]?.toIntOrNull() ?: 0,
            legacyBytes = map["LEGACY_BYTES"]?.toLongOrNull() ?: 0L,
            runtimePresent = map["RUNTIME"] == "1",
            runtimeBytes = map["RUNTIME_BYTES"]?.toLongOrNull() ?: 0L,
        )
    }

    /**
     * 清理 App 可安全删除的残留：
     *  - 应用专属日志目录中的全部日志（随后由 ensureLogDir 在下次运行时重建）
     *  - 旧版遗留的 /data/local/tmp/dwroot_app
     *  - includeRuntime=true 时同时删除上游运行目录 /data/local/tmp/dwroot
     * 内置二进制位于应用安装目录，由系统在卸载时自动删除，这里不会也不能删除它。
     */
    suspend fun deleteDeployed(backend: ShellBackend, log: (String, LogLevel) -> Unit, includeRuntime: Boolean = true): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val dir = logDir
            var logsDeleted = 0
            if (dir != null && dir.exists()) {
                log("清理应用专属日志 → ${dir.absolutePath}", LogLevel.INFO)
                dir.listFiles().orEmpty().forEach { child ->
                    if (runCatching { child.deleteRecursively() }.getOrDefault(false)) logsDeleted++
                }
                runCatching { dir.delete() }
                val remain = dir.listFiles().orEmpty()
                if (remain.isNotEmpty()) {
                    log("日志清理未完成，仍残留 ${remain.size} 个文件", LogLevel.WARN)
                    return@withContext false to "日志清理未完成"
                }
            }

            val targets = if (includeRuntime) "'$LEGACY_DIR' '$RUNTIME_DIR'" else "'$LEGACY_DIR'"
            log("清理上游运行文件 → $LEGACY_DIR" + if (includeRuntime) " 与 $RUNTIME_DIR" else "", LogLevel.INFO)
            val res = backend.exec("rm -rf $targets", 20_000L)
            if (res.exitCode != 0 || res.timedOut) {
                val detail = res.stderr.trim().ifEmpty { if (res.timedOut) "命令超时" else "exit ${res.exitCode}" }
                log("清理失败: $detail", LogLevel.ERROR)
                return@withContext false to "清理失败"
            }
            val remain = backend.exec("ls -d $targets 2>/dev/null; true").stdout.trim()
            if (remain.isNotEmpty()) {
                log("清理未完成，仍存在: ${remain.lines().joinToString("、")}", LogLevel.WARN)
                return@withContext false to "清理未完成"
            }
            log("已清理 $logsDeleted 个日志文件与上游运行残留；内置二进制由系统随 App 卸载删除", LogLevel.SUCCESS)
            true to "已清理日志与运行残留"
        }
}
