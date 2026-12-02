/**
 * 文件作用：查询电池优化状态，并引导用户允许本应用在后台运行。
 */
package com.dshmobile.app.core.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

object BatteryOptimization {
    /**
     * 判断系统是否已允许本应用忽略电池优化。
     *
     * @param context 应用上下文。
     * @return 已允许或无法读取电源服务时返回 true。
     */
    fun isIgnoring(context: Context): Boolean {
        val manager = context.getSystemService(PowerManager::class.java) ?: return true
        return manager.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * 弹出系统的“忽略电池优化”确认框。
     *
     * @param context 应用上下文。
     * @return 成功打开系统界面时返回 true。
     */
    fun requestIgnore(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    /**
     * 打开本应用的应用详情页，作为部分国产系统不支持上一种入口时的兜底。
     *
     * @param context 应用上下文。
     * @return 成功打开系统界面时返回 true。
     */
    fun openAppSettings(context: Context): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
