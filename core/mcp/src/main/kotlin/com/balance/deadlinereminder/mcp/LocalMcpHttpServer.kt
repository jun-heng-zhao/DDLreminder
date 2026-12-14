// 文件标题：纯 Kotlin 本地回环 HTTP/1.1 与 SSE 双模 MCP 服务传输层
package com.balance.deadlinereminder.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 轻量本地 MCP 服务端：仅绑定 127.0.0.1 回环地址，无任何外部网络依赖。
 * 同时兼容 Streamable HTTP（POST /mcp）与经典 SSE（GET /sse + POST /messages），
 * 由开关与只读/可写分级权限保障本地数据安全。
 */
class LocalMcpHttpServer(
    private val protocolHandler: McpProtocolHandler,
    private val configProvider: () -> McpServerConfig,
) {

    companion object {
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val MAX_BODY_BYTES = 262_144  // 单次请求最大 256 KiB，防止内存滥用
        private const val HEADER_READ_LIMIT = 16_384 // 请求头上限 16 KiB
        private const val SSE_KEEPALIVE_MS = 15_000L
    }

    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var workerPool: ExecutorService? = null
    private val sseSessions = ConcurrentHashMap<String, SseSession>()

    private val _statusFlow = MutableStateFlow(McpServerStatus())
    val statusFlow: StateFlow<McpServerStatus> = _statusFlow.asStateFlow()

    val actualPort: Int get() = serverSocket?.localPort ?: configProvider().port

    private class SseSession(
        val socket: Socket,
        private val out: OutputStream,
    ) {
        private val writeLock = Any()

        fun sendEvent(event: String, data: String): Boolean = synchronized(writeLock) {
            return runCatching {
                val payload = "event: $event\ndata: $data\n\n".toByteArray(StandardCharsets.UTF_8)
                out.write(payload)
                out.flush()
                true
            }.getOrDefault(false)
        }

        fun sendComment(comment: String): Boolean = synchronized(writeLock) {
            return runCatching {
                out.write(": $comment\n\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                true
            }.getOrDefault(false)
        }

        fun closeQuietly() {
            runCatching { socket.close() }
        }
    }

    /** 在指定回环端口启动监听；port 为 0 时由系统分配临时空闲端口（便于测试）。 */
    fun start(port: Int = configProvider().port): Int {
        if (running.get()) return actualPort
        val config = configProvider()
        val bindAddress = InetAddress.getByName(LOOPBACK_HOST)
        val socket = ServerSocket(port, 32, bindAddress)
        val pool = Executors.newCachedThreadPool()

        serverSocket = socket
        workerPool = pool
        running.set(true)
        _statusFlow.value = McpServerStatus(
            running = true,
            host = LOOPBACK_HOST,
            port = socket.localPort,
            permissionMode = config.permissionMode,
            lastError = "",
        )

        pool.execute { acceptLoop(socket, pool) }
        return socket.localPort
    }

    /** 刷新对外展示的权限状态（如用户在设置中热切换只读/可写）。 */
    fun refreshStatus() {
        val current = _statusFlow.value
        _statusFlow.value = current.copy(permissionMode = configProvider().permissionMode)
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        sseSessions.values.forEach { it.closeQuietly() }
        sseSessions.clear()
        workerPool?.shutdownNow()
        workerPool = null
        _statusFlow.value = _statusFlow.value.copy(running = false)
    }

    private fun acceptLoop(server: ServerSocket, pool: ExecutorService) {
        while (running.get() && !server.isClosed) {
            val client = runCatching { server.accept() }.getOrNull() ?: break
            pool.execute { handleClient(client) }
        }
    }

    private fun handleClient(socket: Socket) {
        var keepOpenForSse = false
        try {
            socket.soTimeout = 30_000
            val input = BufferedInputStream(socket.getInputStream())
            val out = BufferedOutputStream(socket.getOutputStream())
            val request = readHttpRequest(input)
            if (request == null) {
                writeJsonResponse(out, 400, "Bad Request", """{"error":"无效的 HTTP 请求"}""")
                return
            }
            if (request.bodyTooLarge) {
                writeJsonResponse(out, 413, "Payload Too Large", """{"error":"请求体超过 256 KiB 限制"}""")
                return
            }

            val pathOnly = request.target.substringBefore('?')
            val query = request.target.substringAfter('?', "")

            if (request.method == "GET" && pathOnly == "/health") {
                writeJsonResponse(out, 200, "OK", """{"ok":true,"server":"deadlinereminder-mcp"}""")
                return
            }

            when {
                request.method == "POST" && pathOnly == "/mcp" -> {
                    val reply = protocolHandler.handleJsonRpc(request.body)
                    if (reply == null) {
                        writeEmptyResponse(out, 202, "Accepted")
                    } else {
                        writeJsonResponse(out, 200, "OK", reply)
                    }
                }
                request.method == "GET" && pathOnly == "/sse" -> {
                    keepOpenForSse = true
                    serveSse(socket, out)
                }
                request.method == "POST" && pathOnly == "/messages" -> {
                    val sessionId = parseQueryParam(query, "sessionId")
                    val session = sessionId?.let { sseSessions[it] }
                    if (session == null) {
                        writeJsonResponse(out, 404, "Not Found", """{"error":"SSE 会话不存在或已断开"}""")
                        return
                    }
                    val reply = protocolHandler.handleJsonRpc(request.body)
                    if (reply != null) {
                        session.sendEvent("message", reply)
                    }
                    writeEmptyResponse(out, 202, "Accepted")
                }
                else -> {
                    writeJsonResponse(out, 404, "Not Found", """{"error":"未知路径: $pathOnly"}""")
                }
            }
        } catch (t: Throwable) {
            if (running.get()) {
                _statusFlow.value = _statusFlow.value.copy(lastError = t.message ?: "MCP 连接处理异常")
            }
        } finally {
            if (!keepOpenForSse) {
                runCatching { socket.close() }
            }
        }
    }

    private fun serveSse(socket: Socket, out: OutputStream) {
        val sessionId = UUID.randomUUID().toString()
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: keep-alive\r\n")
            append("\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.UTF_8))
        out.flush()

        val session = SseSession(socket, out)
        sseSessions[sessionId] = session
        try {
            if (!session.sendEvent("endpoint", "/messages?sessionId=$sessionId")) return
            while (running.get() && !socket.isClosed) {
                Thread.sleep(SSE_KEEPALIVE_MS)
                if (!session.sendComment("keepalive")) break
            }
        } catch (_: InterruptedException) {
            // 停服时主动唤醒退出
        } finally {
            sseSessions.remove(sessionId)
            session.closeQuietly()
        }
    }

    private data class HttpRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
        val body: String,
        val bodyTooLarge: Boolean = false,
    )

    private fun readHttpRequest(input: BufferedInputStream): HttpRequest? {
        val headerBytes = ByteArrayOutputStream()
        var matched = 0
        while (headerBytes.size() < HEADER_READ_LIMIT) {
            val b = input.read()
            if (b == -1) return null
            headerBytes.write(b)
            matched = when {
                matched == 0 && b == '\r'.code -> 1
                matched == 1 && b == '\n'.code -> 2
                matched == 2 && b == '\r'.code -> 3
                matched == 3 && b == '\n'.code -> 4
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        if (matched != 4) return null

        val headerText = headerBytes.toString(StandardCharsets.UTF_8)
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.split(' ') ?: return null
        if (requestLine.size < 2) return null

        val headers = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val colon = line.indexOf(':')
            if (colon > 0) {
                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
        if (contentLength > MAX_BODY_BYTES) {
            return HttpRequest(requestLine[0].uppercase(), requestLine[1], headers, "", bodyTooLarge = true)
        }

        val bodyBytes = ByteArray(contentLength)
        var readTotal = 0
        while (readTotal < contentLength) {
            val count = input.read(bodyBytes, readTotal, contentLength - readTotal)
            if (count == -1) break
            readTotal += count
        }
        return HttpRequest(
            method = requestLine[0].uppercase(),
            target = requestLine[1],
            headers = headers,
            body = String(bodyBytes, 0, readTotal, StandardCharsets.UTF_8),
        )
    }

    private fun writeJsonResponse(out: OutputStream, status: Int, reason: String, jsonBody: String) {
        val bytes = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        out.write(head)
        out.write(bytes)
        out.flush()
    }

    private fun writeEmptyResponse(out: OutputStream, status: Int, reason: String) {
        val head = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n")
            append("\r\n")
        }.toByteArray(StandardCharsets.UTF_8)
        out.write(head)
        out.flush()
    }

    private fun parseQueryParam(query: String, name: String): String? =
        query.split('&')
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1)
            }
            .firstOrNull { it.first == name }
            ?.second
}
