/**
 * 文件作用：单台机器的实例管理页，支持改名、排序、切换默认与移除机器。
 */
package com.dshmobile.app.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dshmobile.app.core.model.AppSnapshot
import com.dshmobile.app.feature.common.ConfirmDialog
import com.dshmobile.app.feature.common.SectionCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MachineEditorScreen(
    machineId: String,
    snapshot: AppSnapshot,
    onBack: () -> Unit,
    onRenameMachine: (String, String) -> Unit,
    onSetInstancePref: (String, String, String?, Int?) -> Unit,
    onRemoveMachine: (String) -> Unit,
    onSetActiveEndpoint: (String, String) -> Unit = { _, _ -> },
    onUpdateAuth: (String, String?, String?) -> Unit = { _, _, _ -> },
) {
    val machine = snapshot.machine(machineId)
    val status = snapshot.statuses[machineId]
    val instances = status?.instances.orEmpty()
    var machineLabel by remember(machine?.label) { mutableStateOf(machine?.label.orEmpty()) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmRemove by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(machine?.label ?: "机器") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard(title = "机器名称") {
                    OutlinedTextField(
                        value = machineLabel,
                        onValueChange = { machineLabel = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("显示名称") },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row {
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { onRenameMachine(machineId, machineLabel) },
                            enabled = machineLabel.isNotBlank() && machineLabel != machine?.label,
                        ) { Text("保存") }
                    }
                    Text(
                        machine?.baseUrl ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (machine != null && machine.endpoints.isNotEmpty()) {
                item {
                    SectionCard(
                        title = "连接入口",
                        description = "同一台机器可以有多个入口；切换入口不需要重新扫码。",
                    ) {
                        machine.endpoints.forEach { endpoint ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = endpoint.label.ifBlank { endpoint.provider.ifBlank { endpoint.id } },
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    Text(
                                        text = endpoint.baseUrl,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (endpoint.id == machine.activeEndpointId) {
                                    Text(
                                        text = "当前",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                } else {
                                    TextButton(onClick = { onSetActiveEndpoint(machineId, endpoint.id) }) {
                                        Text("设为当前")
                                    }
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
            if (machine != null) {
                item {
                    SectionCard(
                        title = "网关登录",
                        description = "只更新这台手机保存的网关密码，不会修改服务器；服务器密码只能在服务器本机设置。",
                    ) {
                        var authUser by remember(machine.id, machine.authUser) {
                            mutableStateOf(machine.authUser ?: "dsh")
                        }
                        var authPassword by remember(machine.id) { mutableStateOf("") }
                        OutlinedTextField(
                            value = authUser,
                            onValueChange = { authUser = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("用户名") },
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = authPassword,
                            onValueChange = { authPassword = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("本机保存的密码（留空则不变）") },
                        )
                        Spacer(Modifier.height(8.dp))
                        Row {
                            Spacer(Modifier.weight(1f))
                            TextButton(
                                onClick = {
                                    onUpdateAuth(machineId, authUser.trim().ifBlank { null }, authPassword)
                                    authPassword = ""
                                },
                            ) { Text("保存并重试") }
                        }
                    }
                }
            }
            item {
                SectionCard(
                    title = "实例",
                    description = "别名与排序只保存在本机；不改变 DSH 端名称。",
                ) {
                    if (status == null || !status.reachable) {
                        Text(
                            status?.error ?: "机器暂不可达，刷新后再管理实例。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (instances.isEmpty()) {
                        Text("尚未发现实例。", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            itemsIndexed(instances, key = { _, item -> item.id }) { index, instance ->
                SectionCard(title = instance.name) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (instance.online) "在线" else "离线",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (instance.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "活跃 ${instance.activeSessions}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { editing = instance.id to instance.name }) { Text("改名") }
                        TextButton(
                            enabled = index > 0,
                            onClick = {
                                val previous = instances[index - 1]
                                onSetInstancePref(machineId, instance.id, null, index - 1)
                                onSetInstancePref(machineId, previous.id, null, index)
                            },
                        ) { Text("上移") }
                        TextButton(
                            enabled = index < instances.lastIndex,
                            onClick = {
                                val next = instances[index + 1]
                                onSetInstancePref(machineId, instance.id, null, index + 1)
                                onSetInstancePref(machineId, next.id, null, index)
                            },
                        ) { Text("下移") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = {
                            onSetInstancePref(machineId, instance.id, instance.name, null)
                        }) { Text("重置") }
                    }
                }
            }
            item {
                SectionCard(title = "危险操作") {
                    Text(
                        "移除后会删除这台机器的配对密钥，需要重新扫码。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { confirmRemove = true }) {
                        Text("移除机器", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }

    editing?.let { (instanceId, currentName) ->
        var value by remember(instanceId) { mutableStateOf(currentName) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("实例别名") },
            text = {
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text("显示名称") },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = value.trim()
                    onSetInstancePref(machineId, instanceId, target.ifBlank { null }, null)
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }

    if (confirmRemove) {
        ConfirmDialog(
            title = "移除机器",
            message = "将删除「${machine?.label ?: machineId}」的凭证与本地偏好。",
            confirmLabel = "移除",
            destructive = true,
            onConfirm = { onRemoveMachine(machineId) },
            onDismiss = { confirmRemove = false },
        )
    }
}
