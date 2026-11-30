package com.lucas.tickhub.ui

import com.lucas.tickhub.util.t

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import com.lucas.tickhub.data.Rule
import com.lucas.tickhub.data.RuleStatus
import com.lucas.tickhub.data.RuleType
import com.lucas.tickhub.domain.RuleEngine
import com.lucas.tickhub.util.Haptics
import sh.calvin.reorderable.ReorderableItem

@Suppress("DEPRECATION")
private val TYPE_LABELS = mapOf(
    RuleType.ONCE to "单次",
    RuleType.DAILY to "每天",
    RuleType.WEEKLY to "每周",
    RuleType.LEGAL_WORKDAY to "法定工作日",
    RuleType.LEGAL_HOLIDAY to "法定节假日",
    RuleType.EVERY_N_DAYS to "每隔X天",
    RuleType.WEEKDAYS to "法定工作日"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RulesScreen(vm: RuleViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val rules by vm.rules.collectAsState(initial = emptyList())
    val snapshot by vm.snapshot.collectAsState(initial = com.lucas.tickhub.data.ScanSnapshot())
    val running by vm.runningExecutions.collectAsState(initial = emptyMap())
    val showExec by vm.showExecutionStatusFlow.collectAsState()

    var editing by remember { mutableStateOf<Rule?>(null) }
    var creating by remember { mutableStateOf(false) }
    var multiSelect by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var confirmTrigger by remember { mutableStateOf<Rule?>(null) }
    val orders by vm.orders.collectAsState()
    val savedRuleOrder = orders["rules"] ?: emptyList()
    val savedRepoOrder = orders["repos"] ?: emptyList()
    // 本地拖拽顺序只在 DataStore 回写前临时覆盖；savedRuleOrder 一变 remember
    // 自动失效，不再用 LaunchedEffect 把 Flow 数据镜像进 mutableState。
    var localOrder by remember(savedRuleOrder) { mutableStateOf<List<String>?>(null) }
    val orderedRules by remember(rules, savedRuleOrder) {
        derivedStateOf {
            val ordered = vm.applyOrder(rules, savedRuleOrder) { it.id }
            val override = localOrder
            if (override.isNullOrEmpty()) ordered
            else {
                val byId = ordered.associateBy { it.id }
                override.mapNotNull { byId[it] } + ordered.filter { it.id !in override }
            }
        }
    }
    // 分组 key 用 repoId（老数据回退 fullName），避免不同 owner 的同名仓库被合并；
    // fullName 只用来显示短名。
    fun groupKeyOf(rule: com.lucas.tickhub.data.Rule): String =
        if (rule.repoId != 0L) "id:${rule.repoId}" else "name:${rule.repoFullName}"

    @Composable
    fun groupNameOf(rule: com.lucas.tickhub.data.Rule): String =
        rule.repoFullName.split("/").lastOrNull().takeUnless { it.isNullOrBlank() } ?: t("未分类")

    // remember 包裹：避免每次重组生成新的 List 实例导致下游 groups 反复重算
    val repoKeyOrder = remember(snapshot.repos, savedRepoOrder) {
        vm.applyOrder(snapshot.repos, savedRepoOrder) { it.id.toString() }
            .map { "id:${it.id}" }
    }

    // Group rules by repo, ordered by the repo page's saved order.
    // Each group gets its OWN LazyColumn + Reorderable state, so a card physically
    // cannot leave its group — no cross-group ghost animation at all.
    val groups = remember(orderedRules, repoKeyOrder) {
        val g = linkedMapOf<String, List<com.lucas.tickhub.data.Rule>>()
        val raw = orderedRules.groupBy { groupKeyOf(it) }
        repoKeyOrder.forEach { raw[it]?.let { v -> g[it] = v } }
        raw.forEach { (k, v) -> if (!g.containsKey(k)) g[k] = v }
        g
    }

    val selectedWorkflows = snapshot.workflows.filter { it.selected }
    val repoNames = snapshot.repos.associateBy { it.id }

    if (creating || editing != null) {
        RuleEditScreen(
            workflows = selectedWorkflows,
            repoNames = repoNames.mapValues { it.value.fullName },
            existing = editing,
            onSave = { rules ->
                // editing a single-repo rule keeps its id; multi-repo splits get fresh ids
                val finalRules = if (editing != null && rules.size == 1) {
                    listOf(rules.first().copy(id = editing!!.id))
                } else rules
                finalRules.forEach { vm.saveRule(it) }
                if (editing != null && rules.size > 1) vm.deleteRule(editing!!.id)
                creating = false; editing = null
            },
            onCancel = { creating = false; editing = null }
        )
        return
    }

    confirmTrigger?.let { ruleToTrigger ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmTrigger = null },
            title = { Text(t("确认立即触发")) },
            text = { Text(t("将立即触发「") + ruleToTrigger.workflowNames.joinToString(t("、")).ifBlank { ruleToTrigger.workflowName } + t("」，确定继续？")) },
            confirmButton = {
                TextButton(onClick = { Haptics.tick(context); vm.triggerNow(ruleToTrigger); confirmTrigger = null }) { Text(t("确认触发")) }
            },
            dismissButton = { TextButton(onClick = { Haptics.tick(context); confirmTrigger = null }) { Text(t("取消")) } }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            androidx.compose.material3.TopAppBar(
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(t("触发规则"))
                        if (showExec && running.isNotEmpty()) {
                            Spacer(Modifier.padding(6.dp))
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        }
                    }
                },
                actions = {
                    if (multiSelect) {
                        TextButton(onClick = {
                            Haptics.tick(context)
                            selectedIds = if (selectedIds.size == rules.size) emptySet() else rules.map { it.id }.toSet()
                        }) { Text(t("全选")) }
                        TextButton(onClick = {
                            Haptics.tick(context)
                            selectedIds.forEach { vm.deleteRule(it) }
                            selectedIds = emptySet(); multiSelect = false
                        }) { Text(t("删除")) }
                        TextButton(onClick = { Haptics.tick(context); multiSelect = false; selectedIds = emptySet() }) { Text(t("取消")) }
                    } else {
                        val newRuleLabel = t("新建规则")
                        androidx.compose.material3.IconButton(onClick = { Haptics.tick(context); creating = true }, enabled = selectedWorkflows.isNotEmpty(), modifier = androidx.compose.ui.Modifier.semantics { contentDescription = newRuleLabel }) {
                            Text("＋", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(modifier = Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp)) {
        if (selectedWorkflows.isEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text(t("请先在「仓库」页勾选要纳管的工作流，再来创建规则。"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (rules.isEmpty()) {
            // 已勾选工作流但还没有规则时给出明确空态，避免页面看起来坏了
            Spacer(Modifier.height(16.dp))
            Text(t("还没有规则，点击右上角 ＋ 新建规则。"), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .padding(bottom = 88.dp)
        ) {
            groups.forEach { (_, groupRules) ->
                Text(
                    groupNameOf(groupRules.first()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp)
                )
                RuleGroupList(
                    rules = groupRules,
                    context = context,
                    multiSelect = multiSelect,
                    selectedIds = selectedIds,
                    onSelect = { id, sel ->
                        multiSelect = true
                        selectedIds = if (sel) selectedIds + id else selectedIds - id
                    },
                    onClickRule = { id ->
                        selectedIds = if (selectedIds.contains(id)) selectedIds - id else selectedIds + id
                    },
                    onDelete = { vm.deleteRule(it) },
                    onToggle = { vm.setRuleEnabled(it.first, it.second) },
                    onEdit = { editing = it },
                    onTriggerNow = { confirmTrigger = it },
                    showExec = showExec,
                    running = running,
                    onReorder = { newGroupRules ->
                        // splice this group's new order back into the global orderedRules
                        val idSet = groupRules.map { it.id }.toSet()
                        var cursor = 0
                        val newIds = orderedRules.map { r ->
                            if (r.id in idSet) newGroupRules.getOrNull(cursor++)?.id ?: r.id else r.id
                        }
                        localOrder = newIds
                        vm.saveOrder("rules", newIds)
                    }
                )
            }
        }
        }
    }
}

@Composable
private fun RuleCardContent(rule: Rule, onToggle: (Boolean) -> Unit, onEdit: () -> Unit, onTriggerNow: () -> Unit, runningStart: Long? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        val names = rule.workflowNames.ifEmpty { listOf(rule.workflowName.ifBlank { t("工作流 #") + "${rule.workflowId}" }) }
        Text(names.joinToString(t("、")), style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(6.dp))
        val timeText = rule.timeSlots.ifEmpty { listOf(String.format("%02d:%02d", rule.hour, rule.minute)) }.joinToString(t("、"))
        val cycleText = when (rule.type) {
            RuleType.EVERY_N_DAYS -> t("每隔 ") + "${rule.intervalDays}" + t(" 天")
            else -> t(TYPE_LABELS[rule.type] ?: rule.type.name)
        }
        Text("$cycleText · $timeText", style = MaterialTheme.typography.bodyMedium)
        rule.effectiveFireAt?.let {
            val next = RuleEngine.fromEpochMillis(it)
            Text(
                t("下次：") + "${RuleEngine.formatDate(next.toLocalDate())} ${String.format("%02d:%02d", next.hour, next.minute)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        } ?: rule.nextFireAt?.let {
            val next = RuleEngine.fromEpochMillis(it)
            Text(
                t("下次：") + "${RuleEngine.formatDate(next.toLocalDate())} ${String.format("%02d:%02d", next.hour, next.minute)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        } ?: run {
            // Legal-holiday rules can have no next date when calendar data is unavailable.
            if (rule.type == RuleType.LEGAL_HOLIDAY || rule.type == RuleType.LEGAL_WORKDAY) {
                Text(
                    t("节假日数据未就绪，请在设置开启「中国法定节假日」"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            MiuixSwitch(
                checked = rule.status == RuleStatus.ENABLED,
                onCheckedChange = onToggle,
                modifier = Modifier.padding(end = 8.dp),
                description = t("启用")
            )
            Text(t("启用"), style = MaterialTheme.typography.labelMedium)
            if (runningStart != null) {
                Spacer(Modifier.padding(4.dp))
                RunningIndicator(startAt = runningStart)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onTriggerNow) { Text(t("立即触发")) }
            TextButton(onClick = onEdit) { Text(t("编辑")) }
        }
    }
}

/**
 * One repo group with its own reorder state. Uses ReorderableColumn (plain Column,
 * height wraps content) so cards are never clipped, while each group stays an
 * isolated reorder scope — cards physically cannot be dragged outside the group.
 */
@Composable
private fun RuleGroupList(
    rules: List<com.lucas.tickhub.data.Rule>,
    context: android.content.Context,
    multiSelect: Boolean,
    selectedIds: Set<String>,
    onSelect: (String, Boolean) -> Unit,
    onClickRule: (String) -> Unit,
    onDelete: (String) -> Unit,
    onToggle: (Pair<String, Boolean>) -> Unit,
    onEdit: (com.lucas.tickhub.data.Rule) -> Unit,
    onTriggerNow: (com.lucas.tickhub.data.Rule) -> Unit,
    showExec: Boolean,
    running: Map<String, Long>,
    onReorder: (List<com.lucas.tickhub.data.Rule>) -> Unit
) {
    var groupRules by remember(rules) { mutableStateOf(rules) }
    val canDrag = groupRules.size > 1
    sh.calvin.reorderable.ReorderableColumn(
        modifier = Modifier.fillMaxWidth(),
        list = groupRules,
        onSettle = { fromIndex, toIndex ->
            groupRules = groupRules.toMutableList().apply {
                add(toIndex, removeAt(fromIndex))
            }
            onReorder(groupRules)
        },
        onMove = { Haptics.tick(context) }
    ) { _, rule, isDragging ->
        androidx.compose.runtime.key(rule.id) {
            ReorderableItem {
                SwipeableCard(
                    modifier = Modifier.fillMaxWidth(),
                    onDelete = { onDelete(rule.id) },
                    onClick = { if (multiSelect) onClickRule(rule.id) },
                    onSelect = { sel -> onSelect(rule.id, sel) },
                    selected = selectedIds.contains(rule.id),
                    autoSelected = multiSelect && selectedIds.contains(rule.id),
                    dragging = isDragging,
                    dragHandle = if (canDrag) with(this) {
                        Modifier.longPressDraggableHandle(
                            onDragStarted = { Haptics.tick(context) },
                            onDragStopped = { Haptics.tick(context) }
                        )
                    } else Modifier,
                    content = {
                        RuleCardContent(
                            rule = rule,
                            onToggle = { Haptics.tick(context); onToggle(rule.id to it) },
                            onEdit = { Haptics.tick(context); onEdit(rule) },
                            onTriggerNow = { Haptics.tick(context); onTriggerNow(rule) },
                            runningStart = if (showExec) running[rule.id] else null
                        )
                    }
                )
            }
        }
    }
}
