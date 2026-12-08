# 规格：DDL 提醒（DeadlineReminder）

包名 `com.balance.deadlinereminder`。Android 原生，Kotlin + Jetpack Compose，minSdk 26 / targetSdk 36 / `compileSdk` = `release(37)`，JDK 17。

本规格描述的是**当前代码实现的行为**，字段名与默认值直接抄自 `app/src/main/java/com/balance/deadlinereminder/`。

---

## 1. 目标与用户故事

**目标**：在已有课表能力之上，新增「任务（DDL）」这条主线——用户只要交代「做什么、大概要多久、什么时候必须交」，应用就用课程空档算出「什么时候做、来不来得及」，并在关键节点把人叫回来。

### 用户故事

| 编号 | 故事                                                  | 期望结果                                                                                                          |
| ---- | ----------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- |
| US-1 | 作为学生，我录一条「周三交的数分作业，估计要 3 小时」 | 任务保存到本地，立刻出现在任务页，并被排进空档                                                                    |
| US-2 | 作为学生，我不知道这几天到底能不能赶完                | 任务卡上直接给出「预计 X 月 X 日 XX:XX 做完，比截止早/只剩 N 小时」，以及 `COMFORTABLE / TIGHT / IMPOSSIBLE` 结论 |
| US-3 | 作为学生，我排不下的时候希望被明确告知                | 任务页顶部出现「按现在的课表，这些事来不及」，列出排不下（`IMPOSSIBLE`）与已过期（`OVERDUE`）的任务               |
| US-4 | 作为学生，我不想为了登记进度打开应用                  | 通知上直接点「登记 N 分钟」或「整件完成」，进度写回本地并重排闹钟                                                 |
| US-5 | 作为学生，我希望一天开始时知道今天要干什么            | 每天早上（默认 07:30）一条播报：今天要推进几件事、共多少小时                                                      |
| US-6 | 作为学生，我不想被课程提醒打扰到错过 DDL              | 截止前 24 小时预警、前 3 小时紧急提醒、截止当刻再提醒一次                                                         |
| US-7 | 作为学生，我不希望课表和任务被上传                    | 不申请 `INTERNET` 权限；数据只写本机 `filesDir/planner.txt`                                                       |
| US-8 | 作为学生，我不希望午夜后已完成的每日任务立刻重新出现  | 以凌晨 04:00 为任务日边界；此前仍属于前一任务日，到点复位每日任务并重排计划                                       |

---

## 2. 数据模型

### 2.1 `Task`（`data/Task.kt`）

| 字段          | 类型      | 默认值     | 说明                                                              |
| ------------- | --------- | ---------- | ----------------------------------------------------------------- |
| `id`          | `String`  | 无（必填） | `UUID.randomUUID().toString()`                                    |
| `title`       | `String`  | 无（必填） | 要做什么；保存时校验非空                                          |
| `courseName`  | `String`  | `""`       | 关联的科目，可空；用来和课程对上，留空即私人事务                  |
| `deadline`    | `String`  | `""`       | 截止时间，格式 `yyyy-MM-ddTHH:mm`；每日任务恒为空串               |
| `notes`       | `String`  | `""`       | 正文                                                              |
| `done`        | `Boolean` | `false`    | 是否完成（每日任务的完成状态只对当天有效）                        |
| `createdAt`   | `String`  | `""`       | 创建时间，`formatDateTime()` 写入                                 |
| `daily`       | `Boolean` | `false`    | 是否为每日任务；每天 04:00 后重新出现                             |
| `completedOn` | `String`  | `""`       | 每日任务最近完成的任务日，格式 `yyyy-MM-dd`                        |
| `reminderAt`  | `String`  | `""`       | 手选提醒时刻；普通待办为 `yyyy-MM-ddTHH:mm`，每日待办为 `HH:mm`   |

派生属性（非存储字段）：

| 成员                            | 定义                                                                                       |
| ------------------------------- | ------------------------------------------------------------------------------------------ |
| `deadlineTime: LocalDateTime?`  | `parseDateTime(deadline)`；`""` → `null`                                                    |
| `effectiveReminderAt`           | `parseDateTime(reminderAt) ?: deadlineTime?.minusDays(1)`；两者皆空 → `null` 表示不提醒    |
| `dailyRemindMinute`             | 每日待办的到点提醒时刻（当天第几分钟）；`reminderAt` 非空时按 `HH:mm` 解析，默认 `19:00`   |
| `isOverdue(now)`                | `!done && deadlineTime?.isBefore(now) == true`                                              |

