# AGENTS.md — DeadlineReminder

给 AI 代理的工作约定。事实来源：`docs/SPEC.md`、`docs/ARCHITECTURE.md`、`README.md`，以及本文件末尾列出的已验证结论。

## 项目定位

Android 原生（Kotlin + Jetpack Compose，minSdk 26，包名 `com.balance.deadlinereminder`），把课表与 DDL 任务排进课程空档并做提醒。**全程离线**，数据写 `filesDir/planner.txt`。

## 构建与验证

```bash
./gradlew :app:testDebugUnitTest     # JVM 单测（domain 层可完全脱离 Android 测）
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease       # 需要仓库外的 keystore.properties
./gradlew :app:lintDebug
```

`.vscode/tasks.json` 已把上述组合固化为「发布前全量验证」。**不要只看 Gradle 成功就判定发布正确**。

环境事实：Gradle 9.6 / AGP 9.4.0 / Kotlin 2.4.20 / JDK 17 目标；`local.properties` 的 `sdk.dir=/home/Balance/Android/Sdk`；`adb` 不在 PATH（全路径 `~/Android/Sdk/platform-tools/adb`）。

## 架构硬约束

- **任务状态的唯一可观察源是 `Store.taskFlow`**。加载、恢复、CRUD、完成、每日复位都必须经 `Store` 发布；Compose 不得另存任务列表副本。
- **没有 ViewModel 层，也没有 DI 框架（无 Hilt/Dagger）、没有数据库（无 Room）**。状态持有者是 `Store` 单例 + Compose 状态。若某建议要求引入这些，先说明理由并取得确认。
- **Codec 兼容性**：`planner.txt` 新字段只能追加在行尾，并为缺失字段给默认值，否则会破坏旧备份。
- 排程逻辑必须留在纯 Kotlin 的 `domain/PlanEngine.kt`，不得耦合 Android API，以便 JVM 单测。
- 每日任务以本地 04:00 为任务日边界复位；00:00–03:59 属于前一任务日；普通已完成任务不自动删除。

## UI 约束

- 主导航固定三页：任务 / 日历 / 设置，任务页是首屏。`ScheduleScreen.kt` **当前未接线**（仅参与编译），不要假设它在导航里。
- 布局用相对约束、对齐线、权重；**禁止用固定像素偏移或负 margin 修补视觉对齐**。Material 语义色跟随系统深浅色；红色只用于错误/紧急/删除等明确语义。
- 任务主操作与任务名同处标题行；详情点标题区域展开，不额外加「详情/收起」。
- 删除是可逆动作抽屉：只有已完成任务能左滑露出按钮，滑动本身不删除。

## 发布纪律

- `keystore.properties` 与密钥材料**不进版本库**。
- 发布前同时核对：单测、Release 构建、APK 签名、包内 `versionCode/versionName`、最终资产 SHA-256。
- **真机有真实任务数据**：执行任何写操作（安装、清数据、改库）前必须先确认备份真的成功；`run-as` 的错误输出重定向到文件不算备份。
- Debug 与 Release 签名不同时**不得通过卸载**解决安装冲突。

## 技能（全局 `~/.copilot/skills/`）

来源：`new-silvermoon/awesome-android-agent-skills`，只取与本项目相关的 4 个，其余（clean architecture 模块化、Hilt/Room/Retrofit、xml→compose、rx→coroutines、convention plugin）与单模块离线应用无关，**未引入**。

这 4 个技能装在**用户级全局目录**，所有工作区都会看到；因此它们不得写入任何只属于本项目的假设。

| 技能 | 适用 |
| --- | --- |
| `compose-ui` | 写/重构 Composable：状态提升、theme、重组优化 |
| `compose-performance-audit` | 滚动卡顿、重复重组、渲染慢 |
| `kotlin-concurrency-expert` | 协程/线程安全/生命周期问题 |
| `android-viewmodel` | ⚠️ 仅在明确决定引入 ViewModel 时使用；本项目当前无该层 |

## 网络约束（部署/抓取相关）

校园网直连香港主机 22/80 被拦，SSH 走 `~/.ssh/config` 的 Clash `ProxyCommand`（127.0.0.1:7897）。下载 GitHub 资源时可显式走该代理。
