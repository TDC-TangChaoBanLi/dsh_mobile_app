/**
 * 文件作用：设置页，管理通知、默认实例、机器列表、刷新间隔与本地数据。
 */
package com.dshmobile.app.feature.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.model.AppSnapshot
import com.dshmobile.app.core.util.BatteryOptimization
import com.dshmobile.app.feature.common.ConfirmDialog
import com.dshmobile.app.feature.common.SectionCard
import com.dshmobile.app.feature.common.SettingSwitchRow

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    snapshot: AppSnapshot,
    watchError: String?,
    onBack: () -> Unit,
    onUpdateSettings: (AppSettings) -> Unit,
    onOpenMachine: (String) -> Unit,
    onRemoveMachine: (String) -> Unit,
    onClearData: () -> Unit,
    onAddMachine: () -> Unit,
) {
    val context = LocalContext.current
    val settings = snapshot.stored.settings
    var showDefaultPicker by remember { mutableStateOf(false) }
    var showRefreshPicker by remember { mutableStateOf(false) }
    var showCachePicker by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    val version = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "—"
    }
    val notificationsGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33
    var batteryUnrestricted by remember { mutableStateOf(BatteryOptimization.isIgnoring(context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        batteryUnrestricted = BatteryOptimization.isIgnoring(context)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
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
                SectionCard(title = "通知") {
                    if (!notificationsGranted) {
                        Text(
                            "系统通知未开启，App 无法弹出提醒。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = {
                            runCatching {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                context.startActivity(intent)
                            }
                        }) { Text("打开系统通知设置") }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }
                    SettingSwitchRow(
                        title = "通知总开关",
                        description = "关闭后前台与后台都不再提醒",
                        checked = settings.notificationsEnabled,
                        onCheckedChange = { onUpdateSettings(settings.copy(notificationsEnabled = it)) },
                    )
                    SettingSwitchRow(
                        title = "会话完成",
                        checked = settings.notifySessionCompleted,
                        onCheckedChange = { onUpdateSettings(settings.copy(notifySessionCompleted = it)) },
                        enabled = settings.notificationsEnabled,
                    )
                    SettingSwitchRow(
                        title = "会话异常结束",
                        checked = settings.notifySessionError,
                        onCheckedChange = { onUpdateSettings(settings.copy(notifySessionError = it)) },
                        enabled = settings.notificationsEnabled,
                    )
                    SettingSwitchRow(
                        title = "等待你处理时提醒",
                        description = "回答提问、审阅计划或等待授权时提醒",
                        checked = settings.notifySessionWaiting,
                        onCheckedChange = { onUpdateSettings(settings.copy(notifySessionWaiting = it)) },
                        enabled = settings.notificationsEnabled,
                    )
                    SettingSwitchRow(
                        title = "实例上线提醒",
                        description = "默认关闭；实例离线属于正常状态，不会单独提醒",
                        checked = settings.notifyInstanceStatus,
                        onCheckedChange = { onUpdateSettings(settings.copy(notifyInstanceStatus = it)) },
                        enabled = settings.notificationsEnabled,
                    )
                    SettingSwitchRow(
                        title = "安全告警",
                        description = "密码被尝试、入口熔断、扫描或永久入口更换时提醒",
                        checked = settings.notifySecurity,
                        onCheckedChange = { onUpdateSettings(settings.copy(notifySecurity = it)) },
                        enabled = settings.notificationsEnabled,
                    )
                }
            }
            item {
                SectionCard(title = "后台通知") {
                    Text(
                        if (settings.notificationsEnabled) {
                            "App 退到后台后会保持与机器的连接，并显示一条低优先级通知；会话完成或异常结束时会立即提醒。"
                        } else {
                            "通知总开关已关闭；打开后，App 退到后台时会保持连接并及时提醒。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (settings.notificationsEnabled) {
                        Spacer(Modifier.height(8.dp))
                        if (batteryUnrestricted) {
                            Text(
                                "已允许忽略电池优化，系统休眠时也会尽量保持连接。",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text(
                                "未允许忽略电池优化，息屏较久时系统可能限制网络；国产系统还需要在系统设置中允许自启动和后台运行。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            TextButton(onClick = {
                                if (!BatteryOptimization.requestIgnore(context)) {
                                    BatteryOptimization.openAppSettings(context)
                                }
                            }) { Text("允许后台运行") }
                        }
                        watchError?.let { message ->
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "后台通知服务上次启动失败：$message",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
            item {
                SectionCard(title = "访问") {
                    val default = snapshot.defaultInstance()
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { showDefaultPicker = true }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("默认实例", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                default?.name ?: "未设置",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("更改", color = MaterialTheme.colorScheme.primary)
                    }
                    SettingSwitchRow(
                        title = "启动时直达默认实例",
                        checked = settings.openDefaultOnLaunch,
                        onCheckedChange = { onUpdateSettings(settings.copy(openDefaultOnLaunch = it)) },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { showRefreshPicker = true }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("自动刷新间隔", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "${settings.refreshSeconds} 秒",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("更改", color = MaterialTheme.colorScheme.primary)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { showCachePicker = true }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("保留后台页面", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (settings.webViewCacheSize == 0) {
                                    "不保留，返回实例时重新加载"
                                } else {
                                    "保留 ${settings.webViewCacheSize} 个页面，返回实例时不再重新加载"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text("更改", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            item {
                SectionCard(title = "机器", description = "每台机器凭证独立；移除后需要重新扫码。") {
                    if (snapshot.machines.isEmpty()) {
                        Text("还没有配对机器。", style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onAddMachine) { Text("添加机器") }
                    }
                    snapshot.machines.forEach { machine ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(machine.label, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    machine.baseUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = { onOpenMachine(machine.id) }) { Text("管理") }
                            TextButton(onClick = { confirmRemove = machine.id }) { Text("移除") }
                        }
                        HorizontalDivider()
                    }
                }
            }
            item {
                SectionCard(title = "数据") {
                    Text(
                        "清除本机保存的全部机器凭证、设置、WebView cookie 与待处理通知。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { confirmClear = true }) {
                        Text("清除全部数据", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item {
                SectionCard(title = "关于") {
                    Text("DSH Mobile $version", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "只访问你扫码配对的机器地址；公网入口会经过内置网关认证。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showDefaultPicker) {
        AlertDialog(
            onDismissRequest = { showDefaultPicker = false },
            title = { Text("选择默认实例") },
            text = {
                Column {
                    TextButton(onClick = {
                        onUpdateSettings(settings.copy(defaultInstanceKey = null))
                        showDefaultPicker = false
                    }) { Text("不设置") }
                    snapshot.allInstances().forEach { instance ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                onUpdateSettings(settings.copy(defaultInstanceKey = instance.key))
                                showDefaultPicker = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.defaultInstanceKey == instance.key,
                                onClick = {
                                    onUpdateSettings(settings.copy(defaultInstanceKey = instance.key))
                                    showDefaultPicker = false
                                },
                            )
                            Text(instance.name)
                        }
                    }
                    if (snapshot.allInstances().isEmpty()) {
                        Text("打开一次仪表盘并刷新后，这里会列出实例。")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showDefaultPicker = false }) { Text("关闭") } },
        )
    }

    if (showRefreshPicker) {
        AlertDialog(
            onDismissRequest = { showRefreshPicker = false },
            title = { Text("自动刷新间隔") },
            text = {
                Column {
                    listOf(30, 60, 120).forEach { seconds ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                onUpdateSettings(settings.copy(refreshSeconds = seconds))
                                showRefreshPicker = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.refreshSeconds == seconds,
                                onClick = {
                                    onUpdateSettings(settings.copy(refreshSeconds = seconds))
                                    showRefreshPicker = false
                                },
                            )
                            Text("$seconds 秒")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showRefreshPicker = false }) { Text("关闭") } },
        )
    }

    if (showCachePicker) {
        AlertDialog(
            onDismissRequest = { showCachePicker = false },
            title = { Text("保留后台页面") },
            text = {
                Column {
                    Text(
                        "离开实例页后在后台保留最近的 WebView 页面，返回时直接恢复，不再重新加载。数量越多占用内存越多。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    listOf(0, 1, 2, 3, 4).forEach { count ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                onUpdateSettings(settings.copy(webViewCacheSize = count))
                                showCachePicker = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = settings.webViewCacheSize == count,
                                onClick = {
                                    onUpdateSettings(settings.copy(webViewCacheSize = count))
                                    showCachePicker = false
                                },
                            )
                            Text(if (count == 0) "不保留" else "保留 $count 个页面")
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showCachePicker = false }) { Text("关闭") } },
        )
    }

    if (confirmClear) {
        ConfirmDialog(
            title = "清除全部数据",
            message = "这会删除所有机器凭证与设置，并退出到空仪表盘。",
            confirmLabel = "清除",
            destructive = true,
            onConfirm = onClearData,
            onDismiss = { confirmClear = false },
        )
    }

    confirmRemove?.let { machineId ->
        val machine = snapshot.machine(machineId)
        ConfirmDialog(
            title = "移除机器",
            message = "将删除「${machine?.label ?: machineId}」的凭证与本地偏好。",
            confirmLabel = "移除",
            destructive = true,
            onConfirm = { onRemoveMachine(machineId) },
            onDismiss = { confirmRemove = null },
        )
    }
}
