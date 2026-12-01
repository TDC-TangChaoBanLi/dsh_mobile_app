/**
 * 文件作用：仪表盘首页，按机器分组展示实例状态并支持下拉刷新与进入实例。
 */
package com.dshmobile.app.feature.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dshmobile.app.core.model.AppSnapshot
import com.dshmobile.app.core.model.InstanceView
import com.dshmobile.app.core.model.MachineSnapshot
import com.dshmobile.app.core.util.TimeFormat
import com.dshmobile.app.feature.common.EmptyState
import com.dshmobile.app.feature.common.SectionCard
import com.dshmobile.app.feature.common.StatusDot
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    snapshot: AppSnapshot,
    onRefresh: () -> Unit,
    onAddMachine: () -> Unit,
    onOpenInstance: (String, String) -> Unit,
    onSettings: () -> Unit,
    onMachineSettings: (String) -> Unit,
    onOpenTailscale: () -> Unit,
) {
    LaunchedEffect(snapshot.stored.settings.refreshSeconds) {
        val seconds = snapshot.stored.settings.refreshSeconds.coerceIn(15, 300)
        while (isActive) {
            delay(seconds * 1000L)
            onRefresh()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("DSH Mobile") },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "设置")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onAddMachine,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("添加机器") },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = snapshot.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val unreachable = snapshot.machines.filter { snapshot.statuses[it.id]?.reachable == false }
                if (unreachable.isNotEmpty()) {
                    item {
                        SectionCard(title = "连接提示") {
                            Text(
                                text = "无法连接 ${unreachable.joinToString("、") { it.label }}。请确认手机已连接 Tailscale，并且 helper 正在运行。",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.height(8.dp))
                            TextButton(onClick = onOpenTailscale) { Text("打开 Tailscale") }
                        }
                    }
                }
                if (snapshot.machines.isEmpty()) {
                    item {
                        EmptyState(
                            title = "还没有配对机器",
                            description = "在电脑上打开 DSH 插件卡片，扫描永久入口二维码即可添加。",
                            action = { TextButton(onClick = onAddMachine) { Text("扫码添加") } },
                        )
                    }
                } else {
                    items(snapshot.machines, key = { it.id }) { machine ->
                        val status = snapshot.statuses[machine.id]
                        MachineCard(
                            machineLabel = machine.label,
                            status = status,
                            onOpenInstance = { instanceId -> onOpenInstance(machine.id, instanceId) },
                            onOpenMachine = { onMachineSettings(machine.id) },
                            onOpenTailscale = onOpenTailscale,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MachineCard(
    machineLabel: String,
    status: MachineSnapshot?,
    onOpenInstance: (String) -> Unit,
    onOpenMachine: () -> Unit,
    onOpenTailscale: () -> Unit,
) {
    val reachable = status?.reachable ?: false
    val onlineCount = status?.instances?.count { it.online } ?: 0
    val accent = when {
        !reachable -> MaterialTheme.colorScheme.error
        onlineCount > 0 -> Color(0xFF2E9E6B)
        else -> MaterialTheme.colorScheme.tertiary
    }
    SectionCard(title = machineLabel) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(color = accent)
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (!reachable) "不可达" else if (onlineCount > 0) "$onlineCount 个实例在线" else "全部离线",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onOpenMachine) { Text("管理") }
        }
        if (!reachable) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = status?.error ?: "无法读取机器状态",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            TextButton(onClick = onOpenTailscale) { Text("检查 Tailscale") }
        } else if (status != null) {
            if (status.instances.isEmpty()) {
                Text(
                    text = "机器已连接，但尚未发现实例。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            status.instances.forEach { instance ->
                InstanceRow(instance = instance, onClick = { onOpenInstance(instance.id) })
            }
        } else {
            Text(
                text = "正在读取…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InstanceRow(instance: InstanceView, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(
            color = if (instance.online) Color(0xFF2E9E6B) else MaterialTheme.colorScheme.outline,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = instance.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = buildString {
                    append(if (instance.online) "在线" else "离线")
                    if (instance.online) {
                        append(" · 活跃 ")
                        append(instance.activeSessions)
                    }
                    append(" · ")
                    append(TimeFormat.relativeTime(instance.lastActivityAt))
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = "打开",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
