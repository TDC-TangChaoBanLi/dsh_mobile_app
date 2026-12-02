/**
 * 文件作用：手写依赖容器，集中创建加密存储、网络、仓库、事件流、通知与后台通知服务。
 */
package com.dshmobile.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebStorage
import androidx.core.content.ContextCompat
import com.dshmobile.app.core.events.NotificationWatchPolicy
import com.dshmobile.app.core.model.DeepLink
import com.dshmobile.app.core.net.EventStream
import com.dshmobile.app.core.net.HelperApi
import com.dshmobile.app.core.net.HttpHelperApi
import com.dshmobile.app.core.notify.AndroidEventNotifier
import com.dshmobile.app.core.notify.Notifications
import com.dshmobile.app.core.security.SecureStore
import com.dshmobile.app.core.work.NotificationWatchService
import com.dshmobile.app.core.work.PollScheduler
import com.dshmobile.app.data.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(private val context: Context) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    val api: HelperApi = HttpHelperApi(client, json)
    private val secureStore = SecureStore(context, json)
    private val notifier = AndroidEventNotifier(context)
    val repository = AppRepository(secureStore, api, notifier, appScope)
    private val stream = EventStream(appScope, repository, api)
    private val _watchError = MutableStateFlow<String?>(null)
    val watchError: StateFlow<String?> = _watchError.asStateFlow()
    val deepLinks = MutableSharedFlow<DeepLink>(replay = 1, extraBufferCapacity = 8)
    val pendingPairLink = MutableStateFlow<String?>(null)
    @Volatile private var foreground = false
    @Volatile private var watchActive = false

    fun start() {
        Notifications.createChannels(context)
        appScope.launch {
            repository.state
                .map { state ->
                    StreamKey(
                        machines = state.stored.machines.map {
                            MachineKey(it.id, it.baseUrl, it.secret.hashCode())
                        },
                        notificationsEnabled = state.stored.settings.notificationsEnabled,
                    )
                }
                .distinctUntilChanged()
                .collect { key ->
                    if (repository.state.value.stored.machines.isEmpty()) {
                        PollScheduler.cancel(context)
                    } else {
                        // 通知关闭时仍保留兜底轮询，让事件游标继续前进，
                        // 重新打开通知后不会补发关闭期间积压的旧提醒。
                        PollScheduler.schedule(context)
                    }
                    if (!key.notificationsEnabled) stopBackgroundWatch()
                    syncStream()
                }
        }
    }

    /**
     * 回到前台：停止后台常驻服务，刷新设备状态。
     *
     * 事件流在前台或后台服务运行期间保持；后台服务只负责防止进程被冻结。
     */
    fun onForeground() {
        foreground = true
        syncStream()
        stopBackgroundWatch()
        appScope.launch { repository.refreshAll() }
    }

    /**
     * 退到后台：在满足通知条件时启动前台服务，保持与机器的长连接。
     */
    fun onBackground() {
        foreground = false
        val settings = repository.currentSettings()
        val machines = repository.state.value.stored.machines
        if (!NotificationWatchPolicy.shouldStart(settings, machines.size, notificationsGranted())) {
            syncStream()
            return
        }
        val error = NotificationWatchService.start(context)
        if (error != null) {
            _watchError.value = error
            syncStream()
        }
    }

    /** 前台服务已经成功进入前台状态，清掉上一次的启动错误。 */
    fun onWatchStarted() {
        watchActive = true
        _watchError.value = null
        syncStream()
    }

    /** 前台服务已经销毁；如果 App 已回到前台，事件流继续保留。 */
    fun onWatchStopped() {
        watchActive = false
        syncStream()
    }

    /**
     * 前台服务启动失败。
     *
     * @param message 可展示给用户的原因。
     */
    fun onWatchStartFailed(message: String) {
        watchActive = false
        _watchError.value = message
        syncStream()
    }

    fun pushDeepLink(machineId: String?, instanceId: String?) {
        if (machineId.isNullOrBlank() || instanceId.isNullOrBlank()) return
        deepLinks.tryEmit(DeepLink(machineId, instanceId))
    }

    suspend fun clearAllData() {
        stream.stop()
        stopBackgroundWatch()
        repository.clearAll()
        PollScheduler.cancel(context)
        Notifications.cancelAll(context)
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        _watchError.value = null
    }

    /** 停止后台常驻服务；服务没有运行时调用是安全的。 */
    private fun stopBackgroundWatch() {
        watchActive = false
        context.stopService(Intent(context, NotificationWatchService::class.java))
    }

    /** 只有前台界面或后台服务在场时才保持事件流，避免 WorkManager 唤醒进程后空挂连接。 */
    @Synchronized
    private fun syncStream() {
        val machines = repository.state.value.stored.machines
        val enabled = repository.currentSettings().notificationsEnabled
        if (enabled && machines.isNotEmpty() && (foreground || watchActive)) {
            stream.ensure(machines)
        } else {
            stream.stop()
        }
    }

    /** Android 13 起发布通知需要运行时权限；低版本视为已允许。 */
    private fun notificationsGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }
}

/** 机器配置的订阅键；不含心跳时间，避免每次状态刷新都重连。 */
private data class MachineKey(val id: String, val baseUrl: String, val secretHash: Int)

/** 决定是否保持事件流的键。 */
private data class StreamKey(val machines: List<MachineKey>, val notificationsEnabled: Boolean)
