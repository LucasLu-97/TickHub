package com.luxxcas.tickhub.ui

import android.widget.Toast
import com.luxxcas.tickhub.util.t
import com.luxxcas.tickhub.util.tFormat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.luxxcas.tickhub.data.Rule
import com.luxxcas.tickhub.data.RuleStatus
import com.luxxcas.tickhub.data.RuleType
import com.luxxcas.tickhub.data.WorkflowItem
import com.luxxcas.tickhub.domain.RuleEngine
import com.luxxcas.tickhub.util.Haptics
import java.time.LocalDate
import java.util.UUID

private val WEEKDAY_LABELS = mapOf(1 to "一", 2 to "二", 3 to "三", 4 to "四", 5 to "五", 6 to "六", 7 to "日")

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun RuleEditScreen(
    workflows: List<WorkflowItem>,
    repoNames: Map<Long, String>,
    existing: Rule?,
    onSave: (List<Rule>) -> Unit,
    onCancel: () -> Unit
) {
    val context = LocalContext.current
    var selectedIds by remember {
        mutableStateOf(existing?.resolvedWorkflowIds()?.toSet() ?: emptySet())
    }
    var type by remember { mutableStateOf(existing?.type ?: RuleType.DAILY) }
    var timeSlots by remember {
        mutableStateOf(
            (existing?.timeSlots?.ifEmpty { listOf("%02d:%02d".format(existing.hour, existing.minute)) }
                ?: listOf("08:00")).distinct().sorted() // 历史重复/乱序数据统一归一化
        )
    }
    var onceDate by remember { mutableStateOf(existing?.onceDate ?: RuleEngine.formatDate(LocalDate.now().plusDays(1))) }
    var selectedDays by remember { mutableStateOf(existing?.weekdays ?: listOf(1)) }
    var interval by remember { mutableStateOf(existing?.intervalDays ?: 7) }
    var startDate by remember { mutableStateOf(existing?.startDate ?: RuleEngine.formatDate(LocalDate.now())) }
    var driftMinutes by remember { mutableStateOf(existing?.driftMinutes ?: 0) }
    var errorKey by remember { mutableStateOf<String?>(null) }
    var errorArgs by remember { mutableStateOf<List<String>>(emptyList()) }
    // 任何输入变更都清掉上一次的校验错误，避免提示与当前内容不符
    fun clearError() { errorKey = null; errorArgs = emptyList() }
    val retryClearedHint = t("工作流集合已变更，重试状态已清除")

    var editingSlotIndex by remember { mutableStateOf<Int?>(null) }
    var showInterval by remember { mutableStateOf(false) }
    var showDate by remember { mutableStateOf(false) }
    var dateTarget by remember { mutableStateOf("once") }

    // editing shows only the repo this rule belongs to; creating shows all
    // 旧规则可能没有 repoId（=0）：用规则内的工作流反查所属仓库作为兜底
    val rawRepoId = existing?.repoId ?: 0L
    val editRepoId = if (rawRepoId == 0L && existing != null) {
        workflows.firstOrNull { it.id in existing.resolvedWorkflowIds() }?.repoId ?: 0L
    } else rawRepoId
    val visibleWorkflows = if (existing != null) workflows.filter { it.repoId == editRepoId } else workflows
    val grouped = visibleWorkflows.groupBy { it.repoId }
    var expandedRepo by remember {
        mutableStateOf<Long?>(if (existing != null) editRepoId else null)
    }
    @Composable
    fun repoLabel(id: Long) = (repoNames[id] ?: "${t("仓库 ")}$id").split("/").lastOrNull() ?: "${t("仓库 ")}$id"

    Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).padding(top = 40.dp, bottom = 120.dp)) {
        Text(if (existing == null) t("新建触发规则") else t("编辑触发规则"), style = MiuixTheme.textStyles.title2)
        Spacer(Modifier.height(16.dp))

        Text(t("① 选择仓库（点开后勾选工作流，可多选）"), style = MiuixTheme.textStyles.title4)
        Spacer(Modifier.height(8.dp))
        if (grouped.isEmpty()) {
            Text(t("还没有纳管的工作流。请先在「仓库」页勾选工作流。"), color = MiuixTheme.colorScheme.error)
        }
        grouped.forEach { (repoId, wfs) ->
            ArrowText(
                text = "${repoLabel(repoId)}  (${wfs.size})",
                expanded = expandedRepo == repoId,
                onClick = {
                    clearError()
                    expandedRepo = if (expandedRepo == repoId) null else repoId
                },
            )
            if (expandedRepo == repoId) {
                wfs.chunked(2).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { wf ->
                            ChoiceChip(
                                text = wf.name,
                                selected = selectedIds.contains(wf.id),
                                onClick = {
                                    clearError()
                                    selectedIds = if (selectedIds.contains(wf.id)) selectedIds - wf.id else selectedIds + wf.id
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(2 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        Text(t("② 触发时间（可添加多个时段）"), style = MiuixTheme.textStyles.title4)
        Spacer(Modifier.height(8.dp))
        timeSlots.forEachIndexed { idx, slot ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                Text(t("时间") + " ${idx + 1}: $slot", style = MiuixTheme.textStyles.body1)
                Spacer(Modifier.width(4.dp))
                ActionText(
                    text = t("修改"),
                    onClick = { clearError(); editingSlotIndex = idx },
                )
                if (timeSlots.size > 1) {
                    ActionText(
                        text = t("移除"),
                        onClick = {
                            clearError()
                            timeSlots = timeSlots.filterIndexed { i, _ -> i != idx }.distinct().sorted()
                        },
                    )
                }
            }
        }
        // 23 点后不再回绕成 00:00：最后一个时段已到 23 点时禁用新增。
        val canAddSlot = (timeSlots.map { parseHour(it) }.maxOrNull() ?: -1) < 23
        ActionText(
            text = t("＋ 添加时间段"),
            onClick = {
                clearError()
                val nextHour = (timeSlots.map { parseHour(it) }.maxOrNull() ?: -1) + 1
                if (nextHour in 0..23) {
                    timeSlots = (timeSlots + "${nextHour.toString().padStart(2, '0')}:00").distinct().sorted()
                }
            },
            enabled = canAddSlot,
            modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(16.dp))

        Text(t("③ 重复周期"), style = MiuixTheme.textStyles.title4)
        Spacer(Modifier.height(8.dp))
        // FlowRow: chips size to their own text and wrap only when needed,
        // so long translations never get squeezed into two-line chips.
        FlowRow(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            RuleType.entries.filter { it != RuleType.WEEKDAYS }.forEach { tp ->
                ChoiceChip(
                    text = t(RULE_TYPE_LABELS[tp] ?: tp.name),
                    selected = type == tp,
                    onClick = { clearError(); type = tp },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            t("需打开「中国法定节假日」，目前仅匹配中国地区法定日"),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        when (type) {
            RuleType.ONCE -> {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("日期：") + onceDate, style = MiuixTheme.textStyles.body1)
                    Spacer(Modifier.width(4.dp))
                    ActionText(text = t("修改"), onClick = { clearError(); dateTarget = "once"; showDate = true })
                }
            }
            RuleType.WEEKLY -> {
                Spacer(Modifier.height(10.dp))
                Text(t("选择星期（可多选）"), style = MiuixTheme.textStyles.subtitle)
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
                ) {
                    (1..7).forEach { d ->
                        ChoiceChip(
                            text = t(WEEKDAY_LABELS[d] ?: d.toString()),
                            selected = selectedDays.contains(d),
                            onClick = {
                                clearError()
                                selectedDays = if (selectedDays.contains(d)) selectedDays - d else selectedDays + d
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            RuleType.EVERY_N_DAYS -> {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("每隔 ") + "$interval" + t(" 天（1=每天）"), style = MiuixTheme.textStyles.body1)
                    Spacer(Modifier.width(4.dp))
                    ActionText(text = t("修改"), onClick = { clearError(); showInterval = true })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(t("起始日期：") + startDate, style = MiuixTheme.textStyles.body1)
                    Spacer(Modifier.width(4.dp))
                    ActionText(text = t("修改"), onClick = { clearError(); dateTarget = "start"; showDate = true })
                }
            }
            else -> Unit
        }
        Spacer(Modifier.height(16.dp))

        Text(t("④ 随机漂移（规避签到规律检测）"), style = MiuixTheme.textStyles.title4)
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            listOf(0, 10, 30, 60).forEach { d ->
                ChoiceChip(
                    text = if (d == 0) t("不漂移") else "$d" + t("分"),
                    selected = driftMinutes == d,
                    onClick = { clearError(); driftMinutes = d },
                )
            }
        }
        Spacer(Modifier.height(24.dp))

        errorKey?.let { key -> Text(tFormat(key, errorArgs), color = MiuixTheme.colorScheme.error) }
        Row(modifier = Modifier.fillMaxWidth()) {
            AppButton(onClick = {
                Haptics.tick(context)
                clearError()
                when {
                    selectedIds.isEmpty() -> errorKey = "请至少勾选一个工作流"
                    type == RuleType.WEEKLY && selectedDays.isEmpty() -> errorKey = "请至少选择一个星期"
                    // Reject past dates AND today-with-all-slots-elapsed: the latter
                    // would be saved ENABLED with no alarm and never fire (zombie).
                    type == RuleType.ONCE && !RuleEngine.onceDateValid(
                        onceDate, timeSlots, java.time.LocalDateTime.now()
                    ) -> errorKey = "一次性规则的日期或时间已过，请选择未来的时间"
                    else -> {
                        val chosen = workflows.filter { selectedIds.contains(it.id) }
                        // visibleWorkflows 可能为空但 selectedIds 非空（旧规则 / 工作流已被取消纳管）：
                        // 此时 chosen 为空，必须给出明确错误，不能静默关闭。
                        if (chosen.isEmpty()) {
                            errorKey = "所选工作流不可用，请返回仓库页重新勾选"
                        } else {
                            val originalIds = existing?.resolvedWorkflowIds()?.toSet() ?: emptySet()
                            // 按仓库拆分原始 workflowIds：多仓库规则里每个仓库只拿自己的子集，
                            // 不能拿全量 originalIds 去和各仓库分组比较，否则会误清 retry。
                            val originalByRepo = workflows.filter { it.id in originalIds }
                                .groupBy { it.repoId }
                                .mapValues { (_, wfs) -> wfs.map { it.id }.toSet() }
                            // split by repo: one rule per repo, each with its own workflows
                            val grouped = chosen.groupBy { it.repoId }
                            // 所有分组的并集才是当前完整工作流集合，用它和原始全集比较
                            val currentIds = chosen.map { it.id }.toSet()
                            val workflowSetChanged = existing != null && currentIds != originalIds
                            val rules = grouped.map { (repoId, wfs) ->
                                // 只与本仓库原始子集比较：没变则原样保留，避免改个名称
                                // （或编辑多仓库规则中的其它仓库）把重试状态清掉。
                                val retryChanged = existing != null &&
                                    wfs.map { it.id }.toSet() != (originalByRepo[repoId] ?: emptySet<Long>())
                                // ONCE 规则改到未来日期后重新启用，否则 COMPLETED 永远不会再触发。
                                val status = if (type == RuleType.ONCE &&
                                    existing?.status == RuleStatus.COMPLETED &&
                                    RuleEngine.parseDate(onceDate)?.isAfter(LocalDate.now()) == true
                                ) RuleStatus.ENABLED else existing?.status ?: RuleStatus.ENABLED
                                Rule(
                                    id = UUID.randomUUID().toString(),
                                    workflowId = wfs.first().id,
                                    workflowIds = wfs.map { it.id },
                                    workflowName = wfs.first().name,
                                    workflowNames = wfs.map { it.name },
                                    repoFullName = repoNames[repoId] ?: "",
                                    repoId = repoId,
                                    type = type,
                                    hour = parseHour(timeSlots.first()),
                                    minute = parseMinute(timeSlots.first()),
                                    timeSlots = timeSlots,
                                    onceDate = if (type == RuleType.ONCE) onceDate else null,
                                    weekdays = if (type == RuleType.WEEKLY) selectedDays.sorted() else emptyList(),
                                    intervalDays = if (type == RuleType.EVERY_N_DAYS) interval else 7,
                                    startDate = if (type == RuleType.EVERY_N_DAYS) startDate else null,
                                    driftMinutes = driftMinutes,
                                    // Editing a DISABLED/COMPLETED rule must not
                                    // silently re-enable it and arm an alarm.
                                    status = status,
                                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                                    retryAt = if (retryChanged) null else existing?.retryAt,
                                    retryPlannedAt = if (retryChanged) null else existing?.retryPlannedAt,
                                    retryFailedWfIds = if (retryChanged) emptyList() else existing?.retryFailedWfIds ?: emptyList()
                                )
                            }
                            if (workflowSetChanged) {
                                Toast.makeText(context, retryClearedHint, Toast.LENGTH_SHORT).show()
                            }
                            onSave(rules)
                        }
                    }
                }
            },
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColorsPrimary(),
        ) { Text(t("保存")) }
            Spacer(Modifier.width(16.dp))
            AppButton(onClick = { Haptics.tick(context); onCancel() }, modifier = Modifier.weight(1f)) { Text(t("取消")) }
        }
    }

    editingSlotIndex?.let { idx ->
        TimePickerDialog(
            initial = timeSlots[idx],
            onConfirm = { v ->
                clearError()
                timeSlots = timeSlots.mapIndexed { i, s -> if (i == idx) v else s }.distinct().sorted()
                editingSlotIndex = null
            },
            onDismiss = { editingSlotIndex = null }
        )
    }
    if (showInterval) IntervalDialog(interval, { clearError(); interval = it; showInterval = false }, { showInterval = false })
    if (showDate) {
        DatePickerDialog(if (dateTarget == "once") onceDate else startDate, { v ->
            clearError()
            if (dateTarget == "once") onceDate = v else startDate = v
            showDate = false
        }, { showDate = false })
    }
}

private fun parseHour(slot: String) = slot.split(":").getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
private fun parseMinute(slot: String) = slot.split(":").getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
