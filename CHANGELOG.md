# Changelog

## 2.0.0（2026-12-30）

- 修复旧 Java 发送方可向不同类型的通道写入错误值，导致回放消费抛错并丢失原历史的问题。发送值与运行时类型不匹配时，发送端抛出 `IllegalArgumentException`。
- Demo 首页在 720dp 及以上窗口使用双栏布局，详情页限制阅读宽度。新增[独立会话迁移演练](compatibility/session-migration/README.md)，覆盖恢复 1.4.0 调用后重新编译和启动。
- 修复旧会话永久关闭后仍有挂起发送时，同名新会话首次写入前可能读到旧缓存、通道和诊断信息的问题。详见[发布说明](docs/release-notes-2.0.0.md)。
- 新增 Java 来源入口 `FlowBusJava.eventBus(owner)`。早期 2.0 Java 调用方将 `bus.get(spec)` 改为 `bus.stream(spec)`，将 `EventSourceAndroidKt.getEventBus(owner)` 改为新入口。Kotlin 用法和 1.4.0 入口保留。
- 类型冲突显示作用域及已绑定和请求的类型。新增[快速开始](docs/quick-start-2.0.md)及从中英文文档生成的独立消费者。
- 修复 `bindTo(job)` 登记期间关闭等待回滚导致生命周期绑定丢失的问题。清理任务移交后，关闭的句柄不再通过清理闭包保留旧 store。
- 新增 `awaitAllSubscribed`，等待多个订阅同时活跃。信号支持缓冲与溢出策略，经过泛型转发时保持相同的信号视图。通道配置冲突显示已绑定值与请求值。
- **行为变化**　`removeScope(owner)` 在 owner 为独占句柄时只关闭本总线登记的原句柄，防止过期句柄误删同名新会话。需要按名称清理时传入字符串或普通命名 owner。
- 示例应用增加双会话隔离、同步回执时间线和诊断筛选。登录与后台任务迁移到独占作用域。接入指南用同一信号驱动 Kotlin、Java 与 Compose 三个订阅，支持复制示例。
- 重构示例应用的浅色与深色界面，统一系统栏与页面背景。首页支持直接发送信号，新增限时回放实验、订阅身份与错误说明，以及 Kotlin、Java、Compose 接入示例。
- 新增 `EventSource.diagnosticChannel()`，可从只读源核对当前流与诊断记录的身份。修复诊断观察器在登记通知中同步取消收集后仍触发业务就绪回调的问题。
- 新增 event、signal、replayEvent 声明与统一来源访问，支持只读视图、订阅就绪等待、历史选择和 TTL。
- Android 增加 owner.eventBus、旧全局适配与 Java 监听。Compose 新入口默认从 Compose UI 获取 owner。旧 Android 全局和 Core 全局保持隔离。
- Java 无参监听支持只读信号源。使用旧开发版 `SignalStream` 与 `Runnable` 重载的项目需重新编译。新 `observe(scope)` 要求作用域包含 `Job`，配置冲突会指出首个不匹配字段。
- 普通事件返回只读 Flow。依赖 MutableSharedFlow 强转的代码需迁移到 inspect 或订阅就绪通知。详见[迁移指南](docs/migration-2.0.md)。
- 新增 `peekStickyLatest`，同步读取最新 sticky replay 并保留完整缓存，覆盖 core 实例、共享/owned scope、默认单例、命名 channel，以及 Android 全局、owner 和 Java 入口。未知 core 通道/scope 不创建登记，默认单例未初始化时不触发初始化；Android 首次来源获取仍可能创建 `FlowEventBus`。用法与并发边界见 [core](flowbus-core/README.md#sticky-peek) / [Android](library-android/README.md#sticky-peek)。
- 收紧 Java 可见的 `EventKey` 构造器泛型约束，拒绝泛型值类型与运行时类型矛盾的源代码，保留原构造器 JVM 描述符及 getter 类型。建议使用 `eventKey` 工厂。旧字节码仍能调用原构造器，2.0.0 在发送时另行校验值的运行时类型。
- 修复 Compose 消费者非协作取消验证的失败清理顺序，在退出超时作用域前释放等待门闩；增加两个非协作分支的失败注入，保留原有十一阶段验收。

三个模块已发布到 Maven Central。公开制品、签名、兼容性和设备验收见 [2.0.0 发布说明](docs/release-notes-2.0.0.md)。

## 1.4.0（2026-11-16）

- 新增实例级、可关闭的元数据诊断观察器，覆盖发送结果、真实订阅起止与错误阶段。
- 修复自定义 logger 抛异常跳过原错误策略；保留既有取消和投递契约。
- 修复 Android 发送 warning 的 logger 异常覆盖拒绝结果或导致延迟任务未处理异常；隔离普通异常并保留真正取消和参数校验。
- 2026-11-16 完成实现、独立审查、三轮九项云端 CI、定向性能及 API21/35 验收，并正式发布三个 Maven Central 坐标。公开制品、签名、独立消费者、实际成本与回退见 [1.4.0 发布说明](docs/release-notes-1.4.0.md)。

## 1.3.1（2026-11-11）

修复 sticky 重入发布的最近值顺序、scope 创建绑定失败的残留登记，以及无效生命周期阈值的静默订阅。保持公共 API 与既有背压、取消、清理和所有权契约；增加 1.3.0 原版二进制消费者、Compose 阈值验证和定向性能对照。三个坐标已正式发布到 Maven Central，公开文件、签名、独立消费者及真机验收通过；证据与升级限制见[1.3.1 发布说明](docs/release-notes-1.3.1.md)。

## 1.3.0（2026-11-10）

新增具体订阅建立通知、独立通道实际配置与分流订阅数诊断、Android Java 入口和可选 flowbus-compose 模块。旧方法与投递/所有权语义保留，基础两个坐标不增加 Compose 依赖。三个坐标已发布到 Maven Central，公开文件、签名及独立消费者验收记录见[发布说明](docs/release-notes-1.3.0.md)。

## 1.2.0（2026-10-15）

新增 FlowBusChannelConfig、core/root/shared/owned 的 configureChannel、Android owner 配置入口。普通与 sticky 可分别覆盖容量和溢出策略；首次使用原子绑定，相同有效配置幂等，冲突明确失败，PostResult 返回实际策略。旧默认值、既有数据类 JVM 描述符、minSdk 21、Java 8 和基础依赖保持。

补充投递/就绪/资源所有权契约、不同策略的 owner 示例、1.1.0 固定原版二进制消费者及独立 JMH 对照。发布门禁仍包括 verifyMavenLocalCoreConsumer、verifyMavenLocalConsumer、POM/module metadata、license、developer、R8 和设备检查；发布状态与证据见 [1.2.0 发布说明](docs/release-notes-1.2.0.md)。

本版整理中英文文档索引、兼容性指南、模块功能导航、候选安装与发布流程，保留历史链接；同步贡献命名约定、安全维护政策和 Issue/PR 模板。两个坐标已发布到 Maven Central，正式安装示例同步至 1.2.0；公开制品、签名和独立消费者已验证。

## 1.1.0（2026-10-12）

完整范围与迁移说明见[1.1.0 发布说明](docs/release-notes-1.1.0.md)，兼容性证据见[兼容性评估](docs/compatibility.md)。基础依赖、minSdk 21 和 Java 8 字节码目标保持不变。

| 类型 | 变更 | 影响 |
| --- | --- | --- |
| Android 兼容 | 替换 API 24 才提供的 ConcurrentHashMap.compute* 调用 | 保留原子更新与旧 store 清理隔离；API 21 运行证据按最终提交的 CI 报告验收 |
| scope 可靠性 | closeSuspending 等待可取消 | 保留 1.0.7 状态语义；永久关闭请求不因取消、超时或中断丢失 |
| core API | 新增 collectSuspending / collectStickySuspending 与 channel 入口 | 单订阅串行执行 suspend callback，旧 API 保留 |
| Android API | 新增 onEventSuspending、collectEventSuspending、collectEventFrom / collectEventFromSuspending | 支持挂起回调和显式实例来源，来源生命周期由调用方管理 |
| 投递契约 | 明确普通事件、背压、sticky replay 和取消边界 | 发送完成不代表业务完成；阻塞/NonCancellable 回调不能被强制停止 |
| 消费者回归 | Java 8、Kotlin 编译器矩阵、隔离 Maven、release R8、旧 core 字节码与 Android 公开符号 | 验证范围明确记录，不等于完整 ABI 或任意工具链认证 |
| 扩展示例 | 独立 Compose、Navigation 与实际 NavHost fixtures | 不进入发布产物，不增加基础坐标依赖 |
| 发布整理 | 版本统一为 1.1.0，补齐中英文发布说明与清单，精简历史沟通记录 | 最终 main CI 通过 API 21 与完整门禁；正式 Central 制品、签名、Java 8 core 运行及 Android release R8 验证通过 |

## 1.0.7

完整发布说明见 [`docs/release-notes-1.0.7.md`](./docs/release-notes-1.0.7.md)。

| 类型 | 变更 | 影响 |
| --- | --- | --- |
| core 可靠性 | 修复 `removeScope(scopeName)` 并发介入 `FlowBusScope.close()` 时可能提前清理旧 store 的竞态 | 已开始的发送 / 取流操作能继续使用原 store，同名 scope 重开不受旧 cleanup 误伤 |
| 测试覆盖 | 补充 `removeScope()` 与 pending close 并发的回归测试 | `FlowBusScopeCloseTest` 覆盖 close、closeSuspending、tryClose、同名重开和 removeScope 竞态 |
| 文档整理 | 优化 core README 的术语速查、API 选择矩阵、sticky replay、close 对比说明 | 表格补充功能解释、适合场景和排查入口，减少重复最短用法 |
| 发布准备 | 版本、安装坐标、发布说明和发布清单统一到 `1.0.7` | 避免发布前文档和 Gradle 元数据仍指向 1.0.6 |
| 发布校验 | 发布就绪测试检查 1.0.7 文档、版本、README、`verifyMavenLocalCoreConsumer`、`verifyMavenLocalConsumer`、license 和 developer 元数据说明 | 发布前能更早发现版本漂移、文档漏改和 Maven 元数据缺口 |

## 1.0.6

完整发布说明见 [`docs/release-notes-1.0.6.md`](./docs/release-notes-1.0.6.md)。

| 类型 | 变更 | 影响 |
| --- | --- | --- |
| 仓库维护 | `flowbus-core` 改为由 FlowBus 主仓直接维护 | 发布、CI 和 API 基线都从主仓执行 |
| 诊断能力 | 新增 `inspect()`、`inspector()`、scope snapshot、事件指标和发送结果快照 | 更容易排查 event name、scope、订阅数和 sticky replay |
| 发送可观测性 | 新增 `tryPostResult(...)`、`tryPostStickyResult(...)` 和 Android 层 `tryPostEventResult(...)` | 可区分总线层 `tryEmit` 接收结果和业务处理结果 |
| scope 生命周期 | 新增 `closeSuspending()`、`tryClose(timeoutMillis)` 和关闭结果 `FlowBusCloseResult` | UI 或单线程关闭场景可避免同步阻塞 |
| sticky 一次性消费 | 新增 `consumeStickyLatest(...)`、`consumeStickyLatestEvent(...)` 和 channel 入口 | 可读取当前 sticky replay 最新值并清 replay |
| 竞态修复 | 修复 scope 关闭竞态和 sticky replay 写入 / 消费串行化风险 | 关闭中不再误报 timeout，同名 scope 可稳定重新打开 |
| 示例与测试 | 示例页面改为场景化案例，connected test 增加启动和 ready 检查 | 示例链路更贴近真实接入场景 |
| 发布校验 | 本地 Maven 校验覆盖 jar / aar、POM、Gradle module metadata、sources jar、javadoc jar、license / developer metadata、`verifyMavenLocalCoreConsumer` 和 `verifyMavenLocalConsumer` | 发布前能检查产物结构、发布元数据和真实消费者接入 |
| 构建维护 | 发布入口拆到 `gradle/release-publishing.gradle.kts`，发布前校验拆到 `gradle/release-verification.gradle.kts` | 根 `build.gradle.kts` 只保留通用配置和脚本入口，手动发布命令保持不变 |

| 兼容项 | 说明 |
| --- | --- |
| 推荐接入线 | Kotlin 1.9.25、AGP 8.6.1、Gradle 8.7、JDK 17、Android minSdk 21 |
| 发布字节码 | 保持 Java 8，方便 Android API 21+ 项目接入 |
| 旧构建线 | Kotlin 1.8 及以下、AGP 7.x 项目不承诺无痛接入，需要单独验证 |

| 验证项 | 说明 |
| --- | --- |
| 本地基础验证 | JVM 单测、Android 单元测试、API 检查、release lint、release assemble、`verifyMavenLocalArtifacts`、`verifyMavenLocalCoreConsumer`、`verifyMavenLocalConsumer` 和 Maven Central dry-run |
| 设备回归验证 | `:library-android:connectedDebugAndroidTest :app:connectedReleaseAndroidTest` 依赖真机或 CI emulator；设备未在线时先排查设备环境和 Activity 启动链路 |
