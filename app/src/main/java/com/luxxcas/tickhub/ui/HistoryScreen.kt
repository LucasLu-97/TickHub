package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t
import com.luxxcas.tickhub.util.tFormat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.luxxcas.tickhub.data.TriggerLog
import com.luxxcas.tickhub.data.TriggerStatus
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

// DateTimeFormatter 线程安全，可跨重组/后台线程复用，替代非线程安全的 SimpleDateFormat
private val fmt: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
private fun formatEpoch(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault()).format(fmt)

@Composable
fun HistoryScreen(vm: HistoryViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val logs by vm.logs.collectAsState(initial = emptyList())
    var multiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    // 选中集合随 logs 收敛：已删除记录残留的 id 不再算进全选判断与批量删除
    val selectedLogIds by remember(logs, selectedIds) {
        derivedStateOf { selectedIds.filter { id -> logs.any { it.id == id } }.toSet() }
    }

    Scaffold(
        containerColor = MiuixTheme.colorScheme.background,
        topBar = {
            SmallTopAppBar(
                color = MiuixTheme.colorScheme.background,
                title = t("触发历史"),
                actions = {
                    if (multiSelect) {
                        TextButton(
                            text = t("全选"),
                            onClick = {
                                com.luxxcas.tickhub.util.Haptics.tick(context)
                                selectedIds = if (selectedLogIds.size == logs.size) emptySet() else logs.map { it.id }.toSet()
                            },
                        )
                        TextButton(
                            text = t("删除"),
                            onClick = {
                                com.luxxcas.tickhub.util.Haptics.tick(context)
                                selectedLogIds.forEach { vm.deleteLog(it) }
                                selectedIds = emptySet(); multiSelect = false
                            },
                        )
                        TextButton(
                            text = t("取消"),
                            onClick = { com.luxxcas.tickhub.util.Haptics.tick(context); multiSelect = false; selectedIds = emptySet() },
                        )
                    }
                }
            )
        }
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)) {
            Text(t("最近 ") + "${logs.size}" + t(" 条记录"), style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(Modifier.height(12.dp))

            if (logs.isEmpty()) {
                Text(t("还没有触发记录。创建规则并到点后，记录会显示在这里。"), color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 88.dp)
            ) {
                items(logs, key = { it.id }) { log ->
                    SwipeableCard(
                        modifier = Modifier.fillMaxWidth(),
                        onDelete = { vm.deleteLog(log.id) },
                        onClick = {
                            if (multiSelect) {
                                selectedIds = if (selectedLogIds.contains(log.id)) selectedIds - log.id else selectedIds + log.id
                            }
                        },
                        onSelect = { sel ->
                            multiSelect = true
                            selectedIds = if (sel) selectedIds + log.id else selectedIds - log.id
                        },
                        selected = selectedLogIds.contains(log.id),
                        autoSelected = multiSelect && selectedLogIds.contains(log.id),
                        // history is timeline-ordered: no drag handle passed, so cards never
                        // enter SwipeableCard's dragging/dim state (长按只滑动不拖拽)
                        content = { LogCardContent(log) }
                    )
                }
            }
        }
    }
}

@Composable
private fun LogCardContent(log: TriggerLog) {
    val (label, color) = if (log.tracking) {
        t("执行中") to MiuixTheme.colorScheme.secondary
    } else when (log.status) {
        TriggerStatus.SUCCESS -> t("成功") to MiuixTheme.colorScheme.primary
        TriggerStatus.MAKEUP -> t("补触发") to MiuixTheme.colorScheme.secondary
        TriggerStatus.FAILED -> t("失败") to MiuixTheme.colorScheme.error
        TriggerStatus.SKIPPED -> t("跳过") to MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        androidx.compose.foundation.layout.Row {
            val names = log.workflowNames.ifEmpty { listOfNotNull(log.workflowName.takeIf { it.isNotBlank() }) }
            Text(
                if (names.isEmpty()) t("工作流") else names.joinToString(t("、")),
                style = MiuixTheme.textStyles.subtitle,
                modifier = Modifier.weight(1f)
            )
            Text(label, color = color, style = MiuixTheme.textStyles.subtitle)
        }
        if (log.repoFullName.isNotBlank()) {
            Text(log.repoFullName.split("/").lastOrNull() ?: log.repoFullName, style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Spacer(Modifier.height(4.dp))
        Text(t("计划：") + formatEpoch(log.plannedAt), style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            log.firedAt?.let { Text(t("实际：") + formatEpoch(it), style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.weight(1f)) }
                ?: Spacer(Modifier.weight(1f))
            if (log.tracking) {
                // plain live-growing duration text — no spinner on history cards
                ElapsedText(startAt = log.firedAt ?: log.plannedAt, prefix = t("耗时 "))
            } else if (log.durationMs > 0) {
                val s = log.durationMs / 1000
                Text(
                    t("耗时 ") + "${(s / 60).toString().padStart(2, '0')}m${(s % 60).toString().padStart(2, '0')}s",
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.primary
                )
            }
        }
        log.errorMessage?.let {
            val shown = if (log.errorKey != null) tFormat(log.errorKey!!, log.errorArgs) else t(it)
            Text(shown, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
        }
    }
}
