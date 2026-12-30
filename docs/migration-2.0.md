# FlowBus 2.0 接入与迁移

[English](en/migration-2.0.md) · [首次接入与依赖配置](quick-start-2.0.md) · [实施记录](implementation-plan-2.0.0.md)

从 1.x 升级到 **2.0.0** 时，请将所有 FlowBus 模块统一到同一版本。先以一个事件为单位，列出其来源、名称、类型、普通或 Sticky 分流、发送方、收集方以及清理方。

## 从一个事件开始

```kotlin
import com.logan.flowbus.core.*
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe
import kotlin.time.Duration.Companion.minutes

object AppEvents {
    val login = event<String>("auth.login")
    val refresh = signal("home.refresh")
    val sync = replayEvent<Int>("sync.completed", replay = 3, ttl = 5.minutes)
}

// Fragment.onViewCreated 内。Activity 持有来源，Fragment 的 view 决定收集周期。
val login = requireActivity().eventBus[AppEvents.login]
val subscription = login.observe(viewLifecycleOwner) { user -> render(user) }

// 发送方在同一 Activity 的另一个 Fragment 中，响应后续登录操作。
fun onLoginSuccess(user: String) {
    requireActivity().eventBus[AppEvents.login].tryPublish(user)
}
```

`observe` 返回时，页面可能尚未进入 STARTED。需要确定先后关系的协程用 `subscription.awaitSubscribed()` 等待实际登记，返回当前或下一次订阅的代次。此后页面仍可停止。`cancel()` 请求取消，`cancelAndJoin()` 等待真正退出。不要在自己的回调中等待自身结束。

### 同时等待多个接收方

页面和后台任务各自订阅同一信号时，逐个等待可能遇到第一个页面已停止、第二个刚启动的情况。需要一起就绪时，在发送协程里使用 `awaitAllSubscribed`。

```kotlin
import com.logan.flowbus.core.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch

fun start(scope: CoroutineScope, refreshProfile: () -> Unit, refreshInbox: () -> Unit) {
    val refresh = FlowBus.global[signal("account.refresh", buffer = 1, overflow = BufferOverflow.SUSPEND)]
    val profile = refresh.asSource().observe(scope) { refreshProfile() }
    val inbox = refresh.asSource().observe(scope) { refreshInbox() }
    scope.launch {
        awaitAllSubscribed(profile, inbox)
        refresh.emit()
    }
}
```

只在需要一次性等待共同登记时使用。空组直接返回，重复的句柄不需要额外登记。任一订阅在就绪前结束会抛出其终止原因，正常结束则抛出 `CancellationException`。取消等待本身不会取消订阅。返回后接收方仍可能停止，业务完成要看实际回执。Android 页面每次启动都要检查时，在 `repeatOnLifecycle` 中等待。Compose 的 `FlowBusEffect` 仍使用 `onSubscribed` 通知。

### 清理会话

**2.0 行为变化**　`bus.removeScope(handle)` 收到独占 `FlowBusScope` 时，只关闭本总线上仍登记的同一代句柄。重复传入旧句柄或来自别的总线的句柄会直接返回。需要删除该名称当前对应的会话时，显式使用 `bus.removeScope(name)` 或普通的 `flowBusOwner(name)`。确认旧业务是否依赖按名称清理再升级。

独占句柄通常交给创建者关闭。页面内长期任务可以使用 `openScope(name, closeWhen = viewModelScope)`。允许随时退出并重新加入的场景见[独立会话示例](../app/src/main/java/com/logan/flowbusapp/SessionCaseActivity.kt)，在收集任务的 `finally` 里关闭。单独关闭来源不会自动取消已取得的 Flow。

独占会话永久关闭后，即使旧发送仍挂起，同名新会话与共享视图的 `peekStickyLatest`、`peekLatest`、`inspectChannel` 都不会读取旧缓存。新会话尚未建立对应通道或历史时，这些查询返回 `null`，诊断快照也不会把旧通道列在新会话下。业务退出时仍需取消旧收集任务。

若 `bindTo(job)` 开始登记后恰逢 `closeSuspending()` 被取消或 `tryClose()` 超时，恢复可用的句柄仍随该 Job 结束而关闭。已经进入关闭状态的句柄拒绝新绑定。

## 按来源迁移

