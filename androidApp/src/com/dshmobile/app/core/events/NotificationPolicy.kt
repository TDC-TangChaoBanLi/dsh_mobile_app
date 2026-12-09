/**
 * 文件作用：根据设置过滤事件、计算通知文案所需的简短标识。
 */
package com.dshmobile.app.core.events

import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.model.DshEvent

object NotificationPolicy {
    fun shouldNotify(event: DshEvent, settings: AppSettings): Boolean {
        if (!settings.notificationsEnabled) return false
        return when (event.type) {
            "session.completed" -> settings.notifySessionCompleted
            "session.anomaly" -> settings.notifySessionError
            "session.waiting" -> settings.notifySessionWaiting
            // 离线是正常状态，只在实例上线时提醒，避免反复打扰。
            "instance.online" -> settings.notifyInstanceStatus
            "instance.offline" -> false
            "security.auth_attack",
            "security.overload",
            "security.rate_limited",
            "security.scan",
            "security.secret_rotated",
            "security.password_changed" -> settings.notifySecurity
            else -> false
        }
    }

    fun anomalyText(reason: String?): String = when (reason) {
        "aborted" -> "已取消"
        "max-tokens" -> "达到输出上限"
        "interrupted" -> "被中断"
        "error" -> "发生错误"
        else -> "异常结束"
    }

    fun shortSession(sessionId: String?): String {
        val value = sessionId.orEmpty()
        return if (value.length <= 8) value else value.take(8)
    }
}
