/**
 * 文件作用：实例访问页，先探测 helper 取得当前 token URL，再交给 WebView 承载。
 */
package com.dshmobile.app.feature.instance

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dshmobile.app.core.util.VpnStatus

private sealed interface AccessState {
    data object Loading : AccessState
    data class Ready(val url: String) : AccessState
    data class Error(val message: String) : AccessState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstanceScreen(
    title: String,
    baseUrl: String,
    resolveAccess: suspend () -> String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var reloadKey by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<AccessState>(AccessState.Loading) }
    var unauthorizedRetries by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadKey) {
        state = AccessState.Loading
        val url = try {
            resolveAccess()
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        state = if (url.isNullOrBlank()) {
            AccessState.Error("无法获取实例 token。请检查 Tailscale 与 helper 状态。")
        } else {
            AccessState.Ready(url)
        }
    }

    fun retryWithToken() {
        if (unauthorizedRetries >= 2) {
            state = AccessState.Error("会话凭据已失效，请重新配对机器。")
            return
        }
        unauthorizedRetries += 1
        reloadKey += 1
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { reloadKey += 1 }) {
                        Icon(Icons.Default.Refresh, contentDescription = "重新加载")
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            when (val current = state) {
                AccessState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                        text = if (VpnStatus.isVpnActive(context)) {
                            "VPN 已连接；请确认 helper 正在运行，且插件已完成 trusted-host 配置。"
                        } else {
                            "手机当前没有活动的 VPN。请先打开 Tailscale 并登录同一账号。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = { reloadKey += 1 }) { Text("重试") }
                    TextButton(onClick = {
                        val opened = VpnStatus.openTailscale(context)
                        if (!opened) {
                            runCatching {
                                val intent = android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://tailscale.com/download/android"),
                                )
                                context.startActivity(intent)
                            }
                        }
                    }) { Text("打开 Tailscale") }
                }
                is AccessState.Ready -> DshWebView(
                    url = current.url,
                    baseUrl = baseUrl,
                    modifier = Modifier.fillMaxSize(),
                    onHttpError = { code ->
                        when (code) {
                            401 -> retryWithToken()
                            403 -> state = AccessState.Error(
                                "服务端拒绝了此域名（403）。请让 DSH 以 --trusted-host <tailnet 域名> 启动。",
                            )
                            -1 -> state = AccessState.Error("TLS 证书校验失败。请检查 Tailscale HTTPS 证书。")
                        }
                    },
                )
            }
        }
    }
}
