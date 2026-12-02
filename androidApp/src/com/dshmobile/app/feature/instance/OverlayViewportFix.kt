/**
 * 文件作用：修正部分 WebView 中整屏对话框容器为 0 尺寸导致设置等页面“点了没反应”的问题。
 */
package com.dshmobile.app.feature.instance

import android.webkit.WebView

/**
 * 整屏对话框尺寸兼容。
 *
 * 设置页和通用 Modal 都通过 React Portal 挂到 `body`，在窄视口下用
 * `position: absolute; inset: 0; height: 100%` 铺满屏幕。若 WebView 把布局视口
 * 计算成 0，这些容器会得到 0×0 的矩形：点击仍然生效，但遮罩和面板都不可见，
 * 看起来就是“设置打不开、点击没反应”。
 *
 * 这里只处理 `body` 下包含 `role="dialog"` 的整屏容器。正常 WebView 中容器
 * 尺寸已经接近视口，不修改；只有检测到容器宽或高为 0 时，才用
 * `window.innerWidth` / `window.innerHeight` 的像素值把它固定到视口。
 */
object OverlayViewportFix {
    /** 安装监听；重复调用是安全的。 */
    private const val SCRIPT = """
(function () {
  if (window.__dshMobileOverlayFix) return;
  window.__dshMobileOverlayFix = true;

  var fixed = [];

  function isDialogHost(element) {
    if (!element || element.nodeType !== 1 || element.id === 'root') return false;
    if (element.matches && element.matches('[role="dialog"][aria-modal="true"]')) return true;
    if (element.querySelector && element.querySelector('[role="dialog"][aria-modal="true"]')) return true;
    return !!(element.querySelector && element.querySelector('[data-shortcut-modal="settings"]'));
  }

  function apply(element, width, height) {
    element.__dshMobileOverlayFixed = true;
    element.style.setProperty('position', 'fixed', 'important');
    element.style.setProperty('inset', '0', 'important');
    element.style.setProperty('width', width + 'px', 'important');
    element.style.setProperty('height', height + 'px', 'important');
    element.style.setProperty('max-width', 'none', 'important');
    element.style.setProperty('max-height', 'none', 'important');
    element.style.setProperty('margin', '0', 'important');
    if (fixed.indexOf(element) < 0) fixed.push(element);
  }

  function update(element) {
    if (!element || !element.isConnected || !isDialogHost(element)) return;
    var style = getComputedStyle(element);
    if (style.display === 'none' || style.visibility === 'hidden' || Number(style.opacity) === 0) return;
    // 整屏对话框应当盖住应用框架；正常 WebView 里也只是把层级提到最前。
    if (style.position === 'fixed' || style.position === 'absolute') {
      }
    var width = Math.round(window.innerWidth || 0);
    var height = Math.round(window.innerHeight || 0);
    if (width <= 0 || height <= 0) return;
    if (element.__dshMobileOverlayFixed) {
      apply(element, width, height);
      return;
    }
    var rect = element.getBoundingClientRect();
    // 正常 WebView 的整屏容器已经铺满视口；只有宽或高接近 0 才说明布局视口异常。
    if (rect.width >= 2 && rect.height >= 2) return;
    apply(element, width, height);
  }

  function scan() {
    var children = document.body ? document.body.children : [];
    for (var i = 0; i < children.length; i += 1) update(children[i]);
    for (var j = fixed.length - 1; j >= 0; j -= 1) {
      if (fixed[j].isConnected) update(fixed[j]);
      else fixed.splice(j, 1);
    }
  }

  var scheduled = false;
  function schedule() {
    if (scheduled) return;
    scheduled = true;
    requestAnimationFrame(function () {
      scheduled = false;
      scan();
    });
  }

  window.addEventListener('resize', schedule);
  window.addEventListener('orientationchange', schedule);
  var observer = new MutationObserver(function () {
    schedule();
    // 对话框可能先以透明状态挂载，稍后再检查一次。
    setTimeout(schedule, 300);
  });
  if (document.body) observer.observe(document.body, { childList: true });
  else document.addEventListener('DOMContentLoaded', function () {
    observer.observe(document.body, { childList: true });
    schedule();
  });
  schedule();
})()
"""

    /**
     * 对指定 WebView 安装整屏对话框尺寸修正。
     *
     * @param view 已经加载 DSH 页面的 WebView。
     */
    fun apply(view: WebView) {
        view.evaluateJavascript(SCRIPT, null)
    }
}
