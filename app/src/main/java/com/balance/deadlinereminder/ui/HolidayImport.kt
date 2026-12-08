// 节假日导入：核对弹窗，供设置页的课表导入入口使用。

package com.balance.deadlinereminder.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.balance.deadlinereminder.data.DayKind
import com.balance.deadlinereminder.data.dayName
import java.time.LocalDate

/**
 * 一行节假日安排：哪天、叫什么、放假还是补课、补课按星期几上第几周的课。
 */
internal data class HolidayRow(
    val date: LocalDate,
    val title: String,
    val selected: Boolean,
    val kind: DayKind,
    val swapToDayOfWeek: Int,
    val swapToWeek: Int,
)

/**
 * 逐条核对后应用选中的节假日；补班日先不定上哪天的课，由用户安排。
 */
@Composable
internal fun HolidayImportDialog(
    rows: List<HolidayRow>,
    onChangeRows: (List<HolidayRow>) -> Unit,
    onDismiss: () -> Unit,
    onApply: (List<HolidayRow>) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("节假日（${rows.size} 条）") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                rows.forEachIndexed { index, row ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = row.selected,
                                onCheckedChange = { checked ->
                                    onChangeRows(rows.toMutableList().also { it[index] = row.copy(selected = checked) })
                                },
                            )
                            Column(Modifier.weight(1f)) {
                                Text("${row.date} ${row.title}", fontSize = 13.sp)
                            }
                            FilterChip(
                                selected = row.kind == DayKind.HOLIDAY,
                                onClick = {
                                    onChangeRows(rows.toMutableList().also { it[index] = row.copy(kind = DayKind.HOLIDAY) })
                                },
                                label = { Text("放假") },
                            )
                            Spacer(Modifier.width(4.dp))
                            FilterChip(
                                selected = row.kind == DayKind.SWAP,
                                onClick = {
                                    onChangeRows(rows.toMutableList().also { it[index] = row.copy(kind = DayKind.SWAP) })
                                },
                                label = { Text("上课") },
                            )
                        }
                        if (row.kind == DayKind.SWAP) {
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                FilterChip(
                                    selected = row.swapToDayOfWeek !in 1..7,
                                    onClick = {
                                        onChangeRows(rows.toMutableList().also { it[index] = row.copy(swapToDayOfWeek = 0) })
                                    },
                                    label = { Text("待安排") },
                                    modifier = Modifier.padding(end = 4.dp),
                                )
                                (1..7).forEach { d ->
                                    FilterChip(
                                        selected = row.swapToDayOfWeek == d,
                                        onClick = {
                                            onChangeRows(rows.toMutableList().also { it[index] = row.copy(swapToDayOfWeek = d) })
                                        },
                                        label = { Text(dayName(d).removePrefix("周")) },
                                        modifier = Modifier.padding(end = 4.dp),
                                    )
                                }
                                OutlinedTextField(
                                    value = if (row.swapToWeek > 0) row.swapToWeek.toString() else "",
                                    onValueChange = { text ->
                                        val w = text.filter { it.isDigit() }.toIntOrNull() ?: -1
                                        onChangeRows(rows.toMutableList().also { it[index] = row.copy(swapToWeek = w) })
                                    },
                                    label = { Text("第几周") },
                                    singleLine = true,
                                    modifier = Modifier.width(110.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    "国务院办公厅 2026 年部分节假日安排（国办发明电〔2025〕7 号）",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Normal,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(rows.filter { it.selected }) }) { Text("应用选中的") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
