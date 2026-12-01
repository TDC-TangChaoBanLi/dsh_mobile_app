/**
 * 文件作用：校验 WebView 版本解析与最低版本判断。
 */
package com.dshmobile.app

import com.dshmobile.app.feature.instance.WebViewCompatibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewCompatibilityTest {
    @Test
    fun parsesChromeStyleVersion() {
        assertEquals(120, WebViewCompatibility.parseMajor("120.0.6099.230"))
        assertEquals(94, WebViewCompatibility.parseMajor("94.0.4606.80"))
    }

    @Test
    fun parsesLegacyVersion() {
        assertEquals(4, WebViewCompatibility.parseMajor("4.0.4-2"))
    }

    @Test
    fun rejectsUnparsableVersion() {
        assertNull(WebViewCompatibility.parseMajor(null))
        assertNull(WebViewCompatibility.parseMajor(""))
        assertNull(WebViewCompatibility.parseMajor("unknown"))
    }

    @Test
    fun parsesChromeMajorFromUserAgent() {
        assertEquals(
            120,
            WebViewCompatibility.parseChromeMajor(
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36",
            ),
        )
        assertNull(WebViewCompatibility.parseChromeMajor("Mozilla/5.0"))
    }

    @Test
    fun unknownVersionDoesNotBlockLoading() {
        val unknown = WebViewCompatibility.Info(null, null, null)
        assertTrue(unknown.supported)

        val supported = WebViewCompatibility.Info("com.google.android.webview", "94.0.4606.80", 94)
        assertTrue(supported.supported)

        val unsupported = WebViewCompatibility.Info("com.android.webview", "4.0.4-2", 4)
        assertFalse(unsupported.supported)

        val tooOld = WebViewCompatibility.Info("com.google.android.webview", "93.0.4577.82", 93)
        assertFalse(tooOld.supported)

        val missing = WebViewCompatibility.Info(null, null, null, available = false)
        assertFalse(missing.supported)
    }
}
