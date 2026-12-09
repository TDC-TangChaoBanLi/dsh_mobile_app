/**
 * 文件作用：定义 helper API、持久化数据与界面展示使用的数据模型。
 */
package com.dshmobile.app.core.model

import kotlinx.serialization.Serializable

@Serializable
data class StatusEnvelope(
    val v: Int = 1,
    val serverTime: String? = null,
    val machine: MachineInfo = MachineInfo(),
    val instances: List<InstanceStatus> = emptyList(),
    val permanentUrl: String? = null,
)

@Serializable
data class MachineRouteInfo(
    val id: String = "",
    val provider: String = "",
    val label: String = "",
    val helperBase: String? = null,
    val permanentUrl: String? = null,
    val primary: Boolean = false,
    val public: Boolean = false,
    val sse: Boolean = true,
)

@Serializable
data class MachineInfo(
    val id: String? = null,
    val label: String? = null,
    val tailnetHost: String? = null,
    val helperVersion: String? = null,
    val routes: List<MachineRouteInfo> = emptyList(),
)

@Serializable
data class InstanceStatus(
    val id: String = "",
    val name: String = "",
    val online: Boolean = false,
    val activeSessions: Int = 0,
    val liveSessions: Int = 0,
    val lastActivityAt: String? = null,
    val dshPort: Int? = null,
    val httpsPort: Int? = null,
    val serveState: String? = null,
    val accessUrl: String? = null,
    val permanentUrl: String? = null,
    val error: String? = null,
)

@Serializable
data class EventsEnvelope(
    val v: Int = 1,
    val serverTime: String? = null,
    val events: List<DshEvent> = emptyList(),
)

@Serializable
data class DshEvent(
    val v: Int = 1,
    val id: String = "",
    val at: String? = null,
    val type: String = "",
    val machineId: String? = null,
    val instanceId: String? = null,
    val instanceName: String? = null,
    val sessionId: String? = null,
    val reason: String? = null,
    /** 等待用户处理时对应的工具名，例如 bash。 */
    val toolName: String? = null,
    /** 安全事件的附加说明，不包含凭据。 */
    val detail: String? = null,
)

@Serializable
data class MachineEndpoint(
    val id: String,
    val routeId: String? = null,
    val provider: String = "",
    val label: String = "",
    val baseUrl: String,
    val public: Boolean = false,
    val sse: Boolean = true,
    val lastSeenAt: Long = 0L,
)

@Serializable
data class MachineConfig(
    val id: String,
    val label: String,
    val baseUrl: String,
    val secret: String,
    val addedAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val endpoints: List<MachineEndpoint> = emptyList(),
    val activeEndpointId: String? = null,
    val authUser: String? = null,
    val authPassword: String? = null,
) {
    /** 当前入口；优先使用 activeEndpointId，找不到时取第一个入口。 */
    fun activeEndpoint(): MachineEndpoint? =
        endpoints.firstOrNull { it.id == activeEndpointId } ?: endpoints.firstOrNull()

    /** 所有请求实际使用的 helper 基础地址。 */
    fun activeBaseUrl(): String = activeEndpoint()?.baseUrl ?: baseUrl

    /** 切换当前入口，并同步旧字段 baseUrl。 */
    fun withActiveEndpoint(endpointId: String): MachineConfig {
        val endpoint = endpoints.firstOrNull { it.id == endpointId } ?: return this
        return copy(activeEndpointId = endpoint.id, baseUrl = endpoint.baseUrl)
    }
}

@Serializable
data class InstancePref(
    val alias: String? = null,
    val order: Int = 0,
)

@Serializable
data class AppSettings(
    val notificationsEnabled: Boolean = true,
    val notifySessionCompleted: Boolean = true,
    val notifySessionError: Boolean = true,
    val notifySessionWaiting: Boolean = true,
    val notifyInstanceStatus: Boolean = false,
    /** 安全告警：密码尝试、熔断、扫描和永久入口更换。 */
    val notifySecurity: Boolean = true,
    val refreshSeconds: Int = 30,
    /** 离开实例页后保留的 WebView 页面数量；0 表示不保留。 */
    val webViewCacheSize: Int = 2,
    val openDefaultOnLaunch: Boolean = true,
    val defaultInstanceKey: String? = null,
)

@Serializable
data class StoredState(
    val v: Int = 1,
    val machines: List<MachineConfig> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val cursors: Map<String, String> = emptyMap(),
    val instancePrefs: Map<String, InstancePref> = emptyMap(),
    val notifiedIds: List<String> = emptyList(),
)

data class InstanceView(
    val machineId: String,
    val id: String,
    val name: String,
    val online: Boolean,
    val activeSessions: Int,
    val liveSessions: Int,
    val lastActivityAt: String?,
    val accessUrl: String?,
    val permanentUrl: String?,
    val error: String?,
    val order: Int,
) {
    val key: String get() = "$machineId/$id"
}

data class MachineSnapshot(
    val machineId: String,
    val reachable: Boolean,
    val error: String? = null,
    val info: MachineInfo = MachineInfo(),
    val instances: List<InstanceView> = emptyList(),
    val checkedAt: Long = 0L,
)

data class AppSnapshot(
    val loading: Boolean = true,
    val stored: StoredState = StoredState(),
    val statuses: Map<String, MachineSnapshot> = emptyMap(),
    val refreshing: Boolean = false,
    val secureError: String? = null,
) {
    val machines: List<MachineConfig> get() = stored.machines

    fun machine(id: String): MachineConfig? = stored.machines.firstOrNull { it.id == id }

    fun instances(machineId: String): List<InstanceView> =
        statuses[machineId]?.instances.orEmpty()

    fun allInstances(): List<InstanceView> = stored.machines.flatMap { instances(it.id) }

    fun instance(machineId: String, instanceId: String): InstanceView? =
        instances(machineId).firstOrNull { it.id == instanceId }

    fun defaultInstance(): InstanceView? {
        val key = stored.settings.defaultInstanceKey ?: return null
        val parts = key.split('/', limit = 2)
        if (parts.size != 2) return null
        return instance(parts[0], parts[1])
    }
}

data class DeepLink(val machineId: String, val instanceId: String)
