# FlowBus JVM 性能基准

独立 Gradle 工程，不属于根项目 settings，不进入生产依赖或 Maven 发布产物。当前对照为固定 SHA-256 的 Maven Central **1.4.0**、隔离仓库中的当前源码候选（目标 **2.0.0**）和原生 SharedFlow。Kotlin 1.9.25、Coroutines 1.8.1、JMH 1.37、JDK 17 固定，fork heap 为 -Xms512m -Xmx512m；JMH 采用 [GPLv2 with Classpath Exception](https://github.com/openjdk/jmh/blob/1.37/LICENSE)，仅为开发测量工具，FlowBus 发布许可证仍为 MIT。`results/current/` 目前仍保存 **1.2.0 对照 1.1.0 的历史完整报告**，不代表本开发版的性能结果。

## 运行

先按项目已有 JDK/SDK/Gradle 环境发布候选，不安装新工具、不清理共享缓存：

```bash
./gradlew publishToMavenLocal "-Dmaven.repo.local=$PWD/build/candidate-maven"
# 三组均先自检；smoke 为 1 fork、1 次 100ms 预热、1 次 100ms 测量。
./gradlew -p benchmarks/jvm selfCheck jmh -Pbenchmark.target=baseline -Pbenchmark.smoke
./gradlew -p benchmarks/jvm selfCheck jmh -Pbenchmark.target=candidate -Pbenchmark.smoke
./gradlew -p benchmarks/jvm selfCheck jmh -Pbenchmark.target=shared -Pbenchmark.smoke
# 2.0 新入口，比较同一候选的旧 post、旧 tryPostResult、复用对象、重复获取、Replay 和 TTL。
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=candidate -Pbenchmark.smoke '-Pbenchmark.filter=.*EventStreamBenchmark.*' -Pbenchmark.report=stream-smoke
# 正式测量：3 forks，每 fork 5 x 1s 预热 + 5 x 1s 测量，GC profiler。
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=baseline
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=candidate
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=shared
python3 benchmarks/jvm/summarize.py
```

同一工作区的 Gradle 调用串行，不能同时运行多个正式基准或构建。CI 在独立 `consumers` job 内依次运行三组默认 smoke，再用候选分别运行 SubscriptionBenchmark、EmitPathBenchmark、DiagnosticsBenchmark 和 EventStreamBenchmark；候选从本次 `prepare` artifact 下载并校验，不重新发布。其余编译器/设备使用独立工作区并行。基准报告位于该 job 的 `flowbus-verification-consumers-<workflow SHA>-<attempt>`，候选一致性和收集方式见[发布清单](../../docs/release-checklist.md#ci-任务关系与候选边界)。使用 Android Studio 时，与 IDE 复用相同的 Gradle JDK、Android SDK 和 Gradle user home。baseline 单独运行正式 1.4.0 JAR，SHA-256 固定为 `503fa89c605755dd15adc8f530211ef62c1ca508708a80614c14a6a33e531bb0`；candidate 使用 `build/candidate-maven/io/github/logan0817/flowbus-core/<VERSION_NAME>/flowbus-core-<VERSION_NAME>.jar`（版本读取根 gradle.properties），shared 依赖相同但收发直接使用 MutableSharedFlow。不允许用当前源码重建正式基线。

默认筛选：shared 仅 `BusBenchmark`，baseline 为 `BusBenchmark|BusLifecycleBenchmark`，candidate 为这两类加 `CandidateConfigBenchmark`。默认任务保留原完整报告范围，不自动混入单独选择的 `SubscriptionBenchmark` 或 `DiagnosticsBenchmark`。新参数均为可选：`benchmark.filter` 替换类名正则，`benchmark.scenarios` 以逗号选择该类支持的 scenario，`benchmark.report` 选择 `build/reports/<名称>.json`，避免定向报告覆盖完整数据。仅包含所选类真实参数的组合才有效。

```bash
# 默认路径与注册的定向正式对照；不带 smoke，仍使用 3 forks 的正式参数。
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=baseline '-Pbenchmark.filter=.*BusBenchmark.*' -Pbenchmark.scenarios=noSubscribers,stickySend -Pbenchmark.report=baseline-stable-1.4.0
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=candidate '-Pbenchmark.filter=.*BusBenchmark.*' -Pbenchmark.scenarios=noSubscribers,stickySend -Pbenchmark.report=candidate-stable-2.0.0
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=baseline '-Pbenchmark.filter=.*BusLifecycleBenchmark.*' -Pbenchmark.scenarios=registration -Pbenchmark.report=baseline-registration-1.4.0
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=candidate '-Pbenchmark.filter=.*BusLifecycleBenchmark.*' -Pbenchmark.scenarios=registration -Pbenchmark.report=candidate-registration-2.0.0
# 新 hook 仅在候选中与同工作量的普通订阅比较，不能在旧版 runtime 上运行。
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=candidate '-Pbenchmark.filter=.*SubscriptionBenchmark.*' -Pbenchmark.scenarios=plain,hook -Pbenchmark.report=candidate-subscription-2.0.0
```

2026-10-30 使用当时的 **1.3.0-SNAPSHOT** 完成五组以及稳定发送/首次注册的两组反向复测，共九组定向正式测量，见 [开发版定向报告](results/1.3.0/report.md)。这些历史测量不验证当前 `1.3.0` 制品；上方命令按当前版本生成新结果。工作站负载未受控，注册吞吐的快慢关系在复测中反转，不能据此宣称提速或完全无回退。不要将多个定向结果拼成完整三组基准。

JMH 成功后生成同名 `.identity.json`，绑定报告摘要、实际 JAR、源码与基准构建脚本。`summarize.py` 在写入结果前验证三份完整报告及身份；缺少标记、输入变化或摘要不符均拒绝。旧无标记报告保留为历史，不能手工补标记后改称当前测量。

本机负载影响正式对照时，可在 PR 正文加入 `<!-- flowbus-formal-performance -->`，由下一次 PR CI 的现有 `consumers` job 在同一 runner 串行测量 baseline/candidate 的 noSubscribers、stickySend、active1，保留原 smoke、3 forks 和 5×1s 参数。输出为 `baseline-formal`、`candidate-formal` 的 JSON/identity，以及 `formal-environment.txt`，进入该 job 的现有报告 artifact。此入口增加约 6 分钟测量，未启用的 PR 和 main 不执行；不改必需检查、设置共享 CI 性能硬阈值或生成完整三组报告。发起远端运行仍须有本次会话的 CI 授权。

## 普通事件 emit 专项

```bash
for target in baseline candidate; do
  ./gradlew -p benchmarks/jvm selfCheck jmh "-Pbenchmark.target=$target" \
    '-Pbenchmark.filter=.*EmitPathBenchmark.*' "-Pbenchmark.report=$target-emit-path"
done
```

默认四个场景使用 1.4.0 也支持的普通事件入口。候选另外支持显式选择 `bound`，测量复用 2.0 绑定对象的挂起发送。CI 的候选冒烟检查包含此项。报告与默认完整矩阵分开保存。

比较三条发送路径时，先在同一机器按下列顺序运行，再反向复测。将同一轮测量的清单与 JAR 摘要一起保存。

```bash
for run in baseline-steady candidate-steady candidate-bound; do
  ./gradlew -p benchmarks/jvm jmh "-Pbenchmark.target=${run%-*}" \
    '-Pbenchmark.filter=.*EmitPathBenchmark.*' "-Pbenchmark.scenarios=${run#*-}" \
    "-Pbenchmark.report=$run-forward"
done
for run in candidate-bound candidate-steady baseline-steady; do
  ./gradlew -p benchmarks/jvm jmh "-Pbenchmark.target=${run%-*}" \
    '-Pbenchmark.filter=.*EmitPathBenchmark.*' "-Pbenchmark.scenarios=${run#*-}" \
    "-Pbenchmark.report=$run-reverse"
done
python3 -B benchmarks/jvm/emit_report.py
```

脚本从 `benchmarks/jvm/build/reports` 读取六份报告及身份文件，默认核对 `build/candidate-maven`。使用独立仓库时将同一路径传给 Gradle 的 `-Pbenchmark.repository` 和脚本的 `--repository`。另存报告后可用 `--reports` 指向包含 JSON 与身份文件的目录。各组应在同一台机器按上面的顺序执行，并另存运行时负载。脚本检查制品、源码、JVM、样本数量和收发一致性，不能从报告推断调度条件或运行先后。

`workerCpuNanos` 是每轮 JMH 工作线程消耗的 CPU 纳秒数。计时依赖 JDK 的线程 CPU 计时支持。每个独立 JVM 内用五次测量的 CPU 时间总和除以相同轮次的发送总数，输出三个 JVM 的中位数及最小、最大值。分配列是各 JVM 的迭代中位数再取中位数，按每批 128 条折算。仅在 `steady` 与 `bound` 这两个同线程场景比较每条 CPU 时间。该读数包含协程、收集和顺序检查开销，不含其他线程的 CPU 成本，也不能代表 Android 端到端延迟。不要用同一 JVM 内多个调用方共享类加载器的结果推算版本差值。

| 场景 | 一次操作 | 验证 |
|---|---|---|
| steady | 复用同线程订阅，调用 `bus.emit(key, value)` 128 次 | 逐条检查顺序和每批总数 |
| bound | 仅候选，绑定在计时前完成。复用同线程订阅，调用 `stream.emit(value)` 128 次 | 与 steady 共用 ActiveStreamProbe 和 SUSPEND 策略 |
| subscribe | 在已创建的通道上登记、取消并等待退出一次 | 就绪回调一次，无消息 |
| inlineBatch | 同线程登记、发送和收集 128 条，等待结束 | 顺序、总数与校验和 |
| active1 | 与 inlineBatch 相同，收集在 Dispatchers.Default 恢复 | 复用 BusBenchmark 的完整收发负载 |

分配量按每次操作读取 gc.alloc.rate.norm。除 subscribe 外，发送场景均可除以 128，所得均值仍包含协程和接收成本。跨线程结果受调度影响，不能将两项吞吐直接相减当作调度开销。检查每次迭代的 sent 与 received 相同且为 128 的正整数倍。subscribe 仅登记与取消，收发均为零。

## 场景与读数

| 场景 | 配置 / 工作量 | 每次 invocation 的发送 / 实际接收 |
| --- | --- | --- |
| legacyResult / bound | EventStreamBenchmark 复用同一声明，分别经 tryPostResult / tryPublish 发布，读取 accepted | 128 / 0，按批核对接受数量 |
| activeLegacy / activeBound | 上述两个入口共用同样的普通流配置，预先登记一个 Unconfined 收集者 | 128 / 128，每批逐项核对顺序和总数，不含订阅创建和取消 |
| noSubscribers | 默认 DROP_OLDEST、normal 容量 64，连续发送 128 个 ID | 128 / 0；是调用开销，不是投递吞吐 |
| active1 / active8 | normal 64、SUSPEND，1 或 8 个订阅者，128 个 ID | 128 / 128 或 1024 |
| slowSuspend | 同配置，首个回调暂停；填满 64 个位置并断言下一次 emit 被背压 | 128 / 128 |
| slowDrop | normal 64、DROP_OLDEST，首个在途事件 -1 被暂停后发送 128 个 ID | 129 / 65；核对 -1 与最后 64 个 ID |
| stickySend | replay 1、extra 0、DROP_OLDEST，无活跃订阅者 | 128 / 0；仅发布调用 |
| stickyReplay | 同配置，发布后新订阅取最近 ID | 1 / 1 |
| producers | normal 64、SUSPEND，4 个 Default 生产者各发送 32 个不同 ID | 128 / 128；核对完整 ID 集合 |
| registration | 新 bus + 首次 normal Flow 注册 | 独立测量，不计发送 |
| configuredRegistration | 仅候选：新 bus + 通道覆盖配置 + 首次 Flow | 独立测量；1.2.0 已有配置 API，但当前矩阵未设该项对照 |
| scope | 同名 scope 创建、sticky 写入/消费、关闭、inspector 断言无登记 | 1 / 1；SharedFlow 无此所有权功能，不作对照 |
| plain / hook | 仅候选 SubscriptionBenchmark：预建同一零缓冲 SUSPEND 通道，每次订阅、通知同步、独立生产者发送、校验与取消 | 1 / 1；比较有无实际订阅通知的整次操作成本 |

JMH Throughput 的 ops/ms 是**整批 invocation/ms**，SampleTime 的 ms/op 是整批耗时，不能直接写成单事件延迟。sent/received 辅助计数提供发送/实际收集量；收到的 ID 和计数另有强断言。GC 的 B/op 同样按整批或整个 scope/注册操作计量。

BusBenchmark 的 active/slow/producers 使用同一 Default dispatcher、容量、overflow 和校验工作量，直接收集在 UNDISPATCHED 的首次挂起前建立订阅，不依赖固定 delay。批次包含 runBlocking、订阅创建/取消与 ID 校验，因此反映端到端批次开销；noSubscribers/stickySend 使用预建通道测稳定发送。SUSPEND 和 DROP_OLDEST 分别测量，不把丢弃的高发送速率解释为高投递速率。无活跃 sticky 订阅者的发布/replay 与原生 SharedFlow 具有本基准所需的等价语义；不比较两者不同的 consume/clear/live DROP_LATEST 语义。

SubscriptionBenchmark 两组都使用相同 Deferred/发送/取消工作量。plain 仅限直接未组合的 Flow，以 UNDISPATCHED 到首次挂起点建立订阅；hook 使用实际登记后的通知。结果包含 runBlocking、订阅建立、协程调度、一次发送接收和取消，不能称为 hook 本身的单次纳秒开销，更不能当成投递或 ACK 保证。注册与稳定发送另用相应场景测量。

原始 JSON/log 位于 `build/reports/`。summarize.py 只接受默认三组的完整正式输出（baseline 20、candidate 22、shared 16 个场景/模式，均 3 forks、5 × 1s 预热/测量），拒绝缺失/重复、smoke 或错误 adapter；定向测量和 SubscriptionBenchmark 不进入这份完整报告。它保留参数、置信区间、原始迭代值、GC 和辅助计数，去掉大的采样直方图，导出 results/current/metrics.json 与报告。只有确实完成当前全部对照，并另行归档保留现有历史证据后，才能运行并更新 results/current。环境信息含 commit、工作区 patch 摘要、制品摘要、CPU/OS/JDK 和时间；未提交源码不能仅用 commit 标识。

EventStreamBenchmark 只在候选上运行。比较有无订阅者时，先用 `-Pbenchmark.scenarios=legacyResult,bound,activeLegacy,activeBound`，再用 `-Pbenchmark.scenarios=bound,legacyResult,activeBound,activeLegacy`，给两轮选择不同的 `-Pbenchmark.report` 名称。移除 `-Pbenchmark.smoke` 才会按完整参数测量。活跃场景使用同步轻量回调，不代表 Android 主线程调度或慢收集者。

先测正式 1.4.0，再测候选与 SharedFlow。约 10% 默认路径回退只触发人工调查，需要结合误差和复测/profile，不能作为共享 CI 硬阈值。smoke 仅证明可运行。JVM 数据不能推导 Android ART 性能，也不能据此宣布优于 EventBus/LiveEventBus。完整机器状态无法由脚本控制，报告须保留后台负载、顺序与环境限制。

## 历史完整结果与注册 profile

[实测报告](results/current/report.md)、[分析](results/current/analysis.md)、[环境](results/current/environment.json)记录 1.2.0 对照 1.1.0 的已测快照，保留原始含义，不用于证明 1.3.0 性能。当前配置下重新定位注册开销时使用以下入口，不改变生产依赖：

```bash
./gradlew -p benchmarks/jvm profileRegistration -Pbenchmark.target=baseline
./gradlew -p benchmarks/jvm profileRegistration -Pbenchmark.target=candidate
```

JFR 为 1 fork、3 × 1 秒预热/测量，仅用于分配来源，不替代 3 forks 正式读数；weighted sample bytes 不是每类精确分配量。新记录位于 build/profiles；results/current/registration-profile.json 仍是历史 1.2.0/1.1.0 采样，不应与当前配置下的新运行混用。

## 1.4.0 诊断开销

2026-11-13 已完成本地定向正式测量，见 [1.4.0 记录](results/1.4.0/report.md)。关闭态注册额外分配已由约 264 B 降到 64 B；开启态成本明显。云端同 runner 与最终设备门禁仍待执行，不代表发布前审查通过。

`DiagnosticsBenchmark` 只在当前候选运行，显式选择，不进入默认完整三组报告。相同候选分别关闭/开启仅计数观察器，测 noSubscribers、stickySend 及托管 collectSuspending 的 active1。active1 使用 SUSPEND，逐条验证 128 个 ID、digest 8128，结束后确认一条 Started、128 条 Published 和一条 Ended；关闭组业务工作量相同，没有通知。观察器计数用 AtomicLong，其成本也包含在开启组内。

```bash
./gradlew -p benchmarks/jvm selfCheckDiagnostics jmh -Pbenchmark.target=candidate -Pbenchmark.smoke \
  '-Pbenchmark.filter=.*DiagnosticsBenchmark.*' -Pbenchmark.report=diagnostics-smoke
./gradlew -p benchmarks/jvm jmh -Pbenchmark.target=candidate \
  '-Pbenchmark.filter=.*DiagnosticsBenchmark.*' -Pbenchmark.report=diagnostics-formal-1.4.0
```

这是候选内部开关对照，不能替代正式 1.4.0 与关闭态候选的默认路径比较。旧 BusBenchmark.active1 使用 raw Flow 收集，因此不能将它的结果外推为所有托管 collector 入口均无回退。注册场景另测每实例/流元数据管理成本；默认关闭不等于零开销。尚未完成本轮正式测量时，不引用旧版数据宣布通过。
