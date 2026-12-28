package com.dirtywrap.app.core

import android.content.Context
import android.content.pm.PackageManager
import com.dirtywrap.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class ProxyPreset(
    val label: String,
    val url: String,
    val hint: String,
)

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val notes: String,
    val htmlUrl: String,
    /** 原始 GitHub Release APK 下载地址（未拼接加速前缀） */
    val downloadUrl: String,
    val assetName: String,
    val assetSize: Long,
    val publishedAt: String,
)

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    INSTALLING_ROOT,
    ERROR,
}

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    /** 用户配置的更新加速前缀，空串表示默认直连 */
    val proxyUrl: String = "",
    val release: ReleaseInfo? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    /** 最近一次下载并校验通过的本地 APK 路径 */
    val downloadedApkPath: String? = null,
    val downloadedVersion: String? = null,
    val activeDownloadUrl: String? = null,
    val lastCheckedAt: Long = 0L,
    val error: String? = null,
    /** 上一次失败时是否处于直连模式，便于提示一键切换 gh-proxy.com 重试 */
    val lastErrorWasDirect: Boolean = false,
    /** 上一次失败是发生在下载阶段（true）还是检查更新阶段（false） */
    val lastErrorWasDownload: Boolean = false,
) {
    val progress: Float?
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null

    val hasUpdate: Boolean
        get() = release != null && AppUpdater.compareVersions(release.versionName, BuildConfig.VERSION_NAME) > 0
}

object AppUpdater {

    const val REPO_OWNER = "cat-clever"
    const val REPO_NAME = "DirtyWrap"
    const val REPO_URL = "https://github.com/$REPO_OWNER/$REPO_NAME"
    const val LATEST_API_URL = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"
    const val LATEST_WEB_URL = "$REPO_URL/releases/latest"
    const val DEFAULT_APK_NAME = "DirtyWrap-release.apk"

    /** 优先推荐的 GitHub 加速地址（默认模式仍为直连） */
    const val PREFERRED_PROXY = "https://gh-proxy.com"
    const val SECONDARY_PROXY = "https://gh.dpik.top"

    val PROXY_PRESETS: List<ProxyPreset> = listOf(
        ProxyPreset(label = "直连（默认）", url = "", hint = "直接访问 GitHub"),
        ProxyPreset(label = "gh-proxy.com", url = PREFERRED_PROXY, hint = "加速优先推荐"),
        ProxyPreset(label = "gh.dpik.top", url = SECONDARY_PROXY, hint = "备用加速地址"),
    )

    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val MAX_REDIRECTS = 8
    private val TAG_PATH_REGEX = Regex("""/releases/tag/([^/?#"'\s<>]+)""")
    private val EMBEDDED_GH_URL_REGEX = Regex("""^(https?://[^/]+/)(https?://(?:github\.com|api\.github\.com)/.*)$""", RegexOption.IGNORE_CASE)

