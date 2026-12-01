package com.lucas.tickhub.ui

import com.lucas.tickhub.data.RuleType

/** 规则类型的中文标签，供规则列表与编辑页共享。 */
@Suppress("DEPRECATION")
val RULE_TYPE_LABELS = mapOf(
    RuleType.ONCE to "单次",
    RuleType.DAILY to "每天",
    RuleType.WEEKLY to "每周",
    RuleType.LEGAL_WORKDAY to "法定工作日",
    RuleType.LEGAL_HOLIDAY to "法定节假日",
    RuleType.EVERY_N_DAYS to "每隔X天",
    RuleType.WEEKDAYS to "法定工作日"
)
