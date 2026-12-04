/**
 * 文件作用：统一管理加密状态、机器刷新、配对、事件游标与通知分发。
 */
package com.dshmobile.app.data

import com.dshmobile.app.core.events.NotificationPolicy
import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.model.AppSnapshot
import com.dshmobile.app.core.model.DshEvent
import com.dshmobile.app.core.model.InstancePref
import com.dshmobile.app.core.model.MachineEndpoint
import com.dshmobile.app.core.model.MachineRouteInfo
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
            val stored = normalizeStored(store.load() ?: StoredState())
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
    /** 旧版本只有 baseUrl；升级后补一个 legacy 入口，保证后续逻辑统一。 */
    private fun normalizeStored(stored: StoredState): StoredState {
        val machines = stored.machines.map { machine ->
            if (machine.endpoints.isNotEmpty()) {
                val active = machine.endpoints.firstOrNull { it.id == machine.activeEndpointId }
                    ?: machine.endpoints.first()
                machine.copy(activeEndpointId = active.id, baseUrl = active.baseUrl)
            } else {
                val endpoint = MachineEndpoint(
                    id = "legacy",
                    routeId = "legacy",
                    provider = "legacy",
                    label = "当前入口",
                    baseUrl = machine.baseUrl,
                )
                machine.copy(endpoints = listOf(endpoint), activeEndpointId = endpoint.id)
            }
        }
        return stored.copy(machines = machines)
    }

    private fun endpointFromRoute(route: MachineRouteInfo): MachineEndpoint? {
        val base = route.helperBase?.takeIf { it.isNotBlank() } ?: return null
        val id = route.id.ifBlank { base }
        return MachineEndpoint(
            id = id,
            routeId = route.id.ifBlank { id },
            provider = route.provider,
            label = route.label.ifBlank { route.provider.ifBlank { id } },
            baseUrl = base,
            public = route.public,
            sse = route.sse,
        )
    }

    private fun mergeEndpoints(
        machine: MachineConfig,
        targetBase: String? = null,
        routes: List<MachineRouteInfo> = emptyList(),
    ): List<MachineEndpoint> {
        val result = machine.endpoints.toMutableList()
        fun add(endpoint: MachineEndpoint) {
            val index = result.indexOfFirst { it.id == endpoint.id || it.baseUrl == endpoint.baseUrl }
            if (index >= 0) {
                result[index] = result[index].copy(
                    baseUrl = endpoint.baseUrl,
                    provider = endpoint.provider.ifBlank { result[index].provider },
                    label = endpoint.label.ifBlank { result[index].label },
                    public = endpoint.public,
                    sse = endpoint.sse,
                )
            } else {
                result.add(endpoint)
            }
        }
        if (targetBase != null) {
            val matched = routes.firstOrNull { it.helperBase == targetBase }
            add(
                matched?.let { endpointFromRoute(it) } ?: MachineEndpoint(
                    id = "target",
                    routeId = "target",
                    provider = "gateway",
                    label = "当前入口",
                    baseUrl = targetBase,
                ),
            )
        }
        routes.forEach { route -> endpointFromRoute(route)?.let { add(it) } }
        return result
    }

    private fun orderedCandidates(machine: MachineConfig): List<MachineConfig> {
        val endpoints = machine.endpoints.ifEmpty {
            listOf(MachineEndpoint(id = "legacy", baseUrl = machine.baseUrl))
        }
        val ordered = buildList {
            endpoints.firstOrNull { it.id == machine.activeEndpointId }?.let { add(it) }
            endpoints.filterNot { it.id == machine.activeEndpointId }
                .sortedByDescending { it.lastSeenAt }
                .forEach { add(it) }
        }
        return ordered.map { machine.copy(baseUrl = it.baseUrl) }
    }

    private suspend fun rememberEndpoint(
        machineId: String,
        activeBaseUrl: String,
        routes: List<MachineRouteInfo>,
        serverTime: String?,
    ) {
        mutex.withLock {
            val stored = _state.value.stored
            val machine = stored.machines.firstOrNull { it.id == machineId } ?: return@withLock
            val endpoints = mergeEndpoints(machine, activeBaseUrl, routes)
            val active = endpoints.firstOrNull { it.baseUrl == activeBaseUrl }
                ?: endpoints.firstOrNull { it.id == machine.activeEndpointId }
                ?: endpoints.firstOrNull()
                ?: return@withLock
            val now = clock()
            val updated = machine.copy(
                endpoints = endpoints.map { if (it.id == active.id) it.copy(lastSeenAt = now) else it },
                activeEndpointId = active.id,
                baseUrl = active.baseUrl,
                lastSeenAt = now,
            )
            val next = stored.copy(machines = stored.machines.map { if (it.id == machine.id) updated else it })
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
        @Suppress("UNUSED_VARIABLE")
        val ignored = serverTime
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
        var lastError: String? = null
        for (candidate in orderedCandidates(machine)) {
            try {
                val status = api.status(candidate)
                rememberEndpoint(machine.id, candidate.baseUrl, status.machine.routes, status.serverTime)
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
                return MachineSnapshot(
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
                // 密钥失效时所有入口都会 401，不再逐个重试。
                if (error.kind == HelperErrorKind.UNAUTHORIZED) throw error
                lastError = error.message ?: "入口不可达"
            } catch (error: Exception) {
                lastError = error.message ?: "入口不可达"
            }
        }
        return (previous ?: MachineSnapshot(machineId = machine.id, reachable = false)).copy(
            reachable = false,
            error = lastError ?: "所有入口都不可达",
            checkedAt = clock(),
        )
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

    suspend fun pair(
        rawLink: String,
        authUser: String? = null,
        authPassword: String? = null,
    ): MachineConfig {
        val target = PairingLinkCodec.parse(rawLink)
        val provisional = MachineConfig(
            id = "pending",
            label = target.host,
            baseUrl = target.baseUrl,
            secret = target.secret,
            authUser = authUser,
            authPassword = authPassword,
            endpoints = listOf(
                MachineEndpoint(
                    id = "pending",
                    routeId = "pending",
                    provider = "gateway",
                    label = "当前入口",
                    baseUrl = target.baseUrl,
                ),
            ),
            activeEndpointId = "pending",
        )
        val status = api.status(provisional)
        val machineId = status.machine.id?.takeIf { it.isNotBlank() } ?: target.host
        val label = status.machine.label?.takeIf { it.isNotBlank() } ?: target.host
        var merged: MachineConfig? = null
        mutex.withLock {
            val stored = _state.value.stored
            val existing = stored.machines.firstOrNull { it.id == machineId || it.baseUrl == target.baseUrl }
            val base = existing ?: MachineConfig(
                id = machineId,
                label = label,
                baseUrl = target.baseUrl,
                secret = target.secret,
                addedAt = clock(),
            )
            val endpoints = mergeEndpoints(base, target.baseUrl, status.machine.routes)
            val active = endpoints.firstOrNull { it.baseUrl == target.baseUrl }
                ?: endpoints.firstOrNull { it.id == base.activeEndpointId }
                ?: endpoints.first()
            val machine = base.copy(
                id = machineId,
                label = if (label == target.host) base.label.ifBlank { label } else label,
                baseUrl = active.baseUrl,
                secret = target.secret,
                authUser = authUser ?: base.authUser,
                authPassword = authPassword ?: base.authPassword,
                endpoints = endpoints,
                activeEndpointId = active.id,
                addedAt = existing?.addedAt ?: clock(),
                lastSeenAt = clock(),
            )
            val machines = if (existing != null) {
                stored.machines.map { if (it.id == existing.id) machine else it }
            } else {
                stored.machines + machine
            }
            val cursor = status.serverTime?.takeIf { it.isNotBlank() } ?: nowIso()
            val next = stored.copy(
                machines = machines,
                cursors = stored.cursors + (machine.id to cursor),
            )
            _state.value = _state.value.copy(stored = next)
            persist(next)
            merged = machine
        }
        val result = merged ?: error("配对失败")
        refreshMachine(result.id)
        return result
    }

    /** 更新网关用户名/密码；密码只保存在 Keystore 加密状态里。 */
    suspend fun updateMachineAuth(machineId: String, authUser: String?, authPassword: String?) {
        mutex.withLock {
            val stored = _state.value.stored
            val machine = stored.machines.firstOrNull { it.id == machineId } ?: return@withLock
            val updated = machine.copy(
                authUser = authUser?.trim()?.ifBlank { null },
                authPassword = authPassword?.takeIf { it.isNotBlank() } ?: machine.authPassword,
            )
            val next = stored.copy(machines = stored.machines.map { if (it.id == machineId) updated else it })
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
        refreshMachine(machineId)
    }

    /** 手动切换当前入口，并刷新这台机器的状态。 */
    suspend fun setActiveEndpoint(machineId: String, endpointId: String) {
        mutex.withLock {
            val stored = _state.value.stored
            val machine = stored.machines.firstOrNull { it.id == machineId } ?: return@withLock
            val updated = machine.withActiveEndpoint(endpointId)
            if (updated == machine) return@withLock
            val next = stored.copy(machines = stored.machines.map { if (it.id == machineId) updated else it })
            _state.value = _state.value.copy(stored = next)
            persist(next)
        }
        refreshMachine(machineId)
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
            for (candidate in orderedCandidates(machine)) {
                try {
                    val response = api.events(candidate, stored.cursors[machine.id])
                    rememberEndpoint(machine.id, candidate.baseUrl, emptyList(), response.serverTime)
                    for (event in response.events) {
                        ingestEvent(machine, event)
                        count += 1
                    }
                    break
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // 尝试下一个入口；WorkManager 下次还会重试。
                }
            }
        }
        return count
    }

    /**
     * 打开实例前取得最新的 token URL。
     *
     * 优先走当前入口，失败时按入口顺序尝试其他入口；成功后把该入口设为当前入口。
     * token 端点都不可用时，再退回状态接口和内存缓存。
     *
     * @param machineId 机器标识。
     * @param instanceId 实例标识。
     * @return 当前可用的带 token URL；没有可用地址时返回 null。
     */
    suspend fun resolveAccess(machineId: String, instanceId: String): String? {
        val machine = machine(machineId) ?: return null
        val cached = _state.value.statuses[machineId]?.instances?.firstOrNull { it.id == instanceId }

        for (candidate in orderedCandidates(machine)) {
            try {
                val fresh = api.token(candidate, instanceId)
                if (fresh.isNotBlank()) {
                    rememberEndpoint(machineId, candidate.baseUrl, emptyList(), null)
                    updateAccessUrl(machineId, instanceId, fresh)
                    return fresh
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: HelperException) {
                if (error.kind == HelperErrorKind.UNAUTHORIZED) throw error
            } catch (_: Exception) {
                // 尝试下一个入口。
            }
        }

        for (candidate in orderedCandidates(machine)) {
            try {
                val status = api.status(candidate)
                rememberEndpoint(machineId, candidate.baseUrl, status.machine.routes, status.serverTime)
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
                return item?.accessUrl ?: item?.permanentUrl
            } catch (error: CancellationException) {
                throw error
            } catch (error: HelperException) {
                if (error.kind == HelperErrorKind.UNAUTHORIZED) throw error
            } catch (_: Exception) {
                // 尝试下一个入口。
            }
        }
        return cached?.accessUrl ?: cached?.permanentUrl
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
