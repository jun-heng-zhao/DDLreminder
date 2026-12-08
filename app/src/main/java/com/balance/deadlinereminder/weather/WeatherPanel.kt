// 天气 UI：日历页一行紧凑预报 + 设置页的启用开关与城市选择；未启用时不渲染、不联网。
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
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

/** 设置页的天气卡片：显式启用 + 按城市名搜索选择；配置独立于 AppSettings，不进 planner.txt。 */
@Composable
internal fun WeatherSettings(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    WeatherStore.ensureInit(context)
    val prefs by WeatherStore.prefs.collectAsState()
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }       // 城市搜索原文
    var searching by remember { mutableStateOf(false) }        // 搜索请求进行中
    var candidates by remember { mutableStateOf<List<GeoCity>>(emptyList()) } // 本次搜索结果
    var message by remember { mutableStateOf("") }             // 搜索失败或无结果的提示
    var messageIsError by remember { mutableStateOf(false) }

    fun search() {
        val name = query.trim()
        if (name.isEmpty() || searching) return
        searching = true
        message = ""
        messageIsError = false
        candidates = emptyList()
        scope.launch {
            runCatching { parseGeocoding(fetchCities(name)) }
                .onSuccess { cities ->
                    candidates = cities
                    if (cities.isEmpty()) message = "没有找到该城市，试试更完整的名称"
                }
                .onFailure {
                    message = "城市搜索失败，请检查网络"
                    messageIsError = true
                }
            searching = false
        }
    }

    Card(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                Text(
                    if (prefs.hasCity) "当前城市：${prefs.cityLabel}" else "尚未选择城市",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it.take(60) },
                        label = { Text("城市名") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = ::search, enabled = query.isNotBlank() && !searching) {
                        Text(if (searching) "搜索中" else "搜索")
                    }
                }
                candidates.forEach { city ->
                    CityCandidate(city) { // 选中即保存城市名与坐标，随后关闭候选列表
                        WeatherStore.setCity(context, city)
                        candidates = emptyList()
                        query = ""
                        message = ""
                    }
                }
                if (message.isNotBlank()) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Text(
                "默认关闭。开启后仅通过 HTTPS 向 Open-Meteo 发送城市名与坐标，不发送课表、任务或定位信息。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "天气数据 Open-Meteo（CC BY 4.0）· 地名 GeoNames",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable { openUrl(context, OPEN_METEO_URL) },
            )
        }
    }
}

@Composable
private fun CityCandidate(city: GeoCity, onPick: () -> Unit) {
    val detail = listOf(city.admin1, city.country)
        .filter { it.isNotBlank() && it != city.name }
        .distinct()
        .joinToString("，") // 同名城市靠省份/国家区分
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(city.name, style = MaterialTheme.typography.bodyMedium)
            if (detail.isNotBlank()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text("选择", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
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
