// Open-Meteo 天气数据层：严格 JSON 解析、逐日预报、WMO 文案、私有缓存与 HTTPS 请求；城市来自内置列表，不搜索。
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
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection

private const val FORECAST_ENDPOINT = "https://api.open-meteo.com/v1/forecast"          // 固定预报 host，坐标只以数字拼进 query
private const val MAX_BODY_BYTES = 256 * 1024      // 响应体上限，16 天预报实际约 1 KiB
private const val CONNECT_TIMEOUT_MS = 8_000       // 连接超时
private const val READ_TIMEOUT_MS = 8_000          // 读取超时
private const val FORECAST_DAYS = 16               // Open-Meteo 单次逐日预报上限
private const val CACHE_TTL_MS = 60 * 60 * 1000L   // 缓存新鲜期：期内不发请求
private const val MAX_JSON_DEPTH = 16              // JSON 嵌套上限，防递归栈溢出

/** 内置城市：名称 + 坐标，点选即用。 */
data class PresetCity(
    val name: String,
    val latitude: Double,
    val longitude: Double,
)

/** 内置省级行政区：一级选省、二级选市，选了直接用坐标，不搜索、不联网查地名。 */
data class PresetProvince(
    val name: String,
    val cities: List<PresetCity>,
)

val PRESET_PROVINCES: List<PresetProvince> = listOf(
    PresetProvince("北京", listOf(
        PresetCity("北京", 39.90, 116.41)
    )),
    PresetProvince("天津", listOf(
        PresetCity("天津", 39.13, 117.20)
    )),
    PresetProvince("上海", listOf(
        PresetCity("上海", 31.23, 121.47)
    )),
    PresetProvince("重庆", listOf(
        PresetCity("重庆", 29.56, 106.55)
    )),
    PresetProvince("河北", listOf(
        PresetCity("石家庄", 38.04, 114.51),
        PresetCity("唐山", 39.63, 118.18),
        PresetCity("秦皇岛", 39.94, 119.60),
        PresetCity("邯郸", 36.63, 114.54),
        PresetCity("邢台", 37.07, 114.50),
        PresetCity("保定", 38.87, 115.46),
        PresetCity("张家口", 40.77, 114.88),
        PresetCity("承德", 40.95, 117.96),
        PresetCity("沧州", 38.30, 116.84),
        PresetCity("廊坊", 39.54, 116.68),
        PresetCity("衡水", 37.74, 115.67)
    )),
    PresetProvince("山西", listOf(
        PresetCity("太原", 37.87, 112.55),
        PresetCity("大同", 40.08, 113.30),
        PresetCity("阳泉", 37.86, 113.58),
        PresetCity("长治", 36.20, 113.12),
        PresetCity("晋城", 35.49, 112.85),
        PresetCity("朔州", 39.33, 112.43),
        PresetCity("晋中", 37.69, 112.75),
        PresetCity("运城", 35.03, 111.00),
        PresetCity("忻州", 38.42, 112.73),
        PresetCity("临汾", 36.09, 111.52),
        PresetCity("吕梁", 37.52, 111.14)
    )),
    PresetProvince("内蒙古", listOf(
        PresetCity("呼和浩特", 40.84, 111.75),
        PresetCity("包头", 40.66, 109.84),
        PresetCity("乌海", 39.65, 106.79),
        PresetCity("赤峰", 42.26, 118.89),
        PresetCity("通辽", 43.65, 122.24),
        PresetCity("鄂尔多斯", 39.61, 109.78),
        PresetCity("呼伦贝尔", 49.21, 119.77),
        PresetCity("巴彦淖尔", 40.74, 107.42),
        PresetCity("乌兰察布", 40.99, 113.13),
        PresetCity("兴安盟", 46.07, 122.06),
        PresetCity("锡林郭勒", 43.93, 116.05),
        PresetCity("阿拉善", 38.84, 105.67)
    )),
    PresetProvince("辽宁", listOf(
        PresetCity("沈阳", 41.80, 123.43),
        PresetCity("大连", 38.91, 121.61),
        PresetCity("鞍山", 41.11, 122.99),
        PresetCity("抚顺", 41.88, 123.96),
        PresetCity("本溪", 41.29, 123.77),
        PresetCity("丹东", 40.13, 124.38),
        PresetCity("锦州", 41.10, 121.13),
        PresetCity("营口", 40.67, 122.24),
        PresetCity("阜新", 42.02, 121.67),
        PresetCity("辽阳", 41.27, 123.17),
        PresetCity("盘锦", 41.12, 122.07),
        PresetCity("铁岭", 42.29, 123.84),
        PresetCity("朝阳", 41.57, 120.45),
        PresetCity("葫芦岛", 40.71, 120.84)
    )),
    PresetProvince("吉林", listOf(
        PresetCity("长春", 43.88, 125.32),
        PresetCity("吉林", 43.84, 126.55),
        PresetCity("四平", 43.17, 124.35),
        PresetCity("辽源", 42.89, 125.14),
        PresetCity("通化", 41.73, 125.94),
        PresetCity("白山", 41.94, 126.42),
        PresetCity("松原", 45.14, 124.83),
        PresetCity("白城", 45.62, 122.84),
        PresetCity("延边", 42.91, 129.51)
    )),
    PresetProvince("黑龙江", listOf(
        PresetCity("哈尔滨", 45.80, 126.53),
        PresetCity("齐齐哈尔", 47.35, 123.92),
        PresetCity("鸡西", 45.30, 130.97),
        PresetCity("鹤岗", 47.35, 130.30),
        PresetCity("双鸭山", 46.65, 131.16),
        PresetCity("大庆", 46.59, 125.10),
        PresetCity("伊春", 47.73, 128.84),
        PresetCity("佳木斯", 46.80, 130.32),
        PresetCity("七台河", 45.77, 131.00),
        PresetCity("牡丹江", 44.55, 129.63),
        PresetCity("黑河", 50.25, 127.53),
        PresetCity("绥化", 46.65, 126.99),
        PresetCity("大兴安岭", 50.42, 124.12)
    )),
    PresetProvince("江苏", listOf(
        PresetCity("南京", 32.06, 118.80),
        PresetCity("无锡", 31.49, 120.31),
        PresetCity("徐州", 34.26, 117.19),
        PresetCity("常州", 31.81, 119.97),
        PresetCity("苏州", 31.30, 120.58),
        PresetCity("南通", 31.98, 120.89),
        PresetCity("连云港", 34.60, 119.22),
        PresetCity("淮安", 33.61, 119.02),
        PresetCity("盐城", 33.35, 120.16),
        PresetCity("扬州", 32.39, 119.41),
        PresetCity("镇江", 32.19, 119.42),
        PresetCity("泰州", 32.46, 119.92),
        PresetCity("宿迁", 33.96, 118.28)
    )),
    PresetProvince("浙江", listOf(
        PresetCity("杭州", 30.27, 120.16),
        PresetCity("宁波", 29.87, 121.54),
        PresetCity("温州", 28.00, 120.67),
        PresetCity("嘉兴", 30.75, 120.76),
        PresetCity("湖州", 30.87, 120.09),
        PresetCity("绍兴", 30.03, 120.58),
        PresetCity("金华", 29.08, 119.65),
        PresetCity("衢州", 28.94, 118.87),
        PresetCity("舟山", 29.99, 122.21),
        PresetCity("台州", 28.66, 121.42),
        PresetCity("丽水", 28.45, 119.92)
    )),
    PresetProvince("安徽", listOf(
        PresetCity("合肥", 31.82, 117.23),
        PresetCity("芜湖", 31.35, 118.43),
        PresetCity("蚌埠", 32.92, 117.39),
        PresetCity("淮南", 32.63, 117.02),
        PresetCity("马鞍山", 31.67, 118.51),
        PresetCity("淮北", 33.95, 116.80),
        PresetCity("铜陵", 30.95, 117.81),
        PresetCity("安庆", 30.54, 117.06),
        PresetCity("黄山", 29.71, 118.34),
        PresetCity("滁州", 32.30, 118.32),
        PresetCity("阜阳", 32.89, 115.81),
        PresetCity("宿州", 33.65, 116.96),
        PresetCity("六安", 31.75, 116.52),
        PresetCity("亳州", 33.85, 115.78),
        PresetCity("池州", 30.66, 117.49),
        PresetCity("宣城", 30.94, 118.76)
    )),
    PresetProvince("福建", listOf(
        PresetCity("福州", 26.07, 119.30),
        PresetCity("厦门", 24.48, 118.09),
        PresetCity("莆田", 25.45, 119.01),
        PresetCity("三明", 26.26, 117.64),
        PresetCity("泉州", 24.87, 118.68),
        PresetCity("漳州", 24.51, 117.65),
        PresetCity("南平", 26.64, 118.18),
        PresetCity("龙岩", 25.08, 117.02),
        PresetCity("宁德", 26.66, 119.55)
    )),
    PresetProvince("江西", listOf(
        PresetCity("南昌", 28.68, 115.86),
        PresetCity("景德镇", 29.27, 117.18),
        PresetCity("萍乡", 27.62, 113.85),
        PresetCity("九江", 29.71, 116.00),
        PresetCity("新余", 27.82, 114.92),
        PresetCity("鹰潭", 28.26, 117.07),
        PresetCity("赣州", 25.83, 114.93),
        PresetCity("吉安", 27.11, 114.99),
        PresetCity("宜春", 27.80, 114.42),
        PresetCity("抚州", 27.98, 116.36),
        PresetCity("上饶", 28.45, 117.94)
    )),
    PresetProvince("山东", listOf(
        PresetCity("济南", 36.65, 117.12),
        PresetCity("青岛", 36.07, 120.38),
        PresetCity("淄博", 36.81, 118.05),
        PresetCity("枣庄", 34.81, 117.32),
        PresetCity("东营", 37.43, 118.67),
        PresetCity("烟台", 37.46, 121.45),
        PresetCity("潍坊", 36.70, 119.16),
        PresetCity("济宁", 35.42, 116.59),
        PresetCity("泰安", 36.20, 117.09),
        PresetCity("威海", 37.51, 122.12),
        PresetCity("日照", 35.42, 119.53),
        PresetCity("临沂", 35.10, 118.36),
        PresetCity("德州", 37.44, 116.36),
        PresetCity("聊城", 36.46, 115.99),
        PresetCity("滨州", 37.38, 117.97),
        PresetCity("菏泽", 35.23, 115.48)
    )),
    PresetProvince("河南", listOf(
        PresetCity("郑州", 34.75, 113.63),
        PresetCity("开封", 34.80, 114.31),
        PresetCity("洛阳", 34.62, 112.45),
        PresetCity("平顶山", 33.77, 113.19),
        PresetCity("安阳", 36.10, 114.39),
        PresetCity("鹤壁", 35.75, 114.30),
        PresetCity("新乡", 35.30, 113.93),
        PresetCity("焦作", 35.22, 113.24),
        PresetCity("濮阳", 35.76, 115.03),
        PresetCity("许昌", 34.04, 113.85),
        PresetCity("漯河", 33.58, 114.05),
        PresetCity("三门峡", 34.77, 111.20),
        PresetCity("南阳", 32.99, 112.53),
        PresetCity("商丘", 34.41, 115.66),
        PresetCity("信阳", 32.15, 114.09),
        PresetCity("周口", 33.63, 114.70),
        PresetCity("驻马店", 33.01, 114.02)
    )),
    PresetProvince("湖北", listOf(
        PresetCity("武汉", 30.59, 114.31),
        PresetCity("黄石", 30.20, 115.04),
        PresetCity("十堰", 32.63, 110.80),
        PresetCity("宜昌", 30.69, 111.29),
        PresetCity("襄阳", 32.01, 112.12),
        PresetCity("鄂州", 30.39, 114.89),
        PresetCity("荆门", 31.04, 112.20),
        PresetCity("孝感", 30.92, 113.92),
        PresetCity("荆州", 30.33, 112.24),
        PresetCity("黄冈", 30.45, 114.87),
        PresetCity("咸宁", 29.84, 114.32),
        PresetCity("随州", 31.72, 113.38),
        PresetCity("恩施", 30.27, 109.49),
        PresetCity("仙桃", 30.36, 113.44)
    )),
    PresetProvince("湖南", listOf(
        PresetCity("长沙", 28.23, 112.94),
        PresetCity("株洲", 27.83, 113.13),
        PresetCity("湘潭", 27.83, 112.94),
        PresetCity("衡阳", 26.89, 112.57),
        PresetCity("邵阳", 27.24, 111.47),
        PresetCity("岳阳", 29.36, 113.13),
        PresetCity("常德", 29.03, 111.70),
        PresetCity("张家界", 29.12, 110.48),
        PresetCity("益阳", 28.55, 112.36),
        PresetCity("郴州", 25.79, 113.01),
        PresetCity("永州", 26.42, 111.61),
        PresetCity("怀化", 27.55, 110.00),
        PresetCity("娄底", 27.70, 112.00),
        PresetCity("湘西", 28.26, 109.74)
    )),
    PresetProvince("广东", listOf(
        PresetCity("广州", 23.13, 113.26),
        PresetCity("韶关", 24.81, 113.60),
        PresetCity("深圳", 22.54, 114.06),
        PresetCity("珠海", 22.27, 113.58),
        PresetCity("汕头", 23.35, 116.68),
        PresetCity("佛山", 23.02, 113.12),
        PresetCity("江门", 22.58, 113.08),
        PresetCity("湛江", 21.27, 110.36),
        PresetCity("茂名", 21.66, 110.93),
        PresetCity("肇庆", 23.05, 112.47),
        PresetCity("惠州", 23.11, 114.42),
        PresetCity("梅州", 24.29, 116.12),
        PresetCity("汕尾", 22.79, 115.37),
        PresetCity("河源", 23.74, 114.70),
        PresetCity("阳江", 21.86, 111.98),
        PresetCity("清远", 23.68, 113.06),
        PresetCity("东莞", 23.02, 113.75),
        PresetCity("中山", 22.52, 113.39),
        PresetCity("潮州", 23.66, 116.62),
        PresetCity("揭阳", 23.55, 116.37),
        PresetCity("云浮", 22.92, 112.04)
    )),
    PresetProvince("广西", listOf(
        PresetCity("南宁", 22.82, 108.32),
        PresetCity("柳州", 24.33, 109.42),
        PresetCity("桂林", 25.28, 110.29),
        PresetCity("梧州", 23.48, 111.28),
        PresetCity("北海", 21.48, 109.12),
        PresetCity("防城港", 21.69, 108.35),
        PresetCity("钦州", 21.98, 108.65),
        PresetCity("贵港", 23.11, 109.60),
        PresetCity("玉林", 22.65, 110.18),
        PresetCity("百色", 23.90, 106.62),
        PresetCity("贺州", 24.40, 111.57),
        PresetCity("河池", 24.70, 108.06),
        PresetCity("来宾", 23.75, 109.23),
        PresetCity("崇左", 22.38, 107.36)
    )),
    PresetProvince("海南", listOf(
        PresetCity("海口", 20.04, 110.32),
        PresetCity("三亚", 18.25, 109.51),
        PresetCity("儋州", 19.52, 109.58),
        PresetCity("三沙", 16.83, 112.34)
    )),
    PresetProvince("四川", listOf(
        PresetCity("成都", 30.57, 104.07),
        PresetCity("自贡", 29.34, 104.78),
        PresetCity("攀枝花", 26.58, 101.72),
        PresetCity("泸州", 28.87, 105.44),
        PresetCity("德阳", 31.13, 104.40),
        PresetCity("绵阳", 31.47, 104.68),
        PresetCity("广元", 32.44, 105.84),
        PresetCity("遂宁", 30.51, 105.57),
        PresetCity("内江", 29.58, 105.06),
        PresetCity("乐山", 29.55, 103.77),
        PresetCity("南充", 30.84, 106.08),
        PresetCity("眉山", 30.05, 103.83),
        PresetCity("宜宾", 28.77, 104.64),
        PresetCity("广安", 30.46, 106.63),
        PresetCity("达州", 31.21, 107.47),
        PresetCity("雅安", 30.01, 103.00),
        PresetCity("巴中", 31.87, 106.75),
        PresetCity("资阳", 30.12, 104.64),
        PresetCity("阿坝", 31.91, 102.21),
        PresetCity("甘孜", 30.05, 101.96),
        PresetCity("凉山", 27.89, 102.26)
    )),
    PresetProvince("贵州", listOf(
        PresetCity("贵阳", 26.65, 106.63),
        PresetCity("六盘水", 26.59, 104.83),
        PresetCity("遵义", 27.75, 107.02),
        PresetCity("安顺", 26.25, 105.95),
        PresetCity("毕节", 27.28, 105.29),
        PresetCity("铜仁", 27.73, 109.19),
        PresetCity("黔东南", 26.58, 107.98),
        PresetCity("黔南", 26.26, 107.52),
        PresetCity("黔西南", 25.09, 104.90)
    )),
    PresetProvince("云南", listOf(
        PresetCity("昆明", 24.88, 102.83),
        PresetCity("曲靖", 25.49, 103.80),
        PresetCity("玉溪", 24.35, 102.55),
        PresetCity("保山", 25.11, 99.16),
        PresetCity("昭通", 27.34, 103.72),
        PresetCity("丽江", 26.86, 100.23),
        PresetCity("普洱", 22.79, 100.97),
        PresetCity("临沧", 23.88, 100.09),
        PresetCity("楚雄", 25.04, 101.55),
        PresetCity("红河", 23.37, 103.38),
        PresetCity("文山", 23.37, 104.24),
        PresetCity("西双版纳", 22.01, 100.80),
        PresetCity("大理", 25.60, 100.27),
        PresetCity("德宏", 24.43, 98.59),
        PresetCity("怒江", 25.85, 98.86),
        PresetCity("迪庆", 27.83, 99.70)
    )),
    PresetProvince("西藏", listOf(
        PresetCity("拉萨", 29.65, 91.14),
        PresetCity("日喀则", 29.27, 88.88),
        PresetCity("昌都", 31.14, 97.17),
        PresetCity("林芝", 29.65, 94.36),
        PresetCity("山南", 29.24, 91.77),
        PresetCity("那曲", 31.48, 92.06),
        PresetCity("阿里", 32.50, 80.10)
    )),
    PresetProvince("陕西", listOf(
        PresetCity("西安", 34.34, 108.94),
        PresetCity("铜川", 34.90, 108.95),
        PresetCity("宝鸡", 34.36, 107.24),
        PresetCity("咸阳", 34.33, 108.71),
        PresetCity("渭南", 34.50, 109.51),
        PresetCity("延安", 36.59, 109.49),
        PresetCity("汉中", 33.07, 107.02),
        PresetCity("榆林", 38.29, 109.73),
        PresetCity("安康", 32.69, 109.03),
        PresetCity("商洛", 33.87, 109.94)
    )),
    PresetProvince("甘肃", listOf(
        PresetCity("兰州", 36.06, 103.83),
        PresetCity("嘉峪关", 39.77, 98.29),
        PresetCity("金昌", 38.52, 102.19),
        PresetCity("白银", 36.55, 104.14),
        PresetCity("天水", 34.58, 105.72),
        PresetCity("武威", 37.93, 102.64),
        PresetCity("张掖", 38.93, 100.45),
        PresetCity("平凉", 35.54, 106.68),
        PresetCity("酒泉", 39.73, 98.49),
        PresetCity("庆阳", 35.71, 107.64),
        PresetCity("定西", 35.58, 104.63),
        PresetCity("陇南", 33.40, 104.92),
        PresetCity("临夏", 35.60, 103.21),
        PresetCity("甘南", 35.00, 102.91)
    )),
    PresetProvince("青海", listOf(
        PresetCity("西宁", 36.62, 101.78),
        PresetCity("海东", 36.50, 102.10),
        PresetCity("海北州", 36.90, 100.90),
        PresetCity("黄南州", 35.52, 102.02),
        PresetCity("海南州", 36.28, 100.62),
        PresetCity("果洛州", 34.47, 100.24),
        PresetCity("玉树", 33.00, 97.01),
        PresetCity("海西州", 37.37, 97.37)
    )),
    PresetProvince("宁夏", listOf(
        PresetCity("银川", 38.49, 106.23),
        PresetCity("石嘴山", 38.98, 106.38),
        PresetCity("吴忠", 37.99, 106.20),
        PresetCity("固原", 36.00, 106.24),
        PresetCity("中卫", 37.50, 105.18)
    )),
    PresetProvince("新疆", listOf(
        PresetCity("乌鲁木齐", 43.83, 87.62),
        PresetCity("克拉玛依", 45.58, 84.89),
        PresetCity("吐鲁番", 42.95, 89.19),
        PresetCity("哈密", 42.82, 93.51),
        PresetCity("昌吉", 44.01, 87.30),
        PresetCity("博尔塔拉", 44.91, 82.07),
        PresetCity("巴音郭楞", 41.76, 86.15),
        PresetCity("阿克苏", 41.17, 80.26),
        PresetCity("克孜勒苏", 39.72, 76.17),
        PresetCity("喀什", 39.47, 75.99),
        PresetCity("和田", 37.11, 79.92),
        PresetCity("伊犁", 43.92, 81.28),
        PresetCity("塔城", 46.75, 82.98),
        PresetCity("阿勒泰", 47.84, 88.14)
    )),
    PresetProvince("香港", listOf(
        PresetCity("香港", 22.28, 114.16)
    )),
    PresetProvince("澳门", listOf(
        PresetCity("澳门", 22.20, 113.55)
    )),
    PresetProvince("台湾", listOf(
        PresetCity("台北", 25.03, 121.57),
        PresetCity("新北", 25.01, 121.47),
        PresetCity("台中", 24.15, 120.67),
        PresetCity("台南", 22.99, 120.21),
        PresetCity("高雄", 22.62, 120.31)
    )),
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

// ---- HTTPS 请求：host 只来自上面的常量，坐标只以 Double 拼 query ----

suspend fun fetchDailyForecast(latitude: Double, longitude: Double): String =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val url = FORECAST_ENDPOINT +
            "?latitude=" + latitude +
            "&longitude=" + longitude +
            "&daily=temperature_2m_max,temperature_2m_min,weather_code" +
            "&timezone=auto&forecast_days=" + FORECAST_DAYS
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

    fun setCity(context: Context, city: PresetCity) {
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