| 旧用法 | 保持原来源的迁移方式 |
|---|---|
| `DefaultFlowBus` | `FlowBus.global` 复用 Core 实例，在第一次获取前配置 |
| Android `postEvent` / `onEvent<T>` | 继续原样调用，或将新 API 绑定到 `FlowBusAndroid.legacyGlobal`。默认事件名用 `defaultEventName<T>()` |
| `channel.postTo(owner, value)` | `owner.eventBus[spec].tryPublish(value)`，owner 须相同 |
| `scoped(name)` / `openScope` | 共享视图可用 `bus.scope(name)`，独占句柄仍由创建者关闭。两者均支持 `[spec]` |
| `configureChannel` | 用 `buffer`、`overflow` 和 `replay` 声明匹配原策略的事件。未指定的字段继承实例默认值 |
| `collectSuspending` | 在协程内 `stream.collect { ... }`，也可以用 `stream.observe(scope)` 返回订阅句柄 |
| `postSticky` / `stickyFlow` | 同名、同类型和同策略的 `replayEvent`。1.x 零回放配置继续使用原 API |

**不要把旧 Android 全局发送方单独切换到 FlowBus.global。** 两个实例继续隔离。先让新旧调用使用同一旧来源，验证双向收发，再在同一次升级内切换该事件的全部调用方。不会双发或复制历史。旧全局的日志配置仍由 `FlowBusAndroid.configure` 决定。新 Core 默认由 `DefaultFlowBus.configure` 或 `install` 决定。

在协程中使用 `stream.observe(scope)` 时，`scope` 必须包含 `Job`。例如使用 `viewModelScope`，订阅会随父任务一起取消。传入不含 `Job` 的自定义作用域会在登记前同步抛出 `IllegalArgumentException`。已经在协程内且无需独立句柄时，可直接使用 `stream.collect { ... }`。

## 对照收发两端的流身份

在同一进程内分别对发送端和接收端调用 `diagnosticChannel()`，只记录数字 ID。下面的函数也适用于只读源，Java 使用相同的方法名。

```kotlin
fun route(source: EventSource<*>): String {
    val channel = source.diagnosticChannel() ?: return "当前没有对应的流"
    return "${channel.busId}/${channel.storeId}/${channel.flowId}"
}
```

- 依次比较总线、存储和流的 ID。不同总线可能来自不同的 ViewModelStore，同一总线下同名作用域重建会改变存储 ID。移除后再创建流会改变流 ID，单纯清空历史会保留流 ID。
- 查询只查看当前实际流。尚未取流或发布、仅配置了通道、只存在另一种分流或已移除时可能返回 `null`。查询不会创建流或安装观察器，已关闭的独占句柄仍拒绝访问。
- 已经开始的收集可能仍在旧流上。需要追踪它时，先在总线上安装 `observeDiagnostics`，再开始收集。用 `SubscriptionStarted.channel` 和 `Published.channel` 对照真实身份，按 `subscriptionId` 配对开始与结束。ID 相同无法证明订阅已就绪或回调已经处理消息。

## 通道和投递契约

- 声明和获取句柄不登记通道。首次发送或取流固定类型、模式和有效配置。同一个 store 的同名新声明只允许一种模式。已有的 1.x 同名双流仍独立，全部迁移时需要拆名。旧通道无法原地增加 TTL。泛型实参受 JVM 擦除限制，用不同业务类型或名称隔离。
- 同名声明类型不同会抛出 `IllegalArgumentException`。新入口会显示来源、事件名及 `type` 的已绑定值和请求值。检查两端是否复用了相同名称，优先共用一份声明。
- 如果旧 Java 代码直接构造了 `EventKey`，检查泛型和传入的运行时类型是否一致。建议改用 `EventKeyKt.eventKey("count", Integer.class)` 或 `Events.replay("count", Integer.class)`。普通和 sticky 发送都会在投递前拒绝不匹配的值，抛出 `IllegalArgumentException`，保留已提交历史。旧键未提供类型时，按通道已绑定类型检查。首次补全类型时，既有历史或在途的无类型发送与该类型不兼容也会被拒绝。
- 同名声明配置不同会抛出 `IllegalStateException`。错误指出事件名、作用域和第一个不匹配的字段（`mode`、`replay`、`buffer`、`overflow` 或 `ttl`），并按已绑定值 → 请求值列出差异。TTL 显示纳秒或 `none`，不输出事件内容。核对双方继承的默认配置后，统一声明或更换事件名。
- `tryPublish` 只报告是否被底层拒绝。`emit` 依照实际背压策略执行。普通事件无人订阅时不保留。`DROP_LATEST` 下活跃订阅者可能看不到已进入历史的值。两种发送均不保证业务执行成功。
- 高频发送可将同一来源的 `bus[spec]` 保存为字段，避免每次构建视图。共享作用域会按操作查找当前实例，关闭后的独占句柄需要显式替换。
- 向外提供 `stream.asSource()`。普通 `flow()` 也使用只读包装，不能强转为 MutableSharedFlow。要判断某个订阅就绪用句柄，查看汇总订阅数量用 `inspect()`。原生 Flow 操作符抛错由调用方处理，托管回调继续遵循来源错误策略。
- `stream.withReplay(ReplayMode.LATEST)` 只取最后一条有效历史。`ALL` 默认取全部，`NONE` 跳过历史。之后三种模式都接收实时事件。每次生命周期重启重新应用选择。Android 可用 `stream.observe(owner, replay = ReplayMode.NONE) { ... }`。
- `peekLatest()` 保留历史，`replayCache()` 返回独立列表，值对象不深拷贝。`consumeLatest()` 取最后一条并清空全部历史。`clearReplay()` 不撤回在途投递。TTL 从成功提交时起按单调时钟计算，到期即不可回放，访问时清理，无常驻清理任务。
- 已取得的 Flow 绑定原 store。共享来源再次收集时重新取流，独占句柄关闭后拒绝新操作。取消接收方不会关闭来源。

