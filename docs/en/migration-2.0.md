# FlowBus 2.0 development guide

[中文](../migration-2.0.md) · [First install and examples](quick-start-2.0.md)

These APIs belong to the local **2.0.0** build. Published installation examples remain on 1.4.0.

```kotlin
import com.logan.flowbus.core.*
import com.logan.flowbus.eventBus
import com.logan.flowbus.observe
import kotlin.time.Duration.Companion.minutes

val login = event<String>("auth.login")
val refresh = signal("home.refresh")
val sync = replayEvent<Int>("sync.completed", replay = 3, ttl = 5.minutes)

// In a Fragment, the Activity supplies the bus and the view controls collection.
val stream = requireActivity().eventBus[login]
val subscription = stream.observe(viewLifecycleOwner) { render(it) }
```

Use `stream.tryPublish(value)` for immediate publication and `stream.emit(value)` for configured backpressure. Acceptance cannot prove delivery or processing. Live events have no offline history. `awaitSubscribed()` waits for the active or next real registration and returns its generation. Cancellation can follow immediately. `cancelAndJoin()` waits for actual completion.

Use `stream.observe(scope)` with a scope that has a `Job`, such as `viewModelScope`. Cancelling the parent cancels the subscription. A scope without a `Job` throws `IllegalArgumentException` before registration. Use `stream.collect { ... }` to collect in the current coroutine.

## Wait for multiple receivers

Sequential waits can finish after the first receiver has stopped. In a sending coroutine, use `awaitAllSubscribed` to wait for overlapping registrations.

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

An empty group returns immediately. Duplicate handles require only one registration. If a subscription ends before the group is ready, the wait throws its cause or a `CancellationException` for normal completion. Cancelling the wait leaves the subscriptions alone. Receivers can still stop after the wait returns. Track actual responses for business completion. Use `repeatOnLifecycle` to check again on each Android restart. Compose effects retain their `onSubscribed` callback.

## Close the intended session

**Behavior change in 2.0**　Passing an exclusive `FlowBusScope` to `bus.removeScope(handle)` closes only that exact registered handle on this bus. A stale or foreign handle has no effect. If a 1.x caller intended to clear the current session by name, use `bus.removeScope(name)` or a named `flowBusOwner(name)` explicitly.

Use `openScope(name, closeWhen = viewModelScope)` for a session owned by a ViewModel. For a session that can end earlier, see the [room example](../../app/src/main/java/com/logan/flowbusapp/SessionCaseActivity.kt). It closes the handle in the collecting job’s `finally` block. Closing the source alone does not cancel existing collectors.

Once a session closes permanently, pending sends can keep its old store alive. A new session with the same name and its shared view return `null` for `peekStickyLatest`, `peekLatest` and `inspectChannel` until the corresponding data exists in the current store. Snapshots also omit the old channels. Cancel existing collectors separately.

If registration through `bindTo(job)` overlaps a cancelled `closeSuspending()` or a timed-out `tryClose()`, a reopened handle retains that binding. Calls to bind a new Job after closing has begun are rejected.

## Compare publisher and receiver identities

Call `source.diagnosticChannel()` on both sides in the same process. This works on a read-only source. Log only the numeric `busId`, `storeId` and `flowId`. A recreated scope gets a new store ID. Removing and recreating a stream changes its flow ID. Clearing replay keeps the same flow ID.

The query may allocate IDs. It returns `null` if the selected stream does not exist, without creating a scope, binding a channel or enabling observers. A closed exclusive handle still rejects access. An existing collector may remain on an older stream. Install `observeDiagnostics` before acquiring the Flow and compare `SubscriptionStarted.channel` with `Published.channel`. Pair start and end records by `subscriptionId`. A match cannot prove readiness or delivery.

## Migrate one event at a time