### 2.2 `AppSettings` 的排程遗留字段（`data/Model.kt`）

估时排程机制已整体移除；下列字段只为旧备份（`planner.txt` 的 S 行）兼容而保留，读取时落回默认值，界面不再暴露设置入口：


| 字段                     | 类型      | 默认值                 | 含义                                         |
| ------------------------ | --------- | ---------------------- | -------------------------------------------- |
| `wakeMinute`             | `Int`     | `8 * 60`（08:00）      | 每天几点开始可用（当天第几分钟）             |
| `sleepMinute`            | `Int`     | `23 * 60`（23:00）     | 每天几点之后不排活                           |
| `dailyCapMinutes`        | `Int`     | `180`                  | 每天最多安排多少分钟，防止把 15 小时都当空闲 |
| `focusChunkMinutes`      | `Int`     | `60`                   | 单次专注时长，排程按它切块                   |
| `breakMinutes`           | `Int`     | `10`                   | 两块之间的休息                               |
| `minSlotMinutes`         | `Int`     | `20`                   | 短于这个长度的空档不排                       |
| `sessionReminderEnabled` | `Boolean` | `true`                 | 到点提醒「该做这件事了」                     |
| `ddlWarnHours`           | `Int`     | `24`                   | 提前多少小时预警                             |
| `ddlUrgentHours`         | `Int`     | `3`                    | 提前多少小时紧急提醒                         |
| `digestEnabled`          | `Boolean` | `true`                 | 每天早上播报今天的安排                       |
| `digestMinute`           | `Int`     | `7 * 60 + 30`（07:30） | 播报时间                                     |

派生属性：

- `workWindowStart = wakeMinute.coerceIn(0, 1439)`
- `workWindowEnd = sleepMinute.coerceIn(0, 1440).coerceAtLeast(workWindowStart + 30)`

### 2.3 `AppSettings` 原有字段（沿用课表）

| 字段                     | 类型                | 默认值             | 含义                                            |
| ------------------------ | ------------------- | ------------------ | ----------------------------------------------- |
| `termStartDate`          | `String`            | `""`               | 第一周的周一，ISO `yyyy-MM-dd`                  |
| `totalWeeks`             | `Int`               | `20`               | 总教学周数                                      |
| `defaultReminderMinutes` | `Int`               | `20`               | 上课提醒默认提前分钟数                          |
| `strongReminder`         | `Boolean`           | `false`            | 上课强提醒：独立渠道 + 响铃 + 长震动 + 独立放音 |
| `periods`                | `List<PeriodTime>`  | `defaultPeriods()` | 第 1–13 节的起止时间（华侨大学作息表）          |
| `overrides`              | `List<DayOverride>` | `emptyList()`      | 逐日例外：放假 / 按别的星期几上课               |
| `manualWeek`             | `Int`               | `0`                | `>0` 时按校准周递增，`0` 用开学基准             |
| `manualWeekMonday`       | `String`            | `""`               | 校准所在周的周一，保留原开学日期以便恢复        |

### 2.4 其他数据类

- `Course(id, name, location="", teacher="", dayOfWeek=1, startPeriod=1, endPeriod=1, startWeek=1, endWeek=16, parity=WeekParity.ALL, reminderMinutes=-1, colorIndex=0, weekSpec="")`。`weekSpec` 非空时优先于起止周（例：`"15,16"`、`"1-4,6-8"`、`"1-16双"`）。
- `DayOverride(date, kind, swapToDayOfWeek=0, note="", swapToWeek=-1)`；`DayKind = NORMAL | HOLIDAY | SWAP`；`swapToDayOfWeek = 0` 表示调休上班日尚未安排。
- `PeriodTime(startMinute, endMinute)`。

### 2.5 持久化

