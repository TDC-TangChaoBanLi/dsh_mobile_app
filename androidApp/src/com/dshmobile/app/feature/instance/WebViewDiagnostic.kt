/**
 * 文件作用：定义 WebView 页面异常的诊断信息，供实例页展示与复制。
 */
package com.dshmobile.app.feature.instance

/**
 * 一次 WebView 页面异常的诊断信息。
 *
 * @property title 简短原因，用于页面标题。
 * @property detail 供用户阅读或复制的详细信息。
 */
data class WebViewDiagnostic(
    val title: String,
    val detail: String,
)
