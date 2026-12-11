# DeadlineReminder 模块目录与修改影响地图

本文面向维护者与编码代理：**不读具体实现，也能判断一个改动应从哪里开始、会影响哪些模块、需要补哪些测试**。

## 一、依赖方向

```mermaid
flowchart TD
    Activity[MainActivity] --> Root[ui/AppRoot]
    Root --> TaskUI[ui/TaskScreen]
    Root --> OtherUI[其他 ui 页面]
    Root --> Store[data/Store]
    Root --> Week[domain/WeekCalc]

    TaskUI --> Task[data/Task]
    TaskUI --> Week
    OtherUI --> Model[data/Model]
    OtherUI --> Weather[weather/Weather]

    Store --> Codec[data/Codec]
    Store --> Task
    Store --> Model
    Codec --> File[(filesDir/planner.txt)]

    Reminder[remind/ReminderScheduler] --> Store
    Reminder --> Week
    Receiver[remind/ReminderReceiver] --> Store
    Receiver --> Week
    Receiver --> Notifier[remind/Notifier]
```

硬约束：

1. `domain/`（`WeekCalc.kt`）是纯 Kotlin 计算层，不得依赖 Android API，必须能跑 JVM 单测。
2. `ui/` 只收集输入、展示状态和转发操作，不直接读写 `planner.txt`。
3. `remind/` 从 `Store` 读取最新数据并调用 `WeekCalc`，不能维护第二份任务真相。
4. `data/Codec.kt` 只负责格式兼容，不决定业务校验。
5. 任务字段只在 `Task` 定义一次；存储、UI、提醒都引用同一模型。

## 二、当前可达界面

```text
MainActivity → AppRoot → TaskScreen / CalendarScreen / SettingsScreen
```

- `TaskScreen.kt` 是默认首屏，负责今日课程摘要、待办列表（含倒计时/每日提醒标签）、勾选撤销及打开笔记式编辑弹窗。
- `CalendarScreen.kt` 负责月视图、调休放假、当天日程与可选天气预报（`weather/WeatherPanel.kt`）。
- `SettingsScreen.kt` 负责课表管理、学期作息、每日播报开关与时间、外观、天气城市点选、备份恢复和提醒权限。

## 三、模块职责

| 文件或目录 | 负责什么 | 不负责什么 | 直接依赖者 |
| --- | --- | --- | --- |
| `data/Task.kt` | 任务字段、时间解析、倒计时与每日提醒派生 | 落盘、界面 | Codec、Store、UI、提醒 |
| `data/Model.kt` | 课程、设置、作息、调休模型 | 任务状态与通知 | Store、WeekCalc、UI |
| `data/Codec.kt` | `planner.txt` 行格式编解码、兼容占位与转义 | 业务校验 | Store、CodecTest |
| `data/Store.kt` | 线程安全内存态、原子落盘、CRUD、04:00 每日任务复位 | 展示 UI | AppRoot、全部提醒接收器 |
| `domain/WeekCalc.kt` | 教学周、单双周、调休、课程发生时间 | 任务排序 | UI、提醒 |
| `ui/AppRoot.kt` | 页面接线、状态刷新、撤销提示、保存后重排 | 具体计算 | MainActivity |
| `ui/TaskScreen.kt` | 今日课程与待办排序展示、状态副标题 | 直接落盘、创建闹钟 | AppRoot |
| `remind/ReminderScheduler.kt` | 把课程、待办、播报与 04:00 维护转换为 AlarmManager 闹钟 | 判断业务真相 | AppRoot、BootReceiver、Receiver |
| `remind/ReminderReceiver.kt` | 响铃时重读数据、误差窗口校验、组装通知与早报 | 长期缓存旧计划 | AlarmManager |
| `remind/TaskActionReceiver.kt` | 通知「完成」按钮写回 `Store` 并停止响铃 | 自己修改文件格式 | Notifier |
| `remind/Notifier.kt` | 渠道、通知样式、动作按钮与单实例闹钟响铃控制 | 排程、持久化 | ReminderReceiver、MainActivity |
| `ocr/` | 本地图片识别与课表/作息/校历解析 | DDL 任务逻辑 | ImportScreen |
| `weather/` | 可选 Open-Meteo 16 天预报、省市内置列表与私有缓存 | 课表/任务数据 | CalendarScreen、SettingsScreen |

## 四、数据格式与修改检查清单

`planner.txt` 首行 `v2`，记录为制表符分隔的 `S / P / D / C / T` 行；已退役的排程字段在 `S` 与 `T` 行原位留占位以兼容真机既有文件。

修改跨模块功能时需核对：

- [ ] 新字段只追加到 Codec 行尾，且 `esc`/`unesc` 覆盖 `\\`、`\t`、`\n`、`\r`。
- [ ] 数据修改经 `Store` 串行原子落盘并调用 `ReminderScheduler.reschedule`。
- [ ] `ReminderReceiver` 保留早到误差窗口，避免系统早到数秒时漏响且不重排。
- [ ] 定向测试、全量单元测试（`BugReproTest`、`DailyTaskTest`、`CodecTest`、`WeekCalcTest` 等）、Release 构建与 Lint 均通过。
