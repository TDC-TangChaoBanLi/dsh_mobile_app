/**
 * 文件作用：修正部分 WebView 把百分比高度、100vh/100dvh 和视口宽度计算成 0 的问题。
 */
package com.dshmobile.app.feature.instance

import android.webkit.WebView
import org.json.JSONTokener

/**
 * 视口与视口单位修正。
 *
 * 部分 Android WebView（已在 Honor Android 16 + WebView 158 上观察到）会把
 * `html, body, #root { height: 100% }` 计算成 0，同时 `window.innerHeight`
 * 仍然正常。页面主框架可以用像素高度恢复，但 DSH 的下拉菜单和对话框大量使用
 * `100dvh`、`100vh` 来限制自身高度：这些单位一旦是 0，菜单就只剩内边距，
 * 对话框也只剩遮罩。
 *
 * 这里做三件事：
 *
 * 1. 用 `window.innerHeight` / `window.innerWidth` 的像素值计算
 *    `html`、`body`、`#root` 的高度，恢复主框架；
 * 2. 把样式表里所有 `vh`、`dvh`、`svh`、`lvh` 和 `vw`、`dvw`、`svw`、`lvw`
 *    替换成读取 `--dsh-mobile-vh` / `--dsh-mobile-vw` 的表达式，并在窗口
 *    尺寸变化时只更新这两个变量；
 * 3. 对后加载的样式表做同样的处理，保证懒加载插件里的弹层也能修正。
 *
 * 替换只发生在同一来源的样式表上；跨域样式表读不到规则时直接跳过。
 */
object WebViewViewportFix {
    /** 在页面里安装修正逻辑；重复调用是安全的。 */
    private const val SCRIPT = """
(function () {
  var HEIGHT_VAR = '--dsh-mobile-vh';
  var WIDTH_VAR = '--dsh-mobile-vw';
  var root = document.documentElement;
  var UNIT = /(\d+(?:\.\d+)?)(dvh|svh|lvh|vh|dvw|svw|lvw|vw)(?![a-z])/g;
  var HEIGHT_UNITS = { dvh: true, svh: true, lvh: true, vh: true };

  function viewportHeight() {
    return Math.round(window.innerHeight || 0);
  }

  function viewportWidth() {
    return Math.round(window.innerWidth || 0);
  }

  function updateVariables() {
    var height = viewportHeight();
    var width = viewportWidth();
    if (height > 0) root.style.setProperty(HEIGHT_VAR, height + 'px');
    if (width > 0) root.style.setProperty(WIDTH_VAR, width + 'px');
    return height;
  }

  function fixFrameHeight() {
    var height = viewportHeight();
    if (height <= 0) return;
    var px = height + 'px';
    var targets = [document.documentElement, document.body, document.getElementById('root')];
    for (var i = 0; i < targets.length; i += 1) {
      var element = targets[i];
      if (element && element.style.height !== px) element.style.height = px;
    }
  }

  function rewriteValue(value) {
    if (value.indexOf('vh') < 0 && value.indexOf('vw') < 0) return value;
    return value.replace(UNIT, function (match, amount, unit) {
      var variable = HEIGHT_UNITS[unit] ? HEIGHT_VAR : WIDTH_VAR;
      if (amount === '100') return 'var(' + variable + ')';
      return 'calc(var(' + variable + ') * ' + amount + ' / 100)';
    });
  }

  function rewriteRules(rules) {
    for (var i = 0; i < rules.length; i += 1) {
      var rule = rules[i];
      if (rule.style) {
        for (var j = 0; j < rule.style.length; j += 1) {
          var property = rule.style[j];
          var value = rule.style.getPropertyValue(property);
          var next = rewriteValue(value);
          if (next !== value) {
            rule.style.setProperty(property, next, rule.style.getPropertyPriority(property));
          }
        }
      }
      if (rule.cssRules) rewriteRules(rule.cssRules);
      if (rule.styleSheet) {
        try {
          rewriteRules(rule.styleSheet.cssRules);
        } catch (error) {
          // 跨域样式表不可读，保持原样。
        }
      }
    }
  }

  function rewriteStyles() {
    var sheets = document.styleSheets;
    for (var i = 0; i < sheets.length; i += 1) {
      try {
        rewriteRules(sheets[i].cssRules);
      } catch (error) {
        // 跨域样式表不可读，保持原样。
      }
    }
  }

  function update() {
    updateVariables();
    fixFrameHeight();
    rewriteStyles();
  }

  if (!window.__dshMobileViewportFix) {
    window.__dshMobileViewportFix = update;
    window.addEventListener('resize', update);
    window.addEventListener('orientationchange', update);
    if (window.visualViewport) window.visualViewport.addEventListener('resize', function () {
      updateVariables();
      fixFrameHeight();
    });

    var scheduled = 0;
    var schedule = function () {
      if (scheduled) return;
      scheduled = requestAnimationFrame(function () {
        scheduled = 0;
        update();
      });
    };
    var observer = new MutationObserver(function (records) {
      for (var i = 0; i < records.length; i += 1) {
        var added = records[i].addedNodes;
        for (var j = 0; j < added.length; j += 1) {
          var node = added[j];
          if (!node || node.nodeType !== 1) continue;
          if (node.tagName === 'STYLE') {
            schedule();
            return;
          }
          if (node.tagName === 'LINK' && node.rel === 'stylesheet') {
            node.addEventListener('load', schedule, { once: true });
            schedule();
            return;
          }
        }
      }
    });
    observer.observe(document.head || document.documentElement, { childList: true, subtree: true });
  }

  update();
})()
"""

