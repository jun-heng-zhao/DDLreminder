// 文件标题：验证 MCP JSON-RPC 协议分发、读写权限分级与本地回环 HTTP/SSE 传输测试
package com.balance.deadlinereminder

import com.balance.deadlinereminder.data.AppSettings
import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.FilePlannerRepository
import com.balance.deadlinereminder.domain.ReminderTriggerPort
import com.balance.deadlinereminder.mcp.LocalMcpHttpServer
import com.balance.deadlinereminder.mcp.McpPermissionMode
import com.balance.deadlinereminder.mcp.McpProtocolHandler
import com.balance.deadlinereminder.mcp.McpServerConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime

class McpProtocolAndServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    private fun createEnv(permissionMode: McpPermissionMode = McpPermissionMode.READ_ONLY): Triple<FilePlannerRepository, McpProtocolHandler, MutableList<Boolean>> {
        val now = LocalDateTime.parse("2026-09-07T07:30")
        val repo = FilePlannerRepository(
            primaryFile = File(tempFolder.root, "planner.txt"),
            nowProvider = { now },
        )
        repo.update(
            courses = listOf(
                Course(
                    id = "c1",
                    name = "移动软件开发",
                    location = "E3-201",
                    dayOfWeek = 1,
                    startPeriod = 1,
                    endPeriod = 2,
                    startWeek = 1,
                    endWeek = 16,
                )
            ),
            settings = AppSettings(termStartDate = "2026-09-07", totalWeeks = 20),
            tasks = emptyList(),
        )
        val reschedules = mutableListOf<Boolean>()
        val config = McpServerConfig(
            enabled = true,
            port = 0,
            permissionMode = permissionMode,
        )
        val handler = McpProtocolHandler(
            repository = repo,
            reminderTrigger = ReminderTriggerPort { reschedules += true },
            configProvider = { config },
            nowProvider = { now },
        )
        return Triple(repo, handler, reschedules)
    }

    @Test
    fun `initialize 与 tools_list 返回标准 MCP 能力与 7 个日程工具`() {
        val (_, handler, _) = createEnv()
        val initResp = handler.handleJsonRpc("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{}}""")
        assertNotNull(initResp)
        val initObj = json.parseToJsonElement(initResp!!).jsonObject
        assertEquals("2025-03-26", initObj["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)

        val toolsResp = handler.handleJsonRpc("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")!!
        val tools = json.parseToJsonElement(toolsResp).jsonObject["result"]!!.jsonObject["tools"]!!.jsonArray
        assertEquals(7, tools.size)
    }

    @Test
    fun `只读模式拦截写入工具并记录审计，同时允许空档与可行性核验`() {
        val (repo, handler, reschedules) = createEnv(McpPermissionMode.READ_ONLY)

        val checkResp = handler.handleJsonRpc(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"check_task_feasibility","arguments":{"deadline":"2026-09-07T23:59","reminderAt":"2026-09-07T08:30"}}}"""
        )!!
        val checkResult = json.parseToJsonElement(checkResp).jsonObject["result"]!!.jsonObject
        assertFalse(checkResult["isError"]!!.jsonPrimitive.boolean)
        val structured = checkResult["structuredContent"]!!.jsonObject
        assertEquals(1, structured["overlappingCourses"]!!.jsonArray.size)
        assertTrue(structured["suggestedFreeSlots"]!!.jsonArray.isNotEmpty())

        val deniedResp = handler.handleJsonRpc(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"create_task","arguments":{"title":"写实验报告","deadline":"2026-09-08T23:59"}}}"""
        )!!
        val deniedResult = json.parseToJsonElement(deniedResp).jsonObject["result"]!!.jsonObject
        assertTrue(deniedResult["isError"]!!.jsonPrimitive.boolean)
        assertTrue(repo.tasks.isEmpty())
        assertTrue(reschedules.isEmpty())
        assertEquals("DENIED", handler.auditFlow.value.first().status)
    }

    @Test
    fun `可写模式创建与完成任务会写入仓库并触发提醒重排`() {
        val (repo, handler, reschedules) = createEnv(McpPermissionMode.READ_WRITE)

        val createResp = handler.handleJsonRpc(
            """{"jsonrpc":"2.0","id":10,"method":"tools/call","params":{"name":"create_task","arguments":{"title":"完成课程论文","courseName":"移动软件开发","deadline":"2026-09-09T23:59","notes":"群通知要求"}}}"""
        )!!
        val createStructured = json.parseToJsonElement(createResp)
            .jsonObject["result"]!!.jsonObject["structuredContent"]!!.jsonObject
        assertTrue(createStructured["created"]!!.jsonPrimitive.boolean)
        assertTrue(createStructured["alarmsRescheduled"]!!.jsonPrimitive.boolean)
        assertEquals(1, repo.tasks.size)
        assertEquals(1, reschedules.size)

        val taskId = repo.tasks.single().id
        val doneResp = handler.handleJsonRpc(
            """{"jsonrpc":"2.0","id":11,"method":"tools/call","params":{"name":"complete_task","arguments":{"taskId":"$taskId","done":true}}}"""
        )!!
        val doneResult = json.parseToJsonElement(doneResp).jsonObject["result"]!!.jsonObject
        assertFalse(doneResult["isError"]!!.jsonPrimitive.boolean)
        assertTrue(repo.tasks.isEmpty()) // 普通任务完成后即从待办清理
        assertEquals(2, reschedules.size)
    }

    @Test
    fun `本地回环 HTTP 与 SSE 端点无需令牌即可完成端到端 MCP 调用`() {
        val (repo, handler, reschedules) = createEnv(McpPermissionMode.READ_WRITE)
        val config = McpServerConfig(
            enabled = true,
            port = 0,
            permissionMode = McpPermissionMode.READ_WRITE,
        )
        val server = LocalMcpHttpServer(handler) { config }
        val port = server.start(0)
        try {
            // 1. /health 探活
            val healthConn = URI.create("http://127.0.0.1:$port/health").toURL().openConnection() as HttpURLConnection
            assertEquals(200, healthConn.responseCode)
            healthConn.disconnect()

            // 2. 直接调用 POST /mcp 创建任务
            val body = """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"create_task","arguments":{"title":"端到端测试任务","deadline":"2026-09-10T20:00"}}}"""
            val okConn = (URI.create("http://127.0.0.1:$port/mcp").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            }
            assertEquals(200, okConn.responseCode)
            val reply = okConn.inputStream.bufferedReader(StandardCharsets.UTF_8).readText()
            assertTrue(reply.contains("端到端测试任务"))
            okConn.disconnect()
            assertEquals(1, repo.tasks.size)
            assertEquals(1, reschedules.size)

            // 3. 验证 SSE 建立会话并经 /messages 推送消息
            val sseConn = (URI.create("http://127.0.0.1:$port/sse").toURL().openConnection() as HttpURLConnection).apply {
                readTimeout = 3_000
            }
            assertEquals(200, sseConn.responseCode)
            val reader = BufferedReader(InputStreamReader(sseConn.inputStream, StandardCharsets.UTF_8))
            val eventLine = reader.readLine()
            val dataLine = reader.readLine()
            reader.readLine()
            assertEquals("event: endpoint", eventLine)
            assertTrue(dataLine.startsWith("data: /messages?sessionId="))
            val endpointPath = dataLine.removePrefix("data: ").trim()

            val msgConn = (URI.create("http://127.0.0.1:$port$endpointPath").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write("""{"jsonrpc":"2.0","id":99,"method":"tools/list"}""".toByteArray()) }
            }
            assertEquals(202, msgConn.responseCode)
            msgConn.disconnect()

            val sseMsgEvent = reader.readLine()
            val sseMsgData = reader.readLine()
            assertEquals("event: message", sseMsgEvent)
            assertTrue(sseMsgData.contains("find_free_slots"))
            sseConn.disconnect()
        } finally {
            server.stop()
        }
    }
}