- `FlowBus.global` shares the Core `DefaultFlowBus`. Android 1.x global calls still use a separate bus. Bind new calls to `FlowBusAndroid.legacyGlobal` with the original name, type and configuration for a gradual migration. Move publishers, receivers and cleanup together. No double delivery or automatic history transfer occurs between buses.
- `owner.eventBus` shares the owner's existing ViewModelStore. `bus.scope(name)` looks up the current shared store on each operation. A closed `openScope` handle stays closed. Existing Flow references stay bound to their original store.
- For frequent publication, reuse the stream from `bus[spec]` to avoid creating a view on every call. Replace closed exclusive handles explicitly.
- First use binds type, mode and policy. Split old dual streams into distinct names before migrating both. A new TTL needs a fresh channel. Expose `asSource()` to readers. Use `inspect()` for counts and a subscription handle for readiness. Casting a normal Flow to MutableSharedFlow is no longer supported.
- A type conflict throws `IllegalArgumentException`. The new API identifies the scope, event, bound type and requested type. Share a declaration across the two callers.
- For legacy Java calls, replace direct `EventKey` construction with `EventKeyKt.eventKey("count", Integer.class)` or `Events.replay("count", Integer.class)`. Live and sticky publishers throw `IllegalArgumentException` before delivery if the value conflicts with the declared type. Existing history stays intact. Untyped legacy keys must respect the bound channel type. Binding a type to an untyped channel also checks its history and any pending untyped publications. Generic arguments are erased, so use distinct names or payload classes for different element types.
- A conflicting configuration throws `IllegalStateException` identifying the event, scope and first conflicting field (`mode`, `replay`, `buffer`, `overflow` or `ttl`). The message lists the bound and requested values in order, uses nanoseconds or `none` for TTL and omits payloads.
- `withReplay(ReplayMode.LATEST)` chooses the latest valid item, ALL selects all history and NONE skips it. All modes receive subsequent live events. The monotonic TTL starts on commit and expired entries are discarded lazily. `peekLatest()` keeps history. `consumeLatest()` clears the entire history after reading the latest item.
- Java uses `Events.event(name, String.class)`, `Events.signal(name)`, `Events.replay(name, String.class)` and `FlowBus.global().stream(spec)`. Subscribe with `FlowBusJava.observe(owner, stream, listener)`.
- `FlowBusEffect(bus[sync], replay = ReplayMode.LATEST) { render(it) }` defaults to the current composition owner. Only the optional Compose module adds the Compose UI runtime dependency. Callback updates preserve the subscription. Changing the source or replay mode starts a new subscription with the selected history.

Java callers use `FlowBusJava.eventBus(activity)` for the same source as Kotlin's `activity.eventBus`. Pass the receiver's lifecycle owner to observe. See the [Java example](quick-start-2.0.md#java).

When upgrading from an earlier 2.0 snapshot, change Java calls from `bus.get(spec)` to `bus.stream(spec)` and from `EventSourceAndroidKt.getEventBus(owner)` to `FlowBusJava.eventBus(owner)`. Kotlin indexing and the extension property keep their JVM descriptors but are hidden from Java source. Published 1.4.0 had neither entry.

Java can configure a signal with `Events.signal("refresh", 1, BufferOverflow.SUSPEND)` or keep the one-argument form. Observe a read-only signal with a no-argument method reference.

```java
SignalStream refresh = FlowBus.global().stream(Events.signal("home.refresh"));
EventSubscription updates = FlowBusJava.observe(this, refresh.asSource(), this::refreshPage);
```

Recompile clients of the earlier 2.0 development overload taking `SignalStream` and `Runnable`. Published 1.4.0 did not include this overload.

A screen can stay in composition across sign-out and sign-in. Looking up `bus.scope("account")` again with the same declaration on the same bus does not move a running effect to a new flow. Have the session manager own the exclusive handle returned by `openScope`. Remove the old effect from composition on sign-out and pass a source from the new handle on sign-in. Changing the callback alone keeps the existing collection.

To roll back, restore the 1.4.0 call sites, bus mappings and dependencies together, rebuild, and restart. Process-local replay history does not survive a restart.

The [session migration fixture](../../compatibility/session-migration/README.md) builds the same business assertions with the original 1.4.0 calls, migrated 2.0 calls, and restored 1.4.0 calls in separate JVMs. It covers live notifications, progress replay, consumption, sign-out and reentry. Check persisted data, sign-in state and UI separately in your application.
