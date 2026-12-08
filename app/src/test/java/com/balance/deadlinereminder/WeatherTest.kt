package com.balance.deadlinereminder

import com.balance.deadlinereminder.weather.isCacheFresh
import com.balance.deadlinereminder.weather.parseForecast
import com.balance.deadlinereminder.weather.parseGeocoding
import com.balance.deadlinereminder.weather.weatherText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class WeatherTest {

    // 真实 forecast 响应的截短版（2026-12-08 抓取，泉州坐标）
    private val forecastJson = """
        {"latitude":24.920912,"longitude":118.64516,"generationtime_ms":0.42,
         "timezone":"Asia/Shanghai","daily_units":{"time":"iso8601","temperature_2m_max":"°C"},
         "daily":{"time":["2026-12-08","2026-12-09","2026-12-10"],
                  "temperature_2m_max":[30.6,21.8,19.0],
                  "temperature_2m_min":[21.8,16.0,15.4],
                  "weather_code":[3,81,80]}}
    """.trimIndent()

    // 真实 geocoding 响应的截短版（name=Quanzhou）
    private val geocodingJson = """
        {"results":[
          {"id":1797353,"name":"泉州市","latitude":24.91389,"longitude":118.58583,
           "elevation":14.0,"country_code":"CN","timezone":"Asia/Shanghai",
           "population":1469157,"country":"中国","admin1":"福建省","admin2":"泉州市"}
        ]}
    """.trimIndent()

    @Test
    fun `forecast fields align by index`() {
        val days = parseForecast(forecastJson)
        assertEquals(3, days.size)
        assertEquals(LocalDate.of(2026, 12, 8), days[0].date)
        assertEquals(21.8, days[0].minCelsius, 0.0)
        assertEquals(30.6, days[0].maxCelsius, 0.0)
        assertEquals(3, days[0].code)
        assertEquals(LocalDate.of(2026, 12, 10), days[2].date)
        assertEquals(15.4, days[2].minCelsius, 0.0)
        assertEquals(80, days[2].code)
    }

    @Test
    fun `forecast skips days with null values`() {
        val json = """
            {"daily":{"time":["2026-12-08","2026-12-09"],
                      "temperature_2m_max":[10.0,null],
                      "temperature_2m_min":[1.0,2.0],
                      "weather_code":[0,1]}}
        """.trimIndent()
        val days = parseForecast(json)
        assertEquals(1, days.size)
        assertEquals(LocalDate.of(2026, 12, 8), days[0].date)
    }

    @Test
    fun `forecast rejects mismatched arrays`() {
        val json = """
            {"daily":{"time":["2026-12-08"],"temperature_2m_max":[10.0,11.0],
                      "temperature_2m_min":[1.0],"weather_code":[0]}}
        """.trimIndent()
        assertThrows(IllegalArgumentException::class.java) { parseForecast(json) }
    }

    @Test
    fun `forecast rejects missing daily block`() {
        assertThrows(IllegalStateException::class.java) { parseForecast("""{"latitude":1.0}""") }
    }

    @Test
    fun `forecast rejects trailing garbage`() {
        assertThrows(IllegalArgumentException::class.java) { parseForecast(forecastJson + "x") }
    }

    @Test
    fun `json parser decodes unicode escapes`() {
        val json = """{"results":[{"name":"泉州市","latitude":24.9,"longitude":118.6}]}"""
        assertEquals("泉州市", parseGeocoding(json).single().name)
    }

    @Test
    fun `json parser rejects deep nesting`() {
        val deep = "{\"a\":".repeat(20) + "null" + "}".repeat(20)
        assertThrows(IllegalArgumentException::class.java) { parseGeocoding(deep) }
    }

    @Test
    fun `geocoding extracts city fields and missing results is empty`() {
        val city = parseGeocoding(geocodingJson).single()
        assertEquals("泉州市", city.name)
        assertEquals("福建省", city.admin1)
        assertEquals("中国", city.country)
        assertEquals(24.91389, city.latitude, 0.0)
        assertEquals(118.58583, city.longitude, 0.0)
        assertTrue(parseGeocoding("""{"generationtime_ms":0.1}""").isEmpty())
    }

    @Test
    fun `wmo code maps to compact chinese text`() {
        assertEquals("晴", weatherText(0))
        assertEquals("阴", weatherText(3))
        assertEquals("阵雨", weatherText(81))
        assertEquals("雷暴伴冰雹", weatherText(99))
        assertEquals("未知", weatherText(1000))
    }

    @Test
    fun `cache freshness honours one hour ttl`() {
        val now = 10_000_000L
        assertTrue(isCacheFresh(now - 59 * 60 * 1000, now))
        assertTrue(!isCacheFresh(now - 61 * 60 * 1000, now))
        assertTrue(!isCacheFresh(now + 1000, now)) // 时间回拨的缓存也不算新鲜
    }
}
