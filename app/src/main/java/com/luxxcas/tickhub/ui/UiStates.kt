package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.data.RuleType

/** Ephemeral UI state for the login screen. */
data class LoginUiState(
    val isLoggedIn: Boolean = false,
    val userCode: String? = null,
    val verificationUri: String? = null,
    val status: String = "",
    val error: String? = null,
    val loading: Boolean = false,
    val statusKey: String? = null,
    val statusArgs: List<String> = emptyList(),
    val errorKey: String? = null,
    val errorArgs: List<String> = emptyList()
)

/** Ephemeral UI state for the repo screen. */
data class RepoUiState(
    val scanning: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val errorKey: String? = null,
    val errorArgs: List<String> = emptyList(),
    val messageKey: String? = null,   // translatable template with {0} placeholders
    val messageArgs: List<String> = emptyList()
)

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
