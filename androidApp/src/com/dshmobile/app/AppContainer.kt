/**
 * 文件作用：手写依赖容器，集中创建加密存储、网络、仓库、SSE、通知与后台轮询。
 */
package com.dshmobile.app

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.dshmobile.app.core.model.DeepLink
import com.dshmobile.app.core.model.MachineConfig
import com.dshmobile.app.core.net.ForegroundEventStream
import com.dshmobile.app.core.net.HttpHelperApi
import com.dshmobile.app.core.net.HelperApi
import com.dshmobile.app.core.notify.AndroidEventNotifier
import com.dshmobile.app.core.notify.Notifications
import com.dshmobile.app.core.security.SecureStore
import com.dshmobile.app.core.work.PollScheduler
import com.dshmobile.app.data.AppRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val stream = ForegroundEventStream(appScope, repository, api)
    val deepLinks = MutableSharedFlow<DeepLink>(replay = 1, extraBufferCapacity = 8)
    val pendingPairLink = MutableStateFlow<String?>(null)
    @Volatile private var foreground = false

    fun start() {
        Notifications.createChannels(context)
        PollScheduler.schedule(context)
        appScope.launch {
            repository.state
                .map { state -> state.stored.machines.map(MachineConfig::id) }
                .distinctUntilChanged()
                .collect { ids ->
                    if (ids.isNotEmpty()) PollScheduler.schedule(context)
                    if (foreground) stream.start(repository.state.value.stored.machines)
                }
        }
    }

    fun onForeground() {
        foreground = true
        appScope.launch { repository.refreshAll() }
        stream.start(repository.state.value.stored.machines)
    }

    fun onBackground() {
        foreground = false
        stream.stop()
    }

    fun pushDeepLink(machineId: String?, instanceId: String?) {
        if (machineId.isNullOrBlank() || instanceId.isNullOrBlank()) return
        deepLinks.tryEmit(DeepLink(machineId, instanceId))
    }

    suspend fun clearAllData() {
        stream.stop()
        repository.clearAll()
        PollScheduler.cancel(context)
        Notifications.cancelAll(context)
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
    }
}
