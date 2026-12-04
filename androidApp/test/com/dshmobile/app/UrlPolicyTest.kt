/**
 * 文件作用：校验 URL 拼接与 WebView 同主机判定。
 */
package com.dshmobile.app

import com.dshmobile.app.core.net.UrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {
    @Test
    fun joinsPaths() {
        assertEquals("https://host:8443/v1/status", UrlPolicy.join("https://host:8443/", "v1/status"))
        assertEquals("https://host/v1/status", UrlPolicy.join("https://host", "/v1/status"))
    }

    @Test
    fun sameHostStaysInWebViewAcrossPorts() {
        assertTrue(UrlPolicy.sameInstance("https://host.ts.net:8443/?token=x", "https://host.ts.net:443/p/secret/"))
    }

    @Test
    fun differentHostOpensExternally() {
        assertFalse(UrlPolicy.sameInstance("https://example.com", "https://host.ts.net"))
    }

    @Test
    fun allowsExplicitCrossHostInstanceOrigin() {
        assertTrue(
            UrlPolicy.sameInstance(
                "https://dsh.example.com/dsh/v1/?token=x",
                "https://helper.example.com/dsh/v1/p",
                setOf("https://dsh.example.com"),
            ),
        )
        assertFalse(
            UrlPolicy.sameInstance(
                "https://evil.example.com",
                "https://helper.example.com/dsh/v1/p",
                setOf("https://dsh.example.com"),
            ),
        )
    }
}
