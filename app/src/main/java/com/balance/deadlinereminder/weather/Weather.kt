// Open-Meteo 天气数据层：严格 JSON 解析、逐日预报/地名搜索、WMO 文案、私有缓存与 HTTPS 请求。
package com.balance.deadlinereminder.weather

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection

private const val FORECAST_ENDPOINT = "https://api.open-meteo.com/v1/forecast"          // 固定预报 host，用户输入只进 query
private const val GEOCODING_ENDPOINT = "https://geocoding-api.open-meteo.com/v1/search" // 固定地名 host
private const val MAX_BODY_BYTES = 256 * 1024      // 响应体上限，16 天预报实际约 1 KiB
private const val CONNECT_TIMEOUT_MS = 8_000       // 连接超时
private const val READ_TIMEOUT_MS = 8_000          // 读取超时
private const val FORECAST_DAYS = 16               // Open-Meteo 单次逐日预报上限
private const val CACHE_TTL_MS = 60 * 60 * 1000L   // 缓存新鲜期：期内不发请求
private const val MAX_QUERY_LENGTH = 100           // 城市名长度上限，防止拼出异常长 URL
private const val MAX_JSON_DEPTH = 16              // JSON 嵌套上限，防递归栈溢出

data class GeoCity(
    val id: Long,
    val name: String,
    val admin1: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
)

data class DailyWeather(
    val date: LocalDate,
    val minCelsius: Double,
    val maxCelsius: Double,
    val code: Int,
)

data class WeatherPrefs(
    val enabled: Boolean = false,        // 默认关闭，关闭时不发任何请求
    val cityLabel: String = "",          // 已选城市的显示名
    val latitude: Double = Double.NaN,   // 未选城市时为 NaN
    val longitude: Double = Double.NaN,
) {
    val hasCity: Boolean get() = !latitude.isNaN() && !longitude.isNaN()
}

data class CachedForecast(
    val latitude: Double,
    val longitude: Double,
    val fetchedAtMs: Long,
    val body: String,
)

// ---- 严格 JSON 解析：响应不可信，只接受标准结构，限制嵌套深度 ----

private class JsonParser(private val text: String) {
    private var index = 0 // 当前字符位置
    private var depth = 0 // 当前容器嵌套深度

    fun parse(): Any? {
        val value = parseValue()
        skipWhitespace()
        if (index < text.length) throw IllegalArgumentException("JSON 尾部有多余内容")
        return value
    }

    private fun parseValue(): Any? {
        skipWhitespace()
        if (index >= text.length) throw IllegalArgumentException("JSON 意外结束")
        if (depth >= MAX_JSON_DEPTH) throw IllegalArgumentException("JSON 嵌套过深")
        return when (text[index]) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseWord("true", true)
            'f' -> parseWord("false", false)
            'n' -> parseWord("null", null)
            else -> parseNumber()
        }
    }

    private fun parseObject(): Map<String, Any?> {
        depth++
        index++ // 跳过 '{'
        val result = LinkedHashMap<String, Any?>()
        skipWhitespace()
        if (peek() == '}') {
            index++
            depth--
            return result
        }
        while (true) {
            skipWhitespace()
            if (peek() != '"') throw IllegalArgumentException("对象键必须是字符串")
            val key = parseString()
            skipWhitespace()
            if (peek() != ':') throw IllegalArgumentException("对象缺少冒号")
            index++
            result[key] = parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                '}' -> {
                    index++
                    depth--
                    return result
                }
                else -> throw IllegalArgumentException("对象缺少逗号或右花括号")
            }
        }
    }

    private fun parseArray(): List<Any?> {
        depth++
        index++ // 跳过 '['
        val result = ArrayList<Any?>()
        skipWhitespace()
        if (peek() == ']') {
            index++
            depth--
            return result
        }
        while (true) {
            result += parseValue()
            skipWhitespace()
            when (peek()) {
                ',' -> index++
                ']' -> {
                    index++
                    depth--
                    return result
                }
                else -> throw IllegalArgumentException("数组缺少逗号或右方括号")
            }
        }
    }

    private fun parseString(): String {
        index++ // 跳过起始引号
        val out = StringBuilder()
        while (true) {
            if (index >= text.length) throw IllegalArgumentException("字符串未闭合")
            when (val c = text[index++]) {
                '"' -> return out.toString()
                '\\' -> {
                    if (index >= text.length) throw IllegalArgumentException("转义未完成")
                    when (val escaped = text[index++]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            if (index + 4 > text.length) throw IllegalArgumentException("\\u 转义不完整")
                            val code = text.substring(index, index + 4).toIntOrNull(16)
                                ?: throw IllegalArgumentException("\\u 转义非法")
                            out.append(code.toChar())
                            index += 4
                        }
                        else -> throw IllegalArgumentException("未知转义")
                    }
                }
                else -> {
                    if (c < ' ') throw IllegalArgumentException("字符串含控制字符")
                    out.append(c)
                }
            }
        }
    }

    private fun parseNumber(): Double {
        val start = index
        if (peek() == '-') index++
        val integerStart = index
        while (index < text.length && text[index].isDigit()) index++
        if (index == integerStart) throw IllegalArgumentException("非法数字")
        if (index < text.length && text[index] == '.') {
            index++
            val fractionStart = index
            while (index < text.length && text[index].isDigit()) index++
            if (index == fractionStart) throw IllegalArgumentException("非法小数")
        }
        if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
            index++
            if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
            val exponentStart = index
            while (index < text.length && text[index].isDigit()) index++
            if (index == exponentStart) throw IllegalArgumentException("非法指数")
        }
        return text.substring(start, index).toDoubleOrNull() ?: throw IllegalArgumentException("非法数字")
    }

    private fun parseWord(word: String, value: Any?): Any? {
        if (!text.startsWith(word, index)) throw IllegalArgumentException("非法字面量")
        index += word.length
        return value
    }

    private fun skipWhitespace() {
        while (index < text.length && text[index] in WHITESPACE) index++
    }

    private fun peek(): Char {
        if (index >= text.length) throw IllegalArgumentException("JSON 意外结束")
        return text[index]
    }
}

