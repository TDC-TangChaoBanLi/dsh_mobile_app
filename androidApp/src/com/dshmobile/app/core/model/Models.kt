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
data class MachineInfo(
    val id: String? = null,
    val label: String? = null,
    val tailnetHost: String? = null,
    val helperVersion: String? = null,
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
)

@Serializable
data class MachineConfig(
    val id: String,
    val label: String,
    val baseUrl: String,
    val secret: String,
    val addedAt: Long = 0L,
    val lastSeenAt: Long = 0L,
)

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
