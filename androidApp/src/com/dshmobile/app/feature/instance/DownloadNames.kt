/**
 * 文件作用：清洗下载文件名并生成不覆盖已有文件的唯一名称。
 */
package com.dshmobile.app.feature.instance

/**
 * 下载文件名工具。
 *
 * 页面只能提供建议文件名，最终写入“下载”目录前必须去掉路径分隔符、控制字符和
 * 平台保留字符，避免文件名变成路径或覆盖已有文件。重名时在扩展名前追加序号。
 */
object DownloadNames {
    /** 文件名最大长度，保留扩展名和序号的空间。 */
    private const val MAX_LENGTH = 120

    /** 去掉路径和非法字符后的默认文件名。 */
    const val FALLBACK = "download"

    /**
     * 清洗页面提供的文件名。
     *
     * @param raw 页面提供的建议文件名，可以为空。
     * @return 只包含安全字符的文件名；无法得到有效名称时返回 [FALLBACK]。
     */
    fun sanitize(raw: String?): String {
        var name = (raw ?: "").trim()
        if (name.isEmpty()) return FALLBACK
        name = name.substringAfterLast('/').substringAfterLast('\\')
        name = name.replace(Regex("""[\u0000-\u001F\u007F<>:"/\\|?*]"""), "_")
        name = name.trim().trim('.')
        if (name.isEmpty() || name == "." || name == "..") return FALLBACK
        if (name.length > MAX_LENGTH) {
            val dot = name.lastIndexOf('.')
            val extension = if (dot in 0 until name.length - 1) name.substring(dot).take(16) else ""
            val baseLength = (MAX_LENGTH - extension.length).coerceAtLeast(1)
            name = name.take(baseLength) + extension
        }
        return name
    }

    /**
     * 在重名时生成 `name (1).ext`、`name (2).ext` 形式的名称。
     *
     * @param name 已清洗的文件名。
     * @param exists 判断目标名称是否已存在；由调用方决定查询方式。
     * @return 第一个不存在的名称；序号最多尝试到 999，之后追加时间戳。
     */
    fun unique(name: String, exists: (String) -> Boolean): String {
        val safe = sanitize(name)
        if (!exists(safe)) return safe
        val dot = safe.lastIndexOf('.')
        val base = if (dot > 0) safe.substring(0, dot) else safe
        val extension = if (dot > 0) safe.substring(dot) else ""
        for (index in 1..999) {
            val candidate = "$base ($index)$extension"
            if (!exists(candidate)) return candidate
        }
        return "$base-${System.currentTimeMillis()}$extension"
    }
}
