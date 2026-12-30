# FlowBus 2.0 draft release notes

**Release candidate under review. Not yet published.** The local version is `2.0.0`. [1.4.0](release-notes-1.4.0.md) remains the stable version on Maven Central. [中文](../release-notes-2.0.0.md) · [Quick start](quick-start-2.0.md) · [Migration](migration-2.0.md)

## Using the new API

Declare an event, select a bus and pass a read-only source to the receiver. For example, `val title = FlowBus.global[event<String>("page.title")]` binds a global title event. Receivers only need `title.asSource()`. The [runnable example](quick-start-2.0.md) covers publication, receipt and cancellation.

- Use `event<T>` for live values and `signal` for notifications without a payload. Use `replayEvent<T>` for late subscribers. Choose history length, expiry and which entries to replay.
- Use `bus[spec]` in Kotlin and `bus.stream(spec)` in Java. On Android, select a source with `owner.eventBus` or `FlowBusJava.eventBus(owner)`. Bind Fragment UI observation to `viewLifecycleOwner`.
- Pass an event source to `FlowBusEffect` in Compose. The default owner comes from the composition. Only the optional Compose module adds a runtime dependency on Compose UI.
- Use `diagnosticChannel()` to compare bus, store and flow identities within a process. Try session isolation, timed replay and failed sends in the demo.

### Subscription and publication timing

- In Kotlin, call `awaitSubscribed()` after `observe` to wait for registration. Use `awaitAllSubscribed(...)` when several subscriptions must be active together. A screen can still stop after the wait. Track business completion separately. The `observeWhile` adapter for custom lifecycle integrations remains experimental.
- With `BufferOverflow.SUSPEND` and a full buffer, `tryPublish` reports rejection immediately. Use `emit` in a coroutine to wait for space. Cancelling the wait does not count as a rejection. Enable diagnostics before publication completes to observe success. The subscriber count in the callback was sampled before the send.

## Before upgrading

| Existing behavior | Migration |
|---|---|
| Legacy Android global source | Use `FlowBusAndroid.legacyGlobal` during migration. Move all senders and receivers of an event together when switching to `FlowBus.global`. There is no automatic forwarding. |
| Events sharing a name | New declarations must agree on type, mode and effective settings. Keep the old API for a legacy live/sticky pair or use distinct names. |
| Legacy Java code constructing EventKey directly | Use a factory taking Class. A value incompatible with the key or bound type throws IllegalArgumentException at publication and leaves history intact. |
| Casting a live Flow to a mutable flow | Publish through the publisher. Check subscriptions through `inspect()` or readiness callbacks. The read-only view exposes no publishing capability. |
| Closing and reopening sessions | `removeScope(handle)` acts only on the registered exclusive handle of that generation. Pass a name explicitly to close the current session by name. Pending sends from an old session cannot expose its history to a new one. Cancel existing collectors separately. |
| Confirming delivery | `accepted` indicates acceptance by the underlying flow. Subscription readiness can change. Use a separate acknowledgement to confirm processing. |

Keep the old declarations and call sites available for rollback. Stop new subscriptions, close owned sessions, restore the previous sources and callers together, rebuild and restart. Exercise sign-in, sign-out and reentry. Code compiled against 2.0-only symbols cannot run by replacing the library with 1.x alone.

The [API review](../implementation-plan-2.0.0.md) and [release checklist](release-checklist.md) remain open.
