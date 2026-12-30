# FlowBus 2.0.0 发布说明

**2.0.0** 已于 2026-12-30 发布到 Maven Central。[English](en/release-notes-2.0.0.md) · [从零接入](quick-start-2.0.md) · [迁移指南](migration-2.0.md)

## 新版的使用方式

声明事件，选择来源，将只读视图交给接收方。例如 `val title = FlowBus.global[event<String>("page.title")]` 声明并绑定一个全局标题事件，接收方只需要 `title.asSource()`。查看[可运行的发布、回执与取消示例](quick-start-2.0.md)。

- 普通通知使用 `event<T>`，无参数通知使用 `signal`。需要晚到的订阅者看到历史时选择 `replayEvent<T>`，可设置条数、过期时间和接收范围。
- Kotlin 使用 `bus[spec]`，Java 使用 `bus.stream(spec)`。Android 中使用 `owner.eventBus` 或 `FlowBusJava.eventBus(owner)` 选择来源。Fragment 更新界面时将观察绑定到 `viewLifecycleOwner`。
- Compose 支持把事件源交给 `FlowBusEffect`，默认跟随当前组合的生命周期所有者。仅可选的 Compose 模块新增 Compose UI 运行时依赖。
- 用 `diagnosticChannel()` 比较收发双方的总线、存储和流身份。标识仅在当前进程有效。Demo 提供会话隔离、限时回放和发送失败的可操作示例。

### 订阅和发送时机

- Kotlin 调用 `observe` 后可用 `awaitSubscribed()` 等待实际登记。需要多个接收方同时就绪时使用 `awaitAllSubscribed(...)`。页面停止后订阅仍会失效，业务完成需要单独回执。自定义生命周期适配用的 `observeWhile` 仍为实验性 API。
- 使用 `BufferOverflow.SUSPEND` 时，缓冲已满可选择 `tryPublish` 立即取得拒绝结果，或在协程内用 `emit` 等待。等待期间取消不会增加拒绝计数。若要诊断成功发送，请在发送结束前开启观察，回调中的订阅数取自发送前。

## 升级前核对

| 需要检查的调用 | 迁移方式 |
|---|---|
| Android 旧全局来源 | 过渡时选择 `FlowBusAndroid.legacyGlobal`。迁往 `FlowBus.global` 时同步切换同一事件的所有收发方。两者不会自动转发。 |
| 同名事件 | 新声明须保持类型、模式和有效配置一致。原有同名普通与 sticky 双流可以继续用旧入口，也可拆成两个名称。 |
| 旧 Java 代码直接构造 EventKey | 使用带 Class 的工厂。发送值与键或既有通道类型不匹配时，发送方收到 IllegalArgumentException，回放历史保持不变。 |
| 将普通 Flow 强转为可变流 | 改用发布端发送，使用 `inspect()` 或就绪通知确认订阅。只读视图不提供发布能力。 |
| 关闭、重进和清理 | `removeScope(handle)` 仅关闭该总线的同代独占句柄。按名称删除当前会话须显式传名称。旧发送尚未退出时，新会话查询也不会读取旧历史。自行取消已取得的收集任务。 |
| 判断送达 | `accepted` 只表示底层接受发布。就绪等待也不保证后续持续活跃。业务完成需独立回执。 |

回退前保留旧声明和调用链。停止新订阅、关闭所属会话，成组恢复旧来源和旧版调用，重新编译并重启，验证登录、退出和再次进入。使用 2.0 新符号的已编译业务不能直接换回 1.x 库。

## 正式发布验收

生产源码为 [`c077c0a`](https://github.com/logan0817/FlowBus/commit/c077c0a98ad1547c11b5b73b691a28ecbe7f4ce8)。[main CI #57](https://github.com/logan0817/FlowBus/actions/runs/52677891138) 首次运行九项通过，覆盖 381 项 JVM 测试、70 项 Python 测试、三模块 API 与 lint、四档 Kotlin 消费端和六个历史版本的 Java 8 Core 字节码。库设备测试在 API 21 和 35 各通过 3 项，API 35 的 Demo release 设备测试通过全部 28 项。独立会话工程通过 1.4.0 → 2.0.0 → 1.4.0 升级和回退演练。未在外部业务应用试点。

本次直接签名 CI 原始归档中的 15 份文件。Central 批次 `59eef4cd-d12c-48d0-a8a4-20e90a471f0f` 已达到 `PUBLISHED`。从公开仓库下载的 150 份文件与签名包逐一相符，15 份签名全部通过。三个独立消费工程实际解析的主制品摘要见下表。Core 在 Java 8 上运行通过。Android 与 Compose 通过 release R8 和旧版字节码身份检查。API 36.1 模拟器上的 Android 8 项、Compose 效果 12 项及策略 11 项均通过本轮日志与同包界面核对。

| Maven Central | 主制品 SHA-256 |
|---|---|
| [`io.github.logan0817:flowbus-core:2.0.0`](https://repo.maven.apache.org/maven2/io/github/logan0817/flowbus-core/2.0.0/) | `d0e2bf74bb79e0fbbcf851fcdd85b60f96e0190e4dd9866d868401c9d1fe0755` |
| [`io.github.logan0817:flowbus:2.0.0`](https://repo.maven.apache.org/maven2/io/github/logan0817/flowbus/2.0.0/) | `06f1daabee6fbf739fc1b4d7982ff16aa9276b0f0c1439b11a2b74649f750cb5` |
| [`io.github.logan0817:flowbus-compose:2.0.0`](https://repo.maven.apache.org/maven2/io/github/logan0817/flowbus-compose/2.0.0/) | `c9d81533418afea48d8f8ab0ed5bf5ceeb7cc017c59a6eb376a22bd729dcf76b` |

Central ZIP SHA-256 `1e6177cd657381ea7ea23aa51d33831544be283ea9fe8d747e58c126597c0143`

本机 JVM 实测兼容入口每条事件 CPU 耗时从 1.4.0 的 116.02 ns 增至 122.41 ns（+5.50%）。本版保留发送时的类型校验。高频调用建议复用绑定对象，本轮测得 113.99 ns。吞吐量误差区间重叠，Android 实际耗时需在应用中另测。详见[实施记录](implementation-plan-2.0.0.md)与[发布清单](release-checklist.md)。
