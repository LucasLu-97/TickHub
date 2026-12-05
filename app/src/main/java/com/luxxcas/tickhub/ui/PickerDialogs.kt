package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.luxxcas.tickhub.domain.RuleEngine
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog
import java.time.LocalDate
import java.time.YearMonth

@Composable
private fun PickerActions(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val dismiss = LocalDismissState.current
    Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        AppTextButton(
            text = t("取消"),
            onClick = { dismiss?.invoke(); onDismiss() },
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        AppTextButton(
            text = t("确定"),
            onClick = { dismiss?.invoke(); onConfirm() },
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.weight(1f),
        )
    }
}

/** Time picker in a dialog (hour:minute wheels), avoids occupying the edit page. */
@Composable
fun TimePickerDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val parts = initial.split(":")
    var h by remember { mutableStateOf((parts.getOrNull(0)?.toIntOrNull() ?: 8).coerceIn(0, 23)) }
    var m by remember { mutableStateOf((parts.getOrNull(1)?.toIntOrNull() ?: 0).coerceIn(0, 59)) }
    val hours = (0..23).map { it.toString().padStart(2, '0') }
    val minutes = (0..59).map { it.toString().padStart(2, '0') }
    WindowDialog(show = true, title = t("选择时间"), onDismissRequest = onDismiss) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WheelPicker(hours, h, { h = it }, Modifier.weight(1f))
            Text(":", style = MiuixTheme.textStyles.title2, modifier = Modifier.padding(horizontal = 8.dp))
            WheelPicker(minutes, m, { m = it }, Modifier.weight(1f))
        }
        PickerActions(
            onConfirm = { onConfirm("${h.toString().padStart(2, '0')}:${m.toString().padStart(2, '0')}") },
            onDismiss = onDismiss,
        )
    }
}

/** Interval-days picker in a dialog (1-30). */
@Composable
fun IntervalDialog(initial: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    var n by remember { mutableStateOf(initial.coerceIn(1, 30)) }
    val items = (1..30).map { it.toString() }
    WindowDialog(show = true, title = t("间隔天数"), onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            WheelPicker(items, n - 1, { n = it + 1 }, Modifier.fillMaxWidth())
        }
        PickerActions(onConfirm = { onConfirm(n) }, onDismiss = onDismiss)
    }
}

/** Date picker in a dialog (year/month/day wheels). */
@Composable
fun DatePickerDialog(initial: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val today = LocalDate.now()
    val parsed = RuleEngine.parseDate(initial) ?: today
    val years = (today.year..(today.year + 5)).map { it.toString() }
    val months = (1..12).map { it.toString() }
    var yi by remember { mutableStateOf((parsed.year - today.year).coerceIn(0, years.lastIndex)) }
    var mi by remember { mutableStateOf((parsed.monthValue - 1).coerceIn(0, 11)) }
    val maxDay = YearMonth.of(today.year + yi, mi + 1).lengthOfMonth()
    var di by remember { mutableStateOf((parsed.dayOfMonth - 1).coerceIn(0, maxDay - 1)) }
    val days = (1..maxDay).map { it.toString() }
    LaunchedEffect(yi, mi) { di = di.coerceAtMost(maxDay - 1) }
    WindowDialog(show = true, title = t("选择日期"), onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            WheelPicker(years, yi, { yi = it }, Modifier.weight(1f))
            WheelPicker(months, mi, { mi = it }, Modifier.weight(1f))
            WheelPicker(days, di, { di = it }, Modifier.weight(1f))
        }
        PickerActions(
            onConfirm = {
                val y = today.year + yi
                val mo = mi + 1
                val d = (di + 1).coerceAtMost(YearMonth.of(y, mo).lengthOfMonth())
                onConfirm("$y-${mo.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}")
            },
            onDismiss = onDismiss,
        )
    }
}
