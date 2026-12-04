/**
 * 文件作用：校验配对链接解析与拒绝规则。
 */
package com.dshmobile.app

import com.dshmobile.app.core.pairing.PairingLinkCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingLinkCodecTest {
    private val secret = "a".repeat(43)

    @Test
    fun parsesHttpsWithDefaultPort() {
        val target = PairingLinkCodec.parse("https://host.tailnet.ts.net/p/$secret/")
        assertEquals("https://host.tailnet.ts.net", target.baseUrl)
        assertEquals("host.tailnet.ts.net", target.host)
        assertEquals(443, target.port)
        assertEquals(secret, target.secret)
        assertTrue(target.secure)
    }

    @Test
    fun parsesExplicitPortAndNoTrailingSlash() {
        val target = PairingLinkCodec.parse("https://host.ts.net:8443/p/$secret")
        assertEquals("https://host.ts.net:8443", target.baseUrl)
        assertEquals(8443, target.port)
    }

    @Test
    fun acceptsHttpForLocalDevelopment() {
        val target = PairingLinkCodec.parse("http://127.0.0.1:39765/p/$secret/")
        assertEquals("http://127.0.0.1:39765", target.baseUrl)
        assertFalse(target.secure)
    }

    @Test
    fun rejectsShortSecretAndExtraPath() {
        assertThrows(IllegalArgumentException::class.java) {
            PairingLinkCodec.parse("https://host.ts.net/p/short/")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingLinkCodec.parse("https://host.ts.net/p/$secret/extra")
        }
    }

    @Test
    fun rejectsQueryFragmentAndUserInfo() {
        assertThrows(IllegalArgumentException::class.java) {
            PairingLinkCodec.parse("https://host.ts.net/p/$secret/?x=1")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PairingLinkCodec.parse("https://user@host.ts.net/p/$secret/")
        }
    }

    @Test
    fun parsesSinglePortHelperPath() {
        val target = PairingLinkCodec.parse("https://host.ts.net/dsh/v1/p/${"a".repeat(43)}/")
        assertEquals("https://host.ts.net/dsh/v1/p", target.baseUrl)
        assertEquals("/dsh/v1/p", target.basePath)
        assertEquals("a".repeat(43), target.secret)
    }
}
