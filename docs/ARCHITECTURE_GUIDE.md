# DeadlineReminder 架构与模块依赖学习指南

本文面向第一次阅读 DeadlineReminder 源码的学习者。目标不是逐个复述文件，而是建立一套可以用于阅读、调试和修改项目的架构心智模型：数据从哪里来、状态由谁持有、业务规则放在哪里、Android 系统能力如何接入，以及模块之间为什么必须保持当前依赖方向。

阅读本文前不要求熟悉整个项目，但建议具备 Kotlin、Jetpack Compose 和 Android 四大组件的基础知识。需要查询精确字段和算法边界时，继续阅读 [`SPEC.md`](SPEC.md)；需要快速定位修改入口时，查看 [`ARCHITECTURE.md`](ARCHITECTURE.md)。

## 1. 先理解项目要解决的问题

DeadlineReminder 不是普通待办清单。它把两类时间信息放进同一套模型：

1. 课程表描述“哪些时间不能安排任务”。
2. DDL 任务描述“要做什么、需要多久、何时必须完成”。

排程引擎从一天的可用时间中扣除课程，再按照截止时间、重要程度、最早开始时间和前置依赖，把任务切成工作块。Android 提醒层随后把课程、工作块和截止时间转换成系统闹钟。

可以把整个应用理解成下面这条流水线：

```mermaid
flowchart LR
    Input[课程、任务与设置] --> Store[Store 状态与持久化]
    Store --> Engine[PlanEngine 纯计算]
    Engine --> Plan[Plan 排程结果]
    Plan --> UI[Compose 展示]
    Plan --> Alarm[AlarmManager 提醒]
    Alarm --> Action[通知操作]
    Action --> Store
```

这张图揭示了项目最关键的闭环：**任何会改变业务事实的操作最终都必须回到 `Store`，然后重新计算计划，而不是直接修改 UI 或某个通知对象。**

## 2. 架构风格：轻量分层的单模块应用

项目只有一个 Gradle 模块 `:app`，但源码内部按职责分成 `ui`、`domain`、`data`、`remind` 和 `ocr`。这是一种轻量分层架构，而不是严格套用某个大型架构模板。

```text
DeadlineReminder/
├── app/
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   └── java/com/balance/deadlinereminder/
│       │       ├── MainActivity.kt
│       │       ├── data/
│       │       ├── domain/
│       │       ├── ocr/
│       │       ├── remind/
│       │       └── ui/
│       └── test/
├── docs/
├── tools/
└── gradle/
```

选择单模块的原因与项目规模有关：应用完全离线，数据量很小，没有网络层、服务端或多团队并行开发需求。此时拆成多个 Gradle 模块会增加构建脚本和模块 API 的维护成本，却未必带来等量收益。

“单模块”不等于“没有边界”。这个项目依靠包职责和依赖方向维持边界：

```mermaid
flowchart TD
    Entry[MainActivity] --> UI[ui]
    UI --> Data[data]
    UI --> Domain[domain]
    UI --> Remind[remind]
    Remind --> Data
    Remind --> Domain
    OCR[ocr] --> Data
    UI --> OCR
    Domain --> Data

    Android[Android Framework] -.只允许平台层依赖.-> Entry
    Android -.-> UI
    Android -.-> Remind
    Android -.-> OCR
```

最重要的依赖规则是：

- `domain` 可以依赖普通 Kotlin 数据模型，但不能依赖 Android API。
- `data/Codec.kt` 只处理存储格式，不包含排程和展示规则。
- `ui` 展示状态并转发用户意图，不直接读写 `planner.txt`。
- `remind` 使用 `Store` 和 `PlanEngine` 的最新结果，不维护第二份任务真相。
- `ocr` 负责把图片转成候选结构，最终是否写入真实数据由 UI 确认并交给 `Store`。

## 3. 各模块的职责与依赖

### 3.1 入口层：`MainActivity`

`MainActivity.kt` 是唯一 Activity，主要完成三件事：

1. 创建 Compose 内容树。
2. 根据 `ThemeMode` 选择浅色或深色主题。
3. 在 Android 13 及以上请求通知权限。

它把实际页面结构交给 `AppRoot`，因此不承担排程、数据加载或页面业务。保持 Activity 很薄，可以避免 Android 生命周期代码与业务逻辑缠绕。

入口链路如下：

```text
Android Launcher
  → MainActivity.onCreate()
  → setContent {}
  → MaterialTheme
  → AppRoot()
```

