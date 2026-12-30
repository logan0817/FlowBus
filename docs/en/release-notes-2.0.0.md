# FlowBus 2.0.0 release notes

**2.0.0** was published to Maven Central on 2026-12-30. [中文](../release-notes-2.0.0.md) · [Quick start](quick-start-2.0.md) · [Migration](migration-2.0.md)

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

## Release verification

All nine jobs passed on the first attempt of [main CI #57](https://github.com/logan0817/FlowBus/actions/runs/52677891138) for [`c077c0a`](https://github.com/logan0817/FlowBus/commit/c077c0a98ad1547c11b5b73b691a28ecbe7f4ce8). The run covered 381 JVM tests, 70 Python tests, three API and lint checks per category, four Kotlin consumer versions and six historical Core binaries on Java 8. Library instrumentation passed on API 21 and 35. The API 35 release demo passed all 28 tests. The session fixture passed 1.4.0 → 2.0.0 → 1.4.0. No external application pilot was run.

We signed the original 15 files from CI. Central deployment `59eef4cd-d12c-48d0-a8a4-20e90a471f0f` reached `PUBLISHED`. All 150 files downloaded from Maven Central matched the signed bundle, and all 15 signatures verified. Three independent consumers resolved the exact artifacts below. Core ran on Java 8. Android and Compose passed release R8 and legacy identity checks. On an API 36.1 emulator, logs and on-screen results agreed for all 8 Android, 12 Compose effect and 11 policy checks.

| Maven Central | Main artifact SHA-256 |
|---|---|
| [`io.github.logan0817:flowbus-core:2.0.0`](https://repo.maven.apache.org/maven2/io/github/logan0817/flowbus-core/2.0.0/) | `d0e2bf74bb79e0fbbcf851fcdd85b60f96e0190e4dd9866d868401c9d1fe0755` |
| [`io.github.logan0817:flowbus:2.0.0`](https://repo.maven.apache.org/maven2/io/github/logan0817/flowbus/2.0.0/) | `06f1daabee6fbf739fc1b4d7982ff16aa9276b0f0c1439b11a2b74649f750cb5` |
| [`io.github.logan0817:flowbus-compose:2.0.0`](https://repo.maven.apache.org/maven2/io/github/logan0817/flowbus-compose/2.0.0/) | `c9d81533418afea48d8f8ab0ed5bf5ceeb7cc017c59a6eb376a22bd729dcf76b` |

Central ZIP SHA-256 `1e6177cd657381ea7ea23aa51d33831544be283ea9fe8d747e58c126597c0143`

On the local JVM, the legacy path used 122.41 ns of CPU per event compared with 116.02 ns in 1.4.0 (+5.50%). The release keeps the runtime type check. Reusing a bound stream took 113.99 ns per event. Throughput intervals overlapped. Measure your own Android workload before making performance assumptions. See the [implementation record](../implementation-plan-2.0.0.md) and [checklist](release-checklist.md).
