package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.luxxcas.tickhub.util.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    var logText by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    // File IO must not run on the main thread during composition.
    LaunchedEffect(Unit) { logText = withContext(Dispatchers.IO) { AppLogger.readAll() } }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun reloadLogs() {
        scope.launch { logText = withContext(Dispatchers.IO) { AppLogger.readAll() } }
    }
    // Render only the tail of a long file; export/copy still uses the full text.
    val visibleText = remember(logText) { logText.lines().takeLast(500).joinToString("\n") }

    androidx.compose.material3.Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            androidx.compose.material3.TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background
                ),
                title = { Text(t("调试日志")) },
                navigationIcon = {
                    if (onBack != null) {
                        androidx.compose.material3.IconButton(onClick = onBack, modifier = androidx.compose.ui.Modifier.semantics { contentDescription = com.luxxcas.tickhub.util.L10n.tNow("返回") }) {
                            Text("←", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            )
        }
    ) { pad ->
    Column(modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp).padding(top = 4.dp)) {
        Text(t("记录闹钟注册/触发、网络等待、dispatch 全过程，可导出分析故障"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(t("日志可能包含用户名和私有仓库名，分享前请检查"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))

        Row {
            Button(onClick = { reloadLogs() }, modifier = Modifier.weight(1f).padding(end = 4.dp)) { Text(t("刷新")) }
            OutlinedButton(onClick = {
                copyToClipboard(context, logText)
                // Android 13+ 系统自带复制成功提示，跳过应用 Toast 避免双重提示
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, com.luxxcas.tickhub.util.L10n.tNow("日志已复制，可粘贴发送"), Toast.LENGTH_SHORT).show()
                }
            }, modifier = Modifier.weight(1f).padding(start = 4.dp)) { Text(t("复制全部")) }
        }
        Spacer(Modifier.height(8.dp))
        Row {
            OutlinedButton(onClick = { shareLogFile(context) }, modifier = Modifier.weight(1f).padding(end = 4.dp)) { Text(t("分享日志文件")) }
            OutlinedButton(onClick = {
                AppLogger.clear()
                reloadLogs()
                Toast.makeText(context, com.luxxcas.tickhub.util.L10n.tNow("已清空"), Toast.LENGTH_SHORT).show()
            }, modifier = Modifier.weight(1f).padding(start = 4.dp)) { Text(t("清空")) }
        }
        Spacer(Modifier.height(12.dp))

        Text(
            visibleText,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(scroll)
                .horizontalScroll(rememberScrollState())
        )
    }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("TickHub debug log", text))
}

private fun shareLogFile(context: Context) {
    val file = AppLogger.getFile()
    if (file == null || !file.exists()) {
        Toast.makeText(context, com.luxxcas.tickhub.util.L10n.tNow("暂无日志文件"), Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, com.luxxcas.tickhub.util.L10n.tNow("TickHub 调试日志"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, com.luxxcas.tickhub.util.L10n.tNow("分享日志")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        Toast.makeText(context, com.luxxcas.tickhub.util.L10n.tNow("分享失败：") + e.message, Toast.LENGTH_SHORT).show()
    }
}