### 3.2 UI 层：`ui/`

UI 层使用 Jetpack Compose，当前主导航固定为三页：

```text
任务 TaskScreen / 日历 CalendarScreen / 设置 SettingsScreen
```

`AppRoot.kt` 是 UI 组合根，也是应用层协调者。它负责：

- 获取 `Store` 单例。
- 订阅 `Store.taskFlow`。
- 持有课程和设置的 Compose 状态。
- 调用 `PlanEngine.build()` 生成计划。
- 把状态和回调传给具体页面。
- 在数据变化后触发提醒重排。
- 在前台检测自然日和 04:00 任务日边界。

具体页面各自只处理相关展示和输入：

| 文件                      | 主要职责                                               |
| ------------------------- | ------------------------------------------------------ |
| `TaskScreen.kt`           | 默认首屏；展示今日课程、任务卡、计划结果和任务编辑弹窗 |
| `TaskPresentation.kt`     | 把任务与 `TaskPlan` 转换成摘要状态、标签和语义颜色     |
| `CalendarScreen.kt`       | 月视图、节假日、调休和每日课程数量                     |
| `SettingsScreen.kt`       | 学期、作息、排程、通知、主题和备份设置                 |
| `CourseSettingsScreen.kt` | 设置二级页中的完整课表维护                             |
| `ImportScreen.kt`         | 选择图片、调用 OCR、核对候选结果                       |
| `EditCourseDialog.kt`     | 新增或编辑课程                                         |
| `Format.kt`               | UI 使用的时间格式化与输入校验                          |
| `ScheduleScreen.kt`       | 未接线的历史时间线参考；仍参与编译，但不是当前入口     |

#### UI 层为什么不直接实现业务判断

例如，“任务是否来得及”不能在 `TaskScreen` 中根据截止时间临时判断。这个结论还依赖课程占用、每日上限、任务耗时、依赖和最早开始时间，所以必须来自 `PlanEngine`。

同理，`TaskPresentation` 可以决定某个业务状态如何显示，但不能重新定义业务状态。分工应当是：

```text
PlanEngine：事实是什么
TaskPresentation：事实如何摘要
TaskScreen：摘要如何布局和交互
```

### 3.3 数据层：`data/`

数据层分为“模型”“状态仓库”“序列化”和“外部数据适配”四部分。

#### 模型

- `Task.kt`：任务字段、剩余时长、进度、时间解析等任务自身逻辑。
- `Model.kt`：`Course`、`AppSettings`、`PeriodTime`、`DayOverride` 等课程与设置模型。

模型被多个模块共同依赖，因此它们不应该引用 Compose 组件、Activity、AlarmManager 或具体文件路径。

#### 状态仓库

`Store.kt` 是进程内单例，负责：

- 加载课程、设置和任务。
- 执行课程与任务 CRUD。
- 每次写操作后立即保存。
- 导入和导出外部备份。
- 在 04:00 任务日边界复位每日任务。
- 通过 `taskFlow` 发布任务列表。

任务列表采用 `StateFlow`，因为任务可能被多个入口修改：

```mermaid
flowchart LR
    UIAction[页面操作] --> Store
    Notification[通知按钮] --> Store
    Refresh[04:00 维护] --> Store
    Restore[备份恢复] --> Store
    Store --> Flow[taskFlow]
    Flow --> Compose[Compose 界面]
```

如果 Compose 自己再保存一份独立任务列表，后台通知或维护闹钟修改数据后，屏幕就可能继续显示旧状态。因此，**`Store.taskFlow` 是任务状态的唯一可观察源**。

课程和设置目前仍由 `AppRoot` 使用 Compose 状态持有，并通过 `Store.update()` 同步落盘。这是当前实现的非对称点：任务已经统一成可观察流，课程和设置尚未全部流化。阅读代码时不要误认为三者状态管理方式完全相同。

#### 序列化

`Codec.kt` 把数据编码成 `filesDir/planner.txt`。它使用版本化的制表符分隔行，而不是 Room 或 JSON：

```text
v2
S\t...
P\t...
D\t...
C\t...
T\t...
```

各行类型分别代表设置、节次、日期例外、课程和任务。选择这种格式的原因是数据规模很小、需要易备份，并且纯 Kotlin 编解码器可以直接做 JVM 单测。

存储兼容性是硬约束：

