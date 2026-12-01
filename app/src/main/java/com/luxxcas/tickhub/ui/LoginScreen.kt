package com.luxxcas.tickhub.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.luxxcas.tickhub.util.L10n
import com.luxxcas.tickhub.util.t
import com.luxxcas.tickhub.util.tFormat

@Composable
fun LoginScreen(state: LoginUiState, vm: AuthViewModel, configured: Boolean) {
    val context = LocalContext.current
    val lang by L10n.lang.collectAsState()
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text("TickHub", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(8.dp))
        Text(
            t("用 GitHub 登录，把手机变成 Actions 调度中心"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(8.dp))
        // language switch — visible on the very first screen for non-Chinese users
        TextButton(onClick = { vm.setLanguage(if (lang == L10n.Lang.EN) L10n.Lang.ZH else L10n.Lang.EN) }) {
            Text(if (lang == L10n.Lang.EN) "中文" else "English")
        }
        Spacer(Modifier.height(24.dp))

        if (!configured) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(
                    t("GitHub Client ID 未注入，请联系开发者。"),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer
                )
            }
            return@Column
        }

        // statusKey 是一次性提示：展示后立刻消费，避免语言切换/重组时旧提示
        // 一直留在状态里反复出现（状态冻结）。必须放在分支外，登录成功时
        // 设备码卡片会消失，分支内的 effect 来不及执行。
        val statusText = if (state.statusKey != null) tFormat(state.statusKey!!, state.statusArgs) else t(state.status)
        LaunchedEffect(state.statusKey) {
            if (state.statusKey == null) return@LaunchedEffect
            Toast.makeText(context, statusText, Toast.LENGTH_SHORT).show()
            vm.consumeStatusKey()
        }

        // status 与 error 互斥渲染：终态只保留一个重试入口
        val errorText = state.errorKey?.let { tFormat(it, state.errorArgs) } ?: state.error?.let { t(it) }
        if (errorText != null) {
            Spacer(Modifier.height(16.dp))
            Text(errorText, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.startDeviceFlow() }) { Text(t("重试")) }
        } else if (state.userCode != null) {
            val code = state.userCode!!
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("在浏览器输入此设备码"), style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(12.dp))
                    // 大字体下设备码可能超出屏宽：允许横向滚动，不再换行把码拆散
                    Text(
                        code,
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton(onClick = {
                        copyToClipboard(context, code)
                        // Android 13+ 系统自带复制成功提示，跳过应用 Toast 避免双重提示
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            Toast.makeText(context, L10n.tNow("设备码已复制"), Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text(t("复制设备码"))
                    }
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        val uri = state.verificationUri ?: "https://github.com/login/device"
                        if (!openBrowser(context, uri)) {
                            Toast.makeText(context, L10n.tNow("未找到浏览器，请手动访问 github.com/login/device"), Toast.LENGTH_LONG).show()
                        }
                    }) {
                        Text(t("打开 GitHub 授权页面"))
                    }
                    Spacer(Modifier.height(8.dp))
                    // 浏览器打不开时，用户可手动复制此地址访问
                    SelectionContainer {
                        Text(
                            t("授权地址：") + (state.verificationUri ?: "https://github.com/login/device"),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    if (state.loading) {
                        // 轮询 spinner 只在 loading=true 时显示
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.padding(8.dp))
                            Text(statusText, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else if (statusText.isNotBlank()) {
                        Text(statusText, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t("授权页面显示「GitHub CLI」属正常现象——TickHub 使用 GitHub 官方公开登录方式，请放心授权。"),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            // 设备码态（非终态）才提供取消/换码；与错误终态、初始入口保持互斥
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.startDeviceFlow() }, modifier = Modifier.weight(1f)) { Text(t("重新获取设备码")) }
                OutlinedButton(onClick = { vm.cancelDeviceFlow() }, modifier = Modifier.weight(1f)) { Text(t("取消")) }
            }
        } else {
            Button(onClick = { vm.startDeviceFlow() }, enabled = !state.loading) {
                if (state.loading) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.padding(4.dp))
                }
                Text(if (state.loading) t("正在请求设备码…") else t("用 GitHub 登录"))
            }
        }
    }
}

private fun openBrowser(context: Context, url: String): Boolean = runCatching {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
}.getOrDefault(false)

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("TickHub device code", text))
}
