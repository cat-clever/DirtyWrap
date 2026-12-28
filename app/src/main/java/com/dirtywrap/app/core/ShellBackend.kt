package com.dirtywrap.app.core

import android.content.pm.PackageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuRemoteProcess
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
)

/**
 * Shell 执行后端。DirtyWrap 的攻击链要求从 adb shell 等价的身份（uid 2000, u:r:shell:s0）启动，
 * 因此通过 Shizuku（或 Shevery，本仓库 UI 参考项目）的 binder 服务以 shell 身份 fork 进程。
 */
interface ShellBackend {
    val name: String
    fun ready(): Boolean
    fun open(command: String): Process
}

class ShizukuBackend : ShellBackend {
    override val name: String = "shizuku-shell"

    override fun ready(): Boolean = runCatching {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    /**
     * Shizuku.newProcess 在 SDK 中被标记为 @hide / private（demo 通过反射调用），
     * 这里反射获取 IShizukuService.newProcess(String[] cmd, String[] env, String dir)。
     */
    override fun open(command: String): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        val args = arrayOf("sh", "-c", command)
        val remote = method.invoke(null, args, null, null)
            ?: throw IllegalStateException("Shizuku.newProcess 返回空进程")
        return remote as Process
    }
}

/**
 * 本机 su 直连后端：获取临时 Root 后，App 进程（u0_aXXX）可以直接执行 /system/bin/su，
 * 不再依赖 Shizuku / Shevery 的 shell 通道。首次提权仍然需要 shell 通道启动 Stage 1，
 * 但 root 检测、Root shell、Root 管理激活与重启都可以直接走这里。
 */
class LocalSuBackend : ShellBackend {
    override val name: String = "local-su"

    override fun ready(): Boolean = runCatching {
        File(RootInspector.SU_PATH).let { it.isFile && it.canExecute() }
    }.getOrDefault(false)

    /** 以 root 身份执行单条 shell 脚本（su -c <command>） */
    override fun open(command: String): Process =
        ProcessBuilder(RootInspector.SU_PATH, "-c", command).start()

    /** 打开交互式 Root shell（stdin/stdout 管道，与原先管道版 su 体验一致） */
    fun openRootShell(): Process =
        ProcessBuilder(RootInspector.SU_PATH).start()
}

/**
 * 兼容 ShizukuRemoteProcess 的存活判定：
 * ShizukuRemoteProcess 未重写 Process.isAlive()，且其 exitValue() 跨 Binder 抛出
 * IllegalArgumentException 而非 IllegalThreadStateException，会导致标准 Process.isAlive() 异常。
 */
fun Process.isProcessAlive(): Boolean = when (this) {
    is ShizukuRemoteProcess -> runCatching { alive() }.getOrDefault(false)
    else -> runCatching { isAlive }.getOrDefault(false)
}

/**
 * 兼容 ShizukuRemoteProcess 的超时等待：
 * ShizukuRemoteProcess 未重写 Process.waitFor(long, TimeUnit)，必须调用其 waitForTimeout()。
 */
fun Process.waitForCompat(timeoutMs: Long): Boolean = when (this) {
    is ShizukuRemoteProcess -> waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS)
    else -> waitFor(timeoutMs, TimeUnit.MILLISECONDS)
}

/** 执行一次性命令并收集 stdout / stderr（带超时与即时取消保护） */
suspend fun ShellBackend.exec(command: String, timeoutMs: Long = 15_000L): ShellResult =
    withContext(Dispatchers.IO) {
        ensureActive()
        val process = try {
            open(command)
        } catch (t: Throwable) {
            val cause = t.cause ?: t
            return@withContext ShellResult(-1, "", cause.message ?: cause.javaClass.simpleName)
        }
        // 本地子进程（如 LocalSuBackend）不会写入 stdin，立即关闭 outputStream 既避免 FD 泄漏，
        // 也防止读 stdin 的子命令阻塞到超时；ShizukuRemoteProcess 的 outputStream 是惰性 Binder IPC，不主动打开。
        if (process !is ShizukuRemoteProcess) {
            runCatching { process.outputStream.close() }
        }
        val done = AtomicBoolean(false)
        val out = StringBuffer()
        val err = StringBuffer()
        // ShizukuRemoteProcess.getErrorStream() 未做缓存，每次调用都会跨 Binder dup 新 fd；
        // 这里只取一次输入/错误流引用，确保读线程与取消/超时/finally 关闭的是同一个 fd。
        val inputStream = runCatching { process.inputStream }.getOrNull()
        val errorStream = runCatching { process.errorStream }.getOrNull()
        val outReader = Thread {
            runCatching {
                inputStream?.bufferedReader()?.use { reader ->
                    reader.forEachLine { out.append(it).append('\n') }
                }
            }
        }.apply {
            isDaemon = true
            name = "dw-stdout"
        }
        val errReader = Thread {
            runCatching {
                errorStream?.bufferedReader()?.use { reader ->
                    reader.forEachLine { err.append(it).append('\n') }
                }
            }
        }.apply {
            isDaemon = true
            name = "dw-stderr"
        }
        coroutineScope {
            // 在进入 waitForCompat 前先用 UNDISPATCHED 挂起 awaitCancellation；
            // 取消时恢复回调派发回 Dispatchers.IO，立刻异步销毁子进程并关闭流以打断阻塞等待，
            // 既避免 invokeOnCompletion(onCancelling=false) 无法打断等待，也避免在主线程同步调 Binder IPC。
            val cancelWatcher = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) {
                try {
                    awaitCancellation()
                } finally {
                    if (done.compareAndSet(false, true)) {
                        runCatching { process.destroy() }
                        if (process.isProcessAlive()) runCatching { process.destroyForcibly() }
                        runCatching { inputStream?.close() }
                        runCatching { errorStream?.close() }
                        if (process !is ShizukuRemoteProcess) {
                            runCatching { process.outputStream.close() }
                        }
                    }
                }
            }
            try {
                outReader.start()
                errReader.start()
                var waitError: Throwable? = null
                val finished = try {
                    process.waitForCompat(timeoutMs)
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    waitError = t
                    false
                }
                if (!finished) {
                    runCatching { process.destroy() }
                    if (process.isProcessAlive()) runCatching { process.destroyForcibly() }
                    runCatching { inputStream?.close() }
                    runCatching { errorStream?.close() }
                }
                if (isActive) {
                    runCatching { outReader.join(800) }
                    runCatching { errReader.join(800) }
                }
                val code = if (finished) runCatching { process.exitValue() }.getOrDefault(-1) else -1
                val stderrText = buildString {
                    append(err.toString())
                    if (waitError != null && isBlank()) {
                        append(waitError.message ?: waitError.javaClass.simpleName)
                    }
                }
                ensureActive()
                ShellResult(code, out.toString(), stderrText, timedOut = !finished && waitError == null)
            } finally {
                done.set(true)
                cancelWatcher.cancel()
                if (process.isProcessAlive()) {
                    runCatching { process.destroy() }
                    if (process.isProcessAlive()) runCatching { process.destroyForcibly() }
                }
                runCatching { inputStream?.close() }
                runCatching { errorStream?.close() }
                if (process !is ShizukuRemoteProcess) {
                    runCatching { process.outputStream.close() }
                }
            }
        }
    }
