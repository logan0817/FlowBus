# FlowBus 2.0 快速开始

[English](en/quick-start-2.0.md) · [从 1.x 迁移](migration-2.0.md) · [常见问题](../TROUBLESHOOTING.md)

本文使用本地 **2.0.0**。从 Maven Central 安装 1.4.0 的项目请看[正式版快速开始](../README.md#5-分钟上手)。

## 选择依赖

在 FlowBus 仓库根目录生成隔离的本地 Maven 仓库。以下命令只写本机，路径中应使用实际的绝对路径。

```bash
./gradlew publishToMavenLocal "-Dmaven.repo.local=$PWD/build/flowbus-local"
```

在使用方的本机 Gradle 属性中设置 `flowbusRepo=/绝对路径/FlowBus/build/flowbus-local`，或在使用方每次构建时传入 `-PflowbusRepo=/绝对路径/FlowBus/build/flowbus-local`。将下面的 `exclusiveContent` 合入已有的 `settings.gradle.kts` 仓库配置，避免解析到其他位置的同版本制品。保留项目原有插件仓库。

```kotlin
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { maven { url = uri(providers.gradleProperty("flowbusRepo").get()) } }
            filter { includeGroup("io.github.logan0817") }
        }
        google()
        mavenCentral()
    }
}
```

在模块的 `build.gradle.kts` 的 `dependencies` 中按需添加。Android 两个坐标均传递依赖 Core。示例基于 Kotlin 1.9.25、协程 1.8.1、AGP 8.6.1、compileSdk 35、minSdk 21。Fragment 示例使用 AndroidX Fragment 1.8.3。Compose 工程须先启用 Compose，示例使用编译器 1.5.15。

| 用途 | Gradle Kotlin DSL |
|---|---|
| 纯 Kotlin/JVM | `implementation("io.github.logan0817:flowbus-core:2.0.0")` |
| Android 的 Kotlin、Java、Fragment | `implementation("io.github.logan0817:flowbus:2.0.0")` |
| 在组合中使用 FlowBusEffect | `implementation("io.github.logan0817:flowbus-compose:2.0.0")` |

## Kotlin/JVM

把这段代码保存为 `Main.kt` 并运行。控制台应输出 `Received Inbox`，然后程序退出。示例用回执确认回调执行，最后取消订阅。直接启动订阅就发送普通事件，可能因收集者尚未登记而漏收。

```kotlin
import com.logan.flowbus.core.FlowBus
import com.logan.flowbus.core.event
import com.logan.flowbus.core.observe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

fun main() = runBlocking {
    val title = FlowBus()[event<String>("page.title")]
    val receipt = CompletableDeferred<String>()
    val subscription = title.asSource().observe(this) { receipt.complete(it) }
    try {
        withTimeout(5_000) {
            subscription.awaitSubscribed()
            title.emit("Inbox")
            check(receipt.await() == "Inbox")
            println("Received Inbox")
        }
    } finally {
        subscription.cancelAndJoin()
    }
}
```

## Fragment

把下面的 `TitleFragment.kt` 放进已有的 AndroidX Fragment 工程，用 FragmentActivity 承载它。点击 **Send title** 后，按钮文字会变成 **Inbox**。Activity 提供来源，视图销毁后自动停止订阅。只在 `onViewCreated` 注册一次。

```kotlin
package example.titles

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.fragment.app.Fragment
import com.logan.flowbus.core.event
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe

object PageEvents {
    @JvmField val title = event<String>("page.title")
}

class TitleFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View = Button(inflater.context).apply { text = "Send title" }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val button = view as Button
        val titles = requireActivity().eventBus[PageEvents.title]
        titles.asSource().observe(viewLifecycleOwner) { button.text = it }
        button.setOnClickListener { titles.tryPublish("Inbox") }
    }
}
```

同一个 Activity 下的其他 Fragment 也能用 `requireActivity().eventBus[PageEvents.title]` 发送。改用 Fragment 自己的 `eventBus` 会切换来源。普通事件不会补发给刚返回的页面。需要重建后恢复的标题应另存为状态。

## Java

将 `TitleListener.java` 放到同一模块。它复用上面的 `@JvmField` 声明。在另一个 Fragment 的 `onViewCreated` 中调用 `TitleListener.bind(requireActivity(), getViewLifecycleOwner(), label)`，传入现有 TextView。两个页面都进入 STARTED 后点击发送。纯 Java 项目可将 `PageEvents.title` 替换为 `Events.event("page.title", String.class)`，导入 `com.logan.flowbus.core.Events`。

```java
package example.titles;

import android.widget.TextView;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.ViewModelStoreOwner;
import com.logan.flowbus.FlowBusJava;
import com.logan.flowbus.core.EventSource;
import com.logan.flowbus.core.EventSubscription;

public final class TitleListener {
    public static EventSubscription bind(ViewModelStoreOwner activity,
                                         LifecycleOwner viewOwner, TextView label) {
        EventSource<String> titles = FlowBusJava.eventBus(activity)
                .stream(PageEvents.title).asSource();
        return FlowBusJava.observe(viewOwner, titles, label::setText);
    }
}
```

## Compose

保存为 `TitleEffect.kt`。在同一 Activity 的组合中调用 `TitleEffect(eventBus) { value -> title = value }`，传入 Activity 的 `eventBus` 和更新界面的回调。与上一节联用时同时添加两个 Android 坐标，导入 `com.logan.flowbus.eventBus`。在纯 Compose 工程中也可显式传入共享的 Core 来源。Effect 默认使用组合中的生命周期，离开组合会取消订阅。

```kotlin
package example.titles

import androidx.compose.runtime.Composable
import com.logan.flowbus.compose.FlowBusEffect
import com.logan.flowbus.core.EventBus

@Composable
fun TitleEffect(bus: EventBus, render: (String) -> Unit) {
    FlowBusEffect(bus[PageEvents.title].asSource()) { render(it) }
}
```

想直接运行三个接收方的完整示例，请看[独立工程的生成和运行命令](implementation-plan-2.0.0.md#从文档接入并验证)。

## 如何选择 API

| 需求 | 推荐用法 | 必须注意 |
|---|---|---|
| 无参数刷新 | `signal("home.refresh")` | 发送用 `tryPublish()`，离线无历史 |
| 带数据的通知 | `event<String>("page.title")` | 同一来源中，每个名称固定类型和模式 |
| 重启订阅时接收历史 | `replayEvent<Int>("sync", replay = 3)` | 用 `withReplay(ReplayMode.LATEST)` 只取最新，`NONE` 跳过历史 |
| 只开放订阅 | `stream.asSource()` | 只改变量的声明类型无法隔离写入能力 |
| 只在登录期间共享 | `bus.openScope(name, closeWhen = job)` | 单独管理收集任务，重新登录时取得新句柄 |
| 等待实际登记 | `awaitSubscribed()` 或 `awaitAllSubscribed(a, b)` | 页面随时可能停止。不要在主线程阻塞等待 |

**第一次排查漏收**　先比较收发两端的 `diagnosticChannel()`，再检查 `isSubscribed` 和生命周期。即使 `tryPublish().accepted` 为真，也可能无人收集。缓冲为零且策略为 SUSPEND 时，存在订阅者的普通事件要在独立协程里调用 `emit`。需要可恢复状态或可靠任务时，使用状态容器或持久化任务。详见[投递契约](migration-2.0.md#通道和投递契约)。
