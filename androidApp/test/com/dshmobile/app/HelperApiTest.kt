/**
 * 文件作用：用 MockWebServer 校验 helper API 的请求、JSON 解析与错误分类。
 */
package com.dshmobile.app

import com.dshmobile.app.core.model.MachineConfig
import com.dshmobile.app.core.net.HelperApi
import com.dshmobile.app.core.net.HelperErrorKind
import com.dshmobile.app.core.net.HelperException
import com.dshmobile.app.core.net.HttpHelperApi
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class HelperApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: HelperApi

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val client = OkHttpClient.Builder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
        api = HttpHelperApi(client, Json { ignoreUnknownKeys = true })
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun machine(): MachineConfig = MachineConfig(
        id = "machine-1",
        label = "test",
        baseUrl = server.url("/").toString().trimEnd('/'),
        secret = "secret-token",
    )

    @Test
    fun readsStatusAndSendsBearerToken() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {"v":1,"serverTime":"2026-12-01T10:00:00Z",
                 "machine":{"id":"machine-1","label":"demo","tailnetHost":"host.ts.net"},
                 "instances":[{"id":"abc","name":"web","online":true,"activeSessions":2,
                   "liveSessions":3,"accessUrl":"https://host.ts.net:8443/?token=x",
                   "permanentUrl":"https://host.ts.net/dsh/p/secret/i/abc"}]}
                """.trimIndent(),
            ),
        )
        val status = api.status(machine())
        assertEquals("machine-1", status.machine.id)
        assertEquals(1, status.instances.size)
        assertEquals(true, status.instances[0].online)
        assertEquals(2, status.instances[0].activeSessions)
        val request = server.takeRequest()
        assertEquals("/v1/status", request.path)
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
    }

    @Test
    fun mapsUnauthorized() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        try {
            api.status(machine())
            throw AssertionError("expected unauthorized")
        } catch (error: HelperException) {
            assertEquals(HelperErrorKind.UNAUTHORIZED, error.kind)
            assertTrue(error.message!!.contains("重新扫码"))
        }
    }

    @Test
    fun readsTokenEndpoint() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"v":1,"url":"https://host.ts.net:8443/?token=fresh"}""",
            ),
        )
        assertEquals("https://host.ts.net:8443/?token=fresh", api.token(machine(), "abc"))
        val request = server.takeRequest()
        assertEquals("/v1/instances/abc/token", request.path)
        assertEquals("Bearer secret-token", request.getHeader("Authorization"))
    }

    @Test
    fun readsEventsWithSinceQuery() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"v":1,"events":[{"id":"e1","at":"2026-12-01T10:00:00Z","type":"session.completed"}]}""",
            ),
        )
        val events = api.events(machine(), "2026-12-01T09:00:00Z")
        assertEquals(1, events.events.size)
        val request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/v1/events"))
        assertTrue(request.path!!.contains("since="))
    }
}
