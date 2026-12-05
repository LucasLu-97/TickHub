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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun LoginScreen(state: LoginUiState, vm: AuthViewModel, configured: Boolean) {
    val context = LocalContext.current
    val lang by L10n.lang.collectAsState()
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("TickHub", style = MiuixTheme.textStyles.title1)
        Spacer(Modifier.height(8.dp))
        Text(
            t("用 GitHub 登录，把手机变成 Actions 调度中心"),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        TextButton(
            text = if (lang == L10n.Lang.EN) "中文" else "English",
            onClick = { vm.setLanguage(if (lang == L10n.Lang.EN) L10n.Lang.ZH else L10n.Lang.EN) },
        )
        Spacer(Modifier.height(24.dp))

        if (!configured) {
            Card(
                colors = CardDefaults.defaultColors(
                    color = MiuixTheme.colorScheme.errorContainer,
                    contentColor = MiuixTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text(
                    t("GitHub Client ID 未注入，请联系开发者。"),
                    modifier = Modifier.padding(16.dp),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onErrorContainer,
                )
            }
            return@Column
        }

        val statusText = if (state.statusKey != null) tFormat(state.statusKey!!, state.statusArgs) else t(state.status)
        LaunchedEffect(state.statusKey) {
            if (state.statusKey == null) return@LaunchedEffect
            Toast.makeText(context, statusText, Toast.LENGTH_SHORT).show()
            vm.consumeStatusKey()
        }

        val errorText = state.errorKey?.let { tFormat(it, state.errorArgs) } ?: state.error?.let { t(it) }
        if (errorText != null) {
            Spacer(Modifier.height(16.dp))
            Text(
                errorText,
                color = MiuixTheme.colorScheme.error,
                style = MiuixTheme.textStyles.body2,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.startDeviceFlow() }, colors = ButtonDefaults.buttonColorsPrimary()) {
                Text(t("重试"))
            }
        } else if (state.userCode != null) {
            val code = state.userCode!!
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("在浏览器输入此设备码"), style = MiuixTheme.textStyles.title4)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        code,
                        style = MiuixTheme.textStyles.title2.copy(fontFamily = FontFamily.Monospace),
                        color = MiuixTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        copyToClipboard(context, code)
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            Toast.makeText(context, L10n.tNow("设备码已复制"), Toast.LENGTH_SHORT).show()
                        }
                    }) { Text(t("复制设备码")) }
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val uri = state.verificationUri ?: "https://github.com/login/device"
                            if (!openBrowser(context, uri)) {
                                Toast.makeText(
                                    context,
                                    L10n.tNow("未找到浏览器，请手动访问 github.com/login/device"),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColorsPrimary(),
                    ) { Text(t("打开 GitHub 授权页面")) }
                    Spacer(Modifier.height(8.dp))
                    SelectionContainer {
                        Text(
                            t("授权地址：") + (state.verificationUri ?: "https://github.com/login/device"),
                            style = MiuixTheme.textStyles.footnote1,
                            textAlign = TextAlign.Center,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    if (state.loading) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.padding(8.dp))
                            Text(
                                statusText,
                                style = MiuixTheme.textStyles.footnote1,
                                textAlign = TextAlign.Center,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                    } else if (statusText.isNotBlank()) {
                        Text(
                            statusText,
                            style = MiuixTheme.textStyles.footnote1,
                            textAlign = TextAlign.Center,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t("授权页面显示「GitHub CLI」属正常现象——TickHub 使用 GitHub 官方公开登录方式，请放心授权。"),
                        style = MiuixTheme.textStyles.footnote2,
                        textAlign = TextAlign.Center,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { vm.startDeviceFlow() },
                    modifier = Modifier.weight(1f),
                ) { Text(t("重新获取设备码")) }
                Button(
                    onClick = { vm.cancelDeviceFlow() },
                    modifier = Modifier.weight(1f),
                ) { Text(t("取消")) }
            }
        } else {
            Button(
                onClick = { vm.startDeviceFlow() },
                enabled = !state.loading,
                colors = ButtonDefaults.buttonColorsPrimary(),
            ) {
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
