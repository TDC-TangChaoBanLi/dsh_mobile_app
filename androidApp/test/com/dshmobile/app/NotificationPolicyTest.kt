/**
 * 文件作用：校验通知过滤、异常原因文案与时间格式。
 */
package com.dshmobile.app

import com.dshmobile.app.core.events.NotificationPolicy
import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.model.DshEvent
import com.dshmobile.app.core.util.TimeFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class NotificationPolicyTest {
    private val event = DshEvent(id = "1", type = "session.completed")

    @Test
    fun masterSwitchWins() {
        assertFalse(NotificationPolicy.shouldNotify(event, AppSettings(notificationsEnabled = false)))
        assertTrue(NotificationPolicy.shouldNotify(event, AppSettings()))
    }

    @Test
    fun perTypeSwitches() {
        assertFalse(NotificationPolicy.shouldNotify(event, AppSettings(notifySessionCompleted = false)))
        assertFalse(
            NotificationPolicy.shouldNotify(
                DshEvent(id = "2", type = "session.anomaly"),
                AppSettings(notifySessionError = false),
            ),
        )
        assertFalse(
            NotificationPolicy.shouldNotify(
                DshEvent(id = "3", type = "instance.online"),
                AppSettings(notifyInstanceStatus = false),
            ),
        )
        assertTrue(
            NotificationPolicy.shouldNotify(
                DshEvent(id = "4", type = "instance.online"),
                AppSettings(notifyInstanceStatus = true),
            ),
        )
        // 离线是正常状态，即使打开上线提醒也不单独通知。
        assertFalse(
            NotificationPolicy.shouldNotify(
                DshEvent(id = "5", type = "instance.offline"),
                AppSettings(notifyInstanceStatus = true),
            ),
        )
    }

    @Test
    fun waitingNotificationsFollowTheirOwnSwitch() {
        val waiting = DshEvent(id = "w", type = "session.waiting", reason = "question")
        assertTrue(NotificationPolicy.shouldNotify(waiting, AppSettings()))
        assertFalse(NotificationPolicy.shouldNotify(waiting, AppSettings(notifySessionWaiting = false)))
        assertFalse(NotificationPolicy.shouldNotify(waiting, AppSettings(notificationsEnabled = false)))
    }

    @Test
    fun securityNotificationsFollowTheirOwnSwitch() {
        val security = DshEvent(id = "s1", type = "security.auth_attack")
        assertTrue(NotificationPolicy.shouldNotify(security, AppSettings()))
        assertFalse(NotificationPolicy.shouldNotify(security, AppSettings(notifySecurity = false)))
        assertFalse(NotificationPolicy.shouldNotify(security, AppSettings(notificationsEnabled = false)))
        assertTrue(
            NotificationPolicy.shouldNotify(
                DshEvent(id = "s2", type = "security.secret_rotated"),
                AppSettings(),
            ),
        )
    }

    @Test
    fun shortSessionAndAnomalyText() {
        assertEquals("12345678", NotificationPolicy.shortSession("1234567890"))
        assertEquals("abc", NotificationPolicy.shortSession("abc"))
        assertEquals("已取消", NotificationPolicy.anomalyText("aborted"))
        assertEquals("发生错误", NotificationPolicy.anomalyText("error"))
    }

    @Test
    fun relativeTime() {
        val now = Instant.parse("2026-12-01T10:00:00Z")
        assertEquals("刚刚", TimeFormat.relativeTime("2026-12-01T09:59:40Z", now))
        assertEquals("5 分钟前", TimeFormat.relativeTime("2026-12-01T09:55:00Z", now))
        assertEquals("2 小时前", TimeFormat.relativeTime("2026-12-01T08:00:00Z", now))
        assertEquals("—", TimeFormat.relativeTime(null, now))
    }
}