1. 新字段只能追加到旧记录末尾。
2. 读取缺失字段时必须提供默认值。
3. 损坏行应跳过，不能使整个文件无法加载。
4. 业务规则不能塞进 Codec；Codec 只回答“如何读写”。

#### 外部数据适配

- `BuiltInHolidays.kt`：内置节假日和调休数据。
- `BuiltInHolidays.kt`：内置节假日和调休数据，设置→课表的「节假日导入」用它铺放假与补班。
- `CalendarQueryCache.kt`：缓存日历查询，避免重复 IO。

### 3.4 领域层：`domain/`

领域层包含项目最值得学习的两个纯 Kotlin 组件。

#### `WeekCalc.kt`

它把抽象课程规则转换成某一天的实际课程，包括：

- 教学周计算。
- 起止周和单双周。
- 不规则周次。
- 放假和调休覆盖。
- 课程节次到具体日期时间的换算。

`PlanEngine` 和课程提醒都依赖它，因此课程发生规则只有一份。否则 UI 可能认为当天有课，而排程引擎却把同一时间当作空档。

#### `PlanEngine.kt`

`PlanEngine` 是纯函数式的排程核心：

```text
输入：AppSettings + Course 列表 + Task 列表 + 显式 now
输出：Plan
```

显式传入 `now` 很重要。若引擎内部直接调用系统时间，测试就难以稳定覆盖截止时间、跨日和边界条件。

它的大致计算过程是：

```mermaid
flowchart TD
    A[过滤未完成任务] --> B[识别等待、阻塞、逾期和待估时任务]
    B --> C[按截止时间、重要程度等稳定排序]
    C --> D[按天生成工作窗口]
    D --> E[扣除课程占用]
    E --> F[应用每日可用上限]
    F --> G[按专注块与休息规则分配任务]
    G --> H[汇总 TaskPlan]
    H --> I[判定可行性与短缺分钟]
```

领域层不关心结果最终显示成卡片还是通知，也不调用文件系统。这样同一份计划可以同时被 UI 和提醒模块消费，并由 JVM 测试快速验证。

### 3.5 提醒层：`remind/`

提醒层负责把领域结果适配到 Android 系统能力。

| 文件                    | 主要职责                                                 |
| ----------------------- | -------------------------------------------------------- |
| `ReminderScheduler.kt`  | 将课程、工作块、DDL 和每日播报注册为 `AlarmManager` 闹钟 |
| `ReminderReceiver.kt`   | 闹钟到点后重读最新状态、校验并发送通知                   |
| `TaskActionReceiver.kt` | 处理通知上的“登记 N 分钟”和“整件完成”                    |
| `BootReceiver.kt`       | 开机、应用替换、系统时间或时区变化后重新排程             |
| `Notifier.kt`           | 创建通知渠道并构建具体通知                               |

提醒层依赖 `Store` 和 `PlanEngine`，原因是系统闹钟保存的是未来意图，而任务可能在闹钟触发前被修改。Receiver 到点后必须重新读取最新数据，不能盲信注册闹钟时的旧计划。

提醒链路如下：

```mermaid
sequenceDiagram
    participant A as AppRoot / BootReceiver
    participant S as ReminderScheduler
    participant Store
    participant P as PlanEngine
    participant AM as AlarmManager
    participant R as ReminderReceiver
    participant N as Notifier

    A->>S: reschedule(context)
    S->>Store: 读取最新课程、任务与设置
    S->>P: build(...)
    P-->>S: Plan
    S->>AM: 注册未来闹钟
    AM->>R: 到点发送广播
    R->>Store: 再次读取最新状态
    R->>P: 必要时重新校验计划
    R->>N: 发送有效通知
    R->>S: 推动提醒窗口向前重排
```

`SharedPreferences` 在这里仅保存已注册闹钟的 request code，便于取消旧闹钟；它不是课程或任务的业务存储。

### 3.6 OCR 层：`ocr/`

OCR 层使用 ML Kit 中文文字识别，包含：

- `TimetableOcr.kt`：调用识别能力。
- `GridParser.kt`：解析课表网格。
- `PeriodParser.kt`：解析作息时间表。
- `CalendarParser.kt`：解析校历。
- `OcrModels.kt`：识别过程中的中间模型。

它的输出是候选数据，不是最终业务事实。正确链路是：

```text
图片 → OCR 文本 → 解析候选 → 用户核对 → Store 写入
```

让用户确认可以隔离 OCR 的不确定性，避免识别错误直接污染课程和排程。

