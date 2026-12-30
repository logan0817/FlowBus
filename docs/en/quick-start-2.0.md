# FlowBus 2.0 quick start

[中文](../quick-start-2.0.md) · [Migrate from 1.x](migration-2.0.md)

These examples use the local **2.0.0**. For 1.4.0 from Maven Central, follow the [stable quick start](../../README_EN.md#5-minute-quick-start).

## Choose dependencies

Run this command at the FlowBus repository root to build a local Maven repository.

```bash
./gradlew publishToMavenLocal "-Dmaven.repo.local=$PWD/build/flowbus-local"
```

In the consuming project, set `flowbusRepo=/absolute/path/to/FlowBus/build/flowbus-local` in your local Gradle properties or pass `-PflowbusRepo=/absolute/path/to/FlowBus/build/flowbus-local` on every build. Merge the exclusive repository into your existing `settings.gradle.kts`. Keep your plugin repositories. Gradle will resolve this group only from the selected directory.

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

Add the relevant lines to the module's `dependencies` block. Both Android artifacts include Core transitively. The examples use Kotlin 1.9.25, Coroutines 1.8.1, AGP 8.6.1, compileSdk 35, minSdk 21 and AndroidX Fragment 1.8.3. Enable Compose first for the Compose example. This setup uses Compose Compiler 1.5.15.

| Use case | Gradle Kotlin DSL |
|---|---|
| Kotlin/JVM | `implementation("io.github.logan0817:flowbus-core:2.0.0")` |
| Android Kotlin, Java or Fragment | `implementation("io.github.logan0817:flowbus:2.0.0")` |
| FlowBusEffect in a composition | `implementation("io.github.logan0817:flowbus-compose:2.0.0")` |

## Kotlin/JVM

Run this as `Main.kt`. It prints `Received Inbox` and exits. The sender waits for actual registration. A separate receipt confirms callback execution, then the example cancels the subscription.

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

Save this as `TitleFragment.kt` and host it in a FragmentActivity. Tap **Send title** to change the button text to **Inbox**. The Activity owns the source and the Fragment view controls collection. Register once in `onViewCreated`.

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

Other fragments in the same Activity can publish through `requireActivity().eventBus[PageEvents.title]`. Using a fragment's own bus would change the source. Live events have no offline history. Keep any title that must survive recreation in screen state.

## Java

Place `TitleListener.java` in the same module. It shares the Kotlin declaration via `@JvmField`. In another fragment's `onViewCreated` call `TitleListener.bind(requireActivity(), getViewLifecycleOwner(), label)` with a TextView. Tap the sender once both screens are STARTED. For a Java-only app, import `com.logan.flowbus.core.Events` and replace `PageEvents.title` with `Events.event("page.title", String.class)`.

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

Save this as `TitleEffect.kt`. Call `TitleEffect(eventBus) { value -> title = value }` from the Activity's composition with its bus and your state update callback. For the combined example add both Android artifacts and import `com.logan.flowbus.eventBus`. A Compose-only app can pass a shared Core source explicitly. The effect defaults to the composition's lifecycle owner and cancels collection on disposal.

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

To run all three receivers together, follow the [standalone build commands](../implementation-plan-2.0.0.md#从文档接入并验证).

## Pick the API

| Goal | Recommended call | Behavior |
|---|---|---|
| Refresh without data | `signal("home.refresh")` | Use `tryPublish()`. No history. |
| Send a value | `event<String>("page.title")` | Keep the type and mode consistent per source and name. |
| Receive history on subscription | `replayEvent<Int>("sync", replay = 3)` | Use `withReplay(ReplayMode.LATEST)` for one item or `NONE` for live only. |
| Expose a read-only source | `stream.asSource()` | A type annotation alone leaves the same writable object. |
| Share a login session | `bus.openScope(name, closeWhen = job)` | Manage collection separately and obtain a new handle on login. |
| Wait for registration | `awaitSubscribed()` or `awaitAllSubscribed(a, b)` | The screen may stop again. Keep the main thread free. |

For a missing event compare both ends' `diagnosticChannel()`, then check `isSubscribed` and the lifecycle. A live send may be accepted with zero subscribers. With zero buffer and SUSPEND, use `emit` from a separate coroutine when a live receiver is active. Use state or durable work for data that must survive. See the [migration guide](migration-2.0.md).
