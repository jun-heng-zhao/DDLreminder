// 文件标题：纯 Kotlin MCP JSON-RPC 2.0 协议分发、权限校验与日程工具处理器
package com.balance.deadlinereminder.mcp

import com.balance.deadlinereminder.data.Course
import com.balance.deadlinereminder.data.DayOverride
import com.balance.deadlinereminder.data.Task
import com.balance.deadlinereminder.data.formatDateTime
import com.balance.deadlinereminder.data.parseClockMinute
import com.balance.deadlinereminder.data.parseDateTime
import com.balance.deadlinereminder.domain.FeasibilityReport
import com.balance.deadlinereminder.domain.FreeSlot
import com.balance.deadlinereminder.domain.FreeSlotEngine
import com.balance.deadlinereminder.domain.Occurrence
import com.balance.deadlinereminder.domain.PlannerRepository
import com.balance.deadlinereminder.domain.ReminderTriggerPort
import com.balance.deadlinereminder.domain.WeekCalc
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * 纯 Kotlin Model Context Protocol（JSON-RPC 2.0）核心处理器：
 * 面向“第三方 AI 缺少手机本地课表、调休事实与精确闹钟权限”的痛点，
 * 在只读/可写分级权限与边界校验保护下开放课表查询、空档推演、冲突核验与待办写回能力。
 */
