/**
 * 文件作用：拼接 helper API 地址并判断 WebView 导航是否仍属于当前实例。
 */
package com.dshmobile.app.core.net

import java.net.URI

object UrlPolicy {
    fun join(baseUrl: String, path: String): String {
        val base = baseUrl.trimEnd('/')
        val suffix = if (path.startsWith('/')) path else "/$path"
        return base + suffix
    }

    fun origin(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme ?: return null
        val authority = uri.rawAuthority ?: return null
        "$scheme://$authority"
    }.getOrNull()

    fun sameInstance(target: String, baseUrl: String): Boolean = runCatching {
        val targetUri = URI(target)
        val baseUri = URI(baseUrl)
        val targetHost = targetUri.host?.lowercase() ?: return false
        val baseHost = baseUri.host?.lowercase() ?: return false
        if (targetHost != baseHost) return false
        // DSH cookies are authority-bound, and helper redirects to another port
        // on the same tailnet host; keep that host in the WebView.
        true
    }.getOrDefault(false)
}
