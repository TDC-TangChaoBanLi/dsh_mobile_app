/**
 * 文件作用：进程级 SSE 事件流，前台界面与后台前台服务共用同一份实时事件订阅。
 */
package com.dshmobile.app.core.net

import com.dshmobile.app.core.model.MachineConfig
import com.dshmobile.app.data.AppRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class EventStream(
    private val scope: CoroutineScope,
    private val repository: AppRepository,
    private val api: HelperApi,
) {
    private val lock = Any()
    private var machineKey: List<String> = emptyList()
    private var jobs: List<Job> = emptyList()

    /**
     * 确保每台机器有一条事件订阅。
     *
     * 机器列表没有变化且订阅仍然存在时不重连；只有新增、删除或凭证变化才重建连接。
     *
     * @param machines 当前需要订阅的机器列表。
     */
    fun ensure(machines: List<MachineConfig>) {
        val key = machines.map {
            val endpoints = it.endpoints.joinToString("|") { endpoint -> "${endpoint.id}:${endpoint.baseUrl}" }
            "${it.id}\u0000${it.activeEndpointId}\u0000$endpoints\u0000${it.secret.hashCode()}"
        }
        synchronized(lock) {
            if (key == machineKey && jobs.isNotEmpty()) return
            machineKey = key
            jobs.forEach { it.cancel() }
            jobs = machines.map { machine ->
                scope.launch { loop(machine) }
            }
        }
    }

    /** 停止全部事件订阅；没有订阅时调用是安全的。 */
    fun stop() {
        synchronized(lock) {
            machineKey = emptyList()
            jobs.forEach { it.cancel() }
            jobs = emptyList()
        }
    }

    /**
     * 单台机器的重连循环。
     *
     * @param machine 机器配置。
     *
     * 每次重连都从仓库读取最新事件游标，helper 会从游标之后补发事件；
     * 连接失败时按指数退避重试，最长间隔 60 秒。
     */
    private suspend fun loop(machine: MachineConfig) {
        var backoff = 1000L
        while (scope.isActive) {
            val since = repository.state.value.stored.cursors[machine.id]
            val endpoints = machine.endpoints.ifEmpty {
                listOf(com.dshmobile.app.core.model.MachineEndpoint(id = "legacy", baseUrl = machine.baseUrl))
            }
            val ordered = buildList {
                endpoints.firstOrNull { it.id == machine.activeEndpointId }?.let { add(it) }
                endpoints.filterNot { it.id == machine.activeEndpointId }.forEach { add(it) }
            }
            var connected = false
            for (endpoint in ordered) {
                if (!scope.isActive) break
                try {
                    api.stream(machine.copy(baseUrl = endpoint.baseUrl), since) { event ->
                        scope.launch { repository.ingestEvent(machine, event) }
                    }
                    connected = true
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // 当前入口失败，尝试下一个入口。
                }
            }
            if (connected) backoff = 1000L
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }
}
