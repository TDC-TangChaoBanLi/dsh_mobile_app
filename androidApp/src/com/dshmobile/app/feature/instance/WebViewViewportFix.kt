/**
 * 文件作用：修正部分 WebView 将 html/body/#root 的 100% 或 100vh 计算为 0 的问题。
 */
package com.dshmobile.app.feature.instance

import android.webkit.WebView

/**
 * 视口高度修正。
 *
 * 部分 Android WebView（已在 Honor Android 16 + WebView 158 上观察到）会把
 * `html, body, #root { height: 100% }` 计算成 0，而 `window.innerHeight` 仍然
 * 是正常值。结果是 DSH 页面 DOM 已加载、可访问性树也有内容，但整个页面高度为 0，
 * 屏幕只剩背景色。
 *
 * 修正方式是在页面加载后和窗口尺寸变化时，把 html、body 和 #root 的高度写成
 * 当前 `window.innerHeight` 对应的像素值。对正常 WebView，这与 100% 等价；
 * 对存在该问题的 WebView，可以恢复页面布局。
 */
object WebViewViewportFix {
    /** 注入的脚本：设置像素高度，并监听 resize / orientationchange / visualViewport。 */
    private const val SCRIPT = """
(function () {
  function fix() {
    var height = Math.round(window.innerHeight || 0);
    if (height <= 0) return;
    var root = document.getElementById('root');
    var px = height + 'px';
    var targets = [document.documentElement, document.body, root];
    for (var i = 0; i < targets.length; i += 1) {
      var element = targets[i];
      if (element && element.style.height !== px) element.style.height = px;
    }
  }
  if (!window.__dshMobileViewportFix) {
    window.__dshMobileViewportFix = fix;
    window.addEventListener('resize', fix);
    window.addEventListener('orientationchange', fix);
    if (window.visualViewport) window.visualViewport.addEventListener('resize', fix);
  }
  fix();
})()
"""

    /**
     * 对指定 WebView 应用高度修正。重复调用是安全的。
     *
     * @param view 已经加载 DSH 页面的 WebView。
     */
    fun apply(view: WebView) {
        view.evaluateJavascript(SCRIPT, null)
    }
}
