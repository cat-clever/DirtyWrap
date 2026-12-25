package com.dirtywrap.app.core

import android.content.Context
import com.dirtywrap.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

data class DeployResult(val ok: Boolean, val message: String, val freshlyDeployed: Boolean)

/**
 * 管理随 APK 安装的 DirtyWrap 二进制与运行日志：
 *  - 二进制打包为 jniLibs/arm64-v8a/libdwroot.so，安装时由系统解压到应用安装目录
 *    （applicationInfo.nativeLibraryDir），升级/卸载由系统自动替换与删除。
 *  - 运行日志写入应用专属外部存储 getExternalFilesDir("logs")，通过 DW_LOG_DIR 传给上游二进制，
 *    卸载 App 时随应用数据一起清除。
 *  - 上游运行目录 /data/local/tmp/dwroot 由预编译内核模块固定引用，无法随安装目录迁移。
 */
class PayloadStore(private val appContext: Context) {

    companion object {
        /** jniLibs 中的文件名必须是 lib*.so，安装后系统解压为同名文件 */
        const val LIB_NAME = "libdwroot.so"

        /** 旧版本释放到的 /data/local/tmp 部署目录（现已不再写入，仅用于检测） */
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

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(BUFFER_SIZE)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 创建应用专属日志目录，返回绝对路径供 DW_LOG_DIR 使用；外部存储不可用时返回 null */
    fun ensureLogDir(): File? {
        val dir = logDir ?: return null
        if (!dir.exists()) dir.mkdirs()
        return dir.takeIf { it.isDirectory && it.canWrite() }
    }

    /**
     * 运行前在本地校验随 APK 安装的内置二进制（存在性、可执行权限及构建期内置 SHA-256）。
     */
    @Suppress("UNUSED_PARAMETER")
    suspend fun deploy(backend: ShellBackend, log: (String, LogLevel) -> Unit, force: Boolean = false): DeployResult =
        withContext(Dispatchers.IO) {
            val file = File(binPath)
            if (!file.isFile) {
                log("应用安装目录中找不到 $LIB_NAME，请重新安装 App", LogLevel.ERROR)
                return@withContext DeployResult(false, "内置二进制缺失，请重新安装 App", freshlyDeployed = false)
            }
            if (!file.canExecute()) {
                log("内置二进制没有执行权限，无法以 shell 身份启动", LogLevel.ERROR)
                return@withContext DeployResult(false, "内置二进制没有执行权限", freshlyDeployed = false)
            }
            val size = file.length()
            log(
                if (force) "校验内置二进制 → $binPath ($size bytes)"
                else "内置二进制 → $binPath ($size bytes)",
                LogLevel.INFO,
            )
            val expectedSha = BuildConfig.DWROOT_SHA256
            if (expectedSha.isNotBlank()) {
                val actualSha = try {
                    sha256Of(file)
                } catch (t: Throwable) {
                    log("读取内置二进制校验失败: ${t.message ?: t.javaClass.simpleName}", LogLevel.ERROR)
                    return@withContext DeployResult(false, "内置二进制读取失败", freshlyDeployed = false)
                }
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    log(
                        "内置二进制 SHA-256 不匹配（预期 ${expectedSha.take(12)}…，实际 ${actualSha.take(12)}…），请重新安装 App",
                        LogLevel.ERROR,
                    )
                    return@withContext DeployResult(false, "内置二进制 SHA-256 校验失败", freshlyDeployed = false)
                }
                log("内置二进制 SHA-256 校验一致 (${actualSha.take(12)}…)", LogLevel.SUCCESS)
            } else {
                log("内置二进制随 APK 签名安装，已就绪", LogLevel.SUCCESS)
            }
            ensureLogDir()?.let { log("运行日志目录 → ${it.absolutePath}", LogLevel.INFO) }
                ?: log("应用专属日志目录不可用，本次运行日志只保留在控制台", LogLevel.WARN)
            DeployResult(true, "内置二进制就绪", freshlyDeployed = false)
        }