    /**
     * 规范化用户输入的更新加速前缀：
     * - 空串表示直连；
     * - 容错处理用户直接粘贴完整加速示例链接（自动截出前缀）；
     * - 支持 `{url}` 模板或普通前缀（自动补全 https:// 与末尾 `/`）。
     */
    fun normalizeProxyPrefix(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val extracted = EMBEDDED_GH_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1) ?: trimmed
        val withScheme = if (extracted.startsWith("http://", ignoreCase = true) ||
            extracted.startsWith("https://", ignoreCase = true)
        ) {
            extracted
        } else {
            "https://$extracted"
        }
        if (withScheme.contains("{url}")) return withScheme
        return withScheme.trimEnd('/') + "/"
    }

    /** 将原始 GitHub 下载链接按当前加速配置转为实际请求 URL */
    fun buildAcceleratedUrl(targetUrl: String, proxyRaw: String): String {
        val prefix = normalizeProxyPrefix(proxyRaw)
        if (prefix.isEmpty()) return targetUrl
        if (prefix.contains("{url}")) return prefix.replace("{url}", targetUrl)
        if (targetUrl.startsWith(prefix, ignoreCase = true)) return targetUrl
        return prefix + targetUrl
    }

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    /**
     * 语义化版本比较：返回值 > 0 表示 remote 新于 current，0 表示相同，< 0 表示更旧。
     */
    fun compareVersions(remote: String, current: String): Int {
        val (rCore, rPre) = splitVersion(normalizeVersion(remote))
        val (cCore, cPre) = splitVersion(normalizeVersion(current))
        val maxLen = maxOf(rCore.size, cCore.size)
        for (i in 0 until maxLen) {
            val a = rCore.getOrElse(i) { 0 }
            val b = cCore.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return when {
            rPre == null && cPre == null -> 0
            rPre == null -> 1
            cPre == null -> -1
            else -> comparePreRelease(rPre, cPre)
        }
    }

    private fun splitVersion(ver: String): Pair<List<Int>, String?> {
        val noBuild = ver.substringBefore('+')
        val dashIdx = noBuild.indexOf('-')
        val coreStr = if (dashIdx >= 0) noBuild.substring(0, dashIdx) else noBuild
        val preStr = if (dashIdx >= 0) noBuild.substring(dashIdx + 1).takeIf { it.isNotBlank() } else null
        val core = coreStr.split('.').map { part ->
            val digits = part.takeWhile { it.isDigit() }
            digits.toIntOrNull() ?: 0
        }
        return core to preStr
    }

    private fun comparePreRelease(a: String, b: String): Int {
        val ap = a.split('.')
        val bp = b.split('.')
        val len = maxOf(ap.size, bp.size)
        for (i in 0 until len) {
            val x = ap.getOrNull(i) ?: return -1
            val y = bp.getOrNull(i) ?: return 1
            val xi = x.toIntOrNull()
            val yi = y.toIntOrNull()
            val cmp = when {
                xi != null && yi != null -> xi.compareTo(yi)
                xi != null -> -1
                yi != null -> 1
                else -> x.compareTo(y, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    /** 解析 GitHub Releases Latest API JSON */
    fun parseReleaseJson(jsonText: String): ReleaseInfo? = runCatching {
        val obj = JSONObject(jsonText)
        val tag = obj.optString("tag_name", "").trim()
        if (tag.isEmpty()) return null
        val versionName = normalizeVersion(tag)
        val title = obj.optString("name", "").trim().ifEmpty { tag }
        val notes = obj.optString("body", "").trim()
        val htmlUrl = obj.optString("html_url", "").trim().ifEmpty { "$REPO_URL/releases/tag/$tag" }
        val publishedAt = obj.optString("published_at", "").trim()

        var apkUrl = ""
        var apkName = DEFAULT_APK_NAME
        var apkSize = -1L
        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            var fallbackApk: Triple<String, String, Long>? = null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "").trim()
                val url = asset.optString("browser_download_url", "").trim()
                val size = asset.optLong("size", -1L)
                if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                    if (name.equals(DEFAULT_APK_NAME, ignoreCase = true)) {
                        apkUrl = url
                        apkName = name
                        apkSize = size
                        break
                    }
                    if (fallbackApk == null) {
                        fallbackApk = Triple(url, name, size)
                    }
                }
            }
            if (apkUrl.isEmpty() && fallbackApk != null) {
                apkUrl = fallbackApk.first
                apkName = fallbackApk.second
                apkSize = fallbackApk.third
            }
        }
        if (apkUrl.isEmpty()) {
            apkUrl = "$REPO_URL/releases/download/$tag/$DEFAULT_APK_NAME"
        }
        ReleaseInfo(
            tagName = tag,
            versionName = versionName,
            title = title,
            notes = notes,
            htmlUrl = htmlUrl,
            downloadUrl = apkUrl,
            assetName = apkName,
            assetSize = apkSize,
            publishedAt = publishedAt,
        )
    }.getOrNull()

    /**
     * 检查 GitHub 最新正式版本。
     * - 直连模式：先请求 GitHub API，失败时回退解析 `/releases/latest` 跳转。
     * - 加速模式：先尝试通过加速地址访问 API / `/releases/latest`，并兼容仅支持 github.com 的加速节点。
     */
    suspend fun checkLatestRelease(proxyRaw: String): Result<ReleaseInfo> = withContext(Dispatchers.IO) {
        val hasProxy = normalizeProxyPrefix(proxyRaw).isNotEmpty()
        val errors = mutableListOf<String>()

        suspend fun tryApi(url: String): ReleaseInfo? {
            coroutineContext.ensureActive()
            return try {
                val (code, body) = httpGetText(url, accept = "application/vnd.github+json")
                if (code in 200..299) {
                    parseReleaseJson(body) ?: run {
                        errors.add("解析版本信息失败")
                        null
                    }
                } else {
                    errors.add("HTTP $code")
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                errors.add(t.message ?: t.javaClass.simpleName)
                null
            }
        }

        suspend fun tryLatestRedirect(url: String): ReleaseInfo? {
            coroutineContext.ensureActive()
            return try {
                val tag = fetchTagFromLatestUrl(url)
                if (tag != null) {
                    ReleaseInfo(
                        tagName = tag,
                        versionName = normalizeVersion(tag),
                        title = "DirtyWrap $tag",
                        notes = "",
                        htmlUrl = "$REPO_URL/releases/tag/$tag",
                        downloadUrl = "$REPO_URL/releases/download/$tag/$DEFAULT_APK_NAME",
                        assetName = DEFAULT_APK_NAME,
                        assetSize = -1L,
                        publishedAt = "",
                    )
                } else {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                errors.add(t.message ?: t.javaClass.simpleName)
                null
            }
        }

        val info = if (!hasProxy) {
            tryApi(LATEST_API_URL) ?: tryLatestRedirect(LATEST_WEB_URL)
        } else {
            tryApi(buildAcceleratedUrl(LATEST_API_URL, proxyRaw))
                ?: tryLatestRedirect(buildAcceleratedUrl(LATEST_WEB_URL, proxyRaw))
                ?: tryApi(LATEST_API_URL)
        }

        if (info != null) {
            Result.success(info)
        } else {
            val detail = errors.distinct().take(2).joinToString("；").ifBlank { "网络连接失败" }
            Result.failure(IOException("检查更新失败：$detail"))
        }
    }

    /** 下载 APK 到本地缓存，并实时回调下载进度；同时校验 ZIP/APK 文件头避免下载到代理错误页 */
    suspend fun downloadApk(
        url: String,
        destFile: File,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val parent = destFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val partFile = File(parent, "${destFile.name}.part")
        if (partFile.exists()) partFile.delete()

        var conn: HttpURLConnection? = null
        try {
            conn = openFollowingRedirects(url, accept = "application/vnd.android.package-archive, application/octet-stream, */*")
            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext Result.failure(IOException("下载失败（HTTP $code）"))
            }
            val contentType = conn.contentType.orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                return@withContext Result.failure(IOException("下载地址返回了网页而非 APK，请检查加速地址是否有效"))
            }
            val total = conn.contentLengthLong
            var downloaded = 0L
            var checkedMagic = false
            val buf = ByteArray(32 * 1024)
            var lastReportAt = 0L

            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (!checkedMagic) {
                            checkedMagic = true
                            if (n < 4 || !KsuModuleManager.hasZipMagic(buf)) {
                                return@withContext Result.failure(IOException("下载内容不是有效的 APK 文件，请切换加速地址或直连重试"))
                            }
                        }
                        output.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastReportAt >= 120L || (total > 0L && downloaded >= total)) {
                            lastReportAt = now
                            onProgress(downloaded, total)
                        }
                    }
                    output.flush()
                }
            }
            if (downloaded <= 0L) {
                partFile.delete()
                return@withContext Result.failure(IOException("下载的 APK 文件为空"))
            }
            if (total > 0L && downloaded != total) {
                partFile.delete()
                return@withContext Result.failure(IOException("APK 下载不完整（已下载 $downloaded / $total 字节）"))
            }
            // 清理同一目录中的旧版本安装包
            parent?.listFiles()?.forEach { f ->
                if (f.isFile && f.name.endsWith(".apk") && f.absolutePath != destFile.absolutePath) {
                    runCatching { f.delete() }
                }
            }
            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            onProgress(downloaded, if (total > 0L) total else downloaded)
            Result.success(destFile)
        } catch (e: CancellationException) {
            runCatching { partFile.delete() }
            throw e
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            Result.failure(IOException("下载异常：${t.message ?: t.javaClass.simpleName}", t))
        } finally {
            conn?.disconnect()
        }
    }

    /** 校验下载完成的 APK 可被系统解析且包名匹配当前应用 */
    fun verifyApkForSelf(context: Context, apkFile: File): String? {
        if (!apkFile.isFile || apkFile.length() <= 0L) return "安装包不存在或已损坏"
        val info = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }.getOrNull() ?: return "APK 解析失败，文件可能已损坏"
        if (info.packageName != context.packageName) {
            return "安装包包名不匹配（${info.packageName}）"
        }
        return null
    }

    /** 更新缓存目录中的 APK 目标文件 */
    fun apkDestination(context: Context, versionName: String): File {
        val safeVer = versionName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        return File(dir, "DirtyWrap-$safeVer.apk")
    }

    private fun httpGetText(url: String, accept: String): Pair<Int, String> {
        val conn = openFollowingRedirects(url, accept)
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            code to body
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchTagFromLatestUrl(initialUrl: String): String? {
        var current = initialUrl
        for (hop in 0 until MAX_REDIRECTS) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "DirtyWrap/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*")
            }
            try {
                val code = conn.responseCode
                val loc = conn.getHeaderField("Location")
                if (loc != null) {
                    TAG_PATH_REGEX.find(loc)?.groupValues?.getOrNull(1)?.let { return it }
                }
                if (code in 300..399 && !loc.isNullOrBlank()) {
                    current = URL(URL(current), loc).toString()
                    continue
                }
                if (code in 200..299) {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        var totalRead = 0
                        while (totalRead < 512 * 1024) {
                            val line = reader.readLine() ?: break
                            totalRead += line.length + 1
                            TAG_PATH_REGEX.find(line)?.groupValues?.getOrNull(1)?.let { return it }
                        }
                    }
                }
                return null
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun openFollowingRedirects(initialUrl: String, accept: String): HttpURLConnection {
        var current = initialUrl
        for (hop in 0 until MAX_REDIRECTS) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "DirtyWrap/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", accept)
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("重定向缺少目标地址 (HTTP $code)")
                }
                current = URL(URL(current), location).toString()
                continue
            }
            return conn
        }
        throw IOException("重定向次数过多")
    }
}
