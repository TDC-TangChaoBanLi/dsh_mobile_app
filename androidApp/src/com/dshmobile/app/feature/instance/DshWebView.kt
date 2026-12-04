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
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.os.Environment
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.HttpAuthHandler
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.dshmobile.app.core.net.UrlPolicy

/** 页面加载完成后等待多久再检查是否只有空白。 */
private const val BLANK_PROBE_DELAY_MS = 5000L

/** 页面加载完成后等待多久再检查视口和 CSS 锚点是否可用。 */
private const val FEATURE_PROBE_DELAY_MS = 800L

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
    sessionKey: String,
    cache: WebViewCache,
    cacheSize: Int,
    reloadKey: Int,
    cacheOnDispose: Boolean,
    allowedOrigins: Set<String> = emptySet(),
    authUser: String? = null,
    authPassword: String? = null,
    modifier: Modifier = Modifier,
    onPageFinished: () -> Unit = {},
    onPageVisible: () -> Unit = {},
    onHttpError: (Int) -> Unit = {},
    onDiagnostic: (WebViewDiagnostic) -> Unit = {},
) {
    val context = LocalContext.current
    // WebView 自身在页面透明或过渡时会露出底色；跟随 App 主题，避免浅色主题下闪一块深色。
    val pageBackground = MaterialTheme.colorScheme.background.toArgb()
    val cachedSession = remember(sessionKey) { if (cacheSize > 0) cache.take(sessionKey) else null }
    val sessionBox = remember(sessionKey) {
        arrayOfNulls<WebViewSession>(1).also { it[0] = cachedSession }
    }
    var webView by remember(sessionKey) { mutableStateOf(cachedSession?.webView) }
    var pageVisible by remember(sessionKey) { mutableStateOf(cachedSession?.pageVisible ?: false) }
    var fileCallback by remember(sessionKey) { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var blankReported by remember(sessionKey) { mutableStateOf(false) }
    var fatalError by remember(sessionKey) { mutableStateOf(false) }
    val consoleErrors = remember(sessionKey) { mutableListOf<String>() }
    val pageGeneration = remember(sessionKey) { intArrayOf(0) }
    val loadedUrl = remember(sessionKey) { arrayOfNulls<String>(1) }
    // 首次加载要等 WebView 完成布局：0 尺寸下初始化的视口会让 100vh/100dvh 变成 0，
    // 页面本身还能靠像素高度修正显示，但下拉菜单和对话框会因此塌缩成细条。
    val loadStarted = remember(sessionKey) { booleanArrayOf(false) }
    val reloadHandled = remember(sessionKey, reloadKey) { booleanArrayOf(reloadKey == 0) }
    val pendingUrl = remember(sessionKey) { arrayOf(url) }
    val downloadBridge = remember(sessionKey) {
        arrayOfNulls<BlobDownloadBridge>(1).also { it[0] = cachedSession?.downloadBridge }
    }
    val layoutListener = remember(sessionKey) { arrayOfNulls<View.OnLayoutChangeListener>(1) }
    val latestOnFinished by rememberUpdatedState(onPageFinished)
    val latestOnVisible by rememberUpdatedState(onPageVisible)
    val latestOnError by rememberUpdatedState(onHttpError)
    val latestOnDiagnostic by rememberUpdatedState(onDiagnostic)
    val latestBaseUrl by rememberUpdatedState(baseUrl)
    val latestAllowedOrigins by rememberUpdatedState(allowedOrigins)
    val latestAuthUser by rememberUpdatedState(authUser)
    val latestAuthPassword by rememberUpdatedState(authPassword)
    val latestCacheSize by rememberUpdatedState(cacheSize)
    val latestCacheOnDispose by rememberUpdatedState(cacheOnDispose)
    if (cachedSession != null) {
        loadedUrl[0] = cachedSession.url.takeIf { it.isNotBlank() }
        loadStarted[0] = true
        pendingUrl[0] = url
    }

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

    /** 标记页面已经可见，并通知实例页隐藏加载层。 */
    fun markVisible() {
        pageVisible = true
        latestOnVisible()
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
                markVisible()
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
            markVisible()
            report(
                "DSH 前端加载超时",
                "页面已经加载，但 DSH 应用界面在约 18 秒内没有出现。\n地址：${url}\n可以点“在浏览器中打开”改用系统浏览器。",
                once = true,
            )
        }
    }

    /**
     * 等 WebView 有实际宽高后再开始加载。
     *
     * 页面在 0 尺寸上完成首次布局时，Android WebView 可能把视口单位缓存成 0，
     * 之后即使控件变大也不会重新计算；只修 html/body 的高度无法恢复依赖
     * `100dvh`、`100vh` 的菜单和对话框。先等布局就绪，从源头避免这种状态。
     *
     * @param view 当前 WebView。
     */
    fun ensureLoaded(view: WebView) {
        if (loadStarted[0] || view.width <= 0 || view.height <= 0) return
        loadStarted[0] = true
        reloadHandled[0] = true
        loadedUrl[0] = pendingUrl[0]
        sessionBox[0]?.url = pendingUrl[0]
        view.alpha = 0f
        view.loadUrl(pendingUrl[0])
    }

    /**
     * 检查 DSH 下拉菜单依赖的 CSS 锚点定位是否真的可用。
     *
     * 只读 `CSS.supports` 不够：有些 WebView 会声明支持但布局结果不正确。
     * `WebViewViewportFix.probe` 会放置一个真实的锚点和面板并读取位置；
     * 不可用时把结论交给诊断卡片，避免用户只看到“空白下拉框”。
     *
     * @param view 当前 WebView。
     */
    fun probeFeatures(view: WebView) {
        WebViewViewportFix.probe(view) { state ->
            if (state.anchorSupported || webView !== view) return@probe
            val info = WebViewCompatibility.current(context)
            report(
                "下拉菜单可能无法显示",
                buildString {
                    append("DSH 的下拉菜单需要 CSS 锚点定位（Chrome 125 及以上）。")
                    append('\n')
                    append("当前 WebView：")
                    append(info.label)
                    if (state.userAgent.isNotBlank()) {
                        append('\n')
                        append("User-Agent：")
                        append(state.userAgent)
                    }
                    append('\n')
                    append("请更新 Android System WebView，或点“在浏览器中打开”。")
                },
                once = true,
            )
        }
    }

    DisposableEffect(sessionKey) {
        onDispose {
            CookieManager.getInstance().flush()
            fileCallback?.onReceiveValue(null)
            fileCallback = null
            val view = webView
            val session = sessionBox[0]
            layoutListener[0]?.let { listener -> view?.removeOnLayoutChangeListener(listener) }
            layoutListener[0] = null
            webView = null
            sessionBox[0] = null
            downloadBridge[0] = null
            if (session == null) return@onDispose
            if (view == null) {
                // 页面还没真正创建就离开：把取出的缓存放回去，避免泄漏。
                if (latestCacheOnDispose) cache.put(session, latestCacheSize) else cache.destroy(session)
                return@onDispose
            }
            session.url = view.url?.takeIf { it.startsWith("http", ignoreCase = true) }
                ?: loadedUrl[0]
                ?: session.url
            session.pageVisible = pageVisible
            if (latestCacheOnDispose && !fatalError && latestCacheSize > 0) {
                // 保留页面：只暂停 WebView，不销毁 DOM/JS；返回实例页时重新挂载并 onResume。
                view.onPause()
                cache.put(session, latestCacheSize)
            } else {
                cache.destroy(session)
            }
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

    /** 为新 WebView 应用固定设置。 */
    fun applyBaseSettings(view: WebView, viewContext: Context) {
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.loadsImagesAutomatically = true
        // 页面自带 width=device-width 的 viewport 声明：显式打开宽视口支持，
        // 同时关闭“总览模式”，避免 WebView 把较宽的布局整体缩小后
        // 让弹层看起来很小，也避免固定定位落在一个缩放过的坐标系里。
        view.settings.useWideViewPort = true
        view.settings.loadWithOverviewMode = false
        view.settings.setSupportZoom(false)
        view.settings.builtInZoomControls = false
        view.settings.displayZoomControls = false
        view.settings.mediaPlaybackRequiresUserGesture = false
        view.settings.cacheMode = WebSettings.LOAD_DEFAULT
        view.settings.allowFileAccess = false
        view.setBackgroundColor(pageBackground)
        view.settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
    }

    /**
     * 安装或重新安装页面回调。
     *
     * 复用一个缓存 WebView 时，旧回调仍然捕获着已经销毁的界面状态，必须在挂载时换掉；
     * 下载桥不重建，页面脚本里的令牌才能继续有效。
     */
    fun installClients(view: WebView, viewContext: Context) {
        view.webViewClient = object : WebViewClient() {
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
                if (UrlPolicy.sameInstance(target, latestBaseUrl, latestAllowedOrigins)) return false
                openExternal(viewContext, target)
                return true
            }

            override fun onReceivedHttpAuthRequest(
                view: WebView?,
                handler: HttpAuthHandler?,
                host: String?,
                realm: String?,
            ) {
                val user = latestAuthUser
                val password = latestAuthPassword
                val allowedHosts = buildSet {
                    Uri.parse(latestBaseUrl).host?.let { add(it) }
                    latestAllowedOrigins.forEach { origin -> Uri.parse(origin).host?.let { add(it) } }
                }
                if (!user.isNullOrBlank() && password != null && host != null && host in allowedHosts) {
                    handler?.proceed(user, password)
                } else {
                    handler?.cancel()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                CookieManager.getInstance().flush()
                latestOnFinished()
                val current = view ?: return
                revealWhenAppReady(current)
                // 有些 WebView 会把 100%/100vh 解析成 0；用像素高度修正后再做空白探测。
                WebViewViewportFix.apply(current)
                current.postDelayed({ WebViewViewportFix.apply(current) }, 300L)
                // 双指缩放只作用于右侧栏里的文档预览，不缩放整个 DSH 页面。
                DocumentPinchZoom.apply(current)
                // xterm 的自定义滚动需要滚轮事件，补一层单指上下滑动。
                TerminalTouchScroll.apply(current)
                // 设置等整屏对话框依赖布局视口；异常时用像素尺寸兜底。
                OverlayViewportFix.apply(current)
                // DSH 的下载链接是 blob: 地址，DownloadListener 收不到；用分块桥接保存。
                downloadBridge[0]?.install(current)
                current.postDelayed({ probeFeatures(current) }, FEATURE_PROBE_DELAY_MS)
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
                    fatalError = true
                    latestOnError(errorResponse?.statusCode ?: 0)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame != true) return
                fatalError = true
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
                fatalError = true
                report(
                    "TLS 证书校验失败",
                    "错误码：${error?.primaryError ?: -1}\n地址：${error?.url ?: url}\n请检查 Tailscale HTTPS 证书是否已签发。",
                )
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                fatalError = true
                report(
                    "WebView 渲染进程退出",
                    "是否崩溃：${detail?.didCrash() ?: false}\n请点“重试”重新创建页面，或改用系统浏览器打开。",
                )
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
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
        view.setDownloadListener(DownloadListener { downloadUrl, _, _, mimeType, _ ->
            enqueueDownload(viewContext, downloadUrl, mimeType)
        })
    }

    AndroidView(
        modifier = modifier,
        factory = { viewContext ->
            if ((viewContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                WebView.setWebContentsDebuggingEnabled(true)
            }
            val existing = cachedSession
            if (existing != null) {
                val view = existing.webView
                webView = view
                installClients(view, viewContext)
                view.onResume()
                view.setBackgroundColor(pageBackground)
                if (reloadKey > 0) {
                    // 重载由 update 统一触发；这里先隐藏旧页面，避免闪出过期内容。
                    view.alpha = 0f
                } else {
                    view.alpha = 1f
                    if (pageVisible) {
                        view.post { if (webView === view) markVisible() }
                    } else {
                        view.post { if (webView === view) revealWhenAppReady(view) }
                    }
                }
                // 页面可能在离开期间才加载完成；复用后补一次注入，避免下载/视口修正缺失。
                view.post {
                    if (webView !== view) return@post
                    downloadBridge[0]?.install(view)
                    WebViewViewportFix.apply(view)
                    DocumentPinchZoom.apply(view)
                    TerminalTouchScroll.apply(view)
                    OverlayViewportFix.apply(view)
                }
                view
            } else {
                val view = WebView(viewContext)
                applyBaseSettings(view, viewContext)
                installClients(view, viewContext)
                prefillHttpAuth(view, pendingUrl[0], latestAuthUser, latestAuthPassword)
                // 必须在 loadUrl 之前挂载，页面脚本才能在点击 blob 链接时找到它。
                val bridge = BlobDownloadBridge(viewContext)
                bridge.attach(view)
                downloadBridge[0] = bridge
                sessionBox[0] = WebViewSession(sessionKey, view, bridge).also { it.url = url }
                webView = view
                view.alpha = 0f
                // 首帧布局完成后才能真正确定视口尺寸；如果此时已经完成布局，
                // post 会立即补一次检查，避免依赖下一帧。
                val listener = View.OnLayoutChangeListener { changedView, left, top, right, bottom, _, _, _, _ ->
                    if (right - left > 0 && bottom - top > 0) {
                        ensureLoaded(changedView as WebView)
                    }
                }
                layoutListener[0] = listener
                view.addOnLayoutChangeListener(listener)
                view.post { if (webView === view) ensureLoaded(view) }
                view
            }
        },
        update = { view ->
            webView = view
            view.setBackgroundColor(pageBackground)
            prefillHttpAuth(view, url, latestAuthUser, latestAuthPassword)
            pendingUrl[0] = url
            if (!loadStarted[0]) {
                ensureLoaded(view)
            } else if (reloadKey > 0 && !reloadHandled[0]) {
                reloadHandled[0] = true
                loadedUrl[0] = url
                sessionBox[0]?.url = url
                pageVisible = false
                view.alpha = 0f
                view.loadUrl(url)
            } else if (loadedUrl[0] != url) {
                // 只比较“请求加载的地址”，不能用 view.url 比较：
                // DSH 收到 token 后会 303 到干净的地址，view.url 会变化并造成重复加载。
                loadedUrl[0] = url
                sessionBox[0]?.url = url
                pageVisible = false
                view.alpha = 0f
                view.loadUrl(url)
            }
        },
    )
}

/** 预填 Basic Auth，减少 WebView 对子资源再次弹窗。 */
private fun prefillHttpAuth(view: WebView, url: String, user: String?, password: String?) {
    if (user.isNullOrBlank() || password == null) return
    val host = Uri.parse(url).host ?: return
    view.setHttpAuthUsernamePassword(host, "DSH Mobile", user, password)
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