## Java 与 Compose

Java 的 Activity 来源使用 `FlowBusJava.eventBus(activity)`，对应 Kotlin 的 `activity.eventBus`。观察时仍传入接收方的 LifecycleOwner。下面的例子使用 Core 全局来源。完整的 Activity 内通信见[Java 接入示例](quick-start-2.0.md#java)。

**早期 2.0 快照升级**　Java 源码请将 `bus.get(spec)` 改为 `bus.stream(spec)`，将 `EventSourceAndroidKt.getEventBus(owner)` 改为 `FlowBusJava.eventBus(owner)`。原 JVM 方法保留，Java 编译器不再显示 Kotlin 专用入口。1.4.0 没有这两组方法。

```java
EventSpec<String> login = Events.event("auth.login", String.class);
EventStream<String> stream = FlowBus.global().stream(login);
EventSubscription sub = FlowBusJava.observe(this, stream.asSource(), this::render);

SignalStream refresh = FlowBus.global().stream(Events.signal("home.refresh"));
EventSubscription updates = FlowBusJava.observe(this, refresh.asSource(), this::refreshPage);
```

Java 可用 `Events.signal("refresh", 1, BufferOverflow.SUSPEND)` 指定信号策略，原单参数调用继续可用。回放使用 `Events.replay(name, type)`，带有效期的重载以毫秒为单位。无参信号可用 `refresh.tryPublish()` 发送。接收方只需只读源，`refreshPage()` 不带参数。此前使用 2.0 开发版 `SignalStream` 与 `Runnable` 重载的调用方需重新编译，正式 1.4.0 不含此重载。

```kotlin
FlowBusEffect(bus[AppEvents.sync], replay = ReplayMode.LATEST) { render(it) }
```

新 Effect 默认读取组合中的 LifecycleOwner，亦可显式传入。仅更新回调不会重订。更换来源或回放模式会重新订阅，并按新模式选择历史。为提供默认 owner，可选的 `flowbus-compose` 自 2.0 起增加 Compose UI 运行时依赖。Core 和基础 Android 坐标不引入 Compose。

如果用户退出后立即登录另一个账号，页面可能一直停留在组合中。重复获取同一总线下的 `bus.scope("account")` 并传入同一声明，不会让正在运行的 Effect 自动切到新流。让会话管理方持有 `openScope` 返回的独占句柄，退出时从组合移除旧 Effect，重新登录后把新句柄的事件源传给页面。只改回调无法切换收集目标。

## 回退

同时还原事件调用方、来源映射和制品版本，重新编译应用并重启。1.4.0 没有 2.0 类型，也没有 2.0 新增的 peek 扩展。页面状态从业务数据源恢复，进程内历史不会跨重启迁移。

[会话迁移验证工程](../compatibility/session-migration/README.md)把同一套业务断言分别与 1.4.0 调用、2.0 调用、恢复后的 1.4.0 调用编译运行。覆盖普通通知、进度回放、消费、退出和同名重进。接入自己的应用时，还要验证登录状态恢复、持久化数据和真实界面。
