/**
 * 文件作用：承载 DSH Web UI 的 WebView，处理 cookie、外链、文件选择、下载、返回键与页面诊断。
 */
package com.dshmobile.app.feature.instance

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Environment
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.dshmobile.app.core.net.UrlPolicy

/** 页面加载完成后等待多久再检查是否只有空白。 */
private const val BLANK_PROBE_DELAY_MS = 5000L

/** 最多保留多少条控制台错误用于诊断。 */
private const val MAX_CONSOLE_ERRORS = 5

/** DSH 页面内的系统返回映射：右栏 → 对话 → 左侧栏 → 退出 App。 */
private const val BACK_SCRIPT = """
(function () {
  function visible(el) {
    if (!el) return false;
    var rect = el.getBoundingClientRect();
    var style = getComputedStyle(el);
    return rect.width > 0 && rect.height > 0 && style.display !== 'none' &&
      style.visibility !== 'hidden' && Number(style.opacity) > 0;
  }
  function pressEscape() {
    document.dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', code: 'Escape', bubbles: true, cancelable: true
    }));
  }
  var dialogs = document.querySelectorAll('[role="dialog"], [role="alertdialog"]');
  for (var i = 0; i < dialogs.length; i += 1) {
    var dialog = dialogs[i];
    if (dialog.getAttribute('data-shortcut-modal') !== 'sidebar' && visible(dialog)) {
      pressEscape();
      return true;
    }
  }
  var menus = document.querySelectorAll('[role="menu"]');
  for (var j = 0; j < menus.length; j += 1) {
    if (visible(menus[j])) {
      pressEscape();
      return true;
    }
  }
  var right = document.querySelector('[data-sidebar-right-toggle="true"]');
  if (visible(right)) {
    right.click();
    return true;
  }
  var nav = document.querySelector('[data-shortcut-modal="sidebar"]');
  if (nav && nav.getBoundingClientRect().left >= 0) {
    var leftToggle = document.querySelector('[data-sidebar-toggle="true"]');
    if (leftToggle) {
      leftToggle.click();
      return true;
    }
    return 'retry';
  }
  return 'exit';
})()
"""

/** 判断页面是否只有空白：没有 #root 子节点且正文没有文字。 */
private const val BLANK_PROBE_SCRIPT = """
(function () {
  var root = document.getElementById('root');
  var text = document.body ? String(document.body.innerText || '').trim() : '';
  return root ? root.childElementCount === 0 && text.length === 0 : text.length === 0;
})()
"""

/** DSH 启动页存在时继续显示 App 的深色加载层，直到应用界面真正渲染。 */
private const val APP_READY_SCRIPT = """
(function () {
  var root = document.getElementById('root');
  var boot = document.querySelector('[data-dsh-boot]');
  return !!(root && root.childElementCount > 0 && !boot);
})()
"""

