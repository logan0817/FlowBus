[中文](README.md) · [Documentation](docs/en/README.md)

# FlowBus

**2.0.0 on Maven Central** · [Quick start](docs/en/quick-start-2.0.md) · [Migrate from 1.x](docs/en/migration-2.0.md) · [Release notes](docs/en/release-notes-2.0.0.md)

Use `event` for notifications, `signal` for events without data and `replayEvent` for history with optional expiry. Read sticky values without consuming them in [Core](flowbus-core/README_EN.md#sticky-peek) or [Android](library-android/README_EN.md#sticky-peek).

FlowBus is a Flow-first event framework built on Kotlin Coroutines / Flow. It is designed for event broadcast, named channels, scoped events, and sticky latest-value replay in Android and Kotlin projects.

It solves the “one place sends a notification, multiple places may react” problem. It is not a state-management framework, a replacement for direct function calls, a request-response mechanism, or a reliable queue.

## Features

| Capability | Entry point | Good for |
| --- | --- | --- |
| Global event broadcast | `postEvent(...)` / `onEvent<T> { ... }` | login success, background sync completion, multi-screen refresh |
| Owner-scoped events | `postEventTo(owner, ...)` / `owner.postScopedEvent(...)` | Fragment notifying Activity, communication inside a NavBackStackEntry |
| Named channels | `eventChannel<T>("name")` | different `String` events for Toast, SnackBar, and navigation commands |
| Flow-first subscription | `eventFlow<T>()` / `collectEvent(flow)` | getting a `Flow` first, then using `map`, `filter`, `debounce`, or `combine` |
| Sticky latest value | `postStickyEvent(...)` / `onEvent<T>(isSticky = true)` | replaying the latest initialization result after page recreation |
| Send diagnostics | `tryPostEventResult(...)` | inspecting subscriber count, overflow policy, and whether `tryEmit` was rejected |
| Core multi-instance and scope control | `flowbus-core` / `DefaultFlowBus.openScope(...)` | non-Android usage, Repository / Worker / Session isolation |

## Install

Android projects should usually start with `flowbus`:

[![Maven Central](https://img.shields.io/maven-central/v/io.github.logan0817/flowbus.svg?label=Latest%20Release)](https://central.sonatype.com/artifact/io.github.logan0817/flowbus)

```gradle
implementation("io.github.logan0817:flowbus:2.0.0")
```

Pure Kotlin / Coroutines / non-Android projects should use `flowbus-core`:

[![Maven Central](https://img.shields.io/maven-central/v/io.github.logan0817/flowbus-core.svg?label=Latest%20Release)](https://central.sonatype.com/artifact/io.github.logan0817/flowbus-core)

```gradle
implementation("io.github.logan0817:flowbus-core:2.0.0")
```

Module choice:

1. Android screen, ViewModel, Fragment, and Activity communication: start from [`library-android/README_EN.md`](./library-android/README_EN.md).
2. Non-Android usage, multiple bus instances, and explicit scope lifecycle: read [`flowbus-core/README_EN.md`](./flowbus-core/README_EN.md).

## 5-minute quick start

### 1. Define an event

```kotlin
data class RefreshHomeEvent(val source: String)
```

### 2. Register the receiver first

```kotlin
viewLifecycleOwner.onEvent<RefreshHomeEvent> { event ->
    viewModel.refreshFrom(event.source)
}
```

### 3. Send after the receiver becomes active and starts collecting

```kotlin
postEvent(RefreshHomeEvent(source = "login"))
```

Registering `onEvent(...)` does not mean the underlying subscription is immediately ready: lifecycle state and coroutine scheduling matter. Normal events have no replay and are not retained before collection or while the receiver is inactive. Use sticky explicitly for a latest result needed by late subscribers, and `StateFlow` for recoverable UI state.

That is the shortest Android path. First remember this: send with `postEvent(...)`, receive in UI with `onEvent<T> { ... }`.

## Common scenarios

### Scenario 1: global refresh notification

Use this after login, config updates, or background sync completion when multiple screens should react.

```kotlin
data class SyncFinishedEvent(val successCount: Int)

viewLifecycleOwner.onEvent<SyncFinishedEvent> { event ->
    showResult(event.successCount)
}

postEvent(SyncFinishedEvent(successCount = 3))
```

### Scenario 2: Fragment notifies Activity

Use this for toolbar refresh, navigation requests, or communication inside the current Activity.

```kotlin
data object ReloadToolbarEvent

viewLifecycleOwner.onEvent<ReloadToolbarEvent>(from = requireActivity()) {
    renderToolbar()
}

requireActivity().postScopedEvent(ReloadToolbarEvent)
```

Here `requireActivity()` means the owner scope that stores the event bus, not the receiver.

### Scenario 3: multiple named channels for the same type

Use this when several events are all `String`, but their business meanings are different.

```kotlin
val toastChannel = eventChannel<String>("ui.toast")

viewLifecycleOwner.onEvent(toastChannel) { message ->
    showToast(message)
}

toastChannel.post("Saved")
```

### Scenario 4: non-Android or lower-level scope control

Use this for Repository / Worker / Session isolation, or when you need multiple `FlowBus` instances.

```kotlin
val syncScope = DefaultFlowBus.openScope("sync-task", closeWhen = scope)

scope.launch(start = CoroutineStart.UNDISPATCHED) {
    syncScope.flow<SyncProgress>().collect { progress ->
        render(progress)
    }
}

syncScope.post(SyncProgress(percent = 10))
```

This example directly collects the normal Flow with `CoroutineStart.UNDISPATCHED` before sending. Suspending upstream work, `flowOn`, or lifecycle gates still require separate subscription-readiness checks.

## API selection cheat sheet

| Scenario | Recommended entry | Suspends | sticky replay | Result boundary |
| --- | --- | --- | --- | --- |
| Global lightweight broadcast | `postEvent(...)` | No | No | best-effort; may fail in edge cases |
| Only need to know whether `tryEmit` was rejected | `tryPostEvent(...)` | No | No | returns `Boolean`; not business handling success |
| Need a diagnostic send result | `tryPostEventResult(...)` | No | normal / sticky | returns subscriber count, sticky replay count, overflow policy, and outcome |
| Suspending send under configured policy | `emitEvent(...)` | Yes | normal / sticky | backpressure with `SUSPEND` and active subscribers; still follows the configured overflow policy |
| Send to an owner scope | `postEventTo(owner, ...)` / `owner.postScopedEvent(...)` | No | No | enters only the bus bound to that owner |
| Named channel | `eventChannel<T>("name")` + `channel.post(...)` | No | normal / sticky | good for long-lived business channels |
| Shortest one-line subscription | `onEvent(...)` | No | controlled by `isSticky` | automatically bound to `LifecycleOwner` |
| Get `Flow` first and compose it yourself | `eventFlow<T>()` / `owner.scopedEventFlow<T>()` | No | controlled by `isSticky` | good for `map`, `filter`, and `debounce` |
| Lifecycle-safe collection of any `Flow` | `collectEvent(flow) { ... }` | No | depends on the input `Flow` | not limited to FlowBus |
| Non-Android / multi-instance / scope lifecycle | `flowbus-core` | depends on API | normal / sticky | caller manages `FlowBus`, scopes, and coroutine lifecycle |

`onEvent(...)` and `collectEvent(eventFlow(...))` are not two different systems. The first is the shortest UI-facing API. The second gets a `Flow` first and collects it with lifecycle safety. They listen to the same event stream.

```kotlin
viewLifecycleOwner.onEvent<RefreshHomeEvent> { event ->
    render(event)
}

viewLifecycleOwner.collectEvent(eventFlow<RefreshHomeEvent>()) { event ->
    render(event)
}
```

## Boundaries

1. Use `StateFlow` for long-lived page-local state. Do not use FlowBus as a state container.
2. Use direct method calls, use cases, or suspend functions for explicit one-to-one calls.
3. `tryPost*Result.accepted = true` only means the underlying `tryEmit` call was not rejected. It does not mean subscribers already handled the event.
4. `emit*` still follows the configured overflow policy. `SUSPEND` can apply backpressure when active subscribers exist. Normal events without subscribers are not retained, and emission completion does not mean business completion. Use business state, a database, or persistent tasks for operations that must recover or complete reliably.
5. Sticky replay is managed separately from live broadcast. With `DROP_LATEST`, a value dropped from the live buffer can still become replay for late subscribers. Sticky is not a replacement for long-lived state management.
6. `consumeStickyLatestEvent(...)` only reads and clears the current sticky replay. It does not prevent another thread from writing a new sticky value later.
7. Do not put phone numbers, tokens, order IDs, user IDs, or similar sensitive values into `eventName` or `scopeName` logs.


<a id="120-candidate"></a>

<a id="version-130"></a>

<a id="version-131"></a>

## Version 2.0.0

**2.0.0** was published to Maven Central on 2026-12-30. Bind an event to its source, wait for subscriptions and choose which values to replay. Migrate senders and receivers together when switching from the legacy Android global to `FlowBus.global`.

- Android: `io.github.logan0817:flowbus:2.0.0`; JVM: `io.github.logan0817:flowbus-core:2.0.0`.
- Compose consumers optionally add `implementation("io.github.logan0817:flowbus-compose:2.0.0")`; the two base coordinates do not pull in Compose.
- [2.0.0 verification and rollback](docs/en/release-notes-2.0.0.md) · [1.4.0 usage, verified artifacts, costs and rollback](docs/en/release-notes-1.4.0.md); [historical 1.3.1 fixes](docs/en/release-notes-1.3.1.md); [1.3.0 features](docs/en/release-notes-1.3.0.md); [historical 1.2.0 notes](docs/en/release-notes-1.2.0.md).

Diagnostics are disabled by default. Install the observer before obtaining a Flow for full subscription tracking; enable it temporarily because it has measured costs. See [usage](flowbus-core/README_EN.md#event-diagnostics-140) and the [implementation and acceptance record](docs/implementation-plan-1.4.0.md).

## Compatibility and release status

Android supports API 21+. Published bytecode targets Java 8. The library is built with Kotlin 1.9.25, Coroutines 1.8.1, Lifecycle 2.6.2, AGP 8.6.1, Gradle 8.7, JDK 17, and compileSdk/targetSdk 35. Consumer toolchain requirements and tested combinations are described in the [compatibility guide](docs/en/compatibility.md).

Use `mavenCentral()` in your dependency repositories. The Android coordinate includes core transitively. Compose uses the optional published [flowbus-compose module](library-compose/README_EN.md). Navigation and NavHost have no separate published coordinates; independent [Compose](compatibility/compose-consumer/README_EN.md), [Navigation](compatibility/navigation-consumer/README_EN.md), and [NavHost](compatibility/navhost-consumer/README_EN.md) consumers demonstrate integration.

## Documentation map

| Goal | Guide |
| --- | --- |
| Android lifecycle, owners, and configuration | [Android guide](library-android/README_EN.md) |
| JVM, explicit instances, scope ownership, and diagnostics | [Core guide](flowbus-core/README_EN.md) |
| Suspend callbacks | [Android](library-android/README_EN.md#suspend-callbacks) / [core](flowbus-core/README_EN.md#suspend-collection) |
| Troubleshoot delivery, sticky, or builds | [Troubleshooting](TROUBLESHOOTING.md) (Chinese) |
| Browse releases and maintained documentation | [Documentation index](docs/en/README.md) / [changelog](CHANGELOG.md) |
| Contribute, report a bug, or report a vulnerability | [Contributing](docs/en/contributing.md) / [support](docs/en/support.md) / [security](docs/en/security.md) |

## Repository layout

`flowbus-core` is maintained directly in the FlowBus main repository, sharing build, CI, and publication with the Android adapter.

| Directory | Purpose |
| --- | --- |
| `flowbus-core` | Kotlin/JVM core, published as `io.github.logan0817:flowbus-core` |
| `library-android` | Android adapter, published as `io.github.logan0817:flowbus` |
| `library-compose` | Optional Compose adapter, published as `io.github.logan0817:flowbus-compose` |
| `app` | Sample app and release instrumentation |
| `compatibility` | Independent consumer fixtures and device verification drivers |
| `benchmarks/jvm` | JVM benchmarks and measured results |
| `docs` | Compatibility, release procedure, release notes, and design history |
| `gradle` | Publication and artifact-verification scripts |

Contributors can start with `./gradlew :flowbus-core:test :library-android:testDebugUnitTest :library-android:lintRelease`. See [contributing](docs/en/contributing.md) and the [release checklist](docs/en/release-checklist.md) for environment setup and the complete gates.

## Sample app

Run the [app module](./app) in Android Studio to try the 2.0 examples. Tap **Send** on the home screen. The count updates when the receiver runs. At a window width of 720dp or more, the [two-pane home screen](docs/demo/wide-en.png) puts the signal and tools on the left and examples on the right. Each pane scrolls independently.

<img src="docs/demo/home-en.png" alt="Sample app showing the live signal and examples" width="300" />

- Compare the profile and inbox callbacks in **Global events**, then try refreshing the host and fragment separately in **Page scope**.
- Send to both rooms in **Independent sessions**. Leave room A and reopen it. Only A resets.
- In **Replay & expiry**, save the toolbar state and send a timed event. Recreate the page within ten seconds. Watch the timed entry expire independently of the saved state.
- **Background work** waits for the command and result subscriptions. It completes when both components respond. **Event inspector** lets you reproduce and filter delivery issues.
- Send one signal in the integration guide, compare three live counters and copy the Kotlin, Java or Compose snippet. See the [migration guide](docs/en/migration-2.0.md) for dependencies and lifecycle details.

Use fictional data for the local sign-in simulation. The password stays out of event payloads.

The sample explicitly includes Compose UI and `library-compose` to run the guide. Core and Android library consumers can still omit Compose.

## License

[MIT](LICENSE). The core module retains its [copyright notice](flowbus-core/LICENSE). See the [code of conduct](docs/en/code-of-conduct.md) for project participation.
