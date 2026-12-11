package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.WeekParity
import com.balance.deadlinereminder.ocr.GridParser
import com.balance.deadlinereminder.ocr.OcrBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridParserTest {

    /** 造一个以 (cx, cy) 为中心的文本框，模拟 ML Kit 的输出。 */
    private fun box(text: String, cx: Int, cy: Int, w: Int = 90, h: Int = 20) =
        OcrBox(text, cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)

    private fun headerRow(y: Int = 15) = listOf(
        box("周一", 110, y), box("周二", 210, y), box("周三", 310, y),
        box("周四", 410, y), box("周五", 510, y),
    )

    @Test
    fun dayNumberOf_recognisesChineseAndDigits() {
        assertEquals(1, GridParser.dayNumberOf("周一"))
        assertEquals(3, GridParser.dayNumberOf("星期三"))
        assertEquals(7, GridParser.dayNumberOf("周日"))
        assertEquals(7, GridParser.dayNumberOf("周天"))
        assertEquals(5, GridParser.dayNumberOf("周5"))
        assertEquals(null, GridParser.dayNumberOf("高等数学"))
    }

    @Test
    fun parse_singleCellWithLocationAndWeeks() {
        val boxes = headerRow() + listOf(
            box("1", 20, 55, w = 20),
            box("2", 20, 115, w = 20),
            box("高等数学", 115, 50),
            box("教三201", 115, 70),
            box("1-16周", 115, 90),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        val c = result.courses[0]
        assertEquals(1, c.dayOfWeek)
        assertEquals(1, c.period)
        assertEquals("高等数学", c.name)
        assertEquals("教三201", c.location)
        assertEquals(1, c.startWeek)
        assertEquals(16, c.endWeek)
    }

    @Test
    fun parse_mergesConsecutivePeriodsOfSameCourse() {
        val boxes = headerRow() + listOf(
            box("1", 20, 55, w = 20),
            box("2", 20, 115, w = 20),
            box("大学英语", 115, 50),
            box("外语楼101", 115, 70),
            box("大学英语", 115, 110),
            box("外语楼101", 115, 130),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        assertEquals(1, result.courses[0].period)
        assertEquals(2, result.courses[0].endPeriod)
        assertEquals("大学英语", result.courses[0].name)
    }

    @Test
    fun parse_readsParityAndSeparatesColumns() {
        val boxes = headerRow() + listOf(
            box("1", 20, 55, w = 20),
            box("线性代数", 115, 50),
            box("单周", 115, 70),
            box("综合楼305", 115, 90),
            box("体育", 315, 50),
            box("操场", 315, 70),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(2, result.courses.size)
        val math = result.courses.first { it.name == "线性代数" }
        assertEquals(1, math.dayOfWeek)
        assertEquals(WeekParity.ODD, math.parity)
        assertEquals("综合楼305", math.location)

        val pe = result.courses.first { it.name == "体育" }
        assertEquals(3, pe.dayOfWeek)
        assertEquals("操场", pe.location)
    }

    /** 真机上踩到的坑：「实验楼C102」和「大学物理实验」被认反了。 */
    @Test
    fun parse_doesNotSwapCourseNameAndRoom() {
        val boxes = headerRow() + listOf(
            box("5", 20, 55, w = 20),
            box("大学物理实验", 415, 50),
            box("实验楼C102", 415, 70),
            box("4-18周", 415, 90),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        assertEquals("大学物理实验", result.courses[0].name)
        assertEquals("实验楼C102", result.courses[0].location)
        assertEquals(4, result.courses[0].startWeek)
        assertEquals(18, result.courses[0].endWeek)
    }

    /** 「1-16周(单)」这种写法之前识别不出单双周，还把「单」当成了老师。 */
    @Test
    fun parse_readsParityWrittenInParentheses() {
        val boxes = headerRow() + listOf(
            box("7", 20, 55, w = 20),
            box("数据结构", 315, 50),
            box("信息楼B301", 315, 70),
            box("1-16周(单)", 315, 90),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        val course = result.courses[0]
        assertEquals("数据结构", course.name)
        assertEquals("信息楼B301", course.location)
        assertEquals(WeekParity.ODD, course.parity)
        assertEquals("", course.teacher)
        assertEquals(1, course.startWeek)
        assertEquals(16, course.endWeek)
    }

    /** 课名本身带数字（大学英语2）时，教室应该选更像门牌号的 A402。 */
    @Test
    fun parse_prefersRoomCodeOverNameEndingWithDigit() {
        val boxes = headerRow() + listOf(
            box("1", 20, 55, w = 20),
            box("大学英语2", 115, 50),
            box("A402", 115, 70),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        assertEquals("大学英语2", result.courses[0].name)
        assertEquals("A402", result.courses[0].location)
    }

    // ---- 纵向课表：教务系统那种"星期是行、节次是列"的表格 ----

    /** 表头：星期/节次 + 上午/下午 + 第X-Y节 时间带。 */
    private fun bandHeader() = listOf(
        box("星期/节次", 60, 205, w = 90),
        box("上午", 250, 190, w = 60),
        box("第1-2节", 250, 222, w = 70),
        box("上午", 450, 190, w = 60),
        box("第3-5节", 450, 222, w = 70),
        box("下午", 650, 190, w = 60),
        box("第6-7节", 650, 222, w = 70),
    )

    private fun dayColumn() = listOf(
        box("一", 30, 300, w = 24),
        box("二", 30, 400, w = 24),
        box("三", 30, 500, w = 24),
        box("四", 30, 600, w = 24),
        box("五", 30, 700, w = 24),
    )

    @Test
    fun parse_verticalTimetable_withBrowserChromeAround() {
        val boxes = listOf(
            // 截图里的浏览器标签、地址栏、状态栏，都不该进网格
            box("12:34", 30, 10, w = 60),
            box("示例课表", 130, 60, w = 90),
            box("示例教务处", 200, 40, w = 150),
            box("timetable.example.edu/portal/schedule", 400, 110, w = 400),
        ) + bandHeader() + dayColumn() + listOf(
            // 周一那一行：格子里的 4 行文字垂直排布在"一"这一行附近
            box("软件工程实践(3学分)", 250, 265, w = 220),
            box("李老师", 250, 285, w = 80),
            box("教学楼A101", 250, 305, w = 90),
            box("1-16周 第1节-第2节", 250, 325, w = 180),
            // 周二那一行
            box("英语综合训练(2学分)", 450, 365, w = 180),
            box("张老师", 450, 385, w = 80),
            box("教学楼B305", 450, 405, w = 110),
            box("2-16周(双) 第3节-第4节", 450, 425, w = 200),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)
        assertEquals(2, result.courses.size)

        val mm = result.courses.first { it.name == "软件工程实践" }
        assertEquals(1, mm.dayOfWeek)          // 一
        assertEquals(1, mm.period)             // 第1节
        assertEquals(2, mm.endPeriod)          // 第2节
        assertEquals("教学楼A101", mm.location)
        assertEquals("李老师", mm.teacher)
        assertEquals(1, mm.startWeek)
        assertEquals(16, mm.endWeek)

        val en = result.courses.first { it.name == "英语综合训练" }
        assertEquals(2, en.dayOfWeek)          // 二
        assertEquals(3, en.period)             // 第3节
        assertEquals(4, en.endPeriod)          // 第4节
        assertEquals("教学楼B305", en.location)
        assertEquals(WeekParity.EVEN, en.parity)
        assertEquals(2, en.startWeek)
        assertEquals(16, en.endWeek)
    }

    @Test
    fun parse_verticalTimetable_usesBandWhenTextHasNoPeriod() {
        val boxes = bandHeader() + dayColumn() + listOf(
            box("体育", 450, 300, w = 70),
            box("操场", 450, 330, w = 70),
            box("1-16周", 450, 360, w = 90),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        val pe = result.courses[0]
        assertEquals("体育", pe.name)
        assertEquals("操场", pe.location)
        assertEquals(3, pe.period)   // 时间带"第3-5节"的起点
        assertEquals(5, pe.endPeriod)
    }

    /** 只上某几周的课（华大课表里真有 15、16 周这种写法）。 */
    @Test
    fun parse_keepsIrregularWeekSpec() {
        val boxes = headerRow() + listOf(
            box("3", 20, 55, w = 20),
            box("专题研讨(五)(0.25学分)", 315, 50, w = 240),
            box("赵老师", 315, 70, w = 80),
            box("教学楼E302", 315, 90, w = 90),
            box("15,16周 第3节-第4节", 315, 110, w = 200),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(1, result.courses.size)
        val c = result.courses[0]
        assertEquals("专题研讨(五)", c.name)
        assertEquals("教学楼E302", c.location)
        assertEquals("15,16", c.weekSpec)
        assertEquals(15, c.startWeek)
        assertEquals(16, c.endWeek)
    }

    @Test
    fun parse_reportsWarningWhenNoHeader() {        val boxes = listOf(
            box("高等数学", 115, 50),
            box("教三201", 115, 70),
        )
        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)
        assertTrue(result.warnings.isNotEmpty())
        assertEquals(0, result.courses.size)
    }

    @Test
    fun parse_emptyInputIsNotAnError() {
        val result = GridParser.parse(emptyList(), defaultTotalWeeks = 20)
        assertEquals(0, result.courses.size)
        assertTrue(result.warnings.isNotEmpty())
    }

    /**
     * 用手机上真机跑出来的 OCR 原文（带坐标）回放一遍，
     * 保证"教务系统截图 + 浏览器边框 + 缺星期字"这种真实情况不会退化。
     */
    @Test
    fun parse_realJwappScreenshotDump() {
        val text = javaClass.classLoader!!.getResourceAsStream("ocr_dump_real.txt")!!
            .bufferedReader().readText()
        val boxes = text.lineSequence().mapNotNull { line ->
            val m = Regex("^x=(-?\\d+) y=(-?\\d+) \\| (.*)$").find(line) ?: return@mapNotNull null
            val cx = m.groupValues[1].toInt()
            val cy = m.groupValues[2].toInt()
            // 原文只留了中心点，这里按平均字宽还原成一个框
            OcrBox(m.groupValues[3], cx - 40, cy - 10, cx + 40, cy + 10)
        }.toList()
        assertTrue(boxes.size > 50)

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)
        println("REAL warnings=${result.warnings}")
        result.courses.forEach { println("REAL COURSE: $it") }

        val names = result.courses.map { it.name }
        assertTrue("应该认出软件工程实践，实际=$names", names.any { it.contains("软件工程") })
        assertTrue("应该认出项目决策分析，实际=$names", names.any { it.contains("项目决策") })
        assertTrue("应该认出专题研讨，实际=$names", names.any { it.contains("专题研讨") })
    }

    /** 手机端今日校园课表截图实测（左列只认出「四」「六」、部分课程跨列粘连且学分换行）。 */
    @Test
    fun parse_realCpdailyTimetableScreenshot() {
        val boxes = listOf(
            OcrBox("17:28參", 75, 46, 219, 81),
            OcrBox("くX教务管理系统(测试)", 53, 160, 769, 216),
            OcrBox("く", 50, 292, 87, 349),
            OcrBox("星期/", 37, 534, 91, 556),
            OcrBox("节次", 42, 571, 87, 593),
            OcrBox("四", 53, 1475, 75, 1496),
            OcrBox("六", 52, 1969, 73, 1994),
            OcrBox("移动软件", 159, 640, 302, 674),
            OcrBox("开发(3学", 145, 685, 265, 721),
            OcrBox("分)", 145, 735, 178, 761),
            OcrBox("经3-1", 145, 772, 209, 797),
            OcrBox("上午", 201, 534, 246, 556),
            OcrBox("1-16周1-2节", 145, 809, 294, 836),
            OcrBox("1-25", 213, 567, 263, 593),
            OcrBox("移动软件", 159, 888, 302, 922),
            OcrBox("分)", 145, 983, 178, 1009),
            OcrBox("开发(3学", 145, 934, 267, 969),
            OcrBox("2节", 145, 1057, 186, 1083),
            OcrBox("2-16周(双)-", 133, 1016, 308, 1050),
            OcrBox("分)", 145, 1479, 178, 1505),
            OcrBox("系统(2学", 145, 1430, 267, 1465),
            OcrBox("永409", 145, 1516, 221, 1541),
            OcrBox("1-16周1-2节", 145, 1551, 292, 1581),
            OcrBox("形势与政", 159, 1632, 302, 1666),
            OcrBox("|策(五)(o.2", 125, 1675, 302, 1716),
            OcrBox("5学分)", 145, 1727, 223, 1753),
            OcrBox("|经302", 145, 1764, 220, 1789),
            OcrBox("13-14,1-2", 145, 1802, 283, 1828),
            OcrBox("く2026-2027学年第1学期〉", 338, 428, 742, 460),
            OcrBox("上午", 392, 534, 436, 556),
            OcrBox("#3-55", 371, 569, 454, 593),
            OcrBox("分)", 336, 735, 369, 761),
            OcrBox("杭603", 335, 773, 411, 798),
            OcrBox("华商管理专业实验", 350, 640, 683, 674),
            OcrBox("1-16F.3-4", 335, 810, 465, 835),
            OcrBox("(模块) (2学()(s学分)", 325, 684, 660, 726),
            OcrBox("信息分析", 350, 1136, 491, 1170),
            OcrBox("与預測(2", 336, 1184, 467, 1218),
            OcrBox("学分)", 336, 1231, 397, 1257),
            OcrBox("|决策支持数据挖 微观经济", 160, 1381, 694, 1422),
            OcrBox("杭302", 335, 1268, 410, 1294),
            OcrBox("课表", 492, 297, 587, 343),
            OcrBox("1-16,3-4", 335, 1303, 463, 1333),
            OcrBox("OS1%l3④100%", 610, 42, 1007, 82),
            OcrBox("(3.5)", 336, 1431, 445, 1457),
            OcrBox("9-16,3-5", 335, 1469, 470, 1496),
            OcrBox("书", 336, 1505, 359, 1528),
            OcrBox("下午", 583, 534, 626, 556),
            OcrBox("#6-75", 563, 568, 644, 594),
            OcrBox("|节", 515, 771, 561, 799),
            OcrBox("1-16,6-8", 526, 736, 657, 762),
            OcrBox("3)", 560, 1431, 664, 1472),
            OcrBox("杭803", 526, 1479, 603, 1505),
            OcrBox("1-16H,6-8", 526, 1517, 657, 1544),
            OcrBox("|学期周", 809, 422, 929, 464),
            OcrBox("下午", 773, 532, 815, 556),
            OcrBox("专业实验", 731, 639, 874, 674),
            OcrBox("节", 717, 772, 742, 798),
            OcrBox("#8-95", 752, 571, 838, 593),
            OcrBox("()(35)", 716, 685, 837, 723),
            OcrBox("1-16.6-8", 716, 736, 847, 761),
            OcrBox("微观经济", 735, 1381, 885, 1422),
            OcrBox("节", 717, 1553, 740, 1579),
            OcrBox("3)", 750, 1431, 855, 1469),
            OcrBox("杭803", 716, 1479, 793, 1505),
            OcrBox("1-16,6-8", 716, 1517, 847, 1544),
            OcrBox("日", 982, 430, 1004, 458),
            OcrBox("晚上", 964, 532, 1007, 555),
            OcrBox("#-135", 937, 571, 1035, 593),
            OcrBox("数据挖掘", 921, 1384, 1062, 1418),
            OcrBox("|节", 907, 1542, 931, 1567),
            OcrBox("(3.5)", 907, 1429, 1016, 1457),
            OcrBox("|经4-1", 896, 1465, 982, 1495),
            OcrBox("1-118,11-13", 907, 1506, 1048, 1533),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)
        assertEquals("courses=${result.courses.map { "${it.dayOfWeek}:${it.period}-${it.endPeriod}:${it.name}" }}", 10, result.courses.size)

        fun pick(d: Int, p: Int) = result.courses.firstOrNull { it.dayOfWeek == d && it.period == p }
            ?: error("missing day=$d period=$p in ${result.courses.map { "${it.dayOfWeek}:${it.period}-${it.endPeriod}:${it.name}" }}")

        val mon1 = pick(1, 1)
        assertEquals("移动软件开发", mon1.name)
        assertEquals("经3-1", mon1.location)
        assertEquals(2, mon1.endPeriod)
        assertEquals(1, mon1.startWeek)
        assertEquals(16, mon1.endWeek)

        val mon3 = pick(1, 3)
        assertTrue(mon3.name.startsWith("华商管理"))
        assertEquals("杭603", mon3.location)
        assertEquals(4, mon3.endPeriod)

        val mon6 = pick(1, 6)
        assertEquals("专业实验", mon6.name)
        assertEquals(8, mon6.endPeriod)

        val tue1 = pick(2, 1)
        assertEquals("移动软件开发", tue1.name)
        assertEquals(WeekParity.EVEN, tue1.parity)
        assertEquals(2, tue1.endPeriod)

        val wed3 = pick(3, 3)
        assertTrue(wed3.name.startsWith("信息分析"))
        assertEquals("杭302", wed3.location)
        assertEquals(4, wed3.endPeriod)

        val thu1 = pick(4, 1)
        assertTrue(thu1.name.contains("决策支持") && thu1.name.contains("系统"))
        assertEquals("永409", thu1.location)
        assertEquals(2, thu1.endPeriod)

        val thu3 = pick(4, 3)
        assertTrue(thu3.name.startsWith("数据挖"))
        assertEquals(5, thu3.endPeriod)
        assertEquals(9, thu3.startWeek)
        assertEquals(16, thu3.endWeek)

        val thu6 = pick(4, 6)
        assertEquals("微观经济", thu6.name)
        assertEquals("杭803", thu6.location)
        assertEquals(8, thu6.endPeriod)

        val thu11 = pick(4, 11)
        assertEquals("数据挖掘", thu11.name)
        assertEquals("经4-1", thu11.location)
        assertEquals(13, thu11.endPeriod)
        assertEquals(1, thu11.startWeek)
        assertEquals(11, thu11.endWeek)

        val fri1 = pick(5, 1)
        assertEquals("形势与政策(五)", fri1.name)
        assertEquals("经302", fri1.location)
        assertEquals(2, fri1.endPeriod)
        assertEquals(13, fri1.startWeek)
        assertEquals(14, fri1.endWeek)
    }

    @Test
    fun parse_flatList_groupedByDaySingleAndMultiLine() {
        val boxes = listOf(
            box("周一", 80, 100, w = 60),
            box("移动软件开发", 160, 160, w = 180),
            box("08:00–09:40 · 周一 第 1-2 节 · 1-16 周 · 经3-1", 320, 200, w = 480),
            box("华商管理(模块)", 160, 260, w = 180),
            box("10:00–11:40 · 周一 第 3-4 节 · 1-16 周 · 杭603", 320, 300, w = 480),
            box("周二", 80, 360, w = 60),
            box("高等数学", 160, 420, w = 140),
            box("1-2节 · 教三201 · 1-16周", 300, 420, w = 260),
            box("周三", 80, 480, w = 60),
            box("体育 第3节 操场 1-16周", 220, 530, w = 300),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(4, result.courses.size)
        val mon1 = result.courses[0]
        assertEquals(1, mon1.dayOfWeek)
        assertEquals(1, mon1.period)
        assertEquals(2, mon1.endPeriod)
        assertEquals("移动软件开发", mon1.name)
        assertEquals("经3-1", mon1.location)

        val mon3 = result.courses[1]
        assertEquals(1, mon3.dayOfWeek)
        assertEquals(3, mon3.period)
        assertEquals(4, mon3.endPeriod)
        assertEquals("华商管理(模块)", mon3.name)
        assertEquals("杭603", mon3.location)

        val tue1 = result.courses[2]
        assertEquals(2, tue1.dayOfWeek)
        assertEquals(1, tue1.period)
        assertEquals(2, tue1.endPeriod)
        assertEquals("高等数学", tue1.name)
        assertEquals("教三201", tue1.location)

        val wed3 = result.courses[3]
        assertEquals(3, wed3.dayOfWeek)
        assertEquals(3, wed3.period)
        assertEquals(3, wed3.endPeriod)
        assertEquals("体育", wed3.name)
        assertEquals("操场", wed3.location)
    }

    @Test
    fun parse_flatList_cardTitleAboveScheduleRow() {
        val boxes = listOf(
            box("移动软件开发(3学分)", 200, 100, w = 260),
            box("周一 第1-2节 · 经3-1 · 1-16周", 220, 140, w = 320),
            box("数据挖掘(3.5学分)", 200, 220, w = 260),
            box("星期四 11-13节 · 经4-1 · 1-11周", 220, 260, w = 340),
        )

        val result = GridParser.parse(boxes, defaultTotalWeeks = 20)

        assertEquals(2, result.courses.size)
        assertEquals(1, result.courses[0].dayOfWeek)
        assertEquals(1, result.courses[0].period)
        assertEquals(2, result.courses[0].endPeriod)
        assertEquals("移动软件开发", result.courses[0].name)
        assertEquals("经3-1", result.courses[0].location)

        assertEquals(4, result.courses[1].dayOfWeek)
        assertEquals(11, result.courses[1].period)
        assertEquals(13, result.courses[1].endPeriod)
        assertEquals("数据挖掘", result.courses[1].name)
        assertEquals("经4-1", result.courses[1].location)
        assertEquals(1, result.courses[1].startWeek)
        assertEquals(11, result.courses[1].endWeek)
    }
}
