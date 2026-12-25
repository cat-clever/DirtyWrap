package com.dirtywrap.app.core

/**
 * root 检测：通过 Shizuku/Shevery 的 shell 通道（uid 2000）执行系统 su，
 * 以 su 子进程真实返回的 id / getenforce 输出作为判定依据。
 *
 * 说明：应用自身进程（u0_aXXX）看不到 KernelSU 映射进来的 /system/bin/su，
 * 必须借助 shell 通道执行；检测只读，不修改任何系统状态。
 */
object RootInspector {

    const val SU_PATH = "/system/bin/su"
    const val TIMEOUT_MS = 8_000L

    private const val RC_PREFIX = "@@RC="
    private const val OUT_PREFIX = "@@OUT="

    private val UID_REGEX = Regex("""uid=(\d+)\(""")
    private val CONTEXT_REGEX = Regex("""context=([^\s]+)""")

    /**
     * 通过普通 shell（如 Shizuku uid 2000）探测系统 su 时的输出协议：
     *   @@RC=<su 退出码>
     *   @@OUT=<su 输出的每一行>
     * 使用单引号包裹给 su 的输入，避免外层 shell 展开。
     */
    val SCRIPT: String = """
out=${'$'}(printf 'id; getenforce; exit 0\n' | $SU_PATH 2>&1)
rc=${'$'}?
echo "$RC_PREFIX${'$'}rc"
printf '%s\n' "${'$'}out" | sed 's/^/$OUT_PREFIX/'
true
""".trimIndent()

    /**
     * 已通过 `/system/bin/su -c` 直接启动为 root 时执行，不再二次嵌套调用 su。
     */
    val DIRECT_SCRIPT: String = """
echo "${RC_PREFIX}0"
{ id; getenforce; } 2>&1 | sed 's/^/$OUT_PREFIX/'
true
""".trimIndent()

    /** 纯解析函数，便于单测与复用 */
    fun parse(result: ShellResult, now: Long = System.currentTimeMillis()): RootStatus {
        if (result.timedOut) {
            return RootStatus(
                checked = true,
                available = false,
                detail = "检测超时：su 未在 ${TIMEOUT_MS / 1000} 秒内返回",
                checkedAt = now,
            )
        }
        val marked = result.stdout.lineSequence().map { it.trim() }.toList()
        val rc = marked.firstOrNull { it.startsWith(RC_PREFIX) }
            ?.removePrefix(RC_PREFIX)?.trim()?.toIntOrNull()
        val outLines = marked
            .filter { it.startsWith(OUT_PREFIX) }
            .map { it.removePrefix(OUT_PREFIX).trim() }
            .filter { it.isNotEmpty() }

        val idLine = outLines.firstOrNull { UID_REGEX.containsMatchIn(it) }
        val uid = idLine?.let { UID_REGEX.find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
        val context = idLine?.let { CONTEXT_REGEX.find(it)?.groupValues?.getOrNull(1) }
            ?: outLines.firstNotNullOfOrNull { CONTEXT_REGEX.find(it)?.groupValues?.getOrNull(1) }
        val selinuxLine = outLines.firstOrNull { it.equals("Enforcing", ignoreCase = true) || it.equals("Permissive", ignoreCase = true) }
        val enforcing = selinuxLine?.let { it.equals("Enforcing", ignoreCase = true) }

        val success = rc == 0 && uid == 0
        if (success) {
            return RootStatus(
                checked = true,
                available = true,
                uid = 0,
                uidLine = idLine,
                context = context,
                selinuxEnforcing = enforcing,
                suPath = SU_PATH,
                detail = null,
                checkedAt = now,
            )
        }

        val summary = when {
            rc == null && outLines.isEmpty() -> {
                val raw = listOf(result.stderr.trim(), result.stdout.trim())
                    .filter { it.isNotEmpty() }
                    .joinToString(" / ")
                raw.take(160).ifEmpty { "su 检测无输出 (exit ${result.exitCode})" }
            }
            rc == 127 -> "su 不存在或不可执行 (exit 127)"
            rc == 126 -> "su 无执行权限 (exit 126)"
            rc == 0 -> "su 已返回，但未得到 uid=0(root)"
            rc != null -> {
                val first = outLines.firstOrNull { !it.contains("uid=") } ?: outLines.firstOrNull()
                val tail = if (rc != 0) " (exit $rc)" else ""
                (first?.let { it.take(140) } ?: "su 未返回 uid=0(root)") + tail
            }
            else -> "未获取到检测结果 (exit ${result.exitCode})"
        }
        return RootStatus(
            checked = true,
            available = false,
            uid = uid,
            uidLine = idLine,
            context = context,
            selinuxEnforcing = enforcing,
            suPath = null,
            detail = summary,
            checkedAt = now,
        )
    }

    /** 日志 / toast 用的单行摘要 */
    fun describe(status: RootStatus): String = when {
        status.checking -> "正在检测 root…"
        status.available -> buildString {
            append("已获取 root · uid=0(root)")
            status.context?.let { append(" · $it") }
            append(" · SELinux ${status.selinuxLabel}")
        }
        status.checked -> "未获取 root" + (status.detail?.let { "（$it）" } ?: "")
        else -> "尚未检测 root"
    }
}
