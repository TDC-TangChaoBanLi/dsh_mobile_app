/**
 * 文件作用：App 退到后台时用低优先级前台服务保持事件流长连接，避免进程被冻结导致通知延迟。
 */
package com.dshmobile.app.core.work

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dshmobile.app.DshApplication
import com.dshmobile.app.core.notify.Notifications

class NotificationWatchService : Service() {
    private val container get() = (application as DshApplication).container

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
        val started = runCatching {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                Notifications.watchNotification(this),
                foregroundServiceType(),
            )
        }
        if (started.isSuccess) {
            container.onWatchStarted()
        } else {
            val message = started.exceptionOrNull()?.message ?: "无法启动后台通知服务"
            container.onWatchStartFailed(message)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        container.onWatchStopped()
        super.onDestroy()
    }

    /**
     * Android 14 起前台服务必须声明并传入类型；specialUse 表示“保持自建服务连接以发送通知”。
     * 低版本传 0，避免使用系统不认识的类型位。
     */
    private fun foregroundServiceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

    companion object {
        private const val NOTIFICATION_ID = 0x44534D57

        /**
         * 启动后台通知服务。
         *
         * @param context 应用上下文。
         * @return 启动成功时返回 null；失败时返回可展示给用户的原因。
         */
        fun start(context: Context): String? = try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, NotificationWatchService::class.java),
            )
            null
        } catch (error: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                error is android.app.ForegroundServiceStartNotAllowedException
            ) {
                "系统不允许在后台启动通知服务"
            } else {
                error.message ?: "无法启动后台通知服务"
            }
        }
    }
}
