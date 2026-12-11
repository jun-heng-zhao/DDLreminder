// 共享的循环时刻与数字滚轮组件。
package com.balance.deadlinereminder.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

private const val WHEEL_CYCLES = 1000 // 循环虚表倍数：保证双向连续滑动不触底
private val WHEEL_HEIGHT = 180.dp
private val WHEEL_ITEM_HEIGHT = 48.dp
private val WHEEL_PADDING = 66.dp // (180 - 48) / 2，让目标项自然居中对齐

internal fun circularWheelCount(size: Int, cycles: Int = WHEEL_CYCLES): Int =
    if (size <= 1) size else size * cycles

internal fun circularInitialIndex(values: List<Int>, selected: Int, cycles: Int = WHEEL_CYCLES): Int {
    if (values.isEmpty()) return 0
    val pos = values.indexOf(selected).coerceAtLeast(0)
    return if (values.size <= 1) pos else (cycles / 2) * values.size + pos
}

internal fun circularValueAt(values: List<Int>, index: Int): Int? =
    if (values.isEmpty()) null else values[index.mod(values.size)]

@Composable
internal fun WheelTimeDialog(
    initial: String,
    onDismiss: () -> Unit,
    dismissLabel: String = "取消",
    onConfirm: (String) -> Unit,
) {
    val parts = initial.split(':')
    val minute = (parts.getOrNull(0)?.toIntOrNull() ?: 23) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 59)
    ClockTimeDialog("选择时间", minute, 0..1439, onDismiss, dismissLabel) {
        onConfirm(String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60))
    }
}

@Composable
internal fun ClockTimeDialog(
    title: String,
    initial: Int,
    range: IntRange,
    onDismiss: () -> Unit,
    dismissLabel: String = "取消",
    onConfirm: (Int) -> Unit,
) {
    val start = initial.coerceIn(range)
    var hour by rememberSaveable { mutableIntStateOf(start / 60) }
    var minute by rememberSaveable { mutableIntStateOf(start % 60) }
    val hours = remember(range) { (range.first / 60..range.last / 60).toList() }
    val minutes = remember(range, hour) { minutesInHour(range, hour).toList() }
    val clamped = (hour * 60 + minute).coerceIn(range)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f))
                Text(
                    String.format(Locale.ROOT, "%02d:%02d", clamped / 60, clamped % 60),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
        },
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
        confirmButton = { TextButton(onClick = { onConfirm(clamped) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}

private fun minutesInHour(range: IntRange, hour: Int): IntRange =
    (range.first - hour * 60).coerceAtLeast(0)..(range.last - hour * 60).coerceAtMost(59)

@Composable
internal fun NumberWheel(
    values: List<Int>,
    selected: Int,
    suffix: String,
    modifier: Modifier,
    onSelect: (Int) -> Unit,
) {
    key(values) {
        val totalCount = remember(values) { circularWheelCount(values.size) }
        val initialIndex = remember(values) { circularInitialIndex(values, selected) }
        val state = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
        val scope = rememberCoroutineScope()
        val select by rememberUpdatedState(onSelect)
        val flingBehavior = rememberSnapFlingBehavior(lazyListState = state)

        LaunchedEffect(state, values) {
            snapshotFlow {
                val layout = state.layoutInfo
                val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
            }
                .distinctUntilChanged()
                .collect { index ->
                    index?.let { circularValueAt(values, it) }?.let(select)
                }
        }

        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                suffix,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            Box(Modifier.fillMaxWidth().height(WHEEL_HEIGHT), contentAlignment = Alignment.Center) {
                // 居中高亮选区：与内容容器同享 Center 对齐，不用像素偏移
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(WHEEL_ITEM_HEIGHT)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                ) {
                    HorizontalDivider(
                        Modifier.align(Alignment.TopCenter),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                    HorizontalDivider(
                        Modifier.align(Alignment.BottomCenter),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }

                LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxWidth().height(WHEEL_HEIGHT),
                    contentPadding = PaddingValues(vertical = WHEEL_PADDING),
                    flingBehavior = flingBehavior,
                ) {
                    items(count = totalCount, key = { it }) { virtualIndex ->
                        val value = circularValueAt(values, virtualIndex) ?: return@items
                        val isSelected = value == selected
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(WHEEL_ITEM_HEIGHT)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    select(value)
                                    scope.scrollWheelTo(state, virtualIndex)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                String.format(Locale.ROOT, "%02d", value),
                                style = if (isSelected) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.alpha(if (isSelected) 1f else 0.6f),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun CoroutineScope.scrollWheelTo(state: LazyListState, index: Int) {
    launch { state.animateScrollToItem(index) }
}
