/**
 * 文件作用：创建通知渠道并把 helper 事件转换为系统通知与深链 PendingIntent。
 */
package com.dshmobile.app.core.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dshmobile.app.MainActivity
import com.dshmobile.app.R
import com.dshmobile.app.core.events.NotificationPolicy
import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.model.DshEvent
import com.dshmobile.app.core.model.MachineConfig

interface EventNotifier {
    fun notifyEvent(machine: MachineConfig, event: DshEvent, settings: AppSettings)
}

class AndroidEventNotifier(private val context: Context) : EventNotifier {
    override fun notifyEvent(machine: MachineConfig, event: DshEvent, settings: AppSettings) {
        if (!NotificationPolicy.shouldNotify(event, settings)) return
        if (!canPostNotifications()) return

        val instanceName = event.instanceName?.takeIf { it.isNotBlank() } ?: machine.label
        val title: String
        val body: String
        val channel: String
        when (event.type) {
            "session.completed" -> {
                title = context.getString(R.string.notification_session_completed_title)
                body = context.getString(
                    R.string.notification_session_completed_body,
                    instanceName,
                    NotificationPolicy.shortSession(event.sessionId),
                )
                channel = CHANNEL_SESSIONS
            }
            "session.anomaly" -> {
                title = context.getString(R.string.notification_session_error_title)
                body = context.getString(
                    R.string.notification_session_error_body,
                    instanceName,
                    NotificationPolicy.anomalyText(event.reason),
                )
                channel = CHANNEL_SESSIONS
            }
            "session.waiting" -> {
                title = context.getString(
                    when (event.reason) {
                        "question" -> R.string.notification_session_waiting_question_title
                        "plan" -> R.string.notification_session_waiting_plan_title
                        "approval" -> R.string.notification_session_waiting_approval_title
                        else -> R.string.notification_session_waiting_title
                    },
                )
                body = context.getString(
                    R.string.notification_session_waiting_body,
                    instanceName,
                    NotificationPolicy.shortSession(event.sessionId),
                )
                channel = CHANNEL_SESSIONS
            }
            "instance.online" -> {
                title = context.getString(R.string.notification_instance_online_title)
                body = context.getString(R.string.notification_instance_body, machine.label, instanceName)
                channel = CHANNEL_INSTANCES
            }
            "instance.offline" -> {
                title = context.getString(R.string.notification_instance_offline_title)
                body = context.getString(R.string.notification_instance_body, machine.label, instanceName)
                channel = CHANNEL_INSTANCES
            }
            "security.auth_attack",
            "security.overload",
            "security.rate_limited",
            "security.scan",
            "security.secret_rotated",
            "security.password_changed" -> {
                title = context.getString(
                    when (event.type) {
                        "security.auth_attack" -> R.string.notification_security_auth_title
                        "security.overload" -> R.string.notification_security_overload_title
                        "security.rate_limited" -> R.string.notification_security_rate_title
                        "security.scan" -> R.string.notification_security_scan_title
                        "security.secret_rotated" -> R.string.notification_security_rotated_title
                        else -> R.string.notification_security_password_title
                    },
                )
                body = context.getString(
                    when (event.type) {
                        "security.auth_attack" -> R.string.notification_security_auth_body
                        "security.overload" -> R.string.notification_security_overload_body
                        "security.rate_limited" -> R.string.notification_security_rate_body
                        "security.scan" -> R.string.notification_security_scan_body
                        "security.secret_rotated" -> R.string.notification_security_rotated_body
                        else -> R.string.notification_security_password_body
                    },
                    machine.label,
                )
                channel = CHANNEL_SECURITY
            }
            else -> return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_MACHINE_ID, machine.id)
            putExtra(MainActivity.EXTRA_INSTANCE_ID, event.instanceId)
        }
        val pending = PendingIntent.getActivity(
            context,
            stableId("${machine.id}/${event.instanceId}"),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .setGroup(GROUP)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)

        val notificationId = stableId(event.id.ifBlank { "${machine.id}/${event.instanceId}/${event.at}" })
        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
        }
    }

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun stableId(value: String): Int {
        val hash = value.hashCode()
        return if (hash == Int.MIN_VALUE) 1 else kotlin.math.abs(hash).coerceAtLeast(1)
    }

    companion object {
        const val CHANNEL_SESSIONS = "dsh_sessions"
        const val CHANNEL_INSTANCES = "dsh_instances"
        const val CHANNEL_SECURITY = "dsh_security"
        private const val CHANNEL_WATCH = "dsh_watch"
        private const val GROUP = "dsh_mobile"
        private const val WATCH_REQUEST = 0x44534D57

        fun createChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val sessions = NotificationChannel(
                CHANNEL_SESSIONS,
                context.getString(R.string.notification_channel_sessions),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notification_channel_sessions_description)
            }
            val instances = NotificationChannel(
                CHANNEL_INSTANCES,
                context.getString(R.string.notification_channel_instances),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notification_channel_instances_description)
            }
            val security = NotificationChannel(
                CHANNEL_SECURITY,
                context.getString(R.string.notification_channel_security),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = context.getString(R.string.notification_channel_security_description)
            }
            val watch = NotificationChannel(
                CHANNEL_WATCH,
                context.getString(R.string.notification_channel_watch),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.notification_channel_watch_description)
                setShowBadge(false)
            }
            manager.createNotificationChannels(listOf(sessions, instances, security, watch))
        }

        /**
         * 生成后台通知服务的常驻通知。
         *
         * @param context 应用上下文。
         * @return 低优先级、不可清除的常驻通知。
         */
        fun watchNotification(context: Context): Notification {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pending = PendingIntent.getActivity(
                context,
                WATCH_REQUEST,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            return NotificationCompat.Builder(context, CHANNEL_WATCH)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.notification_watch_title))
                .setContentText(context.getString(R.string.notification_watch_text))
                .setContentIntent(pending)
                .setOngoing(true)
                .setShowWhen(false)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }

        fun cancelAll(context: Context) {
            NotificationManagerCompat.from(context).cancelAll()
        }
    }
}

/** 通知渠道与系统通知的集中入口。 */
object Notifications {
    fun createChannels(context: Context) = AndroidEventNotifier.createChannels(context)

    fun watchNotification(context: Context): Notification = AndroidEventNotifier.watchNotification(context)

    fun cancelAll(context: Context) = AndroidEventNotifier.cancelAll(context)
}