## 4. 两种不同的依赖：编译依赖与运行时数据流

学习模块依赖时，需要区分两个概念。

### 4.1 编译依赖

编译依赖回答“哪个模块需要引用哪个模块的类型或函数”。例如：

- `PlanEngine` 引用 `Task`、`Course` 和 `AppSettings`，所以 `domain` 依赖 `data` 中的模型。
- `TaskScreen` 引用 `Plan` 和 `TaskPlan`，所以 `ui` 依赖 `domain`。
- `ReminderScheduler` 调用 `Store` 和 `PlanEngine`，所以 `remind` 依赖 `data` 和 `domain`。

### 4.2 运行时数据流

运行时数据流回答“状态如何变化并传播”。它不一定与编译箭头方向相同。例如 UI 编译时依赖 `Store`，但运行时用户事件从 UI 流向 Store，而状态又通过 Flow 从 Store 返回 UI：

```text
用户意图：UI → Store
状态发布：Store → taskFlow → UI
派生计算：状态 → PlanEngine → Plan → UI / ReminderScheduler
```

把这两种箭头混为一谈，容易错误地认为“UI 依赖 Store，所以 Store 也可以回调具体页面”。实际上 Store 不应知道任何 Composable。

## 5. 三条关键调用链

### 5.1 新增或编辑任务

```mermaid
sequenceDiagram
    actor User as 用户
    participant UI as TaskScreen
    participant Root as AppRoot
    participant Store
    participant Codec
    participant Plan as PlanEngine
    participant Scheduler as ReminderScheduler

    User->>UI: 保存任务
    UI->>Root: onSave(task)
    Root->>Store: upsertTask(task)
    Store->>Store: 更新内存并发布 taskFlow
    Store->>Codec: encode(ScheduleData)
    Codec-->>Store: planner.txt 文本
    Store->>Store: 写入 planner.txt
    Store-->>Root: Compose 收到新任务列表
    Root->>Plan: build(...)
    Plan-->>Root: 新 Plan
    Root->>Scheduler: reschedule(context)
```

这里的设计重点是“先保存业务事实，再重排提醒”。提醒不拥有任务，只是任务状态的派生产物。

### 5.2 通知中登记进度

```text
通知按钮
  → TaskActionReceiver
  → Store.addSpent(taskId, minutes)
  → 更新 spentMinutes / done
  → 写入 planner.txt
  → taskFlow 发布
  → ReminderScheduler 重排
```

这条链路说明 `Store.taskFlow` 为什么必须是唯一状态源：操作发生时 Activity 可能在前台，也可能根本没有打开。

### 5.3 凌晨 04:00 每日任务复位

```text
AlarmManager
  → ACTION_TASK_REFRESH
  → ReminderReceiver
  → Store.refreshDailyTasks(now)
  → taskDayAt(now) 计算任务日
  → 每日任务按规则复位
  → taskFlow 发布并重新排程
```

课程和日历使用自然日 00:00 切换，而每日任务使用 04:00 业务边界。这是两个不同的时间概念，不能为了代码复用而合并。

当前源码与测试还规定：普通任务完成后会在维护写入路径中被删除，并清理其他任务对它的依赖；每日任务保留并在后续任务日复位。

## 6. 为什么没有 ViewModel、Room 和依赖注入框架

这不是因为这些技术不好，而是当前项目在规模和约束下选择了较低复杂度方案。

### 没有 ViewModel

当前由 `Store` 持有跨入口共享的任务状态，`AppRoot` 负责页面级协调。对于单 Activity、三页、完全离线的应用，这能以较少代码完成需求。

代价是：

- `AppRoot` 同时承担页面接线、生命周期刷新和应用层协调，职责偏多。
- 课程与设置仍是局部 Compose 状态，状态策略不完全统一。
- 如果未来页面和业务流程显著增加，可能需要引入更明确的状态持有层。

在当前项目中不能仅为了“架构看起来标准”就引入 ViewModel；应先证明现有方案在测试、生命周期或复杂度上已经产生具体问题。

### 没有 Room

课程和任务数量很小，写入频率低，而且需要可复制的单文件备份。自定义 Codec 已经提供版本和向后兼容测试，因此 Room 的实体、DAO 和迁移成本目前不划算。

当出现复杂查询、大量数据、并发写入或需要事务一致性时，才应重新评估数据库。

### 没有 Hilt 或 Dagger

