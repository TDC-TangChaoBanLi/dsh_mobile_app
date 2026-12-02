/**
 * 文件作用：缓存离开实例页后仍保留的 WebView，限制后台页面数量并负责销毁多余页面。
 */
package com.dshmobile.app.feature.instance

import android.webkit.CookieManager
import android.webkit.WebView
import com.dshmobile.app.core.util.LruCache

/**
 * 一个仍在内存中的实例页面。
 *
 * @property key 机器标识/实例标识。
 * @property webView 已经加载过页面的 WebView。
 * @property downloadBridge 与该页面绑定的下载桥；复用页面时必须继续使用同一个桥，页面脚本里的令牌才有效。
 */
class WebViewSession(
    val key: String,
    val webView: WebView,
    val downloadBridge: BlobDownloadBridge,
) {
    /** 当前页面地址，用于浏览器兜底和恢复界面。 */
    var url: String = ""

    /** 离开时页面是否已经对用户可见。 */
    var pageVisible: Boolean = false

    /** 防止重复销毁同一个 WebView。 */
    internal var destroyed: Boolean = false
}

class WebViewCache {
    private val store = LruCache<String, WebViewSession>(0) { destroy(it) }

    @Volatile
    private var closed = false

    /** 取出页面并从缓存移除；页面处于前台时不会被容量调整误删。 */
    @Synchronized
    fun take(key: String): WebViewSession? = store.remove(key)

    /** 只查看是否存在，不改变归属。 */
    @Synchronized
    fun peek(key: String): WebViewSession? = store.get(key)

    /**
     * 把离开实例页的页面放回缓存。
     *
     * @param session 要保留的页面。
     * @param limit 当前设置的保留数量；为 0 或缓存已关闭时直接销毁。
     */
    @Synchronized
    fun put(session: WebViewSession, limit: Int) {
        if (closed || limit <= 0 || session.destroyed) {
            destroy(session)
            return
        }
        store.resize(limit)
        store.put(session.key, session)
    }

    /** 移除并销毁指定页面，用于页面已经报错、不应再复用的情况。 */
    @Synchronized
    fun remove(key: String) {
        store.remove(key)?.let(::destroy)
    }

    /** 调整保留数量，立即销毁超出的页面。 */
    @Synchronized
    fun resize(limit: Int) {
        store.resize(if (closed) 0 else limit)
    }

    /** 清空缓存但保持可用，用于清除本机数据。 */
    @Synchronized
    fun clear() {
        store.clear()
    }

    /** 关闭缓存并销毁全部页面，用于 Activity 销毁。 */
    @Synchronized
    fun close() {
        closed = true
        store.clear()
    }

    /** 移除不属于现存机器的页面。 */
    @Synchronized
    fun retainMachines(machineIds: Set<String>) {
        store.removeWhere { key -> machineIds.none { key.startsWith("$it/") } }
    }

    /** 销毁一个页面及其下载临时状态。 */
    @Synchronized
    fun destroy(session: WebViewSession) {
        if (session.destroyed) return
        session.destroyed = true
        CookieManager.getInstance().flush()
        runCatching {
            session.webView.removeJavascriptInterface(BlobDownloadBridge.INTERFACE_NAME)
            session.downloadBridge.closeAll()
            session.webView.stopLoading()
            session.webView.destroy()
        }
    }
}
