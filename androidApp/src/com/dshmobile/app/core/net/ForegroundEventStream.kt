/**
 * 文件作用：前台实时 SSE 事件流，按机器重连并把事件交给仓库去重与通知。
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

class ForegroundEventStream(
    private val scope: CoroutineScope,
    private val repository: AppRepository,
    private val api: HelperApi,
) {
    private var jobs: List<Job> = emptyList()

    fun start(machines: List<MachineConfig>) {
        stop()
        jobs = machines.map { machine ->
            scope.launch { loop(machine) }
        }
    }

    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
    }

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
                // Back off and retry; WorkManager still covers background loss.
            }
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(60_000L)
        }
    }
}
