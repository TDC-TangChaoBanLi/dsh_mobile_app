/**
 * 文件作用：校验缺失字段会使用当前默认值。
 */
package com.dshmobile.app

import com.dshmobile.app.core.model.AppSettings
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun missingFieldsUseDefaults() {
        val settings = json.decodeFromString(
            AppSettings.serializer(),
            """{"notificationsEnabled":true,"refreshSeconds":60}""",
        )
        assertTrue(settings.notifySessionWaiting)
        assertTrue(settings.notifySecurity)
        assertEquals(2, settings.webViewCacheSize)
    }
}
