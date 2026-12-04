/**
 * 文件作用：解析插件卡片上的配对永久链接，支持 /dsh/v1/p/<secret>/ 和旧 /p/<secret>/。
 */
package com.dshmobile.app.core.pairing

import java.net.URI

data class PairingTarget(
    val baseUrl: String,
    val secret: String,
    val host: String,
    val port: Int,
    val secure: Boolean,
    val basePath: String,
)

object PairingLinkCodec {
    private val secretPattern = Regex("^[A-Za-z0-9_-]{20,}$")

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

        val segments = uri.rawPath.orEmpty().split('/').filter { it.isNotEmpty() }
        require(segments.none { it == "." || it == ".." }) { "链接路径无效" }
        val secretIndex = segments.indexOfLast { secretPattern.matches(it) }
        require(secretIndex >= 0) { "不是 DSH Mobile 配对链接" }
        val secret = segments[secretIndex]
        val after = segments.drop(secretIndex + 1)
        require(after.isEmpty() || (after.size == 2 && after[0] == "i" && after[1].isNotBlank())) {
            "配对链接路径无效"
        }
        val rawBase = segments.take(secretIndex)
        // 旧格式 /p/<secret>/ 的 baseUrl 是 origin；新格式 /dsh/v1/p/<secret>/ 的 baseUrl 含 /dsh/v1/p。
        val baseSegments = if (rawBase == listOf("p")) emptyList() else rawBase
        val basePath = if (baseSegments.isEmpty()) "" else "/" + baseSegments.joinToString("/")
        val baseUrl = "$scheme://$authority$basePath"
        return PairingTarget(
            baseUrl = baseUrl,
            secret = secret,
            host = host,
            port = port,
            secure = scheme == "https",
            basePath = basePath,
        )
    }

    fun isPairingLink(raw: String): Boolean = runCatching { parse(raw) }.isSuccess

    /** 日志与错误提示中只保留基础地址，绝不输出密钥。 */
    fun describe(target: PairingTarget): String = "${target.baseUrl}/***/"
}