@Composable
fun DshWebView(
    url: String,
    baseUrl: String,
    modifier: Modifier = Modifier,
    onPageFinished: () -> Unit = {},
    onPageVisible: () -> Unit = {},
    onHttpError: (Int) -> Unit = {},
    onDiagnostic: (WebViewDiagnostic) -> Unit = {},
) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var fileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var blankReported by remember { mutableStateOf(false) }
    val consoleErrors = remember { mutableListOf<String>() }
    val pageGeneration = remember { intArrayOf(0) }
    val loadedUrl = remember { arrayOfNulls<String>(1) }
    val latestOnFinished by rememberUpdatedState(onPageFinished)
    val latestOnVisible by rememberUpdatedState(onPageVisible)
    val latestOnError by rememberUpdatedState(onHttpError)
    val latestOnDiagnostic by rememberUpdatedState(onDiagnostic)
    val latestBaseUrl by rememberUpdatedState(baseUrl)

    val fileLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        fileCallback?.onReceiveValue(uris.toTypedArray())
        fileCallback = null
    }

    /**
     * 上报一次页面诊断。空白诊断只上报一次，避免同一页面反复打扰。
     * @param title 简短原因。
     * @param detail 详细信息。
     * @param once 是否只允许上报一次。
     */
    fun report(title: String, detail: String, once: Boolean = false) {
        if (once && blankReported) return
        if (once) blankReported = true
        latestOnDiagnostic(WebViewDiagnostic(title, detail))
    }

    /**
     * 收集控制台错误，供白屏诊断一并展示。
     * @param message WebView 控制台消息。
     */
    fun collectConsoleError(message: ConsoleMessage) {
        val line = buildString {
            append(message.message())
            val source = message.sourceId()
            if (!source.isNullOrBlank()) {
                append(" (")
                append(source)
                append(':')
                append(message.lineNumber())
                append(')')
            }
        }
        if (consoleErrors.size >= MAX_CONSOLE_ERRORS) consoleErrors.removeAt(0)
        consoleErrors.add(line)
    }

    /**
     * 检查页面是否只有空白；空白时把 WebView 版本、URL 和控制台错误交给实例页展示。
     * @param view 正在承载页面的 WebView。
     */
    fun probeBlank(view: WebView) {
        view.evaluateJavascript(BLANK_PROBE_SCRIPT) { result ->
            if (result != "true" || blankReported) return@evaluateJavascript
            val info = WebViewCompatibility.current(context)
            val detail = buildString {
                append("当前 WebView：")
                append(info.label)
                if (!info.packageName.isNullOrBlank()) {
                    append("（")
                    append(info.packageName)
                    append("）")
                }
                append('\n')
                append("页面地址：")
                append(url)
                append('\n')
                if (consoleErrors.isEmpty()) {
                    append("没有捕获到控制台错误。")
                } else {
                    append("控制台错误：")
                    consoleErrors.forEach { error ->
                        append('\n')
                        append("· ")
                        append(error)
                    }
                }
            }
            report("页面加载后没有渲染内容", detail, once = true)
        }
    }

    /**
     * 等待 DSH 应用界面出现；启动页（[data-dsh-boot]）消失且 #root 有内容后
     * 才显示 WebView，避免露出 DSH 自己的浅色启动页。
     *
     * @param view 当前 WebView。
     * @param attempt 已轮询次数，约每 150 毫秒一次。
     */
    fun revealWhenAppReady(view: WebView, attempt: Int = 0) {
        view.evaluateJavascript(APP_READY_SCRIPT) { result ->
            if (result == "true") {
                view.alpha = 1f
                latestOnVisible()
                return@evaluateJavascript
            }
            if (attempt < 120) {
                view.postDelayed({
                    if (webView === view) revealWhenAppReady(view, attempt + 1)
                }, 150L)
                return@evaluateJavascript
            }
            // 启动页长时间未消失：显示页面，同时把原因交给诊断卡片。
            view.alpha = 1f
            latestOnVisible()
            report(
                "DSH 前端加载超时",
                "页面已经加载，但 DSH 应用界面在约 18 秒内没有出现。\n地址：${url}\n可以点“在浏览器中打开”改用系统浏览器。",
                once = true,
            )
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            webView?.stopLoading()
            webView?.destroy()
            webView = null
        }
    }

    /**
     * 处理系统返回：优先 WebView 历史，然后按 DSH 页面状态逐层返回，
     * 最后退出 App，而不是退回机器管理页。
     */
    fun handleBack() {
        val current = webView
        if (current == null) {
            context.findActivity()?.moveTaskToBack(true)
            return
        }
        if (current.canGoBack()) {
            current.goBack()
            return
        }
        fun runBackScript(attempt: Int) {
            current.evaluateJavascript(BACK_SCRIPT) { result ->
                when (result) {
                    "true" -> Unit
                    "retry" -> {
                        if (attempt < 2) {
                            current.postDelayed({
                                if (webView === current) runBackScript(attempt + 1)
                            }, 250L)
                        } else {
                            context.findActivity()?.moveTaskToBack(true)
                        }
                    }
                    else -> context.findActivity()?.moveTaskToBack(true)
                }
            }
        }
        runBackScript(0)
    }

    BackHandler(enabled = true) {
        handleBack()
    }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            if ((viewContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                WebView.setWebContentsDebuggingEnabled(true)
            }
            WebView(viewContext).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadsImagesAutomatically = true
                settings.setSupportZoom(false)
                settings.builtInZoomControls = false
                settings.displayZoomControls = false
                settings.mediaPlaybackRequiresUserGesture = false
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                settings.allowFileAccess = false
                setBackgroundColor(Color.parseColor("#151517"))
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(
                        view: WebView?,
                        url: String?,
                        favicon: Bitmap?,
                    ) {
                        blankReported = false
                        consoleErrors.clear()
                        view?.alpha = 0f
                    }

                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean {
                        val target = request?.url?.toString() ?: return false
                        if (UrlPolicy.sameInstance(target, latestBaseUrl)) return false
                        openExternal(viewContext, target)
                        return true
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        CookieManager.getInstance().flush()
                        latestOnFinished()
                        val current = view ?: return
                        revealWhenAppReady(current)
                        // 有些 WebView 会把 100%/100vh 解析成 0；用像素高度修正后再做空白探测。
                        WebViewViewportFix.apply(current)
                        current.postDelayed({ WebViewViewportFix.apply(current) }, 300L)
                        val generation = ++pageGeneration[0]
                        current.postDelayed({
                            if (pageGeneration[0] != generation || webView !== current) {
                                return@postDelayed
                            }
                            probeBlank(current)
                        }, BLANK_PROBE_DELAY_MS)
                    }

                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                        view?.let { WebViewViewportFix.apply(it) }
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            latestOnError(errorResponse?.statusCode ?: 0)
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        if (request?.isForMainFrame != true) return
                        report(
                            "页面加载失败",
                            "错误码：${error?.errorCode ?: 0}\n描述：${error?.description ?: "未知"}\n地址：${request.url}",
                        )
                    }

                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: SslErrorHandler?,
                        error: SslError?,
                    ) {
                        handler?.cancel()
                        report(
                            "TLS 证书校验失败",
                            "错误码：${error?.primaryError ?: -1}\n地址：${error?.url ?: url}\n请检查 Tailscale HTTPS 证书是否已签发。",
                        )
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?,
                    ): Boolean {
                        report(
                            "WebView 渲染进程退出",
                            "是否崩溃：${detail?.didCrash() ?: false}\n请点“重试”重新创建页面，或改用系统浏览器打开。",
                        )
                        return true
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(message: ConsoleMessage?): Boolean {
                        if (message?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            collectConsoleError(message)
                        }
                        return false
                    }

                    override fun onShowFileChooser(
                        webView: WebView?,
                        callback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?,
                    ): Boolean {
                        fileCallback?.onReceiveValue(null)
                        fileCallback = callback
                        return runCatching {
                            fileLauncher.launch(arrayOf("*/*"))
                            true
                        }.getOrElse {
                            fileCallback = null
                            false
                        }
                    }
                }
                setDownloadListener(DownloadListener { downloadUrl, _, _, mimeType, _ ->
                    enqueueDownload(viewContext, downloadUrl, mimeType)
                })
                webView = this
                alpha = 0f
                loadedUrl[0] = url
                loadUrl(url)
            }
        },
        update = { view ->
            webView = view
            // 只比较“请求加载的地址”，不能用 view.url 比较：
            // DSH 收到 token 后会 303 到干净的地址，view.url 会变化并造成重复加载。
            if (loadedUrl[0] != url) {
                loadedUrl[0] = url
                view.loadUrl(url)
            }
        },
    )
}

