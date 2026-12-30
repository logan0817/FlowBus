# FlowBus compatibility

[中文](../compatibility.md) · [Documentation](README.md)

Published 2.0.0 provides Kotlin/JVM core, Android adaptation and optional Compose coordinates. Android and Compose depend transitively on the same core version. No Kotlin Multiplatform, IPC or Navigation artifact is provided.

## 2.0.0 release

[2.0.0 verification and rollback](release-notes-2.0.0.md)

Use the same version for all selected modules. Core still targets JVM 8 and Android requires API 21 or later. Only the optional Compose artifact adds Compose UI at runtime for the default LifecycleOwner. Normal flows are wrapped for read-only access. Replace MutableSharedFlow casts with inspect or subscription readiness callbacks. The legacy Android global remains separate from the Core default. See the [migration guide](migration-2.0.md) and [implementation record](../implementation-plan-2.0.0.md). The release evidence below covers earlier versions only.

## 1.4.0 formal publication acceptance

Version **1.4.0** is public on Maven Central. Fixed production main CI 43786039022 attempt 1 passed nine jobs: 327 JVM tests, three-module API/lint, Java 8, four Kotlin versions, release R8, five unchanged core bytecode baselines and 12 supported-public-symbol reports. API21/35 Android/effect/policy 8/12/11 stages include current logs, run IDs and same-package UI; API21 additionally covers Navigation seven/NavHost eight stages, and API35 sample instrumentation includes 22 tests. Public files, signatures, independent consumers and actual device coverage are recorded in the [release notes](release-notes-1.4.0.md).

Version 1.4.0 adds opt-in diagnostics observer APIs without appending fields to the existing `FlowBusConfig` primary constructor. Existing delivery, error, and cancellation contracts remain. The published 1.3.1 core compilation/runtime and three fixed public-symbol baselines are added while retaining every older baseline. Rolling back to 1.3.1 requires removing new diagnostics calls/type references and recompiling, rather than replacing runtime artifacts alone.

Implementation, measured costs and acceptance history are in the [implementation plan](../implementation-plan-1.4.0.md) and [release notes](release-notes-1.4.0.md). Subsequent source or documentation input changes require affected verification. Historical results below do not certify later local changes.

<a id="131-release-verification"></a>

## Historical 1.3.1 release verification

Published 1.3.1 retains production dependencies, minimum SDK, bytecode and build baselines. All nine final main CI checks passed: 284 JVM tests, API/lint, four Kotlin versions, Java 8, historical core bytecode, published 1.3.0 Android/Compose frozen consumers and release R8. API21/35 passed Android/effect/policy 8/12/11 stages. Public Maven files/signatures and exclusive-Central consumers passed, including Java 8 and API33 8/12/11 stages. Fixed commit/run/attempt, artifact hashes and limits are in the [1.3.1 release notes](release-notes-1.3.1.md).

Invalid lifecycle thresholds now fail synchronously. Recompile consumers for the complete fix because old inline/reified call sites can embed earlier behavior. Supported thresholds and public signatures remain compatible.

## Historical 1.3.0 release verification

The historical 1.3.0 release was verified as follows. Base minSdk 21, Java 8, Kotlin 1.9.25, Coroutines 1.8.1 and Lifecycle 2.6.2 remain. Optional Compose uses runtime 1.5.4/compiler 1.5.15 and does not enter the existing base coordinates. Published 1.2.0 is added as a fixed core bytecode / Android symbol baseline. All nine final main CI checks passed, covering Kotlin 1.8.22 / 1.9.22 / 2.0.21 / 2.1.0, Java 8, real Maven/R8 and API 21/35 devices. See the [release notes](release-notes-1.3.0.md) for public-file and consumer acceptance.

## Requirements and defaults

Android minSdk is 21. All three coordinates target Java 8 bytecode; the repository build requires JDK 17 and the Gradle wrapper. Build versions describe the library build, not the minimum version of every consumer toolchain. Gradle may raise resolved transitive versions; inspect the consumer dependency graph when diagnosing compatibility.

## Historical 1.1.0 matrix

Base settings remain Kotlin 1.9.25, Coroutines 1.8.1, Lifecycle 2.6.2, AGP 8.6.1, Gradle 8.7, build JDK 17, Java 8 bytecode, and minSdk 21 / compileSdk 35 / targetSdk 35. Library build settings do not establish minimum requirements for every consumer.

The table below records historical 1.1.0 checks. It does not certify arbitrary version combinations or the current 2.0.0 release. Historical evidence for 1.2.0 is listed separately below.