    /**
     * 在页面里放一个真实锚点和面板，检查 CSS 锚点定位是否按预期工作。
     *
     * 只看 `CSS.supports` 会误判：有些 WebView 声称支持属性，但锚点位置仍然
     * 按静态位置计算。探针面板期望出现在 (100, 120)；位置不符就说明不可用。
     */
    private const val PROBE_SCRIPT = """
(function () {
  var result = { anchorSupported: true, userAgent: navigator.userAgent || '' };
  var root = document.getElementById('root');
  if (!root || root.childElementCount === 0) return result;
  result.anchorSupported = false;
  try {
    var anchor = document.createElement('div');
    anchor.style.cssText = 'position:fixed;left:100px;top:100px;width:50px;height:20px;' +
      'anchor-name:--dsh-mobile-probe;visibility:hidden;pointer-events:none';
    var panel = document.createElement('div');
    panel.style.cssText = 'position:fixed;position-anchor:--dsh-mobile-probe;' +
      'top:anchor(bottom);left:anchor(left);width:10px;height:10px;' +
      'visibility:hidden;pointer-events:none';
    document.body.appendChild(anchor);
    document.body.appendChild(panel);
    var rect = panel.getBoundingClientRect();
    result.anchorSupported = Math.abs(rect.top - 120) < 2 && Math.abs(rect.left - 100) < 2;
    anchor.remove();
    panel.remove();
  } catch (error) {
    result.anchorSupported = false;
  }
  return result;
})()
"""

    /**
     * 探针结果。
     *
     * @property anchorSupported CSS 锚点定位是否真的可用。
     * @property userAgent 当前 WebView 的 User-Agent，用于诊断。
     */
    data class State(val anchorSupported: Boolean, val userAgent: String)

    /**
     * 对指定 WebView 应用视口修正。重复调用是安全的。
     *
     * @param view 已经加载 DSH 页面的 WebView。
     */
    fun apply(view: WebView) {
        view.evaluateJavascript(SCRIPT, null)
    }

    /**
     * 检查 CSS 锚点定位是否可用，并把结果交给回调。
     *
     * @param view 已经加载 DSH 页面的 WebView。
     * @param onResult 读取到结果时调用；脚本返回空或解析失败时不调用。
     */
    fun probe(view: WebView, onResult: (State) -> Unit) {
        view.evaluateJavascript(PROBE_SCRIPT) { raw ->
            val value = runCatching { JSONTokener(raw ?: "").nextValue() }.getOrNull()
            val json = value as? org.json.JSONObject ?: return@evaluateJavascript
            onResult(
                State(
                    anchorSupported = json.optBoolean("anchorSupported", false),
                    userAgent = json.optString("userAgent"),
                ),
            )
        }
    }
}
