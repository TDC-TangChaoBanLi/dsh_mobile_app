/**
 * 文件作用：集中判断是否需要启动后台通知服务，避免界面与服务各自复制条件。
 */
package com.dshmobile.app.core.events

import com.dshmobile.app.core.model.AppSettings

object NotificationWatchPolicy {
    /**
     * 判断 App 退到后台时是否需要保持事件连接。
     *
     * @param settings 当前设置。
     * @param machineCount 已配对机器数量。
     * @param notificationsGranted 系统是否允许发布通知；Android 13 以下视为允许。
     * @return 需要启动后台通知服务时返回 true。
     */
    fun shouldStart(settings: AppSettings, machineCount: Int, notificationsGranted: Boolean): Boolean =
        settings.notificationsEnabled && machineCount > 0 && notificationsGranted
}