- `data/Store.kt`：进程内单例 `Store.get(context)`，持有 `courses` / `settings` / `tasks` 三份内存态，**每次写操作立即落盘**。
- 主文件 `filesDir/planner.txt`；外部备份 `getExternalFilesDir(null)/planner.txt`（`exportToExternal()` / `importFromExternal()`）。
- 冷启动时若内部文件不存在而外部备份存在，自动把备份拷回内部再加载。
- `data/Codec.kt`：纯文本行格式，首行版本号 `v2`；每条记录一行，行首标记区分——`S` 设置、`P` 节次、`D` 日例外、`C` 课程、`T` 任务；字段用制表符分隔，`\`、制表符、换行分别转义为 `\\`、`\t`、`\n`。
- 解码容忍坏行与旧文件：读到 `v1`（只有课表）时任务列表为空，其余字段走默认值；`blank` 行与无法解析的行直接跳过，不抛异常。**不改用 Room / JSON**：数据量极小（几十条），且纯 Kotlin 格式可直接跑 JVM 单测。
- 唯一使用 `SharedPreferences` 的地方是 `remind/ReminderScheduler.kt`，键 `reminder_pending` / `codes`，用来记住已挂出的闹钟 requestCode 以便取消。
- 外部数据权限只申请网络 `INTERNET`（可选天气功能用，见 `app/src/main/AndroidManifest.xml`）；不申请定位、日历等其它权限。

---

## 3. 排程算法（已移除）

估时驱动的排程引擎（`domain/PlanEngine.kt`、工作块、时段提醒、前置依赖）已随「更多选项」字段一起移除。待办不再摊排到课程空档：只有截止时间与单一提醒时刻，到点直接通知。

## 4. 提醒规格

### 4.1 通知渠道（`remind/Notifier.kt`）

| 渠道 id                 | 名称         | 重要性               | 说明                                        |
| ----------------------- | ------------ | -------------------- | ------------------------------------------- |
| `class_reminder`        | 上课提醒     | `IMPORTANCE_HIGH`    | 课前 N 分钟提醒上课地点                     |
| `class_reminder_strong` | 上课强提醒   | `IMPORTANCE_HIGH`    | 渠道声音设为闹钟音 + 震动；另由代码自己放音 |
| `ddl_deadline`          | DDL 预警     | `IMPORTANCE_HIGH`    | 待办到点提醒，带「完成」按钮                |
| `daily_reminder`        | 每日待办提醒 | `IMPORTANCE_HIGH`    | 每日待办每天到点提醒，带「完成」按钮        |
| `ddl_digest`            | 今日计划播报 | `IMPORTANCE_DEFAULT` | 每天早上播报今天要推进什么                  |

所有通知：小图标 `R.drawable.ic_notify_clock`，`BigTextStyle`，点击打开 `MainActivity`，`setAutoCancel(true)`；强提醒额外 `PRIORITY_MAX`、`CATEGORY_ALARM`、震动序列 `0,600,300,600,300,600`。通知 id 由 `ReminderScheduler.notificationId(key) = key.hashCode() and 0x7fffffff` 算出（同一条目重复提醒会覆盖而不是堆叠）。`areNotificationsEnabled()` 为 false 时静默放弃。

### 4.2 触发器（`remind/ReminderScheduler.kt`）

应用启动、每次响铃、开机/换包/改时间、数据变更时整体 `reschedule()`：先 `cancelAll()`，再重算全部闹钟。上课提醒、每日待办提醒、每日播报的窗口是 `HORIZON_DAYS = 8` 天；DDL 提醒逐件遍历未完成的普通待办、不受窗口限制。闹钟总量上限 `MAX_ALARMS = 200` 条；04:00 任务刷新固定预留 1 个名额，其余按触发时刻排序后截断。早于 `now + 5 秒`（`MIN_LEAD_MILLIS`）的闹钟直接丢弃、不补发。

| #   | 提醒         | 触发时刻                                                            | Intent action                     | 开关                                  |
| --- | ------------ | ------------------------------------------------------------------- | --------------------------------- | ------------------------------------- |
| 1   | 上课提醒     | 每节课开始前 `WeekCalc.reminderMinutes(course, settings)` 分钟      | `...REMIND_CLASS`                 | 始终开启                              |
| 2   | DDL 提醒     | `effectiveReminderAt`（手选优先，默认截止前一天同一时刻）           | `...REMIND_DEADLINE`              | 任务未完成且时刻晚于 now             |
| 3   | 每日待办提醒 | 每日任务从今天起 8 天内每天 `dailyRemindMinute` 时刻，默认 19:00     | `...REMIND_DAILY`                 | 任务 `daily == true`；当天已勾掉则响铃时静音 |
| 4   | 每日播报     | 从今天起 8 天内每天 `digestMinute` 时刻                              | `...REMIND_DIGEST`                | `digestEnabled`                       |
| 5   | 任务列表刷新 | 严格晚于当前时刻的下一次本地 04:00                                  | `...REFRESH_TASKS`                | 始终开启；复位每日任务并整体重排，不发送通知 |

接收端（`ReminderReceiver`）响铃那一刻复核：任务仍存在、未完成（每日任务还要 `daily == true` 且当前时刻不早于设定时刻），条件不满足就不打扰。`playAlarm()` 用 `MediaPlayer` 走 `USAGE_ALARM` 音频流循环播放系统闹钟音，20 秒后停止并释放（渠道声音在 HyperOS 上不一定响，所以自己放）。

闹钟类型：`RTC_WAKEUP`；`SDK < S` 或 `canScheduleExactAlarms()` 为 true 时用 `setExactAndAllowWhileIdle`，否则退化为 `setAndAllowWhileIdle`。

重排入口：`ReminderScheduler.reschedule(context)`；`BootReceiver` 监听 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED` / `TIME_SET` / `TIMEZONE_CHANGED`。

