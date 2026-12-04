/**
 * 文件作用：实例访问页，先向 helper 取得最新 token URL，再交给 WebView 承载，并提供浏览器兜底与页面诊断。
 */
package com.dshmobile.app.feature.instance

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshmobile.app.R
import com.dshmobile.app.core.net.UrlPolicy
import com.dshmobile.app.core.util.VpnStatus

private sealed interface AccessState {
    data object Loading : AccessState
    data class Ready(val url: String) : AccessState
    data class Error(val message: String) : AccessState
}

@Composable
fun InstanceScreen(
    title: String,
    baseUrl: String,
    permanentUrl: String?,
    sessionKey: String,
    webViewCache: WebViewCache,
    webViewCacheSize: Int,
    resolveAccess: suspend () -> String?,
    onBack: () -> Unit,
    authUser: String? = null,
    authPassword: String? = null,
) {
    val context = LocalContext.current
    val cachedSession = remember(sessionKey, webViewCacheSize) {
        if (webViewCacheSize > 0) webViewCache.peek(sessionKey) else null
    }
    val reusableSession = cachedSession?.url?.isNotBlank() == true
    var reloadKey by remember(sessionKey) { mutableIntStateOf(0) }
    var state by remember(sessionKey) {
        mutableStateOf<AccessState>(
            if (reusableSession) AccessState.Ready(cachedSession!!.url) else AccessState.Loading,
        )
    }
    var unauthorizedRetries by remember(sessionKey) { mutableIntStateOf(0) }
    var currentUrl by remember(sessionKey) {
        mutableStateOf(if (reusableSession) cachedSession!!.url else null)
    }
    var diagnostic by remember(sessionKey) { mutableStateOf<WebViewDiagnostic?>(null) }
    var pageBroken by remember(sessionKey) { mutableStateOf(false) }
    var pageVisible by remember(sessionKey) {
        mutableStateOf(if (reusableSession) cachedSession!!.pageVisible else false)
    }
    val webViewInfo = remember(context) { WebViewCompatibility.current(context) }
    // 浏览器兜底优先用永久入口：它不依赖当前 token，过期后会自动换新。
    val browserUrl = permanentUrl?.takeIf { it.isNotBlank() } ?: currentUrl

    LaunchedEffect(state) {
        if (state is AccessState.Error) webViewCache.remove(sessionKey)
    }

    LaunchedEffect(reloadKey) {
        if (reloadKey == 0 && reusableSession) {
            state = AccessState.Ready(cachedSession!!.url)
            currentUrl = cachedSession.url
            pageVisible = cachedSession.pageVisible
            return@LaunchedEffect
        }
        state = AccessState.Loading
        diagnostic = null
        pageVisible = false
        val url = try {
            resolveAccess()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        val readyUrl = url?.takeIf { it.isNotBlank() }
        if (readyUrl == null) {
            currentUrl = null
            state = AccessState.Error("无法获取实例 token。请检查网络、网关和 helper 状态。")
            return@LaunchedEffect
        }
        currentUrl = readyUrl
        state = when {
            !webViewInfo.available -> AccessState.Error(
                "系统 WebView 不可用或已被停用。请在系统设置中启用 Android System WebView，" +
                    "或直接用手机浏览器打开。",
            )
            !webViewInfo.supported -> AccessState.Error(
                "当前 WebView 版本为 ${webViewInfo.label}，DSH 页面至少需要 " +
                    "${WebViewCompatibility.MINIMUM_MAJOR}。请更新 Android System WebView 或 Chrome，" +
                    "也可以直接用手机浏览器打开。",
            )
            else -> AccessState.Ready(readyUrl)
        }
    }

    /** 用户主动重试：清空自动重试计数并重新取 token。 */
    fun manualReload() {
        unauthorizedRetries = 0
        pageBroken = false
        reloadKey += 1
    }

    /** token 失效时自动重新取一次；连续失败后给出可见错误。 */
    fun retryWithToken() {
        if (unauthorizedRetries >= 2) {
            pageBroken = true
            state = AccessState.Error("会话凭据已失效，请重新配对机器。")
            return
        }
        unauthorizedRetries += 1
        reloadKey += 1
    }

    Scaffold(
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(48.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(
                        onClick = { browserUrl?.let { openInBrowser(context, it) } },
                        enabled = browserUrl != null,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_browser),
                            contentDescription = "在浏览器中打开",
                        )
                    }
                    IconButton(onClick = { manualReload() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新加载")
                    }
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val current = state) {
                AccessState.Loading -> Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }

                is AccessState.Error -> Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (baseUrl.contains(".ts.net")) {
                            if (VpnStatus.isVpnActive(context)) {
                                "VPN 已连接；请确认 helper 正在运行，且插件已完成 trusted-host 配置。"
                            } else {
                                "当前是 Tailscale 内网入口，请先打开 Tailscale 并登录同一账号。"
                            }
                        } else {
                            "请确认 Caddy 网关正在运行、网关密码正确，并且公网隧道可达。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    browserUrl?.let { url ->
                        Button(onClick = { openInBrowser(context, url) }) {
                            Text("在浏览器中打开")
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Button(onClick = { manualReload() }) { Text("重试") }
                    if (baseUrl.contains(".ts.net")) {
                        TextButton(onClick = {
                            val opened = VpnStatus.openTailscale(context)
                            if (!opened) {
                                runCatching {
                                    val intent = Intent(
                                        Intent.ACTION_VIEW,
                                        Uri.parse("https://tailscale.com/download/android"),
                                    )
                                    context.startActivity(intent)
                                }
                            }
                        }) { Text("打开 Tailscale") }
                    }
                }

                is AccessState.Ready -> key(reloadKey) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        DshWebView(
                            url = current.url,
                            baseUrl = baseUrl,
                            sessionKey = sessionKey,
                            cache = webViewCache,
                            cacheSize = webViewCacheSize,
                            reloadKey = reloadKey,
                            cacheOnDispose = !pageBroken,
                            allowedOrigins = setOfNotNull(UrlPolicy.origin(current.url)),
                            authUser = authUser,
                            authPassword = authPassword,
                            modifier = Modifier.fillMaxSize(),
                            onPageVisible = {
                                pageVisible = true
                                // 页面已经真正渲染出来，之前的空白/超时诊断不再阻止缓存。
                                pageBroken = false
                            },
                            onHttpError = { code ->
                            when {
                                code == 401 -> retryWithToken()
                                code == 403 -> {
                                    pageBroken = true
                                    state = AccessState.Error(
                                        "服务端拒绝了此域名（403）。请确认插件已写入 " +
                                            "connection.trustedHosts，或让 DSH 以 --trusted-host <tailnet 域名> 启动。",
                                    )
                                }
                                code == -1 -> {
                                    pageBroken = true
                                    state = AccessState.Error(
                                        "TLS 证书校验失败。请检查 Tailscale HTTPS 证书。",
                                    )
                                }
                                code in 500..599 -> {
                                    pageBroken = true
                                    state = AccessState.Error(
                                        "DSH 服务暂时不可用（HTTP $code）。",
                                    )
                                }
                                code > 0 -> {
                                    pageBroken = true
                                    state = AccessState.Error("页面返回 HTTP $code。")
                                }
                            }
                        },
                            onDiagnostic = { info ->
                                diagnostic = info
                                // 菜单兼容性提示不代表页面不可复用；其他诊断（空白、TLS、
                                // 渲染进程退出等）不缓存，避免下次进入直接看到坏页面。
                                if (!info.title.contains("下拉菜单")) pageBroken = true
                            },
                        )
                        if (!pageVisible) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(MaterialTheme.colorScheme.background),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = "正在加载 DSH…",
                                        color = MaterialTheme.colorScheme.onBackground,
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            diagnostic?.let { info ->
                Card(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                    ),
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = info.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = info.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            maxLines = 8,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { diagnostic = null }) { Text("关闭") }
                            TextButton(onClick = { manualReload() }) { Text("重试") }
                            TextButton(
                                onClick = { browserUrl?.let { openInBrowser(context, it) } },
                            ) { Text("在浏览器中打开") }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 用系统浏览器打开页面。
 *
 * @param context 当前上下文。
 * @param url 要打开的地址。
 */
private fun openInBrowser(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "没有可用的浏览器", Toast.LENGTH_LONG).show()
    }
}
