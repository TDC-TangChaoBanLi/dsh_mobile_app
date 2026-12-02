/**
 * 文件作用：把双指缩放手势转发给 DSH 文档预览自带的缩放控件，而不是缩放整个页面。
 */
package com.dshmobile.app.feature.instance

import android.webkit.WebView

/**
 * 文档预览的双指缩放。
 *
 * DSH 的图片、PDF 等预览支持以 Ctrl + 滚轮调整文档比例，并在底部提供缩放控件；
 * 但它没有实现触摸屏上的双指缩放。App 关闭了 WebView 的页面缩放，所以双指手势
 * 原本不会产生任何效果。
 *
 * 这里只在 `[data-document-zoom-scrollport]` 内接管双指手势，把两指距离的变化
 * 换算成 Ctrl + 滚轮的 `deltaY`，派发给 DSH 已经监听的滚动容器。这样页面本身
 * 仍然不能缩放，而图片和文档会更新自己的比例和底部控件。
 */
object DocumentPinchZoom {
    /** 安装手势监听；重复调用是安全的。 */
    private const val SCRIPT = """
(function () {
  if (window.__dshMobileDocumentPinch) return;
  window.__dshMobileDocumentPinch = true;

  var gesture = null;

  function distance(touches) {
    var dx = touches[0].clientX - touches[1].clientX;
    var dy = touches[0].clientY - touches[1].clientY;
    return Math.sqrt(dx * dx + dy * dy);
  }

  function midpoint(touches) {
    return {
      x: (touches[0].clientX + touches[1].clientX) / 2,
      y: (touches[0].clientY + touches[1].clientY) / 2
    };
  }

  function scrollportOf(target) {
    if (!target || typeof target.closest !== 'function') return null;
    return target.closest('[data-document-zoom-scrollport]');
  }

  function reset() {
    gesture = null;
  }

  document.addEventListener('touchstart', function (event) {
    if (event.touches.length !== 2) {
      reset();
      return;
    }
    var scrollport = scrollportOf(event.target);
    if (!scrollport) {
      reset();
      return;
    }
    gesture = { scrollport: scrollport, distance: distance(event.touches) };
  }, { capture: true, passive: true });

  document.addEventListener('touchmove', function (event) {
    if (!gesture || event.touches.length !== 2) return;
    if (!gesture.scrollport.isConnected) {
      reset();
      return;
    }
    var current = distance(event.touches);
    if (current <= 0 || gesture.distance <= 0) {
      gesture.distance = current;
      return;
    }
    var ratio = current / gesture.distance;
    if (ratio > 0.995 && ratio < 1.005) return;
    gesture.distance = current;
    // 阻止页面滚动和 WebView 自身的缩放，只把增量交给 DSH 的文档缩放。
    event.preventDefault();
    var delta = -100 * Math.log(ratio);
    delta = Math.max(-40, Math.min(40, delta));
    if (Math.abs(delta) < 0.5) return;
    var point = midpoint(event.touches);
    gesture.scrollport.dispatchEvent(new WheelEvent('wheel', {
      bubbles: true,
      cancelable: true,
      ctrlKey: true,
      deltaY: delta,
      deltaMode: 0,
      clientX: point.x,
      clientY: point.y
    }));
  }, { capture: true, passive: false });

  document.addEventListener('touchend', function (event) {
    if (event.touches.length < 2) reset();
  }, { capture: true, passive: true });

  document.addEventListener('touchcancel', reset, { capture: true, passive: true });
})()
"""

    /**
     * 对指定 WebView 安装文档预览双指缩放。
     *
     * @param view 已经加载 DSH 页面的 WebView。
     */
    fun apply(view: WebView) {
        view.evaluateJavascript(SCRIPT, null)
    }
}
