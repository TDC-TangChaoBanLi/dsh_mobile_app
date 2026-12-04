/**
 * 文件作用：应用主 Activity，承载导航、深链、通知权限、前台 SSE 生命周期与各页面接线。
 */
package com.dshmobile.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.dshmobile.app.feature.dashboard.DashboardScreen
import com.dshmobile.app.feature.instance.InstanceScreen
import com.dshmobile.app.feature.instance.InstanceTitle
import com.dshmobile.app.feature.instance.WebViewCache
import com.dshmobile.app.feature.pair.PairScreen
import com.dshmobile.app.feature.settings.MachineEditorScreen
import com.dshmobile.app.feature.settings.SettingsScreen
import com.dshmobile.app.core.model.AppSettings
import com.dshmobile.app.core.util.VpnStatus
import com.dshmobile.app.ui.theme.DshTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container: AppContainer
        get() = (application as DshApplication).container
    private val webViewCache = WebViewCache()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestLegacyStoragePermission()
        handleIntent(intent)
        setContent {
            DshTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot(container, webViewCache)
                }
            }
        }
    }

    override fun onDestroy() {
        webViewCache.close()
        super.onDestroy()
    }

    /**
     * Android 8/9 的公共下载目录需要写外部存储权限；Android 10 起使用 MediaStore，
     * 不再申请。权限被拒绝时下载桥会退回到应用自己的外部目录并提示用户。
     */
    private fun requestLegacyStoragePermission() {
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        requestPermissions(
            arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
            STORAGE_PERMISSION_REQUEST,
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val machineId = intent?.getStringExtra(EXTRA_MACHINE_ID)
        val instanceId = intent?.getStringExtra(EXTRA_INSTANCE_ID)
        if (!machineId.isNullOrBlank() && !instanceId.isNullOrBlank()) {
            container.pushDeepLink(machineId, instanceId)
        }
        val data: Uri? = intent?.data
        if (data?.scheme == "dshmobile" && data.host == "pair") {
            val link = data.getQueryParameter("link")
            if (!link.isNullOrBlank()) {
                container.pendingPairLink.value = link
            }
        }
    }

    override fun onResume() {
        super.onResume()
        container.onForeground()
    }

    override fun onPause() {
        super.onPause()
        container.onBackground()
    }

    companion object {
        private const val STORAGE_PERMISSION_REQUEST = 200

        const val EXTRA_MACHINE_ID = "dsh.machineId"
        const val EXTRA_INSTANCE_ID = "dsh.instanceId"
        const val EXTRA_PAIR_LINK = "dsh.pairLink"
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun AppRoot(container: AppContainer, webViewCache: WebViewCache) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val nav = rememberNavController()
    val snapshot by container.repository.state.collectAsStateWithLifecycle()
    val watchError by container.watchError.collectAsStateWithLifecycle()
    val pendingPairLink by container.pendingPairLink.collectAsStateWithLifecycle()
    val webViewCacheSize = snapshot.stored.settings.webViewCacheSize.coerceIn(0, 4)
    val machineIds = snapshot.machines.map { it.id }.toSet()
    LaunchedEffect(webViewCacheSize) { webViewCache.resize(webViewCacheSize) }
    LaunchedEffect(machineIds) { webViewCache.retainMachines(machineIds) }
    var pairBusy by remember { mutableStateOf(false) }
    var pairError by remember { mutableStateOf<String?>(null) }
    var didInitialNavigation by rememberSaveable { mutableStateOf(false) }
    var requestedNotifications by rememberSaveable { mutableStateOf(false) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    LaunchedEffect(snapshot.loading, snapshot.machines.size, snapshot.statuses.size) {
        if (snapshot.loading || snapshot.secureError != null || snapshot.machines.isEmpty()) {
            return@LaunchedEffect
        }
        if (!requestedNotifications && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestedNotifications = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (!didInitialNavigation &&
            container.deepLinks.replayCache.isEmpty() &&
            container.pendingPairLink.value == null &&
            snapshot.statuses.size >= snapshot.machines.size
        ) {
            didInitialNavigation = true
            val default = snapshot.defaultInstance()
            if (snapshot.stored.settings.openDefaultOnLaunch && default != null) {
                nav.navigate("instance/${default.machineId}/${default.id}") { launchSingleTop = true }
            }
        }
    }

    if (snapshot.loading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    if (snapshot.secureError != null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.padding(24.dp),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "本地状态无法读取：${snapshot.secureError}。请清除数据后重新配对。",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        scope.launch { container.repository.resetSecureState() }
                    }) { Text("清除并重新配对") }
                }
            }
        }
        return
    }

    // 深链导航必须等 NavHost 进入组合：冷启动时状态还在加载，NavController 尚未挂上
    // 导航图，提前 navigate 会直接抛异常并让 App 退出。
    LaunchedEffect(Unit) {
        container.deepLinks.collect { link ->
            didInitialNavigation = true
            nav.navigate("instance/${link.machineId}/${link.instanceId}") { launchSingleTop = true }
            container.deepLinks.resetReplayCache()
        }
    }

    LaunchedEffect(pendingPairLink) {
        val link = pendingPairLink ?: return@LaunchedEffect
        container.pendingPairLink.value = null
        nav.navigate("pair?link=${Uri.encode(link)}") { launchSingleTop = true }
    }

    NavHost(navController = nav, startDestination = "dashboard") {
        composable("dashboard") {
            DashboardScreen(
                snapshot = snapshot,
                onRefresh = { scope.launch { container.repository.refreshAll() } },
                onAddMachine = { nav.navigate("pair") },
                onOpenInstance = { machineId, instanceId ->
                    nav.navigate("instance/$machineId/$instanceId")
                },
                onSettings = { nav.navigate("settings") },
                onMachineSettings = { machineId -> nav.navigate("machine/$machineId") },
                onOpenTailscale = {
                    if (!VpnStatus.openTailscale(context)) {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://tailscale.com/download/android"),
                                ),
                            )
                        }
                    }
                },
            )
        }
        composable(
            route = "pair?link={link}",
            arguments = listOf(navArgument("link") { type = NavType.StringType; nullable = true; defaultValue = null }),
        ) { entry ->
            val initial = entry.arguments?.getString("link")
            PairScreen(
                initialLink = initial,
                busy = pairBusy,
                error = pairError,
                onBack = {
                    pairError = null
                    nav.popBackStack()
                },
                onSubmit = { raw, authUser, authPassword ->
                    if (!pairBusy) {
                        pairBusy = true
                        pairError = null
                        scope.launch {
                            runCatching { container.repository.pair(raw, authUser, authPassword) }
                                .onSuccess {
                                    nav.popBackStack("dashboard", inclusive = false)
                                }
                                .onFailure { error ->
                                    pairError = error.message ?: "配对失败"
                                }
                            pairBusy = false
                        }
                    }
                },
            )
        }
        composable("settings") {
            SettingsScreen(
                snapshot = snapshot,
                watchError = watchError,
                onBack = { nav.popBackStack() },
                onUpdateSettings = { settings: AppSettings ->
                    scope.launch { container.repository.updateSettings { settings } }
                },
                onOpenMachine = { machineId -> nav.navigate("machine/$machineId") },
                onRemoveMachine = { machineId ->
                    scope.launch {
                        container.repository.removeMachine(machineId)
                        nav.popBackStack("dashboard", inclusive = false)
                    }
                },
                onClearData = {
                    scope.launch {
                        container.clearAllData()
                        webViewCache.clear()
                        nav.popBackStack("dashboard", inclusive = false)
                    }
                },
                onAddMachine = { nav.navigate("pair") },
            )
        }
        composable(
            route = "machine/{machineId}",
            arguments = listOf(navArgument("machineId") { type = NavType.StringType }),
        ) { entry ->
            val machineId = entry.arguments?.getString("machineId").orEmpty()
            MachineEditorScreen(
                machineId = machineId,
                snapshot = snapshot,
                onBack = { nav.popBackStack() },
                onRenameMachine = { id, label ->
                    scope.launch { container.repository.renameMachine(id, label) }
                },
                onSetInstancePref = { id, instanceId, alias, order ->
                    scope.launch { container.repository.setInstancePref(id, instanceId, alias, order) }
                },
                onSetActiveEndpoint = { id, endpointId ->
                    scope.launch { container.repository.setActiveEndpoint(id, endpointId) }
                },
                onUpdateAuth = { id, user, password ->
                    scope.launch { container.repository.updateMachineAuth(id, user, password) }
                },
                onRemoveMachine = { id ->
                    scope.launch {
                        container.repository.removeMachine(id)
                        nav.popBackStack("dashboard", inclusive = false)
                    }
                },
            )
        }
        composable(
            route = "instance/{machineId}/{instanceId}",
            arguments = listOf(
                navArgument("machineId") { type = NavType.StringType },
                navArgument("instanceId") { type = NavType.StringType },
            ),
        ) { entry ->
            val machineId = entry.arguments?.getString("machineId").orEmpty()
            val instanceId = entry.arguments?.getString("instanceId").orEmpty()
            val machine = snapshot.machine(machineId)
            val instance = snapshot.instance(machineId, instanceId)
            InstanceScreen(
                title = InstanceTitle.format(
                    instanceName = instance?.name,
                    machineLabel = machine?.label,
                    baseUrl = machine?.activeBaseUrl(),
                    tailnetHost = snapshot.statuses[machineId]?.info?.tailnetHost,
                ),
                baseUrl = machine?.activeBaseUrl().orEmpty(),
                sessionKey = "$machineId/$instanceId",
                webViewCache = webViewCache,
                webViewCacheSize = webViewCacheSize,
                permanentUrl = instance?.permanentUrl,
                resolveAccess = { container.repository.resolveAccess(machineId, instanceId) },
                onBack = { nav.popBackStack() },
                authUser = machine?.authUser,
                authPassword = machine?.authPassword,
            )
        }
    }
}
