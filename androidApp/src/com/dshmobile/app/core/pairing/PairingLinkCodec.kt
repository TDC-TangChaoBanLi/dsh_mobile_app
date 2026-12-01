/**
 * 文件作用：解析插件卡片上的配对永久链接，拒绝非法路径、查询参数与过短密钥。
 */
package com.dshmobile.app.core.pairing

import java.net.URI

data class PairingTarget(
    val baseUrl: String,
    val secret: String,
    val host: String,
    val port: Int,
    val secure: Boolean,
)

object PairingLinkCodec {
    private val secretPattern = Regex("^[A-Za-z0-9_-]{20,}$")
    private val pathPattern = Regex("^/p/([A-Za-z0-9_-]{20,})(?:/i/[^/]+)?/?$")

    fun parse(raw: String, allowInsecure: Boolean = true): PairingTarget {
        val text = raw.trim()
        require(text.isNotEmpty()) { "链接为空" }
        val uri = runCatching { URI(text) }.getOrElse { throw IllegalArgumentException("链接格式无效") }
        val scheme = uri.scheme?.lowercase() ?: throw IllegalArgumentException("链接缺少协议")
        if (scheme != "https" && !(allowInsecure && scheme == "http")) {
            throw IllegalArgumentException("只接受 https 配对链接")
        }
        require(uri.rawUserInfo == null) { "链接不能包含用户信息" }
        require(uri.rawQuery == null && uri.rawFragment == null) { "链接不能包含查询参数或片段" }
        val authority = uri.rawAuthority?.takeIf { it.isNotBlank() && !it.contains('@') }
            ?: throw IllegalArgumentException("链接缺少主机")
        val host = uri.host?.lowercase() ?: throw IllegalArgumentException("主机名无效")
        val defaultPort = if (scheme == "https") 443 else 80
        val port = if (uri.port == -1) defaultPort else uri.port
        require(port in 1..65535) { "端口无效" }
        val match = pathPattern.matchEntire(uri.rawPath.orEmpty())
            ?: throw IllegalArgumentException("不是 DSH Mobile 配对链接")
        val secret = match.groupValues[1]
        require(secretPattern.matches(secret)) { "配对密钥无效" }
        return PairingTarget(
            baseUrl = "$scheme://$authority",
            secret = secret,
            host = host,
            port = port,
            secure = scheme == "https",
        )
    }

    fun isPairingLink(raw: String): Boolean = runCatching { parse(raw) }.isSuccess

    /** 日志与错误提示中只保留主机，绝不输出密钥。 */
    fun describe(target: PairingTarget): String = "${target.baseUrl}/p/***/"
}
