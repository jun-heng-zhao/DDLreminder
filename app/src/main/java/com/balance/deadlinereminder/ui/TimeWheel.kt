// 共享的分钟级时刻滚轮。
package com.balance.deadlinereminder.ui

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun WheelTimeDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    val parts = initial.split(':')
    val minute = (parts.getOrNull(0)?.toIntOrNull() ?: 23) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 59)
    ClockTimeDialog("选择时间", minute, 0..1439, onDismiss) {
        onConfirm(String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60))
    }
}

@Composable
internal fun ClockTimeDialog(title: String, initial: Int, range: IntRange, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val start = initial.coerceIn(range)
    var hour by rememberSaveable { mutableIntStateOf(start / 60) }
    var minute by rememberSaveable { mutableIntStateOf(start % 60) }
    val hours = remember(range) { (range.first / 60..range.last / 60).toList() }
    val minutes = remember(range, hour) { minutesInHour(range, hour).toList() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NumberWheel(hours, hour, "时", Modifier.weight(1f)) { value ->
                    if (value != hour) {
                        minute = minute.coerceIn(minutesInHour(range, value))
                        hour = value
                    }
                }
                NumberWheel(minutes, minute, "分", Modifier.weight(1f)) { minute = it }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm((hour * 60 + minute).coerceIn(range)) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private fun minutesInHour(range: IntRange, hour: Int): IntRange =
    (range.first - hour * 60).coerceAtLeast(0)..(range.last - hour * 60).coerceAtMost(59)

@Composable
internal fun NumberWheel(values: List<Int>, selected: Int, suffix: String, modifier: Modifier, onSelect: (Int) -> Unit) {
    key(values) {
        val state = rememberLazyListState(initialFirstVisibleItemIndex = values.indexOf(selected).coerceAtLeast(0))
        val scope = rememberCoroutineScope()
        val select by rememberUpdatedState(onSelect)
        val flingBehavior = rememberSnapFlingBehavior(lazyListState = state)
        LaunchedEffect(state) {
            snapshotFlow {
                val layout = state.layoutInfo
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                layout.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - center) }?.index
            }.collect { index -> index?.let(values::getOrNull)?.let(select) }
        }
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(suffix, style = MaterialTheme.typography.labelMedium)
            LazyColumn(
                state = state,
                modifier = Modifier.height(180.dp),
                contentPadding = PaddingValues(vertical = 66.dp),
                flingBehavior = flingBehavior,
            ) {
                items(values, key = { it }) { value ->
                    TextButton(onClick = {
                        onSelect(value)
                        scope.scrollWheelTo(state, values.indexOf(value))
                    }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Text(
                            String.format(Locale.ROOT, "%02d", value),
                            fontWeight = if (value == selected) FontWeight.Bold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

private fun kotlinx.coroutines.CoroutineScope.scrollWheelTo(state: androidx.compose.foundation.lazy.LazyListState, index: Int) {
    launch { state.scrollToItem(index) }
}
