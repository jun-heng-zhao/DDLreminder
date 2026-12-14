# DDL 提醒（DeadlineReminder）

源码仓库：[jun-heng-zhao/DDLreminder](https://github.com/jun-heng-zhao/DDLreminder) · 当前版本：`v1.1.0`（`versionCode = 11`）

仓库中的校历、示例课表和图标素材来自公开资源；这些第三方资源不自动继承本项目的 MIT 许可，使用时请遵守其原始许可或来源要求。

集离线课表（OCR 导入 + 复杂周次 + 法定调休）、DDL/每日强提醒与本地受控 MCP 接口于一体的 Android 原生应用。在保持课表与待办全程离线存储（`filesDir/planner.txt`）的同时，通过本地回环 MCP Server 将课程空档推演、冲突核验与精确闹钟能力开放给外部 AI 助手，服务于“碎片化校园通知语义入库与空档可行性核验”场景；可选天气是唯一联网功能，默认关闭。

包名 `com.balance.deadlinereminder`，Android 原生（Kotlin + Jetpack Compose + Gradle 5 模块），minSdk 26 / targetSdk 36 / compileSdk release 37。

## 模块结构

| 模块 | 职责 | 平台依赖 |
| --- | --- | --- |
| `:core:model` | `Task`、`Course`、`AppSettings`、`ScheduleData`、`BuiltInHolidays` 与 04:00 任务日边界规则 | 纯 Kotlin |
| `:core:domain` | `WeekCalc`（教学周与调休）、`FreeSlotEngine`（空闲窗口与可行性核验）、`PlannerRepository` 与 `ReminderTriggerPort` 契约 | 纯 Kotlin |
| `:core:data` | `Codec`（`v2` 兼容文本编解码）与 `FilePlannerRepository`（加锁原子写盘 + 统一 `dataFlow`） | 纯 Kotlin |
| `:core:mcp` | `McpProtocolHandler`（JSON-RPC 2.0：7 工具 + 2 资源 + 权限分级 + 审计流）与 `LocalMcpHttpServer`（`127.0.0.1` HTTP/SSE） | 纯 Kotlin |
| `:app` | `AppContainer` 显式装配、`Store` 路径桥接、`McpForegroundService`、Compose UI、AlarmManager 提醒、ML Kit OCR 与可选天气 | Android |

## 核心功能

### 课程与调休

| 能力     | 说明                                                                                                                                   |
| -------- | -------------------------------------------------------------------------------------------------------------------------------------- |
| 课表录入 | 在设置→课表二维周网格点格加/改课；或通过本地 ML Kit OCR 从横表/纵表/清单截图识别后核对导入                                              |
| 作息时间 | 内置华侨大学作息表（第 1–13 节，`:core:model` `defaultPeriods()`），也可从作息时间表图片按节次稀疏对位覆盖                              |
| 教学周   | 支持开学基准日、手动校准当前周、起止周、单双周，以及不规则周次 `Course.weekSpec`（如 `1-4,6-8`、`1-16双`）                              |
| 调休     | 按天覆盖（`DayOverride`）：放假 / 按指定星期与周次补课；内置 2026 年国务院 33 天放假与 6 天补班安排一键核对导入                         |
| 上课提醒 | 课前 N 分钟通知（`-1` 跟随全局默认）；支持可选强提醒（独立渠道 + `USAGE_ALARM` 自放 20 秒铃声 + 长震动）与通知栏一键停音               |
| 日历页   | 月视图标注「休」「调」、课程圆点与待办圆点，展示当日课程时间线与可选天气条                                                             |

### DDL 与每日任务

| 能力     | 说明                                                                                                    |
| -------- | ------------------------------------------------------------------------------------------------------- |
| 录入与编辑 | 笔记式全屏编辑器：标题、正文、截止时间（可空）、提醒时刻、每日待办开关；复用 1000 倍循环时间滚轮        |
| 完成与撤销 | 今日页勾选或通知栏点击「完成」；普通待办完成后立即清理（前台支持 Snackbar 撤销），每日待办标记当天完成    |
| 04:00 边界 | 以本地 04:00 为任务日分界（00:00–03:59 归属前一任务日），由预留名额的 04:00 闹钟准时复位每日待办       |
| 提醒规则 | 普通待办手选时刻优先，未手选默认截止前一天同一时刻；每日待办默认 19:00 提醒；每日早报默认 07:30 播报   |

### AI 与受控 MCP 接口（v1.1.0）

| 能力     | 说明                                                                                                       |
| -------- | ---------------------------------------------------------------------------------------------------------- |
| 传输模式 | 仅绑定 `127.0.0.1`（默认端口 `18765`），同时支持 Streamable HTTP（`POST /mcp`）与经典 SSE（`GET /sse` + `POST /messages`），另提供 `GET /health` 探活 |
| 只读工具 | `get_schedule_overview`（多天课表与待办）、`find_free_slots`（扣除课程与调休的可用空档）、`check_task_feasibility`（撞课/放假/堆积核验） |
| 写入工具 | `create_task`、`update_task`、`complete_task`、`delete_task`；写盘后通过 `dataFlow` 实时刷新界面并立即重排系统闹钟 |
| 只读资源 | `deadlinereminder://schedule/today`（今日课表、空档与待办快照）、`deadlinereminder://tasks/pending`（全部未完成待办） |
| 安全控制 | 默认关闭，手动开启后由 `McpForegroundService` 托管（重启/更新自恢复）；默认 `READ_ONLY` 拦截写入，需显式切至 `READ_WRITE` 放行；记录最近 30 条调用审计 |

桌面端通过 USB 联调示例：

```bash
~/Android/Sdk/platform-tools/adb forward tcp:18765 tcp:18765
curl -i http://127.0.0.1:18765/health
curl -s -X POST http://127.0.0.1:18765/mcp -H "Content-Type: application/json" \
  -d '{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"find_free_slots","arguments":{"days":3}}}'
```

### 天气（可选）

| 能力     | 说明                                                                                                       |
| -------- | ---------------------------------------------------------------------------------------------------------- |
| 逐日预报 | 日历页所选日期显示「最低°~最高° 天气文案」，覆盖未来 16 天；默认完全关闭                                   |
| 城市选择 | 设置页「省/直辖市 → 城市」两级弹窗（34 个省级行政区、345 座城市全部离线内置），零定位权限                  |
| 联网边界 | 仅 HTTPS 访问固定 host（`api.open-meteo.com`），只发城市坐标；缓存 1 小时于私有 `SharedPreferences("weather")` |
| 归属     | 天气数据 [Open-Meteo](https://open-meteo.com/)（CC BY 4.0）；日历页数据旁提供官方链接                     |

## 验证基线（v1.1.0）

- **测试与构建**：5 个模块共 14 个测试类 120 项 JVM 单测与回环 TCP HTTP/SSE 集成测试全部通过（总耗时 0.497 s），`assembleDebug`、`assembleRelease` 与 `lintDebug`（0 错误）全部通过；Release APK 经 R8 与 `arm64-v8a` 裁剪后为 `15.22 MiB`（`15,959,319` 字节）。
- **真机验证（`e7781e7b`）**：Release APK 覆盖安装并保留既有数据无崩溃冷启动（`TotalTime = 236 ms`），`McpForegroundService` 支持重启/覆盖安装自恢复；经 `adb forward tcp:18765 tcp:18765` 实测 `/health`、`initialize`、`tools/list`、`resources/read`、`get_schedule_overview`、`find_free_slots`、`check_task_feasibility`、`create_task` → `update_task` → `delete_task` 及 `/sse` + `/messages` 双通道全部通过。

## 已知限制

1. **提醒窗口 8 天**：上课提醒、每日待办提醒、每日播报向后排 8 天（`ReminderScheduler.HORIZON_DAYS`，闹钟总量上限 200 条，04:00 固定预留 1 个名额）；普通 DDL 提醒不受 8 天窗口限制。
2. **过点提醒不补发**：重排时早于「当前时刻 + 5 秒」的闹钟直接丢弃，避免重启后集中弹窗。
3. **OCR 依赖原图清晰度**：小字号、合并单元格、彩色底纹容易漏识别，导入前需在核对页人工确认。
4. **调休上班日默认「待安排」**：需在日历页手动指定借用星期与周次。
5. **国产 ROM 省电策略**：HyperOS / MIUI 等系统需在应用设置中开启自启动、无限制省电策略，或在提醒权限页开启 `AlarmManager.setAlarmClock` 通道。
6. **无云同步与账号体系**：除可选天气外仅本地存储与本地回环 `127.0.0.1` 服务，换机需通过外部备份 `planner.txt` 迁移。
7. **`compileSdk` 用 `release(37)`**：构建前需本机已安装对应 Android SDK 平台。
