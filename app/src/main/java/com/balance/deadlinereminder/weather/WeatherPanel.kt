// 天气 UI：日历页一行紧凑预报 + 设置页的启用开关与省市两级点选；未启用时不渲染、不联网。
package com.balance.deadlinereminder.weather

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.roundToInt

private const val OPEN_METEO_URL = "https://open-meteo.com/" // 官方归属链接，CC BY 4.0 要求展示在数据旁

private enum class LineStatus { LOADING, READY, ERROR } // 一行预报的三种状态

/**
 * 日历页选中日期的天气：启用并选好城市后显示「城市 最低°~最高° 天气」，右侧是 Open-Meteo 归属链接。
 * 未启用、未选城市、或日期超出 16 天预报范围时只显示简短兜底文案；关闭状态下不读缓存也不发请求。
 */
@Composable
internal fun CalendarWeather(date: LocalDate, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    WeatherStore.ensureInit(context)
    val prefs by WeatherStore.prefs.collectAsState()
    if (!prefs.enabled || !prefs.hasCity) return // 默认关闭：整行不出现

    var days by remember(prefs.latitude, prefs.longitude) { mutableStateOf<List<DailyWeather>>(emptyList()) }
    var status by remember(prefs.latitude, prefs.longitude) { mutableStateOf(LineStatus.LOADING) }

    LaunchedEffect(prefs.latitude, prefs.longitude, date) {
        // 先读缓存：16 天预报覆盖整个月视图，换日期不需要重新联网
        val cached = WeatherStore.cachedForecast(context, prefs.latitude, prefs.longitude)
        if (cached != null) {
            val parsed = runCatching { parseForecast(cached.body) }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) {
                days = parsed
                status = LineStatus.READY
            }
            if (isCacheFresh(cached.fetchedAtMs)) return@LaunchedEffect
        }
        // 缓存缺失或过期才联网；失败时保留旧缓存，不把已有预报清空
        runCatching { fetchDailyForecast(prefs.latitude, prefs.longitude) }
            .onSuccess { body ->
                WeatherStore.saveForecastCache(context, prefs.latitude, prefs.longitude, body)
                val parsed = runCatching { parseForecast(body) }.getOrDefault(emptyList())
                if (parsed.isNotEmpty()) {
                    days = parsed
                    status = LineStatus.READY
                }
            }
        if (days.isEmpty()) status = LineStatus.ERROR
    }

    val day = days.firstOrNull { it.date == date }
    val line = when {
        day != null -> "${prefs.cityLabel} ${day.minCelsius.roundToInt()}°~${day.maxCelsius.roundToInt()}° ${weatherText(day.code)}"
        status == LineStatus.LOADING -> "天气加载中…"
        status == LineStatus.ERROR -> "天气暂不可用"
        else -> "超出 16 天预报范围"
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            line,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(6.dp))
        OpenMeteoAttribution()
    }
}

/** 设置页的天气卡片：显式启用 + 二级弹窗先选省再选市；配置独立于 AppSettings，不进 planner.txt。 */
@Composable
internal fun WeatherSettings(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    WeatherStore.ensureInit(context)
    val prefs by WeatherStore.prefs.collectAsState()
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val currentProvince = remember(prefs.cityLabel) {
        PRESET_PROVINCES.firstOrNull { p -> p.cities.any { it.name == prefs.cityLabel } }?.name
    }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("天气", fontWeight = FontWeight.Bold)
                    Text(
                        "在日历页显示所选城市的逐日预报",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = prefs.enabled,
                    onCheckedChange = { WeatherStore.setEnabled(context, it) }, // 只写私有 SharedPreferences
                )
            }
            if (prefs.enabled) {
                HorizontalDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { showPicker = true }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "城市",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            when {
                                !prefs.hasCity -> "点击选择省份和城市"
                                currentProvince != null && currentProvince != prefs.cityLabel -> "$currentProvince · ${prefs.cityLabel}"
                                else -> prefs.cityLabel
                            },
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "选择城市",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showPicker) {
        CityPickerDialog(
            currentCity = prefs.cityLabel,
            currentProvince = currentProvince,
            onDismiss = { showPicker = false },
            onSelect = { city ->
                WeatherStore.setCity(context, city)
                showPicker = false
            },
        )
    }
}

@Composable
private fun CityPickerDialog(
    currentCity: String,
    currentProvince: String?,
    onDismiss: () -> Unit,
    onSelect: (PresetCity) -> Unit,
) {
    var selectedProvinceName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedProvince = PRESET_PROVINCES.firstOrNull { it.name == selectedProvinceName }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            if (selectedProvince == null) {
                Text("选择省份 / 地区")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { selectedProvinceName = null }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回选省")
                    }
                    Text("${selectedProvince.name} · 选择城市")
                }
            }
        },
        text = {
            if (selectedProvince == null) {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(PRESET_PROVINCES, key = { it.name }) { province ->
                        val isCurrent = province.name == currentProvince
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    if (province.cities.size == 1) onSelect(province.cities.first())
                                    else selectedProvinceName = province.name
                                }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                province.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                if (province.cities.size == 1) "直辖市" else "${province.cities.size} 个城市",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (province.cities.size > 1) {
                                Icon(
                                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(selectedProvince.cities, key = { it.name }) { city ->
                        val isCurrent = city.name == currentCity
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onSelect(city) }
                                .padding(horizontal = 8.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                city.name,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                            if (isCurrent) {
                                Text(
                                    "当前",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** CC BY 4.0 要求：展示 Open-Meteo 数据的位置旁提供指向官方的链接。 */
@Composable
private fun OpenMeteoAttribution() {
    val context = LocalContext.current
    Text(
        "数据 Open-Meteo",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable { openUrl(context, OPEN_METEO_URL) },
    )
}

private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } // 无浏览器时静默失败
}
