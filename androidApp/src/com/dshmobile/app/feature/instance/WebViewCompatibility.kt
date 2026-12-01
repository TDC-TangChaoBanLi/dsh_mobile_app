/**
 * 文件作用：读取系统 WebView 的提供方与版本，判断其能否运行 DSH Web 前端。
 */
package com.dshmobile.app.feature.instance

import android.content.Context
import android.webkit.WebSettings
import android.webkit.WebView

/**
 * WebView 兼容性判断。
 *
 * DSH 0.2.2 的 Web 前端产物使用了 `Object.hasOwn`（Chrome 93 起提供）、
 * `Array.prototype.at`（Chrome 92 起提供）和 class static block（Chrome 94 起提供）。
 * 低于这些版本的 WebView 可能在解析或执行启动脚本时失败，页面只剩空白。
 */
object WebViewCompatibility {
    /** DSH Web 前端要求的最低 WebView 主版本号。 */
    const val MINIMUM_MAJOR = 94

    /**
     * 当前 WebView 的信息。
     *
     * @property packageName 提供方包名，无法读取时为 null。
     * @property versionName 提供方版本名，无法读取时为 null。
     * @property major 解析出的主版本号，无法解析时为 null。
     * @property available 是否能找到可用的 WebView 提供方。
     */
    data class Info(
        val packageName: String?,
        val versionName: String?,
        val major: Int?,
        val available: Boolean = true,
    ) {
        /**
         * 当前版本是否满足 DSH 前端要求。版本未知但提供方可用时不阻止加载，
         * 由页面诊断和浏览器兜底处理。
         */
        val supported: Boolean
            get() = available && (major == null || major >= MINIMUM_MAJOR)

        /** 面向用户显示的版本说明。 */
        val label: String
            get() = versionName?.takeIf { it.isNotBlank() } ?: "未知版本"
    }

    /**
     * 读取当前 WebView 信息，必须在主线程调用。
     *
     * @param context 应用上下文，用于在包信息缺失时读取默认 User-Agent。
     * @return 当前 WebView 的包名、版本名与主版本号。
     */
    fun current(context: Context): Info {
        val packageInfo = runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
        val versionName = packageInfo?.versionName
        val userAgentMajor = runCatching {
            parseChromeMajor(WebSettings.getDefaultUserAgent(context))
        }.getOrNull()
        val major = parseMajor(versionName) ?: userAgentMajor
        // 包信息和 User-Agent 都读不到时，通常是 WebView 被停用或系统没有可用实现。
        val available = packageInfo != null || userAgentMajor != null
        return Info(packageInfo?.packageName, versionName, major, available)
    }

    /**
     * 从版本名中解析主版本号，例如 `120.0.6099.230` 解析为 120。
     *
     * @param versionName WebView 或 Chrome 的版本名。
     * @return 主版本号；无法解析时返回 null。
     */
    fun parseMajor(versionName: String?): Int? {
        val match = Regex("""^\s*(\d+)""").find(versionName ?: return null) ?: return null
        return match.groupValues[1].toIntOrNull()
    }

    /**
     * 从 User-Agent 的 `Chrome/<版本>` 片段解析主版本号。
     *
     * @param userAgent WebView 默认 User-Agent。
     * @return 主版本号；无法解析时返回 null。
     */
    fun parseChromeMajor(userAgent: String?): Int? {
        val match = Regex("""Chrome/(\d+)""").find(userAgent ?: return null) ?: return null
        return match.groupValues[1].toIntOrNull()
    }
}
