/**
 * 文件作用：检测系统 VPN（Tailscale）是否处于活动状态，用于区分“未连 VPN”和“helper 不可达”。
 */
package com.dshmobile.app.core.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

object VpnStatus {
    fun isVpnActive(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    }

    fun openTailscale(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage("com.tailscale.ipn")
        if (intent != null) {
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
        return false
    }
}