    /**
     * 只读检查：
     *  - 安装目录中的内置二进制存在性与可执行权限（启动/切回前台轻量检查，不在 inspect 中重复哈希 13 MB 文件）
     *  - 应用专属日志目录的文件数量/大小
     *  - 旧版本遗留的 /data/local/tmp/dwroot_app 与上游运行目录 /data/local/tmp/dwroot（递归统计大小）
     */
    suspend fun inspect(backend: ShellBackend): PayloadDeployment = withContext(Dispatchers.IO) {
        val file = File(binPath)
        val installed = file.isFile
        val sizeBytes = if (installed) file.length() else 0L
        val verified = installed && file.canExecute() && sizeBytes > 0L

        val logs = logDir?.listFiles()?.filter { it.isFile }.orEmpty()
        val logCount = logs.size
        val logBytes = logs.sumOf { it.length() }

        val script = """
            dir_bytes() {
              d="${'$'}1"
              [ -d "${'$'}d" ] || { echo 0; return; }
              out=${'$'}(du -sb "${'$'}d" 2>/dev/null)
              set -- ${'$'}out
              if [ -n "${'$'}1" ] && [ "${'$'}1" -ge 0 ] 2>/dev/null; then
                echo "${'$'}1"
                return
              fi
              out=${'$'}(du -sk "${'$'}d" 2>/dev/null)
              set -- ${'$'}out
              if [ -n "${'$'}1" ] && [ "${'$'}1" -ge 0 ] 2>/dev/null; then
                echo ${'$'}(( ${'$'}1 * 1024 ))
                return
              fi
              echo 0
            }
            cnt=0
            if [ -d '$LEGACY_DIR' ]; then
              for f in '$LEGACY_DIR'/* '$LEGACY_DIR'/.[!.]* '$LEGACY_DIR'/..?*; do
                [ -e "${'$'}f" ] || continue
                cnt=${'$'}((cnt + 1))
              done
            fi
            echo "LEGACY_COUNT=${'$'}cnt"
            echo "LEGACY_BYTES=${'$'}(dir_bytes '$LEGACY_DIR')"
            stage0_snap=0
            if [ -f '$RUNTIME_DIR/iptables.orig' ] && [ -f '$RUNTIME_DIR/iptables.meta' ] && [ -f '$RUNTIME_DIR/iptables.auth' ]; then
              stage0_snap=1
            fi
            stage0_listen=0
            if grep -qiE ':B26E[[:space:]]+[0-9A-Fa-f]+:[0-9A-Fa-f]+[[:space:]]+0A([[:space:]]|${'$'})' /proc/net/tcp /proc/net/tcp6 2>/dev/null; then
              stage0_listen=1
            fi
            stage0_orphan=0
            if [ "${'$'}stage0_snap" = "0" ] && { [ "${'$'}stage0_listen" = "1" ] || [ -f '$RUNTIME_DIR/iptables.auth' ]; }; then
              stage0_orphan=1
            fi
            echo "STAGE0_SNAP=${'$'}stage0_snap"
            echo "STAGE0_ORPHAN=${'$'}stage0_orphan"
            if [ "${'$'}stage0_snap" = "1" ]; then
              snap_bytes=0
              for sf in '$RUNTIME_DIR/iptables.orig' '$RUNTIME_DIR/iptables.meta' '$RUNTIME_DIR/iptables.auth'; do
                sz=${'$'}(wc -c < "${'$'}sf" 2>/dev/null)
                set -- ${'$'}sz
                if [ -n "${'$'}1" ] && [ "${'$'}1" -ge 0 ] 2>/dev/null; then
                  snap_bytes=${'$'}((snap_bytes + ${'$'}1))
                fi
              done
              echo "RUNTIME_BYTES=${'$'}snap_bytes"
            elif [ -d '$RUNTIME_DIR' ]; then
              echo "RUNTIME_BYTES=${'$'}(dir_bytes '$RUNTIME_DIR')"
            else
              echo "RUNTIME_BYTES=0"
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
            sizeBytes = sizeBytes,
            binPath = binPath,
            logDir = logDir?.absolutePath,
            logCount = logCount,
            logBytes = logBytes,
            legacyCount = map["LEGACY_COUNT"]?.toIntOrNull() ?: 0,
            legacyBytes = map["LEGACY_BYTES"]?.toLongOrNull() ?: 0L,
            runtimePresent = map["STAGE0_SNAP"] == "1",
            stage0Orphan = map["STAGE0_ORPHAN"] == "1",
            runtimeBytes = map["RUNTIME_BYTES"]?.toLongOrNull() ?: 0L,
        )
    }
}