可注入对象很少，核心依赖主要是 `Store` 单例和纯函数对象。引入 DI 框架会增加生成代码和配置，但暂时没有复杂对象图需要管理。

如果未来需要多种存储实现、可替换系统服务或大量集成测试，再考虑依赖注入更合理。

## 7. 架构中的不变量

不变量是修改代码时不能被局部便利破坏的规则。

### 状态不变量

- 任务的唯一可观察状态源是 `Store.taskFlow`。
- UI、通知按钮、备份恢复和每日维护都通过 `Store` 修改任务。
- 数据修改后必须落盘，并重新评估提醒。

### 领域不变量

- 排程规则只在 `PlanEngine` 中定义。
- 课程实际发生规则只在 `WeekCalc` 中定义。
- `domain` 不引用 Android API。
- 当前时间应作为参数传给需要稳定测试的纯逻辑。

### 持久化不变量

- `planner.txt` 新字段只能追加到记录末尾。
- 旧文件缺字段时必须有默认值。
- 任务依赖保存稳定 ID，不保存可编辑标题。
- Codec 负责格式兼容，不负责 UI 或排程判断。

### 平台不变量

- 闹钟触发时需要依据最新状态重新校验。
- 开机、应用替换、时间和时区变化后需要重排。
- 没有精确闹钟权限时允许退化为普通闹钟，不能静默完全丢失提醒。

## 8. 修改功能时如何判断依赖影响

可以使用“从事实到派生物”的顺序分析改动：

```text
数据契约
  → 存储兼容
  → 状态仓库
  → 领域计算
  → UI 展示
  → 系统提醒
  → 测试与文档
```

以下是常见改动的依赖影响：

| 改动             | 首要入口               | 必须检查的下游                                          |
| ---------------- | ---------------------- | ------------------------------------------------------- |
| 新增任务字段     | `Task.kt`              | `Codec.kt`、任务编辑 UI、排程、提醒、`CodecTest`        |
| 修改课程发生规则 | `WeekCalc.kt`          | 排程空档、课程提醒、日历展示、`WeekCalcTest`            |
| 修改任务优先级   | `PlanEngine.kt`        | `TaskPresentation.kt`、任务排序文案、工作块提醒、测试   |
| 修改完成语义     | `Store.kt`             | 依赖清理、通知操作、每日复位、任务列表、`DailyTaskTest` |
| 修改工作块切分   | `PlanEngine.kt`        | 时段提醒登记分钟、摘要说明、`PlanEngineTest`            |
| 修改提醒类型     | `ReminderScheduler.kt` | Receiver、Notifier、Manifest、通知权限和真机验证        |
| 修改存储字段     | `Codec.kt`             | 旧备份兼容、完整往返、损坏行容错测试                    |
| 修改 OCR 解析    | `ocr/` 对应解析器      | 导入确认页、解析器测试、真实图片核对                    |

一个实用原则是：**上游事实发生变化时，沿依赖方向检查所有派生物；下游展示变化时，通常不应反向修改领域规则。**

## 9. 测试如何保护架构边界

项目测试全部位于 `app/src/test/`，核心业务可以在 JVM 上运行：

| 测试                        | 保护的架构边界                           |
| --------------------------- | ---------------------------------------- |
| `PlanEngineTest.kt`         | 排程是独立于 Android 的纯业务逻辑        |
| `WeekCalcTest.kt`           | 课程发生规则只有一套且可重复计算         |
| `CodecTest.kt`              | 文件格式往返、旧字段默认值和坏行容错     |
| `DailyTaskTest.kt`          | 04:00 任务日边界、普通任务清理和状态发布 |
| `TaskPresentationTest.kt`   | 展示优先级不篡改领域状态                 |
| `SettingsValidationTest.kt` | 设置输入不会破坏排程前提                 |
| OCR 解析器测试              | 图片解析规则与 Android UI 解耦           |

测试也揭示了项目的验证边界：JVM 测试能证明排程和状态转换，但不能证明 Android 系统一定准时投递通知。AlarmManager、通知权限、厂商省电策略和真实滑动交互仍需要真机验证。

## 10. 推荐的源码学习顺序

不要从最大的 Compose 页面开始逐行阅读。建议按数据和控制流学习：

