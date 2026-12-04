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

    fun sameInstance(
        target: String,
        baseUrl: String,
        allowedOrigins: Set<String> = emptySet(),
    ): Boolean = runCatching {
        val targetUri = URI(target)
        val baseUri = URI(baseUrl)
        val targetHost = targetUri.host?.lowercase() ?: return false
        val baseHost = baseUri.host?.lowercase() ?: return false
        val targetScheme = targetUri.scheme?.lowercase() ?: return false
        val baseScheme = baseUri.scheme?.lowercase() ?: return false
        if (targetScheme != baseScheme) return false
        if (targetScheme != "https" && targetHost != "127.0.0.1" && targetHost != "localhost") return false

        // 同一 Host 的不同端口允许：Tailscale/网关的 helper 和实例可能在不同端口。
        if (targetHost == baseHost) return true

        // 跨 Host 时只允许 helper 明确返回的实例 origin。
        val targetOrigin = origin(target) ?: return false
        allowedOrigins.any { origin(it) == targetOrigin }
    }.getOrDefault(false)
}
