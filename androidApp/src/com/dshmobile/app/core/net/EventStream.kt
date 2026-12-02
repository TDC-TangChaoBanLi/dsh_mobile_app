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
        val key = machines.map { "${it.id}\u0000${it.baseUrl}\u0000${it.secret.hashCode()}" }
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
            try {
                api.stream(machine, since) { event ->
                    scope.launch { repository.ingestEvent(machine, event) }
                }
                backoff = 1000L
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // 记录失败后会退避重连；后台服务仍会保持进程存活。
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }
}