1. 阅读 `data/Task.kt` 和 `data/Model.kt`，理解业务名词。
2. 阅读 `domain/WeekCalc.kt`，理解课程如何变成时间段。
3. 阅读 `domain/PlanEngine.kt`，跟踪空档如何变成工作块。
4. 对照 `PlanEngineTest.kt`，用测试理解边界情况。
5. 阅读 `data/Codec.kt` 和 `CodecTest.kt`，理解数据如何持久化。
6. 阅读 `data/Store.kt` 和 `DailyTaskTest.kt`，理解状态发布和生命周期。
7. 阅读 `ui/AppRoot.kt`，观察状态如何接入 Compose。
8. 阅读 `ui/TaskPresentation.kt`，区分领域结论和展示结论。
9. 阅读 `remind/ReminderScheduler.kt` 与两个 Receiver，理解系统集成。
10. 最后阅读具体 Screen，观察状态如何呈现为交互界面。

每读一个模块，都尝试回答四个问题：

1. 它接收什么输入？
2. 它产生什么输出？
3. 它可以依赖谁？
4. 谁把它的输出当作事实？

## 11. 学习练习

### 练习一：追踪一个任务

创建一个“明天 18:00 截止、预计 120 分钟”的任务，在源码中回答：

1. 哪个 UI 回调接收任务？
2. 哪个函数将它写入文件？
3. `PlanEngine` 如何确定它的排序位置？
4. 工作块如何变成 AlarmManager 闹钟？
5. 点击通知上的“登记 N 分钟”后哪些状态发生变化？

### 练习二：增加一个任务字段

假设需要增加“精力类型”字段，不要立即写代码，先列出：

- 数据模型修改点。
- Codec 尾部字段及默认值。
- Store 是否需要状态迁移。
- 排程是否使用该字段。
- UI 如何编辑和展示。
- 提醒是否需要携带该信息。
- 哪些测试必须新增。

这个练习用于理解跨层功能为什么要按依赖顺序实施。

### 练习三：识别错误放置的逻辑

判断下面逻辑应该放在哪里：

| 逻辑                     | 正确位置                                        |
| ------------------------ | ----------------------------------------------- |
| “单周课程今天是否发生”   | `WeekCalc`                                      |
| “任务来不及完成”         | `PlanEngine`                                    |
| “来不及状态显示什么颜色” | `TaskPresentation` / UI                         |
| “T 行第 17 列如何读取”   | `Codec`                                         |
| “通知到点后是否仍有效”   | `ReminderReceiver`，依据最新 Store 和 Plan 校验 |
| “完成任务并保存”         | `Store`                                         |

## 12. 当前设计的优点与演进信号

### 当前优点

- 核心算法纯 Kotlin，测试反馈快。
- 文件存储适合小数据量和离线备份。
- 任务状态通过 Flow 跨 UI 与后台入口同步。
- 排程结果被 UI 和提醒复用，没有复制两套规则。
- Android 系统能力集中在边缘模块，领域层不受污染。

### 需要关注的演进信号

以下情况出现时，才值得评估更复杂的架构：

- `AppRoot` 的协调职责继续增长，难以独立测试。
- 课程和设置也频繁被后台入口修改，需要与任务统一的响应式状态。
- 数据量或查询复杂度明显增长，文本文件写全量数据成为瓶颈。
- 需要多种 Store 实现或大量替身测试，手工依赖获取变得困难。
- 业务扩展到多个独立功能域，单 Gradle 模块导致编译和边界管理问题。

架构演进应由这些具体压力驱动，而不是为了追求层数、框架数量或模板完整度。

## 13. 事实来源与已知不一致

本文依据当前源码、单元测试、[`README.md`](../README.md)、[`SPEC.md`](SPEC.md) 和 [`ARCHITECTURE.md`](ARCHITECTURE.md) 编写。

截至 2026-10-20，仓库中存在一处需要维护者确认的文档冲突：

- `Store.kt`、`DailyTaskTest.kt`、`README.md`、`SPEC.md` 和 `ARCHITECTURE.md` 一致表明普通任务完成后会被删除。
- 根目录 `AGENTS.md` 的架构约束却写着“普通已完成任务不自动删除”。

本文按当前源码、测试和多数事实文档描述“完成后删除”。在冲突解决前，修改完成语义时必须先确认产品意图，不能只依据 `AGENTS.md` 或只依据单个页面文案。

## 14. 一句话记住这套架构

> `Store` 保存事实并发布任务状态，`WeekCalc` 解释课程时间，`PlanEngine` 从事实推导计划，Compose 展示计划，提醒层把计划适配到 Android 系统；所有操作最终回到 `Store`，再重新推导，而不是维护平行真相。
