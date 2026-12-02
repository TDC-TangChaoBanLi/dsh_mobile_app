/**
 * 文件作用：让右侧边栏的终端支持单指上下滑动查看历史输出。
 */
package com.dshmobile.app.feature.instance

import android.webkit.WebView

/**
 * 终端触摸滚动。
 *
 * DSH 的终端由 xterm.js 渲染。xterm 用自定义滚动容器和滚轮事件滚动历史，
 * 桌面浏览器没有问题；Android WebView 里单指上下滑动不会自动变成滚轮事件，
 * 终端看起来完全不能滚动。
 *
 * 这里只在 `.xterm` 区域接管单指纵向滑动，把手指位移换算成滚轮事件派发给
 * xterm 自己的 `.xterm-scrollable-element`。不改变终端输入、点击聚焦和双指手势。
 */
object TerminalTouchScroll {
    /** 安装触摸监听；重复调用是安全的。 */
    private const val SCRIPT = """
(function () {
  if (window.__dshMobileTerminalTouch) return;
  window.__dshMobileTerminalTouch = true;

  var THRESHOLD = 6;
  var gesture = null;

  // 关闭终端区域的原生触摸平移，保证 touchmove 会持续送到脚本里；滚动由下面的
  // 滚轮事件驱动，和 xterm 自己的滚动容器保持一致。
  var style = document.createElement('style');
  style.textContent = '[data-sidebar-terminal] .xterm, [data-sidebar-terminal] .xterm * { touch-action: none !important; }';
  (document.head || document.documentElement).appendChild(style);

  function terminalOf(target) {
    if (!target || typeof target.closest !== 'function') return null;
    return target.closest('.xterm');
  }

  function scrollTarget(terminal) {
    return terminal.querySelector('.xterm-scrollable-element')
      || terminal.querySelector('.xterm-viewport')
      || terminal;
  }

  function reset() {
    gesture = null;
  }

  document.addEventListener('touchstart', function (event) {
    if (event.touches.length !== 1) {
      reset();
      return;
    }
    var terminal = terminalOf(event.target);
    if (!terminal) {
      reset();
      return;
    }
    var touch = event.touches[0];
    gesture = {
      terminal: terminal,
      startX: touch.clientX,
      startY: touch.clientY,
      lastY: touch.clientY,
      active: false
    };
  }, { capture: true, passive: true });

  document.addEventListener('touchmove', function (event) {
    if (!gesture || event.touches.length !== 1) return;
    if (!gesture.terminal.isConnected) {
      reset();
      return;
    }
    var touch = event.touches[0];
    var totalY = touch.clientY - gesture.startY;
    var totalX = touch.clientX - gesture.startX;
    if (!gesture.active) {
      // 纵向位移足够大才接管，避免点击、长按和横向手势被误判。
      if (Math.abs(totalY) < THRESHOLD || Math.abs(totalX) > Math.abs(totalY)) return;
      gesture.active = true;
      gesture.lastY = touch.clientY;
    }
    event.preventDefault();
    var delta = touch.clientY - gesture.lastY;
    gesture.lastY = touch.clientY;
    if (Math.abs(delta) < 0.5) return;
    scrollTarget(gesture.terminal).dispatchEvent(new WheelEvent('wheel', {
      bubbles: true,
      cancelable: true,
      // 手指向下滑看更早的历史。Android WebView 会对合成的 wheel 事件再做一次
      // 方向处理，这里直接使用手指位移方向，避免真机上上下滚动反向。
      deltaY: delta,
      deltaMode: 0,
      clientX: touch.clientX,
      clientY: touch.clientY
    }));
  }, { capture: true, passive: false });

  document.addEventListener('touchend', function (event) {
    if (event.touches.length < 2) reset();
  }, { capture: true, passive: true });

  document.addEventListener('touchcancel', reset, { capture: true, passive: true });
})()
"""

    /**
     * 对指定 WebView 安装终端触摸滚动。
     *
     * @param view 已经加载 DSH 页面的 WebView。
     */
    fun apply(view: WebView) {
        view.evaluateJavascript(SCRIPT, null)
    }
}
