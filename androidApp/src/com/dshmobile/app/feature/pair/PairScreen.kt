/**
 * 文件作用：扫码配对页，支持相机扫描、剪贴板粘贴和手动输入永久链接。
 */
package com.dshmobile.app.feature.pair

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.dshmobile.app.core.pairing.PairingLinkCodec

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairScreen(
    initialLink: String? = null,
    busy: Boolean,
    error: String?,
    onBack: () -> Unit,
    onSubmit: (String, String?, String?) -> Unit,
) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf(initialLink.orEmpty()) }
    var authUser by rememberSaveable { mutableStateOf("dsh") }
    var authPassword by rememberSaveable { mutableStateOf("") }

    fun submit(value: String = text) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return
        text = trimmed
        onSubmit(trimmed, authUser.trim().ifBlank { null }, authPassword.ifBlank { null })
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("添加机器") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "扫描 DSH 插件卡片上的永久入口二维码，或粘贴链接。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            QrScanner(
                onResult = { result -> submit(result) },
                modifier = Modifier.fillMaxWidth().height(320.dp),
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("配对链接") },
                placeholder = { Text("https://host.tailnet.ts.net/dsh/p/…/") },
                singleLine = false,
                minLines = 2,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
            )
            OutlinedTextField(
                value = authUser,
                onValueChange = { authUser = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("网关用户名") },
                singleLine = true,
            )
            OutlinedTextField(
                value = authPassword,
                onValueChange = { authPassword = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("网关密码（未启用可留空）") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Go,
                ),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        val clip = clipboard?.primaryClip
                        if (clip != null && clip.itemCount > 0) {
                            text = clip.getItemAt(0).coerceToText(context).toString()
                        }
                    },
                ) {
                    Text("从剪贴板粘贴")
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { submit() },
                    enabled = !busy && text.isNotBlank(),
                ) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.height(18.dp))
                    } else {
                        Text("连接")
                    }
                }
            }
            if (PairingLinkCodec.isPairingLink(text)) {
                Text(
                    "链接格式有效，连接时会向 helper 验证配对密钥。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else if (text.isNotBlank()) {
                Text(
                    "链接需要形如 https://host/dsh/p/<密钥>/ 的永久入口。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (!error.isNullOrBlank()) {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Tailscale 内网入口需要先连接同一账号；公网入口不需要。网关密码只会在首次添加时输入一次，并保存在本机加密存储中。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
