package com.luxxcas.tickhub.ui

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs

/**
 * Alarm-clock style wheel picker. Fling decays naturally (rememberSnapFlingBehavior
 * gives the slow-down feel) and snaps to a row. The centered row is highlighted.
 */
@Composable
fun WheelPicker(
    items: List<String>,
    selectedIndex: Int,
    onSelectedChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    rowHeight: Dp = 42.dp,
    visibleRows: Int = 5
) {
    if (items.isEmpty()) return
    val initial = selectedIndex.coerceIn(items.indices)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initial)
    val flingBehavior = rememberSnapFlingBehavior(lazyListState = listState)
    val viewportHeight = rowHeight * visibleRows
    val verticalPadding = (viewportHeight - rowHeight) / 2

    val context = androidx.compose.ui.platform.LocalContext.current
    // 幽灵重组时回调可能换成新 lambda；用 rememberUpdatedState 保证 collect 里
    // 拿到的永远是最新闭包，不会把选择写回旧 ViewModel/旧表单状态。
    val currentOnSelectedChange by rememberUpdatedState(onSelectedChange)
    // Restart when the item list size changes (e.g. month 31 -> 28 days),
    // otherwise the flow keeps the first composition's `items` capture.
    LaunchedEffect(listState, items.size) {
        var first = true
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                currentOnSelectedChange(idx.coerceIn(items.indices))
                if (!first) com.luxxcas.tickhub.util.Haptics.tick(context)
                first = false
            }
    }

    Box(modifier = modifier.height(viewportHeight)) {
        // HyperOS alarm wheel has NO highlight block: the centered value is
        // simply larger and darker, neighbors progressively smaller/lighter.
        LazyColumn(
            state = listState,
            flingBehavior = flingBehavior,
            contentPadding = PaddingValues(vertical = verticalPadding),
            modifier = Modifier.fillMaxSize()
        ) {
            items(items.size) { index ->
                val dist = abs(index - listState.firstVisibleItemIndex)
                // HyperOS: centered value is large and black; the two neighbours
                // are smaller and gray, fading further out. No highlight block.
                val fontSize = when (dist) { 0 -> 30; 1 -> 24; else -> 20 }
                val color = when (dist) {
                    0 -> MiuixTheme.colorScheme.onBackground
                    1 -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.75f)
                    else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.4f)
                }
                Box(
                    modifier = Modifier.fillMaxWidth().height(rowHeight),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        items[index],
                        fontSize = fontSize.sp,
                        color = color,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { stateDescription = items.getOrNull(index).orEmpty() }
                    )
                }
            }
        }
    }
}