### 4.3 通知动作（`remind/TaskActionReceiver.kt`）

| 通知           | 按钮   | action             | 效果                            |
| -------------- | ------ | ------------------ | ------------------------------- |
| DDL 预警       | `完成` | `ACTION_TASK_DONE` | `Store.setTaskDone(taskId, true)` |
| 每日待办提醒   | `完成` | `ACTION_TASK_DONE` | 同上；每日任务当天隐藏、次日复位 |

动作执行后取消对应通知并触发 `reschedule()`。`PendingIntent` 的 requestCode 由 `taskId.hashCode() * 31 + actionName.hashCode() + notificationId` 算出（`extras` 不参与 PendingIntent 身份判定，必须一条通知一个 code）。设置页另有 `Notifier.testNotification()`，固定 id `990_001`、走 `ddl_digest` 渠道，仅用于验证权限。

## 5. UI 结构（`ui/AppRoot.kt`）

底部 `NavigationBar` 与三页 `HorizontalPager` 共用 `PagerState.currentPage`；点击底栏动画切页，横滑同步选中项，预加载相邻一页。图片导入不再占主导航：

| #   | tab  | 文件                   | 主要内容                                                                                                        |
| --- | ---- | ---------------------- | --------------------------------------------------------------------------------------------------------------- |
| 0   | 任务 | `ui/TaskScreen.kt`     | 当前默认首屏：今日课程摘要、任务列表、完成/编辑、新增任务或课程；`ScheduleScreen.kt` 未接线，仅保留历史实现参考 |
| 1   | 日历 | `ui/CalendarScreen.kt` | 月视图、逐日放假/调休、系统日历和内置 2026 安排、已设置例外删除                                                 |
| 2   | 设置 | `ui/SettingsScreen.kt` | 分类次页：学期与作息、任务排程、图片导入、数据备份、提醒权限；`BackHandler` 仅在当前页次级页面生效              |

**设置与导入细节**：

- 学期与作息保留第一周周一、当前周校准、总周数、课程提前量/响铃、各节次起止时间。
- 任务排程完整保留每天开始/结束时间、每日上限、专注时长、休息、最短空档、时段提醒、DDL 预警/紧急提醒、每日播报及时间。所有开关和步进均只修改草稿，点击「保存设置」统一提交全部分类草稿，「全部撤销」和「取消」恢复全部已保存值。未改学期信息时可单独保存排程，不强迫配置开学日。
- 分类间返回不主动保存；草稿是页面内存态，未承诺进程死亡或 Pager 回收后保留。图片应用或备份恢复改变已保存设置后，草稿会按新设置重置。
- 图片导入保留相册/文件选图、三类 OCR、课程核对编辑/删除/清空、明确导入课程/应用作息/应用校历及复制原文；识别中禁止切换类型。导入课程后返回首页。
- 备份包含课程、设置和 DDL 任务，恢复同步三份界面状态并重排提醒；保留通知/精确闹钟设置、测试通知及 HyperOS 提示。
- 任务卡操作、任务弹窗快捷项、导入类型和日历导入按钮使用可换行布局，避免窄屏强行挤在一行。