/** 从 Compose 的 Context 包装层中取出 Activity。 */
private fun android.content.Context.findActivity(): Activity? {
    var current: android.content.Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return current as? Activity
}

/**
 * 用系统浏览器打开外部链接。
 * @param context 当前上下文。
 * @param target 目标地址。
 */
private fun openExternal(context: Context, target: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可处理此链接的应用", Toast.LENGTH_LONG).show()
    }
}

/**
 * 通过系统下载管理器下载 WebView 中的文件。
 * @param context 当前上下文。
 * @param url 下载地址。
 * @param mimeType 服务端声明的 MIME 类型。
 */
private fun enqueueDownload(context: Context, url: String, mimeType: String?) {
    runCatching {
        val request = DownloadManager.Request(Uri.parse(url)).apply {
            setMimeType(mimeType)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            setDestinationInExternalPublicDir(
                Environment.DIRECTORY_DOWNLOADS,
                Uri.parse(url).lastPathSegment ?: "dsh-download",
            )
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) addRequestHeader("Cookie", cookie)
        }
        val manager = context.getSystemService(DownloadManager::class.java)
        manager?.enqueue(request)
    }.onFailure {
        Toast.makeText(context, "下载失败：${it.message ?: "未知错误"}", Toast.LENGTH_LONG).show()
    }
}
