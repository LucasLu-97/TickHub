package com.luxxcas.tickhub.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Live elapsed-time label, ticks once per second only while composed (foreground). */
@Composable
fun ElapsedText(startAt: Long, modifier: Modifier = Modifier, prefix: String = "") {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(startAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val total = ((now - startAt) / 1000).coerceAtLeast(0)
    val mm = (total / 60).toString().padStart(2, '0')
    val ss = (total % 60).toString().padStart(2, '0')
    Text(
        "${prefix}${mm}m${ss}s",
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.primary,
        modifier = modifier,
    )
}

/** Small indeterminate spinner + elapsed time for a running rule. */
@Composable
fun RunningIndicator(startAt: Long, modifier: Modifier = Modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier) {
        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
        Spacer(modifier = Modifier.padding(start = 8.dp))
        ElapsedText(startAt)
    }
}
