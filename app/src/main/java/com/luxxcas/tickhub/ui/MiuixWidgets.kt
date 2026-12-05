package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.luxxcas.tickhub.util.Haptics
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CheckboxDefaults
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
        // Miuix defaults BOTH checkbox states to `secondary` (blue here);
        // an unchecked box must read as neutral, not as a selected one.
        colors = CheckboxDefaults.checkboxColors(
            uncheckedBackgroundColor = MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.35f),
            uncheckedForegroundColor = MiuixTheme.colorScheme.surface,
        ),
        // Stock Checkbox is 26dp; scale visually to 20dp without breaking its
        // fixed internal requiredSize and touch target.
        modifier = modifier.graphicsLayer(scaleX = 0.78f, scaleY = 0.78f),
    )
}

/**
 * Compact Button for TickHub's dense utility screens: Miuix's stock 40dp
 * height + 16dp inside padding made adjacent controls crowd each other.
 * Call sites keep using the same `colors`/`modifier` API.
 */
@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = 48.dp,
        minHeight = 34.dp,
        cornerRadius = 10.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        colors = colors,
        content = content,
    )
}

/** Compact TextButton matching [AppButton]'s footprint. */
@Composable
fun AppTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: top.yukonga.miuix.kmp.basic.TextButtonColors = ButtonDefaults.textButtonColors(),
    textStyle: androidx.compose.ui.text.TextStyle? = null,
) {
    top.yukonga.miuix.kmp.basic.TextButton(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        minWidth = 48.dp,
        minHeight = 34.dp,
        cornerRadius = 10.dp,
        insideMargin = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        colors = colors,
        textStyle = textStyle,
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