private val WHITESPACE = charArrayOf(' ', '\t', '\n', '\r')

// ---- 响应解析：只取需要的字段，数值一律按 Double，缺失的天直接跳过 ----

fun parseForecast(json: String): List<DailyWeather> {
    val root = JsonParser(json).parse() as? Map<*, *> ?: error("forecast 根不是对象")
    val daily = root["daily"] as? Map<*, *> ?: error("forecast 缺少 daily")
    val time = daily["time"] as? List<*> ?: error("forecast 缺少 daily.time")
    val max = daily["temperature_2m_max"] as? List<*> ?: error("forecast 缺少最高气温")
    val min = daily["temperature_2m_min"] as? List<*> ?: error("forecast 缺少最低气温")
    val code = daily["weather_code"] as? List<*> ?: error("forecast 缺少天气代码")
    require(time.size == max.size && time.size == min.size && time.size == code.size) { "daily 数组长度不一致" }

    val days = ArrayList<DailyWeather>(time.size)
    for (i in time.indices) {
        val date = (time[i] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: continue
        val high = max[i] as? Double ?: continue // 某天缺值就不显示这一天
        val low = min[i] as? Double ?: continue
        val weatherCode = (code[i] as? Double)?.toInt() ?: continue
        days += DailyWeather(date, low, high, weatherCode)
    }
    return days
}

fun parseGeocoding(json: String): List<GeoCity> {
    val root = JsonParser(json).parse() as? Map<*, *> ?: error("geocoding 根不是对象")
    val results = root["results"] as? List<*> ?: return emptyList() // 无匹配时没有 results 字段
    return results.mapNotNull { entry ->
        val city = entry as? Map<*, *> ?: return@mapNotNull null
        GeoCity(
            id = (city["id"] as? Double)?.toLong() ?: 0L,
            name = city["name"] as? String ?: return@mapNotNull null,
            admin1 = city["admin1"] as? String ?: "",
            country = city["country"] as? String ?: "",
            latitude = city["latitude"] as? Double ?: return@mapNotNull null,
            longitude = city["longitude"] as? Double ?: return@mapNotNull null,
        )
    }
}

fun weatherText(code: Int): String = when (code) {
    0 -> "晴"
    1 -> "大致晴朗"
    2 -> "多云"
    3 -> "阴"
    45, 48 -> "雾"
    51, 53, 55 -> "毛毛雨"
    56, 57 -> "冻毛毛雨"
    61 -> "小雨"
    63 -> "中雨"
    65 -> "大雨"
    66, 67 -> "冻雨"
    71 -> "小雪"
    73 -> "中雪"
    75 -> "大雪"
    77 -> "米雪"
    80 -> "小阵雨"
    81 -> "阵雨"
    82 -> "强阵雨"
    85, 86 -> "阵雪"
    95 -> "雷暴"
    96, 99 -> "雷暴伴冰雹"
    else -> "未知"
}

fun isCacheFresh(fetchedAtMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
    nowMs - fetchedAtMs in 0 until CACHE_TTL_MS

// ---- HTTPS 请求：host 只来自上面的常量，用户输入只经 URLEncoder 进入 query ----

suspend fun fetchDailyForecast(latitude: Double, longitude: Double): String =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val url = FORECAST_ENDPOINT +
            "?latitude=" + latitude +
            "&longitude=" + longitude +
            "&daily=temperature_2m_max,temperature_2m_min,weather_code" +
            "&timezone=auto&forecast_days=" + FORECAST_DAYS
        httpGet(url)
    }

suspend fun fetchCities(query: String): String =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val name = query.trim().take(MAX_QUERY_LENGTH)
        require(name.isNotEmpty()) { "城市名不能为空" }
        val url = GEOCODING_ENDPOINT +
            "?name=" + URLEncoder.encode(name, "UTF-8") +
            "&count=10&language=zh&format=json"
        httpGet(url)
    }