class McpProtocolHandler(
    private val repository: PlannerRepository,
    private val reminderTrigger: ReminderTriggerPort,
    private val configProvider: () -> McpServerConfig,
    private val nowProvider: () -> LocalDateTime = { LocalDateTime.now() },
) {

    private val json = Json { prettyPrint = false; encodeDefaults = true }
    private val auditLock = Any()
    private val _auditFlow = MutableStateFlow<List<McpAuditEntry>>(emptyList())
    val auditFlow: StateFlow<List<McpAuditEntry>> = _auditFlow.asStateFlow()

    companion object {
        private const val PROTOCOL_VERSION = "2025-03-26"
        private const val SERVER_NAME = "deadlinereminder-mcp"
        private const val SERVER_VERSION = "1.1.0"
        private const val MAX_QUERY_DAYS = 14
        private val AUDIT_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }

    /** 处理单条或批量 JSON-RPC 请求；仅通知类报文返回 null。 */
    fun handleJsonRpc(rawPayload: String): String? {
        val parsed = runCatching { json.parseToJsonElement(rawPayload) }.getOrNull()
            ?: return json.encodeToString(JsonElement.serializer(), jsonRpcError(JsonNull, -32700, "无效的 JSON 报文"))

        return when (parsed) {
            is JsonArray -> {
                if (parsed.isEmpty()) {
                    return json.encodeToString(JsonElement.serializer(), jsonRpcError(JsonNull, -32600, "空批量请求无效"))
                }
                val replies = parsed.mapNotNull { item ->
                    val obj = item as? JsonObject ?: return@mapNotNull jsonRpcError(JsonNull, -32600, "请求元素必须是 JSON 对象")
                    dispatchSingle(obj)
                }
                if (replies.isEmpty()) null else json.encodeToString(JsonElement.serializer(), JsonArray(replies))
            }
            is JsonObject -> {
                val reply = dispatchSingle(parsed) ?: return null
                json.encodeToString(JsonElement.serializer(), reply)
            }
            else -> json.encodeToString(JsonElement.serializer(), jsonRpcError(JsonNull, -32600, "请求必须是 JSON 对象"))
        }
    }

    private fun dispatchSingle(req: JsonObject): JsonObject? {
        val id = req["id"]
        val method = req["method"]?.jsonPrimitive?.contentOrNull
        if (method.isNullOrBlank()) {
            return id?.let { jsonRpcError(it, -32600, "缺少 method 字段") }
        }
        val params = req["params"] as? JsonObject ?: buildJsonObject {}

        // 通知类消息无需响应
        if (method.startsWith("notifications/")) {
            recordAudit(method, "-", "OK", "收到客户端通知")
            return null
        }

        val result = when (method) {
            "initialize" -> handleInitialize()
            "ping" -> buildJsonObject {}
            "tools/list" -> handleToolsList()
            "tools/call" -> handleToolsCall(params)
            "resources/list" -> handleResourcesList()
            "resources/read" -> return handleResourcesRead(id ?: JsonNull, params)
            else -> {
                recordAudit(method, "-", "ERROR", "未知方法")
                return jsonRpcError(id ?: JsonNull, -32601, "不支持的 MCP 方法: $method")
            }
        }
        return jsonRpcSuccess(id ?: JsonNull, result)
    }

    private fun handleInitialize(): JsonObject {
        recordAudit("initialize", "-", "OK", "建立 MCP 会话")
        return buildJsonObject {
            put("protocolVersion", PROTOCOL_VERSION)
            put("capabilities", buildJsonObject {
                put("tools", buildJsonObject { put("listChanged", false) })
                put("resources", buildJsonObject {
                    put("subscribe", false)
                    put("listChanged", false)
                })
            })
            put("serverInfo", buildJsonObject {
                put("name", SERVER_NAME)
                put("version", SERVER_VERSION)
            })
            put(
                "instructions",
                "本服务提供华侨大学离线课表、调休与 DDL 提醒能力。处理群通知或自然语言日程前，请优先调用 find_free_slots 或 check_task_feasibility 核验上课冲突与假期调休，再调用 create_task 落盘并注册系统闹钟。"
            )
        }
    }

    private fun handleToolsList(): JsonObject {
        val tools = buildJsonArray {
            add(toolSchema(
                name = "get_schedule_overview",
                description = "查询指定日期起连续多天的真实课程安排（含单双周、不规则周次与法定调休）、空闲时段摘要及当前未完成 DDL。",
                properties = buildJsonObject {
                    put("startDate", prop("string", "起始日期，格式 YYYY-MM-DD；默认今天"))
                    put("days", prop("integer", "查询天数（1-14）；默认 3"))
                    put("includeCompleted", prop("boolean", "是否包含今日已完成每日待办；默认 false"))
                },
            ))
            add(toolSchema(
                name = "find_free_slots",
                description = "扣除课表与法定调休后，计算指定日期范围内可用于学习或完成作业的连续空闲时间窗口（08:00-22:30）。",
                properties = buildJsonObject {
                    put("startDate", prop("string", "起始日期，格式 YYYY-MM-DD；默认今天"))
                    put("days", prop("integer", "查询天数（1-14）；默认 3"))
                    put("minMinutes", prop("integer", "最短空闲分钟数；默认 45"))
                },
            ))
            add(toolSchema(
                name = "check_task_feasibility",
                description = "在写入 DDL 或提醒前，核验拟定截止时刻与提醒时刻是否撞课、落在放假/调休未安排日或造成同日任务堆积，并返回推荐空闲时段。",
                properties = buildJsonObject {
                    put("deadline", prop("string", "拟定截止时间，格式 YYYY-MM-DDTHH:mm"))
                    put("reminderAt", prop("string", "拟定提醒时刻，格式 YYYY-MM-DDTHH:mm；留空则按截止前一天评估"))
                },
            ))
            add(toolSchema(
                name = "create_task",
                description = "创建新待办或每日任务，原子写入本地存储并立即重排系统精确闹钟。需要应用端开启 READ_WRITE 权限。",
                properties = buildJsonObject {
                    put("title", prop("string", "待办标题（必填）"))
                    put("courseName", prop("string", "关联课程名称，可留空"))
                    put("deadline", prop("string", "截止时间，格式 YYYY-MM-DDTHH:mm；每日任务留空"))
                    put("reminderAt", prop("string", "提醒时刻：普通待办为 YYYY-MM-DDTHH:mm，每日待办为 HH:mm"))
                    put("notes", prop("string", "详细备注或原始通知摘要"))
                    put("daily", prop("boolean", "是否为每日循环待办（04:00 自动复位）；默认 false"))
                },
                required = listOf("title"),
            ))
            add(toolSchema(
                name = "update_task",
                description = "按 taskId 局部修改已有待办的标题、截止时间、提醒时刻或备注，并重排系统闹钟。需要 READ_WRITE 权限。",
                properties = buildJsonObject {
                    put("taskId", prop("string", "待办唯一 ID（必填）"))
                    put("title", prop("string", "新标题"))
                    put("courseName", prop("string", "新关联课程名称"))
                    put("deadline", prop("string", "新截止时间，格式 YYYY-MM-DDTHH:mm，传空串清除"))
                    put("reminderAt", prop("string", "新提醒时刻，格式 YYYY-MM-DDTHH:mm 或 HH:mm，传空串清除"))
                    put("notes", prop("string", "新备注"))
                    put("daily", prop("boolean", "是否切换为每日待办"))
                },
                required = listOf("taskId"),
            ))
            add(toolSchema(
                name = "complete_task",
                description = "将指定待办标记为已完成或恢复未完成（遵循凌晨 04:00 任务日边界），并立即重排剩余闹钟。需要 READ_WRITE 权限。",
                properties = buildJsonObject {
                    put("taskId", prop("string", "待办唯一 ID（必填）"))
                    put("done", prop("boolean", "目标完成状态；默认 true"))
                },
                required = listOf("taskId"),
            ))
            add(toolSchema(
                name = "delete_task",
                description = "删除指定待办并重排剩余闹钟。需要 READ_WRITE 权限。",
                properties = buildJsonObject {
                    put("taskId", prop("string", "待办唯一 ID（必填）"))
                },
                required = listOf("taskId"),
            ))
        }
        recordAudit("tools/list", "-", "OK", "返回 7 项日程工具")
        return buildJsonObject { put("tools", tools) }
    }

    private fun handleToolsCall(params: JsonObject): JsonObject {
        val name = params["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val args = params["arguments"] as? JsonObject ?: buildJsonObject {}
        if (name.isBlank()) {
            recordAudit("tools/call", "-", "ERROR", "缺少工具名")
            return toolError("缺少工具名 name")
        }

        val isWriteTool = name in setOf("create_task", "update_task", "complete_task", "delete_task")
        val config = configProvider()
        if (isWriteTool && config.permissionMode != McpPermissionMode.READ_WRITE) {
            val msg = "当前 MCP 服务处于只读模式（READ_ONLY），请在应用「设置 → AI 与 MCP 接口」开启写入权限后再试"
            recordAudit("tools/call", name, "DENIED", "只读模式拦截写入")
            return toolError(msg)
        }

        return when (name) {
            "get_schedule_overview" -> executeGetOverview(args)
            "find_free_slots" -> executeFindFreeSlots(args)
            "check_task_feasibility" -> executeCheckFeasibility(args)
            "create_task" -> executeCreateTask(args)
            "update_task" -> executeUpdateTask(args)
            "complete_task" -> executeCompleteTask(args)
            "delete_task" -> executeDeleteTask(args)
            else -> {
                recordAudit("tools/call", name, "ERROR", "未知工具")
                toolError("未知工具: $name")
            }
        }
    }

    private fun executeGetOverview(args: JsonObject): JsonObject {
        val now = nowProvider()
        repository.refreshDailyTasks(now)
        val startDate = parseOptionalDate(args, "startDate") ?: return toolError("startDate 格式无效，需为 YYYY-MM-DD")
        val resolvedStart = if (args.containsKey("startDate")) startDate else now.toLocalDate()
        val days = (args["days"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, MAX_QUERY_DAYS)
        val includeCompleted = args["includeCompleted"]?.jsonPrimitive?.booleanOrNull ?: false

        val settings = repository.settings
        val courses = repository.courses
        val tasks = repository.tasks.filter { includeCompleted || !it.done }
        val payload = buildJsonObject {
            put("generatedAt", formatDateTime(now))
            put("teachingWeek", WeekCalc.teachingWeek(settings, resolvedStart))
            put("days", buildJsonArray {
                for (offset in 0 until days) {
                    val date = resolvedStart.plusDays(offset.toLong())
                    val dayCourses = WeekCalc.coursesOn(settings, courses, date)
                    val override = WeekCalc.overrideOf(settings, date)
                    add(buildJsonObject {
                        put("date", date.toString())
                        put("teachingWeek", WeekCalc.teachingWeek(settings, date))
                        override?.let { put("dayOverride", overrideToJson(it)) }
                        put("courses", buildJsonArray { dayCourses.forEach { add(occurrenceToJson(it)) } })
                    })
                }
            })
            put("tasks", buildJsonArray { tasks.forEach { add(taskToJson(it)) } })
        }
        recordAudit("tools/call", "get_schedule_overview", "OK", "查询 $resolvedStart 起 $days 天课表与 ${tasks.size} 条待办")
        return toolSuccess(payload)
    }

    private fun executeFindFreeSlots(args: JsonObject): JsonObject {
        val now = nowProvider()
        val startDate = if (args.containsKey("startDate")) {
            parseOptionalDate(args, "startDate") ?: return toolError("startDate 格式无效，需为 YYYY-MM-DD")
        } else {
            now.toLocalDate()
        }
        val days = (args["days"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, MAX_QUERY_DAYS)
        val minMinutes = (args["minMinutes"]?.jsonPrimitive?.intOrNull ?: 45).coerceIn(15, 480)
        val slots = FreeSlotEngine.findFreeSlots(
            courses = repository.courses,
            settings = repository.settings,
            startDate = startDate,
            days = days,
            minMinutes = minMinutes,
            now = now,
        )
        val payload = buildJsonObject {
            put("startDate", startDate.toString())
            put("days", days)
            put("minMinutes", minMinutes)
            put("freeSlots", buildJsonArray { slots.forEach { add(freeSlotToJson(it)) } })
        }
        recordAudit("tools/call", "find_free_slots", "OK", "返回 ${slots.size} 个可用空闲窗口")
        return toolSuccess(payload)
    }

    private fun executeCheckFeasibility(args: JsonObject): JsonObject {
        val now = nowProvider()
        val deadlineRaw = args["deadline"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val remindRaw = args["reminderAt"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deadline = if (deadlineRaw.isBlank()) null else parseDateTime(deadlineRaw)
            ?: return toolError("deadline 格式无效，需为 YYYY-MM-DDTHH:mm")
        val reminderAt = if (remindRaw.isBlank()) null else parseDateTime(remindRaw)
            ?: return toolError("reminderAt 格式无效，需为 YYYY-MM-DDTHH:mm")
        if (deadline == null && reminderAt == null) {
            return toolError("请至少提供 deadline 或 reminderAt 之一")
        }

        val report = FreeSlotEngine.checkTaskFeasibility(
            courses = repository.courses,
            settings = repository.settings,
            tasks = repository.tasks,
            proposedDeadline = deadline,
            proposedReminderAt = reminderAt,
            now = now,
        )
        recordAudit("tools/call", "check_task_feasibility", "OK", "可行性=${report.feasible}，告警=${report.warnings.size}项")
        return toolSuccess(feasibilityToJson(report))
    }

    private fun executeCreateTask(args: JsonObject): JsonObject {
        val now = nowProvider()
        val title = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (title.isEmpty()) return toolError("title 不能为空")

        val daily = args["daily"]?.jsonPrimitive?.booleanOrNull ?: false
        val courseName = args["courseName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val notes = args["notes"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawDeadline = args["deadline"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawRemind = args["reminderAt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

        val parsedDeadline = if (daily || rawDeadline.isEmpty()) null else parseDateTime(rawDeadline)
            ?: return toolError("deadline 格式无效，需为 YYYY-MM-DDTHH:mm")
        val normalizedDeadline = parsedDeadline?.let(::formatDateTime).orEmpty()

        val normalizedRemind = when {
            rawRemind.isEmpty() -> ""
            daily -> {
                parseClockMinute(rawRemind) ?: return toolError("每日任务的 reminderAt 格式需为 HH:mm")
                rawRemind
            }
            else -> {
                val parsed = parseDateTime(rawRemind) ?: return toolError("reminderAt 格式无效，需为 YYYY-MM-DDTHH:mm")
                formatDateTime(parsed)
            }
        }

        val report = if (!daily && (parsedDeadline != null || normalizedRemind.isNotEmpty())) {
            FreeSlotEngine.checkTaskFeasibility(
                courses = repository.courses,
                settings = repository.settings,
                tasks = repository.tasks,
                proposedDeadline = parsedDeadline,
                proposedReminderAt = parseDateTime(normalizedRemind),
                now = now,
            )
        } else null

        if (report != null && !report.feasible) {
            recordAudit("tools/call", "create_task", "ERROR", "拒绝写入已过期 DDL：$title")
            return toolError("截止时间已早于当前时刻，请调整后再创建：${report.warnings.joinToString("；")}")
        }

        val created = Task(
            id = UUID.randomUUID().toString(),
            title = title,
            courseName = courseName,
            deadline = normalizedDeadline,
            notes = notes,
            done = false,
            createdAt = formatDateTime(now),
            daily = daily,
            completedOn = "",
            reminderAt = normalizedRemind,
        )
        repository.upsertTask(created)
        reminderTrigger.reschedule()

        val payload = buildJsonObject {
            put("created", true)
            put("alarmsRescheduled", true)
            put("task", taskToJson(created))
            report?.let { put("feasibility", feasibilityToJson(it)) }
        }
        recordAudit("tools/call", "create_task", "OK", "新建待办「${created.title}」并重排闹钟")
        return toolSuccess(payload)
    }

    private fun executeUpdateTask(args: JsonObject): JsonObject {
        val taskId = args["taskId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (taskId.isEmpty()) return toolError("taskId 不能为空")
        val existing = repository.tasks.firstOrNull { it.id == taskId }
            ?: return toolError("未找到 taskId=$taskId 对应的待办")

        val nextTitle = if (args.containsKey("title")) {
            val t = args["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (t.isEmpty()) return toolError("title 不能为空")
            t
        } else existing.title
        val nextDaily = args["daily"]?.jsonPrimitive?.booleanOrNull ?: existing.daily
        val nextCourse = if (args.containsKey("courseName")) args["courseName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() else existing.courseName
        val nextNotes = if (args.containsKey("notes")) args["notes"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty() else existing.notes

        val nextDeadline = if (nextDaily) {
            ""
        } else if (args.containsKey("deadline")) {
            val raw = args["deadline"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (raw.isEmpty()) "" else formatDateTime(parseDateTime(raw) ?: return toolError("deadline 格式无效"))
        } else existing.deadline

        val nextRemind = if (args.containsKey("reminderAt")) {
            val raw = args["reminderAt"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            when {
                raw.isEmpty() -> ""
                nextDaily -> {
                    parseClockMinute(raw) ?: return toolError("每日任务的 reminderAt 格式需为 HH:mm")
                    raw
                }
                else -> formatDateTime(parseDateTime(raw) ?: return toolError("reminderAt 格式无效"))
            }
        } else existing.reminderAt

        val updated = existing.copy(
            title = nextTitle,
            courseName = nextCourse,
            deadline = nextDeadline,
            notes = nextNotes,
            daily = nextDaily,
            reminderAt = nextRemind,
        )
        repository.upsertTask(updated)
        reminderTrigger.reschedule()

        recordAudit("tools/call", "update_task", "OK", "更新待办「${updated.title}」并重排闹钟")
        return toolSuccess(buildJsonObject {
            put("updated", true)
            put("alarmsRescheduled", true)
            put("task", taskToJson(updated))
        })
    }

    private fun executeCompleteTask(args: JsonObject): JsonObject {
        val now = nowProvider()
        val taskId = args["taskId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (taskId.isEmpty()) return toolError("taskId 不能为空")
        val existing = repository.tasks.firstOrNull { it.id == taskId }
            ?: return toolError("未找到 taskId=$taskId 对应的待办")
        val done = args["done"]?.jsonPrimitive?.booleanOrNull ?: true

        repository.setTaskDone(taskId, done, now)
        reminderTrigger.reschedule()

        recordAudit("tools/call", "complete_task", "OK", "${if (done) "完成" else "恢复"}「${existing.title}」")
        return toolSuccess(buildJsonObject {
            put("taskId", taskId)
            put("done", done)
            put("alarmsRescheduled", true)
        })
    }

    private fun executeDeleteTask(args: JsonObject): JsonObject {
        val taskId = args["taskId"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (taskId.isEmpty()) return toolError("taskId 不能为空")
        val existing = repository.tasks.firstOrNull { it.id == taskId }
            ?: return toolError("未找到 taskId=$taskId 对应的待办")

        repository.deleteTask(taskId)
        reminderTrigger.reschedule()

        recordAudit("tools/call", "delete_task", "OK", "删除「${existing.title}」并重排闹钟")
        return toolSuccess(buildJsonObject {
            put("deleted", true)
            put("taskId", taskId)
            put("alarmsRescheduled", true)
        })
    }

    private fun handleResourcesList(): JsonObject {
        recordAudit("resources/list", "-", "OK", "列出 2 项本地日程资源")
        return buildJsonObject {
            put("resources", buildJsonArray {
                add(buildJsonObject {
                    put("uri", "deadlinereminder://schedule/today")
                    put("name", "今日课表与空闲窗口")
                    put("description", "今日教学周、课程表、可用空闲时间段与未完成待办")
                    put("mimeType", "application/json")
                })
                add(buildJsonObject {
                    put("uri", "deadlinereminder://tasks/pending")
                    put("name", "全部未完成待办")
                    put("description", "当前尚未完成的普通 DDL 与每日待办列表")
                    put("mimeType", "application/json")
                })
            })
        }
    }

    private fun handleResourcesRead(id: JsonElement, params: JsonObject): JsonObject {
        val now = nowProvider()
        val uri = params["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val text = when (uri) {
            "deadlinereminder://schedule/today" -> {
                val today = now.toLocalDate()
                val courses = WeekCalc.coursesOn(repository.settings, repository.courses, today)
                val free = FreeSlotEngine.findFreeSlots(repository.courses, repository.settings, today, 1, 30, now)
                val pending = repository.tasks.filterNot { it.done }
                json.encodeToString(JsonElement.serializer(), buildJsonObject {
                    put("date", today.toString())
                    put("teachingWeek", WeekCalc.teachingWeek(repository.settings, today))
                    put("courses", buildJsonArray { courses.forEach { add(occurrenceToJson(it)) } })
                    put("freeSlots", buildJsonArray { free.forEach { add(freeSlotToJson(it)) } })
                    put("pendingTasks", buildJsonArray { pending.forEach { add(taskToJson(it)) } })
                })
            }
            "deadlinereminder://tasks/pending" -> {
                val pending = repository.tasks.filterNot { it.done }
                json.encodeToString(JsonElement.serializer(), buildJsonObject {
                    put("count", pending.size)
                    put("tasks", buildJsonArray { pending.forEach { add(taskToJson(it)) } })
                })
            }
            else -> {
                recordAudit("resources/read", uri, "ERROR", "资源 URI 不存在")
                return jsonRpcError(id, -32602, "未知资源 URI: $uri")
            }
        }
        recordAudit("resources/read", uri, "OK", "读取本地日程资源")
        return jsonRpcSuccess(id, buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("uri", uri)
                    put("mimeType", "application/json")
                    put("text", text)
                })
            })
        })
    }

    private fun parseOptionalDate(args: JsonObject, key: String): LocalDate? {
        if (!args.containsKey(key)) return nowProvider().toLocalDate()
        val raw = args[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        return runCatching { LocalDate.parse(raw) }.getOrNull()
    }

    private fun recordAudit(method: String, toolName: String, status: String, summary: String) {
        val entry = McpAuditEntry(
            timestamp = nowProvider().format(AUDIT_TIME_FMT),
            method = method,
            toolName = toolName,
            status = status,
            summary = summary,
        )
        synchronized(auditLock) {
            _auditFlow.value = (listOf(entry) + _auditFlow.value).take(MAX_AUDIT_ENTRIES)
        }
    }

    private fun prop(type: String, description: String): JsonObject = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    private fun toolSchema(
        name: String,
        description: String,
        properties: JsonObject,
        required: List<String> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("description", description)
        put("inputSchema", buildJsonObject {
            put("type", "object")
            put("properties", properties)
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
        })
    }

    private fun toolSuccess(payload: JsonObject): JsonObject = buildJsonObject {
        put("isError", false)
        put("structuredContent", payload)
        put("content", buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", json.encodeToString(JsonElement.serializer(), payload))
            })
        })
    }

    private fun toolError(message: String): JsonObject = buildJsonObject {
        put("isError", true)
        put("content", buildJsonArray {
            add(buildJsonObject {
                put("type", "text")
                put("text", message)
            })
        })
    }

    private fun jsonRpcSuccess(id: JsonElement, result: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
    }

    private fun jsonRpcError(id: JsonElement, code: Int, message: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
        })
    }

    private fun taskToJson(t: Task): JsonObject = buildJsonObject {
        put("id", t.id)
        put("title", t.title)
        put("courseName", t.courseName)
        put("deadline", t.deadline)
        put("reminderAt", t.reminderAt)
        put("effectiveReminderAt", t.effectiveReminderAt?.let(::formatDateTime).orEmpty())
        put("daily", t.daily)
        put("done", t.done)
        put("completedOn", t.completedOn)
        put("notes", t.notes)
    }

    private fun occurrenceToJson(o: Occurrence): JsonObject = buildJsonObject {
        put("courseId", o.course.id)
        put("name", o.course.name)
        put("location", o.course.location)
        put("teacher", o.course.teacher)
        put("week", o.week)
        put("start", formatDateTime(o.start))
        put("end", formatDateTime(o.end))
    }

    private fun freeSlotToJson(s: FreeSlot): JsonObject = buildJsonObject {
        put("date", s.date.toString())
        put("start", formatDateTime(s.start))
        put("end", formatDateTime(s.end))
        put("durationMinutes", s.durationMinutes)
    }

    private fun overrideToJson(o: DayOverride): JsonObject = buildJsonObject {
        put("date", o.date)
        put("kind", o.kind.name)
        put("swapToDayOfWeek", o.swapToDayOfWeek)
        put("swapToWeek", o.swapToWeek)
        put("note", o.note)
    }

    private fun feasibilityToJson(r: FeasibilityReport): JsonObject = buildJsonObject {
        put("feasible", r.feasible)
        put("sameDayPendingCount", r.sameDayPendingCount)
        put("recommendedReminderAt", r.recommendedReminderAt?.let(::formatDateTime).orEmpty())
        put("warnings", buildJsonArray { r.warnings.forEach { add(JsonPrimitive(it)) } })
        put("overlappingCourses", buildJsonArray { r.overlappingCourses.forEach { add(occurrenceToJson(it)) } })
        r.dayOverride?.let { put("dayOverride", overrideToJson(it)) }
        put("suggestedFreeSlots", buildJsonArray { r.suggestedFreeSlots.forEach { add(freeSlotToJson(it)) } })
    }
}