**本轮验证边界**：已执行 `testDebugUnitTest assembleDebug assembleRelease lintDebug` 与 `git diff --check`，BUILD SUCCESSFUL。04:00 边界由 JVM 测试覆盖；Release APK 通过 v2 签名校验并覆盖安装到 `e7781e7b`，未卸载或清空数据，冷启动仍为“进行中 7 / 已完成 0”。`dumpsys alarm` 已确认下一次 `REFRESH_TASKS` 精确注册在本地 04:00；这只证明注册成功，不等于已经经历实际触发。普通已完成任务不会自动删除。删除按钮通过 Compose 对齐线与标题操作行中心相对固定，不使用垂直像素偏移；因真实数据中没有已完成任务，仅完成编译和布局代码检查。通知实际投递、OCR 保存和备份恢复未操作真实数据。

`TaskEditDialog` 字段：`任务名`（必填）、`重要程度`（低/中/高）、`预估分钟`、`预计耗时未知`开关、新建时的`每日任务`开关、非每日任务的截止日期与时间（可空）、最早开始日期与时间（可空）、前置任务多选、`内容（可空）`；耗时未知时保留截止提醒但不生成工作时段；底部提示无截止任务仍进入未来 14 天计划并按时段提醒，但不发送 DDL 到期提醒；编辑已有任务时提供「删除」。

---

## 6. 验收标准

逐条可在真机或代码上核对。

### 构建与测试

- [ ] `cd /home/Balance/AgentWork/Projects/DeadlineReminder && ./gradlew :app:testDebugUnitTest :app:assembleDebug` 成功退出，`app/build/outputs/apk/debug/app-debug.apk` 生成。
- [ ] `app/src/test/java/com/balance/deadlinereminder/` 下全部测试类与 `@Test` 全绿；`DailyTaskTest.kt` 覆盖 03:59 / 04:00 任务日边界与每日默认提醒时刻。

### 提醒

- [ ] 手选提醒时刻的普通待办，在该时刻收到一条 `ddl_deadline` 渠道通知，带「完成」按钮；点「完成」后任务 `done == true`，不再产生任何闹钟。
- [ ] 未手选提醒、有截止时间的待办，在截止前一天同一时刻收到提醒；时刻已过的显示「已过」并静默不补发。
- [ ] 每日待办每天 `dailyRemindMinute`（默认 19:00）收到一条 `daily_reminder` 渠道通知；当天勾掉完成之后当天不再响，次日 04:00 复位后恢复。
- [ ] 每日待办编辑器只弹时刻滚轮（00:00–23:59），无日期；标签显示「每天 HH:mm 提醒」，未手选时带「（默认）」。
- [ ] `digestEnabled` 打开时，每天 `digestMinute` 收到一条 `ddl_digest` 通知；关掉后不收。
- [ ] 手机重启后闹钟自动重建（`BootReceiver`）。
- [ ] 系统闹钟中存在下一次 04:00 的 `REFRESH_TASKS`；触发后每日任务复位并重排，普通已完成任务保持不变。
- [ ] 通知权限被拒绝时不崩溃、不刷屏；设置页「发一条测试通知」在授权后能收到。
- [ ] 通知点开后进入应用主界面。

### 数据

- [ ] 关闭应用再打开，课程、设置、任务全部保留。
- [ ] 新增/修改任务后立刻杀进程，重新打开数据仍在（写操作同步落盘）。
- [ ] `filesDir/planner.txt` 首行为 `v2`；手工删掉应用内部数据但保留外部目录备份后重开，数据自动恢复。
- [ ] 把 `planner.txt` 中某一行改坏，应用仍能正常启动并加载其余记录。
- [ ] `app/src/main/AndroidManifest.xml` 中没有任何联网权限。
