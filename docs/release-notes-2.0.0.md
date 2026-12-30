# FlowBus 2.0 发布说明草稿

**发布审核中，尚未发布。** 当前本地版本为 `2.0.0`，Maven Central 正式版仍为 [1.4.0](release-notes-1.4.0.md)。[English](en/release-notes-2.0.0.md) · [从零接入](quick-start-2.0.md) · [迁移指南](migration-2.0.md)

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

发布前仍需完成[冻结评审与待验收项](implementation-plan-2.0.0.md)及[发布清单](release-checklist.md)。
