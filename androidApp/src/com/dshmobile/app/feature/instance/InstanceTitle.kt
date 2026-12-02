/**
 * 文件作用：拼接实例页顶栏标题，让远程主机名和实例名一起显示。
 */
package com.dshmobile.app.feature.instance

object InstanceTitle {
    /**
     * 生成实例页标题。
     *
     * 优先使用 helper 上报的 tailnet 主机名，其次从机器地址提取主机名，
     * 都取不到时退回机器显示名。主机名只显示第一段，避免过长的域名把
     * 实例名挤出屏幕。
     *
     * @param instanceName 实例名，例如 `web · tdc`。
     * @param machineLabel 机器的显示名，作为主机名缺失时的兜底。
     * @param baseUrl 机器地址，例如 `https://desktop.tailxxxx.ts.net:8443`。
     * @param tailnetHost helper 上报的完整 tailnet 主机名。
     * @return 同时包含实例名和主机名的标题；没有实例名时只返回主机名。
     */
    fun format(
        instanceName: String?,
        machineLabel: String?,
        baseUrl: String?,
        tailnetHost: String?,
    ): String {
        val name = instanceName?.trim().orEmpty()
        val host = shortHost(tailnetHost)
            ?: shortHost(baseUrl)
            ?: machineLabel?.trim().orEmpty()
        return when {
            name.isEmpty() -> host
            host.isEmpty() || name.contains(host, ignoreCase = true) -> name
            else -> "$name（$host）"
        }
    }

    /**
     * 从地址中取出主机名并去掉端口和域名后缀。
     *
     * @param value 完整地址、主机名或 IP。
     * @return 短主机名；无法识别时返回 null。
     */
    private fun shortHost(value: String?): String? {
        val raw = value?.trim()?.removeSuffix(".").orEmpty()
        if (raw.isEmpty()) return null
        val authority = raw.substringAfter("://", raw).substringBefore('/').substringBefore('?')
        val host = when {
            authority.startsWith("[") -> authority.substringBefore(']').removePrefix("[")
            authority.count { it == ':' } == 1 -> authority.substringBefore(':')
            else -> authority
        }.trim().removeSuffix(".")
        if (host.isEmpty()) return null
        // 短主机名、IPv4 和 IPv6 原样显示；普通域名只取第一段。
        if (host.count { it == '.' } == 0) return host
        if (host.all { it.isDigit() || it == '.' }) return host
        if (host.contains(':')) return host
        return host.substringBefore('.')
    }
}
