package com.dirtywrap.app.core

import android.os.Build
import android.system.Os
import android.system.OsConstants
import java.io.File

/** 采集设备信息：先本地读取（无权限门槛），连接 Shell 通道后再用 shell 读取精确值并核对关键路径。 */
object DeviceInspector {

    val KEY_PATHS: List<Pair<String, String>> = listOf(
        "/system/bin/iptables" to "Stage 0 覆写目标",
        "/system/bin/ip6tables" to "Stage 0 备选入口",
        "/system/bin/iptables-restore" to "Stage 0 备选入口",
        "/apex/com.android.runtime/bin/crash_dump64" to "Stage 1 crash_dump 桥",
        "/system/lib64/libc++.so" to "Stage 1 libc++ hook 目标",
        "/vendor/lib64/libstagefright_aidl_bufferpool2.so" to "Stage 1 dfroot.ko 首选落点",
        "/vendor/lib64/libbinderdebug.so" to "Stage 1 备选落点",
        "/vendor/lib64/libstagefrighthw.so" to "Stage 1 备选落点",
    )

    private fun readFileTrim(path: String): String? = runCatching {
        File(path).takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun pageSizeLocal(): Long = runCatching {
        val value = Os.sysconf(OsConstants._SC_PAGESIZE)
        if (value > 0L) value else 4096L
    }.getOrDefault(4096L)

    /** 本地可读信息（不依赖 Shizuku） */
    fun localSnapshot(): DeviceInfo {
        val release = runCatching { Os.uname().release }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: System.getProperty("os.version")?.takeIf { it.isNotBlank() }
            ?: readFileTrim("/proc/sys/kernel/osrelease")
            ?: ""
        val kernel = KernelCompat.parse(release)
        val enforce = when (readFileTrim("/sys/fs/selinux/enforce")) {
            "1" -> true
            "0" -> false
            else -> null
        }
        val abi = Build.SUPPORTED_ABIS?.joinToString(", ") ?: ""
        return DeviceInfo(
            loaded = true,
            kernel = kernel,
            release = Build.VERSION.RELEASE ?: "?",
            sdk = Build.VERSION.SDK_INT,
            fingerprint = Build.FINGERPRINT ?: "",
            abi = abi,
            pageSize = pageSizeLocal(),
            selinuxEnforcing = enforce,
            source = "local",
        )
    }

    private val fieldRegex = Regex("""^@@([A-Z]+)=(.*)$""")

    /**
     * 通过 shell 或本机 su 通道获取完整信息。
     * shell 身份是 uid 2000 / u:r:shell:s0；Root 生效且脱离 Shizuku 后可通过 localSu 直连采集。
     */
    suspend fun shellSnapshot(backend: ShellBackend, base: DeviceInfo, source: String = "shell"): DeviceInfo {
        val script = buildString {
            append("echo \"@@KERNEL=$(uname -r)\"")
            append("; echo \"@@MODEL=$(getprop ro.product.model)\"")
            append("; echo \"@@BRAND=$(getprop ro.product.brand)\"")
            append("; echo \"@@RELEASE=$(getprop ro.build.version.release)\"")
            append("; echo \"@@SDK=$(getprop ro.build.version.sdk)\"")
            append("; echo \"@@ABI=$(getprop ro.product.cpu.abi)\"")
            append("; echo \"@@PAGESIZE=$(getconf PAGESIZE 2>/dev/null)\"")
            append("; echo \"@@ENFORCE=$(cat /sys/fs/selinux/enforce 2>/dev/null)\"")
            append("; echo \"@@GETENFORCE=$(getenforce 2>/dev/null)\"")
            append("; echo \"@@CTX=$(cat /proc/self/attr/current 2>/dev/null | tr -d '\\0')\"")
            append("; echo \"@@ID=$(id 2>/dev/null)\"")
            append("; echo \"@@KTLS=$(if [ -d /sys/module/tls ] || [ -e /proc/net/tls_stat ] || grep -q '^tls ' /proc/modules 2>/dev/null; then echo 1; elif [ -r /proc/modules ]; then echo 0; fi)\"")
            append("; echo \"@@FINGERPRINT=$(getprop ro.build.fingerprint)\"")
            KEY_PATHS.forEach { (path, _) ->
                append("; [ -e '$path' ] && echo '@@PATH=$path' || true")
            }
            append("; true")
        }
        val result = backend.exec(script, timeoutMs = 12_000L)
        if (result.stdout.isBlank()) {
            val detail = when {
                result.timedOut -> "$source 读取超时"
                result.stderr.isNotBlank() -> result.stderr.trim()
                else -> "$source 读取失败 (exit ${result.exitCode})"
            }
            return base.copy(error = detail)
        }
        val map = HashMap<String, String>()
        val found = HashSet<String>()
        result.stdout.lineSequence().forEach { line ->
            val m = fieldRegex.matchEntire(line.trim())
            if (m != null) {
                val key = m.groupValues[1]
                val value = m.groupValues[2].trim()
                if (key == "PATH") found += value else map[key] = value
            }
        }
        // 必须命中协议标记（如 @@KERNEL 等），防止 su/sh 把报错打印到 stdout 时误判为「实测成功且关键路径全缺失」
        if (map.isEmpty() && found.isEmpty()) {
            val raw = listOf(result.stderr.trim(), result.stdout.trim())
                .filter { it.isNotEmpty() }
                .joinToString(" / ")
            val detail = when {
                result.timedOut -> "$source 读取超时"
                raw.isNotBlank() -> raw.take(160)
                else -> "$source 读取失败 (exit ${result.exitCode})"
            }
            return base.copy(error = detail)
        }
        val release = map["KERNEL"]?.takeIf { it.isNotEmpty() } ?: base.kernel.release
        val kernel = KernelCompat.parse(release)
        val pages = map["PAGESIZE"]?.toLongOrNull() ?: base.pageSize
        val enforcing = when (map["ENFORCE"]) {
            "1" -> true
            "0" -> false
            else -> when (map["GETENFORCE"]?.lowercase()) {
                "enforcing" -> true
                "permissive" -> false
                else -> base.selinuxEnforcing
            }
        }
        return base.copy(
            loaded = true,
            kernel = kernel,
            model = map["MODEL"]?.takeIf { it.isNotEmpty() } ?: base.model,
            brand = map["BRAND"]?.takeIf { it.isNotEmpty() } ?: base.brand,
            release = map["RELEASE"]?.takeIf { it.isNotEmpty() } ?: base.release,
            sdk = map["SDK"]?.toIntOrNull() ?: base.sdk,
            fingerprint = map["FINGERPRINT"]?.takeIf { it.isNotEmpty() } ?: base.fingerprint,
            abi = map["ABI"]?.takeIf { it.isNotEmpty() } ?: base.abi,
            pageSize = pages,
            selinuxEnforcing = enforcing,
            selinuxContext = map["CTX"]?.takeIf { it.isNotEmpty() },
            uidLine = map["ID"] ?: "",
            ktlsLoaded = map["KTLS"]?.toIntOrNull()?.let { it > 0 },
            paths = KEY_PATHS.map { (path, role) -> PathCheck(path, role, found.contains(path)) },
            source = source,
            error = null,
        )
    }
}
