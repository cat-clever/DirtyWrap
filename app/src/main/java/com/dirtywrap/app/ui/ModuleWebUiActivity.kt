package com.dirtywrap.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.MimeTypeMap
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dirtywrap.app.core.KsuModuleManager
import com.dirtywrap.app.core.LocalSuBackend
import com.dirtywrap.app.core.ShellBackend
import com.dirtywrap.app.core.ShizukuBackend
import com.dirtywrap.app.core.ThemeMode
import com.dirtywrap.app.ui.theme.DirtyWrapTheme
import com.dirtywrap.app.vm.MainViewModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 轻量 KernelSU 模块 WebUI 承载页。
 *
 * - 仅拦截 `https://mui.kernelsu.org/` 请求，从 `/data/adb/modules/<id>/webroot/` 安全读取静态资源；
 * - 向页面注入标准 `window.ksu` JS 桥（exec / spawn / toast / fullScreen / moduleInfo / listPackages / getPackagesInfo）；
 * - 外部链接一律交由系统浏览器打开，避免向外部页面暴露 `window.ksu`。
 */
class ModuleWebUiActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_MODULE_ID = "module_id"
        private const val EXTRA_MODULE_NAME = "module_name"
        private const val EXTRA_MODULE_VERSION = "module_version"
        private const val WEBUI_HOST = "mui.kernelsu.org"
        private const val MAX_ASSET_BYTES = 24 * 1024 * 1024
        private val SAFE_JS_CALLBACK = Regex("^[A-Za-z_${'$'}][A-Za-z0-9_${'$'}.]{0,127}$")

        fun createIntent(context: Context, moduleId: String, moduleName: String, version: String): Intent =
            Intent(context, ModuleWebUiActivity::class.java).apply {
                putExtra(EXTRA_MODULE_ID, moduleId)
                putExtra(EXTRA_MODULE_NAME, moduleName)
                putExtra(EXTRA_MODULE_VERSION, version)
            }
    }

    private val localSu = LocalSuBackend()
    private val shizuku: ShellBackend = ShizukuBackend()
    private val executor: ExecutorService = Executors.newCachedThreadPool()

    private var webViewRef: WebView? = null
    private var isFullScreen by mutableStateOf(false)
    @Volatile
    private var insetTopPx = 0
    @Volatile
    private var insetBottomPx = 0
    @Volatile
    private var insetLeftPx = 0
    @Volatile
    private var insetRightPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val moduleId = intent.getStringExtra(EXTRA_MODULE_ID).orEmpty().trim()
        if (!KsuModuleManager.isValidModuleId(moduleId)) {
            Toast.makeText(this, "无效的模块 ID", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val moduleName = intent.getStringExtra(EXTRA_MODULE_NAME).orEmpty().ifBlank { moduleId }
        val moduleVersion = intent.getStringExtra(EXTRA_MODULE_VERSION).orEmpty()

        val prefs = getSharedPreferences(MainViewModel.PREFS, Context.MODE_PRIVATE)
        val themeMode = runCatching {
            ThemeMode.valueOf(prefs.getString(MainViewModel.KEY_THEME, ThemeMode.DARK.name) ?: ThemeMode.DARK.name)
        }.getOrDefault(ThemeMode.DARK)
        val dynamicColor = prefs.getBoolean(MainViewModel.KEY_DYNAMIC, false)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            insetTopPx = bars.top
            insetBottomPx = bars.bottom
            insetLeftPx = bars.left
            insetRightPx = bars.right
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webViewRef
                if (wv != null && wv.canGoBack()) {
                    wv.goBack()
                } else {
                    finish()
                }
            }
        })

        setContent {
            DirtyWrapTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .then(if (isFullScreen) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()),
                ) {
                    if (!isFullScreen) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { finish() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "返回",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = moduleName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (moduleVersion.isNotBlank()) "$moduleId · $moduleVersion" else moduleId,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .clickable { webViewRef?.reload() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = "刷新",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            createConfiguredWebView(ctx, moduleId, moduleName, moduleVersion).also {
                                webViewRef = it
                                it.loadUrl("https://$WEBUI_HOST/index.html")
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onDestroy() {
        webViewRef?.let { wv ->
            runCatching { wv.removeJavascriptInterface("ksu") }
            runCatching { wv.stopLoading() }
            runCatching { wv.destroy() }
        }
        webViewRef = null
        executor.shutdownNow()
        super.onDestroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(
        context: Context,
        moduleId: String,
        moduleName: String,
        moduleVersion: String,
    ): WebView {
        val webView = WebView(context)
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_NO_CACHE
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?,
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                if (!uri.host.equals(WEBUI_HOST, ignoreCase = true)) return null
                return serveModuleAsset(moduleId, uri.path.orEmpty())
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                if (uri.host.equals(WEBUI_HOST, ignoreCase = true)) return false
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                return true
            }
        }
        webView.addJavascriptInterface(
            KsuWebBridge(webView, moduleId, moduleName, moduleVersion),
            "ksu",
        )
        return webView
    }

    private fun openSuProcess(command: String): Process {
        if (localSu.ready()) {
            return localSu.open(command)
        }
        if (shizuku.ready()) {
            return shizuku.open("exec /system/bin/su -c ${KsuModuleManager.shellQuote(command)}")
        }
        return localSu.open(command)
    }

    private fun runSuCommand(command: String, timeoutSec: Long = 30L): Triple<Int, String, String> {
        val proc = try {
            openSuProcess(command)
        } catch (t: Throwable) {
            return Triple(-1, "", t.message ?: t.javaClass.simpleName)
        }
        return try {
            if (proc !is rikka.shizuku.ShizukuRemoteProcess) {
                runCatching { proc.outputStream.close() }
            }
            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()
            val tOut = Thread {
                runCatching { stdoutBuf.append(proc.inputStream.bufferedReader().use { it.readText() }) }
            }.apply { isDaemon = true; start() }
            val tErr = Thread {
                runCatching { stderrBuf.append(proc.errorStream.bufferedReader().use { it.readText() }) }
            }.apply { isDaemon = true; start() }
            val finished = if (proc is rikka.shizuku.ShizukuRemoteProcess) {
                proc.waitForTimeout(timeoutSec * 1000L, TimeUnit.MILLISECONDS)
            } else {
                proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            }
            if (!finished) {
                runCatching { proc.destroy() }
                runCatching { proc.destroyForcibly() }
            }
            runCatching { tOut.join(800) }
            runCatching { tErr.join(800) }
            val code = if (finished) runCatching { proc.exitValue() }.getOrDefault(-1) else -1
            Triple(code, stdoutBuf.toString(), if (finished) stderrBuf.toString() else "命令执行超时")
        } finally {
            runCatching { proc.inputStream.close() }
            runCatching { proc.errorStream.close() }
        }
    }

    private fun serveModuleAsset(moduleId: String, rawPath: String): WebResourceResponse {
        val headers = mapOf(
            "Cache-Control" to "no-store",
            "Access-Control-Allow-Origin" to "*",
        )
        if (rawPath == "/internal/insets.css") {
            val density = resources.displayMetrics.density.coerceAtLeast(1f)
            val css = """
                :root {
                  --window-inset-top: ${insetTopPx / density}px;
                  --window-inset-bottom: ${insetBottomPx / density}px;
                  --window-inset-left: ${insetLeftPx / density}px;
                  --window-inset-right: ${insetRightPx / density}px;
                }
            """.trimIndent()
            return WebResourceResponse(
                "text/css",
                "utf-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(css.toByteArray(Charsets.UTF_8)),
            )
        }
        val cleanRel = sanitizeWebPath(rawPath)
            ?: return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", headers, ByteArrayInputStream(ByteArray(0)))
        val webroot = "/data/adb/modules/$moduleId/webroot"
        val target = "$webroot/$cleanRel"
        val script = """
            root=${'$'}(realpath ${KsuModuleManager.shellQuote(webroot)} 2>/dev/null) || exit 2
            file=${'$'}(realpath ${KsuModuleManager.shellQuote(target)} 2>/dev/null) || exit 2
            case "${'$'}file" in
              "${'$'}root"/*) ;;
              *) exit 3 ;;
            esac
            [ -f "${'$'}file" ] || exit 2
            cat "${'$'}file"
        """.trimIndent()
        val proc = runCatching { openSuProcess(script) }.getOrNull()
            ?: return WebResourceResponse("text/plain", "utf-8", 500, "Error", headers, ByteArrayInputStream(ByteArray(0)))
        val bytes = try {
            if (proc !is rikka.shizuku.ShizukuRemoteProcess) {
                runCatching { proc.outputStream.close() }
            }
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            proc.inputStream.use { input ->
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_ASSET_BYTES) break
                    baos.write(buf, 0, n)
                }
            }
            val ok = if (proc is rikka.shizuku.ShizukuRemoteProcess) {
                proc.waitForTimeout(10_000L, TimeUnit.MILLISECONDS)
            } else {
                proc.waitFor(10L, TimeUnit.SECONDS)
            }
            val code = if (ok) runCatching { proc.exitValue() }.getOrDefault(-1) else -1
            if (code == 0) baos.toByteArray() else null
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { proc.destroy() }
            runCatching { proc.errorStream.close() }
        }
        if (bytes == null) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers, ByteArrayInputStream(ByteArray(0)))
        }
        val mime = guessMimeType(cleanRel)
        val encoding = if (mime.startsWith("text/") || mime == "application/javascript" || mime == "application/json" || mime == "image/svg+xml") {
            "utf-8"
        } else {
            null
        }
        return WebResourceResponse(mime, encoding, 200, "OK", headers, ByteArrayInputStream(bytes))
    }

    private fun sanitizeWebPath(rawPath: String): String? {
        if (rawPath.contains('\u0000')) return null
        val trimmed = rawPath.trimStart('/')
        val effective = trimmed.ifEmpty { "index.html" }
        val parts = effective.split('/')
        val cleanParts = ArrayList<String>(parts.size)
        for (p in parts) {
            when {
                p.isEmpty() || p == "." -> continue
                p == ".." -> return null
                else -> cleanParts.add(p)
            }
        }
        return if (cleanParts.isEmpty()) "index.html" else cleanParts.joinToString("/")
    }

    private fun guessMimeType(path: String): String {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "html", "htm" -> "text/html"
            "js", "mjs", "cjs" -> "application/javascript"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "ico" -> "image/x-icon"
            "woff" -> "font/woff"
            "woff2" -> "font/woff2"
            "ttf" -> "font/ttf"
            "otf" -> "font/otf"
            "wasm" -> "application/wasm"
            "xml" -> "application/xml"
            "txt" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun applyFullScreenMode(enable: Boolean) {
        isFullScreen = enable
        WindowCompat.setDecorFitsSystemWindows(window, !enable)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (enable) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private inner class KsuWebBridge(
        private val webView: WebView,
        private val moduleId: String,
        private val moduleName: String,
        private val moduleVersion: String,
    ) {
        @JavascriptInterface
        fun exec(cmd: String): String = runSuCommand(cmd).second

        @JavascriptInterface
        fun exec(cmd: String, callbackFunc: String) {
            exec(cmd, "{}", callbackFunc)
        }

        @JavascriptInterface
        fun exec(cmd: String, options: String?, callbackFunc: String) {
            if (!SAFE_JS_CALLBACK.matches(callbackFunc)) return
            val cbRef = "window[${JSONObject.quote(callbackFunc)}]"
            executor.execute {
                val fullCmd = buildCommandWithOptions(cmd, options)
                val (rc, stdout, stderr) = runSuCommand(fullCmd)
                val js = "(function(){try{var fn=$cbRef;if(typeof fn==='function'){fn($rc,${JSONObject.quote(stdout)},${JSONObject.quote(stderr)});}}catch(e){console.error(e);}})();"
                webView.post { webView.evaluateJavascript(js, null) }
            }
        }

        @JavascriptInterface
        fun spawn(command: String, callbackFunc: String) {
            spawn(command, "[]", "{}", callbackFunc)
        }

        @JavascriptInterface
        fun spawn(command: String, argsOrOptions: String?, callbackFunc: String) {
            val trimmed = argsOrOptions?.trim().orEmpty()
            if (trimmed.startsWith("[")) {
                spawn(command, trimmed, "{}", callbackFunc)
            } else {
                spawn(command, "[]", trimmed.ifEmpty { "{}" }, callbackFunc)
            }
        }

        @JavascriptInterface
        fun spawn(command: String, args: String?, options: String?, callbackFunc: String) {
            if (!SAFE_JS_CALLBACK.matches(callbackFunc)) return
            val cbRef = "window[${JSONObject.quote(callbackFunc)}]"
            executor.execute {
                val argList = runCatching {
                    val arr = JSONArray(args ?: "[]")
                    (0 until arr.length()).map { arr.optString(it) }
                }.getOrDefault(emptyList())
                val quoted = buildString {
                    append(KsuModuleManager.shellQuote(command))
                    for (a in argList) {
                        append(' ').append(KsuModuleManager.shellQuote(a))
                    }
                }
                val fullCmd = buildCommandWithOptions(quoted, options)
                val proc = try {
                    openSuProcess(fullCmd)
                } catch (t: Throwable) {
                    val err = JSONObject.quote(t.message ?: "spawn failed")
                    webView.post {
                        webView.evaluateJavascript("(function(){try{var o=$cbRef;if(o&&o.emit)o.emit('error',$err);}catch(e){}})();", null)
                    }
                    return@execute
                }
                try {
                    if (proc !is rikka.shizuku.ShizukuRemoteProcess) {
                        runCatching { proc.outputStream.close() }
                    }
                    val tOut = Thread {
                        runCatching {
                            proc.inputStream.bufferedReader().use { r ->
                                while (true) {
                                    val line = r.readLine() ?: break
                                    val q = JSONObject.quote(line + "\n")
                                    webView.post {
                                        webView.evaluateJavascript("(function(){try{var o=$cbRef;if(o&&o.stdout&&o.stdout.emit)o.stdout.emit('data',$q);}catch(e){}})();", null)
                                    }
                                }
                            }
                        }
                    }.apply { isDaemon = true; start() }
                    val tErr = Thread {
                        runCatching {
                            proc.errorStream.bufferedReader().use { r ->
                                while (true) {
                                    val line = r.readLine() ?: break
                                    val q = JSONObject.quote(line + "\n")
                                    webView.post {
                                        webView.evaluateJavascript("(function(){try{var o=$cbRef;if(o&&o.stderr&&o.stderr.emit)o.stderr.emit('data',$q);}catch(e){}})();", null)
                                    }
                                }
                            }
                        }
                    }.apply { isDaemon = true; start() }
                    val code = runCatching { proc.waitFor() }.getOrDefault(-1)
                    runCatching { tOut.join(800) }
                    runCatching { tErr.join(800) }
                    webView.post {
                        webView.evaluateJavascript("(function(){try{var o=$cbRef;if(o&&o.emit)o.emit('exit',$code);}catch(e){}})();", null)
                    }
                } finally {
                    runCatching { proc.destroy() }
                }
            }
        }

        @JavascriptInterface
        fun fullScreen(enable: Boolean) {
            runOnUiThread { applyFullScreenMode(enable) }
        }

        @JavascriptInterface
        fun toast(msg: String) {
            runOnUiThread { Toast.makeText(this@ModuleWebUiActivity, msg, Toast.LENGTH_SHORT).show() }
        }

        @JavascriptInterface
        fun moduleInfo(): String = JSONObject().apply {
            put("moduleDir", "/data/adb/modules/$moduleId")
            put("id", moduleId)
            put("name", moduleName)
            put("version", moduleVersion)
        }.toString()

        @JavascriptInterface
        fun listPackages(type: String?): String {
            val arr = JSONArray()
            val mode = type?.lowercase(Locale.US) ?: "all"
            val apps = runCatching { packageManager.getInstalledApplications(0) }.getOrDefault(emptyList())
            for (ai in apps) {
                val isSystem = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val include = when (mode) {
                    "user" -> !isSystem
                    "system" -> isSystem
                    else -> true
                }
                if (include) arr.put(ai.packageName)
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun getPackagesInfo(packageNamesJson: String?): String {
            val result = JSONArray()
            val names = runCatching { JSONArray(packageNamesJson ?: "[]") }.getOrNull() ?: return "[]"
            for (i in 0 until names.length()) {
                val pkg = names.optString(i).takeIf { it.isNotBlank() } ?: continue
                runCatching {
                    @Suppress("DEPRECATION")
                    val pi = packageManager.getPackageInfo(pkg, 0)
                    val ai = pi.applicationInfo
                    val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        pi.longVersionCode
                    } else {
                        @Suppress("DEPRECATION")
                        pi.versionCode.toLong()
                    }
                    result.put(
                        JSONObject().apply {
                            put("packageName", pkg)
                            put("versionName", pi.versionName ?: "")
                            put("versionCode", versionCode)
                            put("appLabel", ai?.let { packageManager.getApplicationLabel(it).toString() } ?: pkg)
                            put("isSystem", ai != null && (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                            put("uid", ai?.uid ?: -1)
                        },
                    )
                }
            }
            return result.toString()
        }

        private fun buildCommandWithOptions(cmd: String, optionsJson: String?): String {
            if (optionsJson.isNullOrBlank()) return cmd
            val opt = runCatching { JSONObject(optionsJson) }.getOrNull() ?: return cmd
            val prefix = StringBuilder()
            val cwd = opt.optString("cwd", "").trim()
            if (cwd.isNotEmpty()) {
                prefix.append("cd ").append(KsuModuleManager.shellQuote(cwd)).append(" && ")
            }
            val envObj = opt.optJSONObject("env")
            if (envObj != null) {
                val keys = envObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (Regex("^[A-Za-z_][A-Za-z0-9_]*$").matches(k)) {
                        prefix.append("export ").append(k).append('=').append(KsuModuleManager.shellQuote(envObj.optString(k))).append("; ")
                    }
                }
            }
            return prefix.toString() + cmd
        }
    }
}
