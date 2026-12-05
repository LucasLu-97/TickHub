package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.luxxcas.tickhub.util.Haptics
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.SwitchDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * Thin adapters around real Miuix components. They only add TickHub's app-wide
 * haptic preference, accessibility labels and compact chip sizing; all visuals
 * come from Miuix.
 */
@Composable
fun AppSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    description: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val stateLabel = if (checked) t("开") else t("关")
    Switch(
        checked = checked,
        onCheckedChange = {
            onCheckedChange(it)
            Haptics.tick(context)
        },
        // Miuix defaults the OFF track to `secondary`; TickHub uses blue as
        // `secondary` elsewhere, so pin the OFF track to a neutral gray.
        colors = SwitchDefaults.switchColors(
            uncheckedTrackColor = MiuixTheme.colorScheme.surfaceContainerHighest,
        ),
        modifier = modifier.semantics {
            contentDescription = description
            stateDescription = stateLabel
        },
    )
}

@Composable
fun AppCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Checkbox(
        state = if (checked) ToggleableState.On else ToggleableState.Off,
        onClick = { onCheckedChange(!checked) },
        modifier = modifier,
    )
}

/** Compact selectable pill built from Miuix Button (Miuix has no FilterChip). */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = modifier,
        minWidth = 48.dp,
        minHeight = 36.dp,
        colors = ButtonDefaults.buttonColors(
            color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
            contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceContainer,
        ),
    ) {
        Text(text, maxLines = 1, style = MiuixTheme.textStyles.body2)
    }
}

/** Miuix window-level confirmation dialog. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmLabel: String = t("确定"),
    danger: Boolean = false,
) {
    WindowDialog(
        show = true,
        title = title,
        summary = text,
        onDismissRequest = onDismiss,
    ) {
        val dismiss = LocalDismissState.current
        val scheme = MiuixTheme.colorScheme
        Row(modifier = Modifier.fillMaxWidth()) {
            TextButton(
                text = t("取消"),
                onClick = { dismiss?.invoke(); onDismiss() },
                modifier = Modifier.weight(1f),
            )
            TextButton(
                text = confirmLabel,
                onClick = { dismiss?.invoke(); onConfirm() },
                modifier = Modifier.weight(1f),
                colors = if (danger) {
                    ButtonDefaults.textButtonColorsPrimary(
                        color = scheme.error,
                        textColor = scheme.onError,
                    )
                } else {
                    ButtonDefaults.textButtonColorsPrimary()
                },
            )
        }
    }
}

/** Miuix window-level informational dialog (used for release notes). */
@Composable
fun MessageDialog(
    title: String,
    text: String,
    onDismiss: () -> Unit,
    confirmLabel: String = t("确定"),
) {
    WindowDialog(
        show = true,
        title = title,
        summary = text,
        onDismissRequest = onDismiss,
    ) {
        val dismiss = LocalDismissState.current
        TextButton(
            text = confirmLabel,
            onClick = { dismiss?.invoke(); onDismiss() },
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
