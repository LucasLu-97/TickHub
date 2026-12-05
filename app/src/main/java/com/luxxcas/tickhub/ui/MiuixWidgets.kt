package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.util.t

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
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
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Next
import top.yukonga.miuix.kmp.symbol.SymbolWeights
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.LocalDismissState
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * Thin adapters around Miuix components: TickHub only adds its app-wide haptic
 * preference and accessibility labels. Sizing and colors follow Miuix/HyperOS
 * defaults (40dp button height, 16dp corner radius) unless a specific control
 * needs a neutral color override.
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

/** Dialog/action button with Miuix's stock size. */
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
        colors = colors,
        content = content,
    )
}

/** Text button with Miuix's stock size. */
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
        colors = colors,
        textStyle = textStyle,
    )
}

/**
 * HyperOS-style selectable option: a filled rounded block whose background
 * makes it obviously tappable. Selected uses the primary tint; unselected a
 * clearly visible neutral gray. Uses Miuix's stock 40dp/16dp sizing.
 */
@Composable
fun ChoiceChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MiuixTheme.colorScheme
    val context = LocalContext.current
    Button(
        onClick = {
            onClick()
            Haptics.tick(context)
        },
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(
            color = if (selected) scheme.primary else scheme.secondaryVariant,
            contentColor = if (selected) scheme.onPrimary else scheme.onSecondaryVariant,
        ),
    ) {
        Text(text, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/** Inline text action link for edits placed immediately next to their value. */
@Composable
fun ActionText(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val context = LocalContext.current
    Text(
        text,
        modifier = modifier.clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button) {
            onClick()
            Haptics.tick(context)
        }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        color = if (enabled) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.disabledPrimary,
        style = MiuixTheme.textStyles.body2,
    )
}

/**
 * Expandable row label with Miuix's official Next chevron icon, matching
 * ArrowPreference's end action.
 */
@Composable
fun ArrowText(
    text: String,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: androidx.compose.ui.graphics.Color = MiuixTheme.colorScheme.primary,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                onClick()
                Haptics.tick(context)
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, style = MiuixTheme.textStyles.body1)
        Spacer(Modifier.width(4.dp))
        Image(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Next, weight = SymbolWeights.Light),
            contentDescription = null,
            modifier = Modifier
                .size(width = 10.dp, height = 16.dp)
                .graphicsLayer { rotationZ = if (expanded) 90f else 0f },
            colorFilter = ColorFilter.tint(color),
        )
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
            AppTextButton(
                text = t("取消"),
                onClick = { dismiss?.invoke(); onDismiss() },
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            AppTextButton(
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
        AppTextButton(
            text = confirmLabel,
            onClick = { dismiss?.invoke(); onDismiss() },
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
