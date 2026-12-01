package com.luxxcas.tickhub.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/** Composable lookup: recomposes when language changes. Kept separate from
 *  [L10n] so non-UI layers can use tNow/tFormat without a Compose dependency. */
@Composable
fun t(key: String): String {
    val lang by L10n.lang.collectAsState()
    return if (lang == L10n.Lang.EN) L10n.tEn(key) else key
}

/** Composable formatting: recomposes when language changes, so stored keys
 *  stay translatable after a language switch. */
@Composable
fun tFormat(key: String, args: List<String>): String {
    val lang by L10n.lang.collectAsState()
    return if (lang == L10n.Lang.EN) L10n.tFormatEn(key, args) else L10n.formatZh(key, args)
}