private fun httpGet(url: String): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        check(connection is HttpsURLConnection) { "天气请求仅允许 HTTPS" } // 常量已写死 https，这里再兜一层
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.requestMethod = "GET"
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_OK) throw IOException("天气服务返回 HTTP $status")
        connection.inputStream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_BODY_BYTES) throw IOException("天气响应超出大小上限")
                out.write(buffer, 0, read)
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    } finally {
        connection.disconnect()
    }
}

// ---- 状态与缓存：私有 SharedPreferences("weather")，不进 planner.txt，不经 Codec ----

object WeatherStore {
    private const val PREFS = "weather"           // 与 planner.txt 完全独立
    private const val KEY_ENABLED = "enabled"     // 天气开关
    private const val KEY_LABEL = "cityLabel"     // 城市显示名
    private const val KEY_LAT = "latitude"        // 城市纬度
    private const val KEY_LON = "longitude"       // 城市经度
    private const val KEY_CACHE = "cache"         // 最近一次 forecast 原始响应
    private const val KEY_CACHE_LAT = "cacheLat"  // 缓存对应的纬度
    private const val KEY_CACHE_LON = "cacheLon"  // 缓存对应的经度
    private const val KEY_CACHE_AT = "cacheAt"    // 缓存抓取时刻

    private val prefsFlow = MutableStateFlow(WeatherPrefs()) // 进程内唯一可观察配置
    val prefs: StateFlow<WeatherPrefs> = prefsFlow.asStateFlow()

    @Volatile private var initialized = false // 只从磁盘读一次

    @Synchronized
    fun ensureInit(context: Context) {
        if (initialized) return
        val sp = shared(context)
        prefsFlow.value = WeatherPrefs(
            enabled = sp.getBoolean(KEY_ENABLED, false),
            cityLabel = sp.getString(KEY_LABEL, "").orEmpty(),
            latitude = sp.getString(KEY_LAT, null)?.toDoubleOrNull() ?: Double.NaN,
            longitude = sp.getString(KEY_LON, null)?.toDoubleOrNull() ?: Double.NaN,
        )
        initialized = true
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        edit(context) { it.putBoolean(KEY_ENABLED, enabled) }
        prefsFlow.value = prefsFlow.value.copy(enabled = enabled)
    }

    fun setCity(context: Context, city: GeoCity) {
        // 城市名与坐标一起落盘，避免出现「名字换了坐标没换」的中间态
        edit(context) {
            it.putString(KEY_LABEL, city.name)
                .putString(KEY_LAT, city.latitude.toString())
                .putString(KEY_LON, city.longitude.toString())
        }
        prefsFlow.value = prefsFlow.value.copy(
            cityLabel = city.name,
            latitude = city.latitude,
            longitude = city.longitude,
        )
    }

    fun cachedForecast(context: Context, latitude: Double, longitude: Double): CachedForecast? {
        val sp = shared(context)
        val body = sp.getString(KEY_CACHE, null) ?: return null
        val cacheLat = sp.getString(KEY_CACHE_LAT, null)?.toDoubleOrNull() ?: return null
        val cacheLon = sp.getString(KEY_CACHE_LON, null)?.toDoubleOrNull() ?: return null
        if (cacheLat != latitude || cacheLon != longitude) return null // 换城市后旧缓存作废
        return CachedForecast(cacheLat, cacheLon, sp.getLong(KEY_CACHE_AT, 0L), body)
    }

    fun saveForecastCache(context: Context, latitude: Double, longitude: Double, body: String) {
        edit(context) {
            it.putString(KEY_CACHE, body)
                .putString(KEY_CACHE_LAT, latitude.toString())
                .putString(KEY_CACHE_LON, longitude.toString())
                .putLong(KEY_CACHE_AT, System.currentTimeMillis())
        }
    }

    private fun shared(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun edit(context: Context, block: (SharedPreferences.Editor) -> Unit) {
        val editor = shared(context).edit()
        block(editor)
        editor.apply()
    }
}
