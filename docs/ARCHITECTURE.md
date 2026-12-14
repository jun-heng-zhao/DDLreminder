# DeadlineReminder 模块目录与修改影响地图

本文面向维护者与编码代理：**不读具体实现，也能判断一个改动应从哪里开始、会影响哪些模块、需要补哪些测试**。

## 一、Gradle 多模块物理结构与依赖方向

```mermaid
flowchart TD
    App[":app (Android UI / Remind / OCR / Weather / McpForegroundService)"] --> MCP[":core:mcp (JSON-RPC 2.0 + LocalMcpHttpServer)"]
    App --> Data[":core:data (Codec + FilePlannerRepository)"]
    App --> Domain[":core:domain (WeekCalc + FreeSlotEngine + Contracts)"]
    App --> Model[":core:model (Task + Model + ScheduleData + BuiltInHolidays)"]

    MCP --> Domain
    MCP --> Model
    Data --> Domain
    Data --> Model
    Domain --> Model
```

硬约束：

1. `:core:model`、`:core:domain`、`:core:data`、`:core:mcp` 全部为纯 Kotlin JVM 模块，不得依赖 Android API，必须能脱离模拟器运行 JVM 单测。
2. `:core:mcp` 与 `:core:data` 互相隔离，仅通过 `:core:domain` 的 `PlannerRepository` 与 `ReminderTriggerPort` 契约交互。
3. `ui/`（`AppRoot`）与 `MainActivity` 统一订阅 `Store.dataFlow: StateFlow<ScheduleData>`，不得维护课程或设置的平行局部副本。
4. `remind/` 从 `PlannerRepository` 读取最新数据并调用 `WeekCalc`，不能维护第二份任务真相。
5. `data/Codec.kt` 只负责格式兼容，不决定业务校验；MCP 开关与端口配置保存在私有 `SharedPreferences("mcp_config")`，不写入可导出的 `planner.txt`。

## 二、当前可达界面

```text
MainActivity → AppRoot → TaskScreen / CalendarScreen / SettingsScreen (含 McpSettingsPanel)
```

- `TaskScreen.kt` 是默认首屏，负责今日课程摘要、待办列表（含倒计时/每日提醒标签）、勾选撤销及打开笔记式编辑弹窗。
- `CalendarScreen.kt` 负责月视图、调休放假、当天日程与可选天气预报（`weather/WeatherPanel.kt`）。
- `SettingsScreen.kt` 负责课表管理、学期作息、每日播报开关与时间、**AI 与 MCP 接口（`McpSettingsPanel.kt`）**、外观、天气城市点选、备份恢复和提醒权限。

## 三、模块职责

| 模块 / 文件 | 负责什么 | 不负责什么 | 直接依赖者 |
| --- | --- | --- | --- |
| `:core:model` (`Task`, `Model`, `ScheduleData`, `BuiltInHolidays`) | 任务、课程、设置、节假日、聚合快照与 04:00 边界规则 | 落盘、界面、协议 | 全部模块 |
| `:core:domain` (`WeekCalc`, `FreeSlotEngine`, `PlannerContracts`) | 教学周、调休、空档推演、冲突核验、仓库与提醒端口契约 | 磁盘写入、Android API | `:core:data`、`:core:mcp`、`:app` |
| `:core:data` (`Codec`, `FilePlannerRepository`) | `v2` 文本编解码、加锁原子写盘、`dataFlow` / `taskFlow` 发布 | UI、MCP、AlarmManager | `:app` |
| `:core:mcp` (`McpProtocolHandler`, `LocalMcpHttpServer`) | JSON-RPC 2.0 路由、7 工具 + 2 资源、只读/可写分级、回环直连与审计流 | 磁盘格式、Android Service | `:app` |
| `:app` (`AppContainer`, `Store`, `McpForegroundService`, `ui/`, `remind/`, `ocr/`, `weather/`) | 轻量装配、Android 路径桥接、前台服务、Compose 页面、闹钟调度、OCR 与天气 | 重复实现纯逻辑 | 终端入口 |

## 四、数据格式与修改检查清单

`planner.txt` 首行 `v2`，记录为制表符分隔的 `S / P / D / C / T` 行；已退役的排程字段在 `S` 与 `T` 行原位留占位以兼容真机既有文件。

修改跨模块功能时需核对：

- [ ] 新字段只追加到 Codec 行尾，且 `esc`/`unesc` 覆盖 `\\`、`\t`、`\n`、`\r`。
- [ ] 数据修改经 `PlannerRepository` 串行原子落盘并通过 `ReminderTriggerPort` 触发重排。
- [ ] MCP 新增写入工具必须校验 `McpPermissionMode.READ_WRITE` 并记录审计摘要。
- [ ] 全模块测试（`:core:model:test`、`:core:domain:test`、`:core:data:test`、`:core:mcp:test`、`:app:testDebugUnitTest`）、Release 构建与 Lint 均通过。
