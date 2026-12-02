/**
 * 文件作用：统一管理加密状态、机器刷新、配对、事件游标与通知分发。
 */
package com.dshmobile.app.data

import com.dshmobile.app.core.events.NotificationPolicy
import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.model.AppSnapshot
import com.dshmobile.app.core.model.DshEvent
import com.dshmobile.app.core.model.InstancePref
import com.dshmobile.app.core.model.InstanceView
import com.dshmobile.app.core.model.MachineConfig
import com.dshmobile.app.core.model.MachineInfo
import com.dshmobile.app.core.model.MachineSnapshot
import com.dshmobile.app.core.model.StoredState
import com.dshmobile.app.core.net.HelperApi
import com.dshmobile.app.core.net.HelperErrorKind
import com.dshmobile.app.core.net.HelperException
import com.dshmobile.app.core.notify.EventNotifier
import com.dshmobile.app.core.pairing.PairingLinkCodec
import com.dshmobile.app.core.security.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

class AppRepository(
    private val store: SecureStore,
    private val api: HelperApi,
    private val notifier: EventNotifier,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val nowIso: () -> String = { Instant.now().toString() },
) {
    private val mutex = Mutex()
    private val refreshMutex = Mutex()
    private val _state = MutableStateFlow(AppSnapshot())
    val state: StateFlow<AppSnapshot> = _state.asStateFlow()

    init {
        scope.launch { load() }
    }

    private suspend fun load() {
        try {
            val stored = store.load() ?: StoredState()
            _state.value = _state.value.copy(loading = false, stored = stored)
            if (stored.machines.isNotEmpty()) scheduleRefresh()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            _state.value = _state.value.copy(
                loading = false,
                secureError = error.message ?: "无法读取本地状态",
            )
        }
    }

    private fun scheduleRefresh() {
        scope.launch { refreshAll() }
    }

    suspend fun refreshAll() {
        if (!refreshMutex.tryLock()) return
        try {
            val machines = _state.value.stored.machines
            _state.value = _state.value.copy(refreshing = true)
            val results = coroutineScope {
                machines.map { machine -> async { refreshMachineInternal(machine) } }.map { it.await() }
            }
            val statuses = _state.value.statuses.toMutableMap()
            results.forEach { statuses[it.machineId] = it }
            _state.value = _state.value.copy(statuses = statuses)
        } finally {
            // 取消或异常时也要落下刷新标记，否则下拉刷新会一直转圈。
            _state.value = _state.value.copy(refreshing = false)
            refreshMutex.unlock()
        }
    }

    suspend fun refreshMachine(machineId: String) {
        val machine = _state.value.machine(machineId) ?: return
        _state.value = _state.value.copy(refreshing = true)
        try {
            val snapshot = refreshMachineInternal(machine)
            val statuses = _state.value.statuses.toMutableMap()
            statuses[machineId] = snapshot
            _state.value = _state.value.copy(statuses = statuses)
        } finally {
            _state.value = _state.value.copy(refreshing = false)
        }
    }

    private suspend fun refreshMachineInternal(machine: MachineConfig): MachineSnapshot {
        val previous = _state.value.statuses[machine.id]
        return try {
            val status = api.status(machine)
            val stored = _state.value.stored
            val views = status.instances.map { item ->
                val key = "${machine.id}/${item.id}"
                val pref = stored.instancePrefs[key]
                InstanceView(
                    machineId = machine.id,
                    id = item.id,
                    name = pref?.alias?.takeIf { it.isNotBlank() } ?: item.name.ifBlank { item.id },
                    online = item.online,
                    activeSessions = item.activeSessions,
                    liveSessions = item.liveSessions,
                    lastActivityAt = item.lastActivityAt,
                    accessUrl = item.accessUrl,
                    permanentUrl = item.permanentUrl,
                    error = item.error,
                    order = pref?.order ?: 0,
                )
            }.sortedWith(compareBy<InstanceView> { it.order }.thenBy { it.name })
            val info = status.machine
            markSeen(machine.id, status.serverTime)
            MachineSnapshot(
                machineId = machine.id,
                reachable = true,
                error = null,
                info = info.copy(label = info.label ?: machine.label),
                instances = views,
                checkedAt = clock(),
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: HelperException) {
            (previous ?: MachineSnapshot(machineId = machine.id, reachable = false)).copy(
                reachable = false,
                error = error.message ?: "无法连接机器",
                checkedAt = clock(),
            )
        } catch (error: Exception) {
            (previous ?: MachineSnapshot(machineId = machine.id, reachable = false)).copy(
                reachable = false,
                error = error.message ?: "无法连接机器",
                checkedAt = clock(),
            )
        }
    }

    private suspend fun markSeen(machineId: String, serverTime: String?) {
        val now = clock()
        mutex.withLock {
            val stored = _state.value.stored
            val machines = stored.machines.map {
                if (it.id == machineId) it.copy(lastSeenAt = now) else it
            }
            val next = stored.copy(machines = machines)
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
        @Suppress("UNUSED_VARIABLE")
        val ignored = serverTime
    }

    suspend fun pair(rawLink: String): MachineConfig {
        val target = PairingLinkCodec.parse(rawLink)
        val provisional = MachineConfig(
            id = "pending",
            label = target.host,
            baseUrl = target.baseUrl,
            secret = target.secret,
            addedAt = clock(),
        )
        val status = api.status(provisional)
        val machineId = status.machine.id?.takeIf { it.isNotBlank() } ?: target.host
        val label = status.machine.label?.takeIf { it.isNotBlank() } ?: target.host
        val machine = MachineConfig(
            id = machineId,
            label = label,
            baseUrl = target.baseUrl,
            secret = target.secret,
            addedAt = clock(),
            lastSeenAt = clock(),
        )
        mutex.withLock {
            val stored = _state.value.stored
            val existing = stored.machines.firstOrNull {
                it.id == machineId || it.baseUrl == machine.baseUrl
            }
            val merged = if (existing != null) machine.copy(
                label = if (machine.label == target.host) existing.label else machine.label,
                addedAt = existing.addedAt,
            ) else machine
            val machines = if (existing != null) {
                stored.machines.map { if (it.id == existing.id) merged else it }
            } else {
                stored.machines + merged
            }
            val cursor = status.serverTime?.takeIf { it.isNotBlank() } ?: nowIso()
            val next = stored.copy(
                machines = machines,
                cursors = stored.cursors + (merged.id to cursor),
            )
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
        refreshMachine(machine.id)
        return machine
    }

    suspend fun removeMachine(machineId: String) {
        mutex.withLock {
            val stored = _state.value.stored
            val next = stored.copy(
                machines = stored.machines.filterNot { it.id == machineId },
                cursors = stored.cursors - machineId,
                instancePrefs = stored.instancePrefs.filterKeys { !it.startsWith("$machineId/") },
                settings = if (stored.settings.defaultInstanceKey?.startsWith("$machineId/") == true) {
                    stored.settings.copy(defaultInstanceKey = null)
                } else {
                    stored.settings
                },
            )
            _state.value = _state.value.copy(
                stored = next,
                statuses = _state.value.statuses - machineId,
            )
            persist(next)
        }
    }

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings) {
        mutex.withLock {
            val stored = _state.value.stored
            val next = stored.copy(settings = transform(stored.settings))
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
    }

    suspend fun renameMachine(machineId: String, label: String) {
        val trimmed = label.trim()
        if (trimmed.isEmpty()) return
        mutex.withLock {
            val stored = _state.value.stored
            val next = stored.copy(machines = stored.machines.map {
                if (it.id == machineId) it.copy(label = trimmed) else it
            })
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
    }

    suspend fun setDefaultInstance(key: String?) {
        updateSettings { it.copy(defaultInstanceKey = key) }
    }

    suspend fun setInstancePref(machineId: String, instanceId: String, alias: String? = null, order: Int? = null) {
        val key = "$machineId/$instanceId"
        mutex.withLock {
            val stored = _state.value.stored
            val current = stored.instancePrefs[key] ?: InstancePref()
            val nextPref = current.copy(
                alias = alias ?: current.alias,
                order = order ?: current.order,
            )
            val next = stored.copy(instancePrefs = stored.instancePrefs + (key to nextPref))
            _state.value = _state.value.copy(stored = next)
            persist(next)
            val statuses = _state.value.statuses.toMutableMap()
            val snapshot = statuses[machineId] ?: return@withLock
            statuses[machineId] = snapshot.copy(instances = snapshot.instances.map { view ->
                if (view.id == instanceId) view.copy(name = nextPref.alias ?: view.name, order = nextPref.order) else view
            }.sortedWith(compareBy<InstanceView> { it.order }.thenBy { it.name }))
            _state.value = _state.value.copy(statuses = statuses)
        }
    }

    suspend fun clearAll() {
        mutex.withLock {
            store.clear()
            _state.value = AppSnapshot(loading = false)
        }
    }

    /** Recovery for an invalidated Keystore key or a corrupt state file. */
    suspend fun resetSecureState() {
        mutex.withLock {
            store.clear()
            _state.value = AppSnapshot(loading = false)
        }
    }

    suspend fun ingestEvent(machine: MachineConfig, event: DshEvent) {
        mutex.withLock {
            val stored = _state.value.stored
            if (stored.notifiedIds.contains(event.id)) return@withLock
            val cursor = stored.cursors[machine.id]
            val at = event.at
            if (cursor != null && at != null && at < cursor) return@withLock
            val settings = stored.settings
            if (NotificationPolicy.shouldNotify(event, settings)) {
                notifier.notifyEvent(machine, event, settings)
            }
            val ids = (stored.notifiedIds + event.id).takeLast(200)
            val nextCursor = if (at != null && (cursor == null || at > cursor)) at else cursor
            val next = stored.copy(
                notifiedIds = ids,
                cursors = if (nextCursor != null) stored.cursors + (machine.id to nextCursor) else stored.cursors,
            )
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
    }

    suspend fun pollNotificationsOnce(): Int {
        // WorkManager 可能在进程刚启动、加密状态尚未读完时触发；先等加载完成。
        val stored = state.first { !it.loading }.stored
        var count = 0
        for (machine in stored.machines) {
            try {
                val response = api.events(machine, stored.cursors[machine.id])
                for (event in response.events) {
                    ingestEvent(machine, event)
                    count += 1
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A later WorkManager run retries; one unreachable machine does not block others.
            }
        }
        return count
    }

    /**
     * 打开实例前取得最新的 token URL。
     *
     * 先请求 helper 的 token 端点，避免使用心跳尚未刷新的旧 token；
     * token 端点不可用时退回状态接口，状态接口也不可用时使用内存中的缓存。
     *
     * @param machineId 机器标识。
     * @param instanceId 实例标识。
     * @return 当前可用的带 token URL；没有可用地址时返回 null。
     */
    suspend fun resolveAccess(machineId: String, instanceId: String): String? {
        val machine = machine(machineId) ?: return null
        val cached = _state.value.statuses[machineId]?.instances?.firstOrNull { it.id == instanceId }

        try {
            val fresh = api.token(machine, instanceId)
            if (fresh.isNotBlank()) {
                updateAccessUrl(machineId, instanceId, fresh)
                return fresh
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: HelperException) {
            // 配对密钥失效时，再查状态接口也只会得到同样的错误。
            if (error.kind == HelperErrorKind.UNAUTHORIZED) throw error
        } catch (_: Exception) {
            // 网络暂时不可用时允许继续使用状态接口或缓存地址。
        }

        return try {
            val status = api.status(machine)
            val item = status.instances.firstOrNull { it.id == instanceId }
            val stored = _state.value.stored
            val views = status.instances.map { instance ->
                val key = "${machine.id}/${instance.id}"
                val pref = stored.instancePrefs[key]
                InstanceView(
                    machineId = machine.id,
                    id = instance.id,
                    name = pref?.alias?.takeIf { it.isNotBlank() } ?: instance.name.ifBlank { instance.id },
                    online = instance.online,
                    activeSessions = instance.activeSessions,
                    liveSessions = instance.liveSessions,
                    lastActivityAt = instance.lastActivityAt,
                    accessUrl = instance.accessUrl,
                    permanentUrl = instance.permanentUrl,
                    error = instance.error,
                    order = pref?.order ?: 0,
                )
            }.sortedWith(compareBy<InstanceView> { it.order }.thenBy { it.name })
            val statuses = _state.value.statuses.toMutableMap()
            statuses[machineId] = MachineSnapshot(
                machineId = machineId,
                reachable = true,
                info = status.machine.copy(label = status.machine.label ?: machine.label),
                instances = views,
                checkedAt = clock(),
            )
            _state.value = _state.value.copy(statuses = statuses)
            item?.accessUrl ?: item?.permanentUrl
        } catch (error: CancellationException) {
            throw error
        } catch (error: HelperException) {
            if (error.kind == HelperErrorKind.UNAUTHORIZED) throw error
            cached?.accessUrl ?: cached?.permanentUrl
        } catch (_: Exception) {
            cached?.accessUrl ?: cached?.permanentUrl
        }
    }

    /**
     * 把最新的 token URL 写回内存快照，供自动重试和仪表盘复用。
     * 不写入磁盘，token 只随 DSH 进程存活。
     *
     * @param machineId 机器标识。
     * @param instanceId 实例标识。
     * @param url 最新的带 token 地址。
     */
    private fun updateAccessUrl(machineId: String, instanceId: String, url: String) {
        val statuses = _state.value.statuses.toMutableMap()
        val snapshot = statuses[machineId] ?: return
        statuses[machineId] = snapshot.copy(
            instances = snapshot.instances.map { instance ->
                if (instance.id == instanceId) instance.copy(accessUrl = url) else instance
            },
        )
        _state.value = _state.value.copy(statuses = statuses)
    }

    fun machine(machineId: String): MachineConfig? = _state.value.machine(machineId)

    fun currentSettings(): AppSettings = _state.value.stored.settings

    fun machineInfo(machineId: String): MachineInfo? = _state.value.statuses[machineId]?.info

    private suspend fun persist(stored: StoredState) {
        try {
            store.save(stored)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Keep the in-memory state usable; the next successful save repairs the file.
        }
    }
}