| Tested combination | Evidence and limits |
| --- | --- |
| Consumer Kotlin 1.8.22 / 1.9.22 / 1.9.25 / 2.0.21 / 2.1.0, AGP 8.6.1 / Gradle 8.7 | Core/Android compilation, actual JDK 8 core execution, and Android release R8 passed; resolved stdlib is at least 1.9.25, without lowering published dependency versions |
| Kotlin 1.8.22 + compileSdk 33, AGP 8.6.1 | Android compilation, AAR metadata, and R8 passed; highest minCompileSdk in the complete graph is 33 |
| AGP 7.2.2 / Gradle 7.4.2 / Kotlin 1.8.22 / JDK 17 experiment | Compilation/R8 succeeded, but lint has Kotlin metadata parsing diagnostics; full old toolchain is not certified |
| Published 1.0.7 core binary consumer | Unchanged Kotlin/Java bytecode passed actual JDK 8 execution with original and candidate; 631 JVM descriptors across 46 stable classes retained |
| Published 1.0.7 Android AAR symbols | All 88 public-snapshot members retained; raw comparison records one non-PublishedApi Kotlin internal removal, documented in the Android consumer |
| API 24 device | Library instrumentation: 3 tests; sample release instrumentation: 17 tests; ordinary Maven consumer: 4 stages passed |
| Compose 1.5.4 / Lifecycle 2.6.2 | Compilation/R8, ten API 24 interaction stages, nine effect stages, and eight error/cancellation stages passed |
| Compose 1.7.8 / Lifecycle 2.8.3 | Equivalent independent checks passed; newer consumer resolution does not change base coordinates |
| Navigation 2.4.1 / Compose 1.5.4 and 2.8.3 / 1.7.8 | Both API 24 combinations passed seven custom-Navigator stages and eight actual NavHost stages; newer NavHost covers default animation owner thresholds, both cover Activity configuration recreation |

Binary checks are not full ABI certification. Android symbol checks do not establish old-consumer bytecode execution on devices. NavHost recreation uses a retained ViewModel in the same process and proves neither process-death recovery nor sticky persistence.

<a id="120-candidate-checks"></a>

## 1.2.0 checks

1.2.0 retains base dependencies, Java 8 bytecode, minSdk 21, and existing public constructor/copy/component descriptors. New channel configuration is additive; code using the new APIs must remove those calls before rolling back to 1.1.0.

| Area | Recorded verification evidence |
| --- | --- |
| Core binary consumers | Unchanged 1.0.7 and 1.1.0 Kotlin/Java bytecode runs on Java 8; 631/681 JVM descriptors retained |
| Android binary consumers | Fixed original AAR symbol checks and original 1.1.0 suspend/instance consumer classes run with candidate runtime; minified API 21 execution |
| Consumer toolchains | Kotlin 1.8.22/1.9.22/2.0.21/2.1.0 with AGP 8.6.1/Gradle 8.7; compileSdk 33; release R8 |
| Devices | API 21 library and minified Maven consumer; API 35 library/sample instrumentation |
| Optional integrations | Default Compose/Navigation and newer Navigation 2.8.3 with Compose 1.7.8/NavHost consumer builds |

Tested commits and CI runs are recorded in the [1.2.0 notes](release-notes-1.2.0.md). Local documentation changes after those commits do not inherit their CI pass. Repeat relevant checks and verify current-head CI before merging or publishing.

## Limits and reproduction

Binary descriptors and selected consumer runs are not complete ABI certification. Android static symbols do not prove every legacy path executes on devices. NavHost recreation uses a retained ViewModel in one process and establishes neither process-death recovery nor sticky persistence. Old complete toolchains and AGP 9.x remain uncertified.

- [Release checklist](release-checklist.md): API, lint, R8, metadata, API 21/API 35, publication task graph.
- [Core binary consumer](../../compatibility/core-binary-consumer/README_EN.md): pinned original compilation and runtime replacement.
- [Android consumer](../../compatibility/android-consumer/README_EN.md): test signing, staged device verification, original AAR symbols.
- [Compose](../../compatibility/compose-consumer/README_EN.md), [Navigation](../../compatibility/navigation-consumer/README_EN.md), [NavHost](../../compatibility/navhost-consumer/README_EN.md): independent consumers and commands.
- [Historical JVM performance](../../benchmarks/jvm/results/current/analysis.md) (Chinese): measured overhead and limits for the earlier report, without certifying 1.4.0, Android ART, or cross-framework rankings.
