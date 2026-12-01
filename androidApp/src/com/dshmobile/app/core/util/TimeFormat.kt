/**
 * 文件作用：把 helper 的 ISO 时间转换为仪表盘使用的相对时间文本。
 */
package com.dshmobile.app.core.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

object TimeFormat {
    private val shortDate = DateTimeFormatter.ofPattern("M月d日")

    fun relativeTime(iso: String?, now: Instant = Instant.now()): String {
        if (iso.isNullOrBlank()) return "—"
        val at = runCatching { Instant.parse(iso) }.getOrNull() ?: return "—"
        val seconds = ChronoUnit.SECONDS.between(at, now).coerceAtLeast(0)
        return when {
            seconds < 45 -> "刚刚"
            seconds < 3600 -> "${seconds / 60} 分钟前"
            seconds < 86400 -> "${seconds / 3600} 小时前"
            seconds < 86400 * 7 -> "${seconds / 86400} 天前"
            else -> shortDate.format(at.atZone(ZoneId.systemDefault()))
        }
    }

    fun absolute(iso: String?): String {
        if (iso.isNullOrBlank()) return "—"
        val at = runCatching { Instant.parse(iso) }.getOrNull() ?: return "—"
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
            .format(at.atZone(ZoneId.systemDefault()))
    }
}
