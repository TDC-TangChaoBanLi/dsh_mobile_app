/**
 * 文件作用：校验后台通知服务的启动条件。
 */
package com.dshmobile.app

import com.dshmobile.app.core.events.NotificationWatchPolicy
import com.dshmobile.app.core.model.AppSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationWatchPolicyTest {
    @Test
    fun needsNotificationsEnabled() {
        assertFalse(NotificationWatchPolicy.shouldStart(AppSettings(notificationsEnabled = false), 1, true))
        assertTrue(NotificationWatchPolicy.shouldStart(AppSettings(), 1, true))
    }

    @Test
    fun needsAtLeastOneMachine() {
        assertFalse(NotificationWatchPolicy.shouldStart(AppSettings(), 0, true))
        assertTrue(NotificationWatchPolicy.shouldStart(AppSettings(), 2, true))
    }

    @Test
    fun needsNotificationPermission() {
        assertFalse(NotificationWatchPolicy.shouldStart(AppSettings(), 1, false))
        assertTrue(NotificationWatchPolicy.shouldStart(AppSettings(), 1, true))
    }
}
