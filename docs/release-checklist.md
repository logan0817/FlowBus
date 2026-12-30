# FlowBus 发布前清单

已发布到 Maven Central · VERSION_NAME=2.0.0 · APP_VERSION_NAME=2.0.0 · APP_VERSION_CODE=14

**2.0.0 已发布到 Maven Central。** 源码版本：VERSION_NAME=2.0.0、APP_VERSION_NAME=2.0.0、APP_VERSION_CODE=14；测试 APK versionCode=3。固定源码、main CI、公开制品、签名及独立消费者验收见 [2.0.0 发布说明](release-notes-2.0.0.md)。后续修改仍须执行受影响门禁。

当前正式版本为 **2.0.0**。下文复用流程准备 core、Android、可选 Compose 三个坐标；1.4.0 及更早版本的历史证据分别保留。

[English](en/release-checklist.md)

实施与核验结果见 [2.0 实施记录](implementation-plan-2.0.0.md)。正式版证据见 [2.0.0 发布说明](release-notes-2.0.0.md)与[历史索引](README.md)。

用封存的候选运行中英文[快速开始](quick-start-2.0.md)。生成工程前核对三项依赖与源码版本及两份文档中的可执行片段。JVM 必须输出独立一行 `Received Inbox`，Android、Java 和 Compose 必须编译。设备点击回执另行确认。

1.4.0 旧字节码验证结束后，在同一候选上执行[会话迁移与回退](../compatibility/session-migration/README.md)。核对三次运行加载的 Core，保留应用侧真实迁移记录。

## 发布顺序

1. 完成实现与审查，核对版本、API、文档和候选制品。
2. 确认 PR 当前 head 的全部门禁，包含 API 21/API 35 设备；合并后核对 main 对应提交的 CI。
3. 获得发布授权后上传，核验坐标、签名、校验和与本次返回的 deployment ID。
4. 单独 release 已验收批次；从公开 Maven Central 用独立消费者验证成功后，再同步正式安装示例、更新日志日期与发布状态。

发布说明记录固定受测快照，后续提交通过候选 PR 的 Checks 页或 [CI 运行记录](https://github.com/logan0817/FlowBus/actions)核对当前 head SHA。PR 工作流 artifact 名含合成合并提交 SHA（`github.sha`），需结合 run 的 head SHA 和 digest 对应。报告保留 14 天，到期前妥善保留所需证据，排除密钥及个人环境文件。

## CI 任务关系与候选边界

原流程在一个 `verify` job 内串行执行。现在由 `prepare` 完成 API、三组 JVM 单测、release lint 和候选 Maven 仓库准备，随后并行运行：

- `consumers`：源码 Java 8 smoke、默认 Kotlin 的 Maven core / Android R8 消费者、1.0.7/1.1.0/1.2.0/1.3.0/1.3.1/1.4.0 core 同字节码替换及 core/Android/Compose 相应版本公开符号、较新 Compose 1.7.8 / Navigation 2.8.3 NavHost、三组默认 JMH smoke 及候选独立订阅/诊断/事件流 smoke、发布名称检查及发布 dry-run。诊断使用候选专属 `selfCheckDiagnostics` 与 `DiagnosticsBenchmark` 显式过滤，不在旧原版 JAR 上执行新增 API。
- `kotlin`：1.8.22、1.9.22、2.0.21、2.1.0 各自使用独立 runner/workspace；每组执行 Maven core Java 8 运行与 Android release R8/旧 Android JVM fixture。不在同一生成目录后台并发。矩阵 `fail-fast: false` 保留其他版本诊断。
- `api21`：Kotlin 1.8.22 / compileSdk 33 Android、Compose 1.5.4、Navigation 2.4.1、NavHost 2.4.1 消费者构建及设备验收，包含 library instrumentation。
- `api35`：示例 debug/release APK、库 debug 和示例 release instrumentation，随后串行执行候选 Android 八阶段、Compose 十二阶段 effect 与十一阶段 policy。API 35 使用独立 APK/报告目录，不与 API 21 共享可变输出。

最终 `verify` 使用 `always()` 汇总上述五类 job（Kotlin 为完整矩阵结果），仅全部 `success` 才通过；失败、取消、意外跳过或缺少结果均失败。保留原来的 `verify` 检查名称，已有将它设为必需检查的分支保护通常无需改名；维护者仍应在首次云端运行后核对实际 check context / ruleset。若规则枚举其他检查，须自行调整，不由本次本地修改更改远端设置。

`prepare` 只发布一次到 `build/candidate-maven`，封存 `build/candidate-manifest.json`（checkout SHA、完整文件集合和逐文件 SHA-256），将三个坐标的 JAR/AAR、sources/javadoc、POM、Gradle module 和 Maven 元数据一起作为 `flowbus-candidate-<workflow SHA>-<attempt>` 上传。准备 job 还通过独立 job output 传递清单摘要，下游下载到 `build/`，开始和结束时均先核对该摘要，再核对清单与文件；这会明确拒绝不匹配，不依赖 download-artifact 自动校验可能仅警告的行为。消费者 Gradle 任务通过 `-Pflowbus.verification.reuseCandidate=true` 改为校验已有候选，不依赖 `publishToMavenLocal`，不会重新生成候选。缺少仓库、清单、提交不符或内容变化都会失败。不要只重跑部分旧 job 来混合不同 attempt 的候选；请重新运行整个工作流。

源码 Java 8 smoke 与库/示例 instrumentation 仍从同一 checkout 构建，用来验证源码集成；这些源码输出不是 Maven 候选验收证据。设备 job 在模拟器启动前完成 APK 构建，保留 Gradle 正常依赖检查，模拟器内仅对 `connected…AndroidTest` 使用任务级 `--rerun`。两个设备 workspace 各自准备 instrumentation，避免传输整个 Gradle 工程输出或共享可变目录。API 21 的消费者全部从封存 Maven 候选解析；普通 Android 显式保留旧流程最后一次 compileSdk 33 检查的 Kotlin 1.8.22 / compileSdk 33 配置，Compose 编译器和 SDK 仍固定为自身基线。配置切换后立即将四个 APK 分别保存到 `build/api21-apks/`，之后才启动模拟器；不能把最后生成的 NavHost APK 用作 Compose/Navigation 证据。

CI 的根 JVM `Test` 任务禁用历史结果复用（本地可用 `-Pflowbus.verification.freshTests=true`），旧 Android fixture 的测试每次调用都执行；编译、API、lint 与打包按正常输入判断增量状态，不再全图 `--rerun-tasks`。消费者输入仍追踪编译器、SDK、版本、模板、仓库及候选文件；JavaExec/JMH 没有可复用的成功输出，每次真实运行。只由 `prepare` 写入现有 setup-gradle 缓存，其他 job 只读，不叠加额外缓存。测试签名目录不在缓存或 artifact 清单内。

同一 PR 的新提交会取消该 PR 的旧工作流，其他 PR/分支不会互相取消；main/master 推送使用独立分组，保留每次验收。触发范围保持不变，本轮不按路径裁剪；纯文档轻量流程需要先识别仓库测试/生成产物的文档输入，不能忽略所有 Markdown。

基于历史步骤耗时并为依赖冷启动保留余量，prepare/consumers/设备 job 超时为 20 分钟，单个 Kotlin job 为 15 分钟，纯汇总为 5 分钟；首次运行后结合实际分项调整。

下一次获授权的云端运行需比较端到端耗时（含排队）、各 job/关键步骤耗时、Gradle 的 executed / UP-TO-DATE / FROM-CACHE 数量和缓存恢复/保存、候选传输、模拟器启动时间，以及所有 job 时长之和与计费任务分钟数。并行可能缩短等待却增加总任务分钟，须同时评估。历史 run 29/30 的 API 35 步骤为 268/200 秒、Kotlin 矩阵为 218/139 秒、API 21 为 213/167 秒，来自 GitHub jobs API 的步骤时间；完整日志未获读取权限（403），不能据此断言步骤内部哪一段最慢，也不能预先承诺提速比例。

## 本地质量与产物门禁

从仓库根目录使用已有 JDK 17、Android SDK 和 Gradle wrapper。隔离目录避免覆盖用户 Maven local；根 publishToMavenLocal 会删除所选仓库中三个坐标的当前版本目录再重新生成。

```bash
./gradlew apiCheck :flowbus-core:test :library-android:testDebugUnitTest :app:testDebugUnitTest :library-android:lintRelease :library-compose:lintRelease :app:lintRelease :app:assembleDebug :app:assembleRelease --warning-mode=all
./gradlew verifyMavenLocalArtifacts verifyMavenLocalCoreConsumer verifyMavenLocalBinaryCoreConsumer verifyMavenLocalConsumer verifyMavenLocalComposeConsumer "-Dmaven.repo.local=$PWD/build/candidate-maven" -Pflowbus.consumer.java=/path/to/jdk8/bin/java -Pflowbus.consumer.expectedJava=1.8 --warning-mode=all
./gradlew verifyMavenLocalBinaryCoreConsumer -Pflowbus.consumer.baselineVersion=1.1.0 "-Dmaven.repo.local=$PWD/build/candidate-maven" -Pflowbus.consumer.java=/path/to/jdk8/bin/java -Pflowbus.consumer.expectedJava=1.8
./gradlew verifyMavenLocalBinaryCoreConsumer -Pflowbus.consumer.baselineVersion=1.3.1 "-Dmaven.repo.local=$PWD/build/candidate-maven" -Pflowbus.consumer.java=/path/to/jdk8/bin/java -Pflowbus.consumer.expectedJava=1.8
./gradlew verifyMavenLocalBinaryCoreConsumer -Pflowbus.consumer.baselineVersion=1.4.0 "-Dmaven.repo.local=$PWD/build/candidate-maven" -Pflowbus.consumer.java=/path/to/jdk8/bin/java -Pflowbus.consumer.expectedJava=1.8
./gradlew verifyCentralDeploymentName --warning-mode=all
./gradlew releaseToMavenCentral --dry-run --warning-mode=all -PmavenCentralUsername=dry-run-unused -PmavenCentralPassword=dry-run-unused
git diff --check HEAD -- . ':(exclude)flowbus-core/api/*.api' ':(exclude)library-android/api/*.api' ':(exclude)library-compose/api/*.api' ':(exclude)compatibility/android-consumer/api/*.api' ':(exclude)compatibility/core-binary-consumer/api/*.api' ':(exclude)compatibility/compose-consumer/api/*.api'
```

Java 参数只选择消费者运行 JVM，构建仍用 JDK 17。需要本机已有 JDK 8。不修改已审查的 API 快照来绕过 apiCheck；公共 API 变化应审查 apiDump 的差异。生成快照的尾空行由 API 检查处理，普通差异检查排除三个模块的 API 快照。

仓库文档与发布配置作为 JVM 测试的显式输入；修改这些文件后应重新执行门禁，不能复用修改前的通过结果。需要本轮实际执行全部单测时，将 `-Pflowbus.verification.freshTests=true` 加到第一个命令。

封存前在独立工作区使用空的候选目录，保留已有的历史仓库。每个模块都应有主包、源码包、文档包、POM 与 Gradle 模块元数据。另有每个模块的本地索引，快照还包括每个版本目录的索引。封存命令只接受 gradle.properties 声明的组与单一版本，共 15 份发布文件，连同索引，快照 21 份、正式版本 18 份。缺失文件、混入旧版本或符号链接都会失败。

清单的 inputs 字段记录三库主源码、release 源集、规则、构建脚本、版本目录、buildSrc 和 Gradle Wrapper 等文件的相对路径与 SHA-256。复核会拒绝封存后的输入变化。旧格式清单仍可用于历史查阅。复用新候选时先执行 verifyMavenLocalArtifacts，再封存和复核。若源码发生变化，应重新构建，不要用旧包重新生成清单。此检查不能证明封存前的构建来源，也不包含本机环境、Demo 或全部测试文件。正式发布仍要绑定固定提交和完整 CI。

复现云端候选复用与 API 21 APK 准备（在根目录，使用已有 JDK/SDK 环境）：

```bash
./gradlew verifyMavenLocalArtifacts "-Dmaven.repo.local=$PWD/build/candidate-maven" --warning-mode=all
python3 -B compatibility/candidate_bundle.py seal
./gradlew verifyMavenLocalCoreConsumer "-Dmaven.repo.local=$PWD/build/candidate-maven" -Pflowbus.verification.reuseCandidate=true -Pflowbus.consumer.java=/path/to/jdk8/bin/java -Pflowbus.consumer.expectedJava=1.8
bash compatibility/prepare-api21.sh
# 只有已获授权的专用 API 21 emulator-5554 启动后才执行：
bash compatibility/run-api21.sh
# API 35 在另一个独立工作区，先准备，再启动已获授权的专用模拟器：
bash compatibility/run-api35.sh --prepare
# 实际 API 35 emulator-5554 启动后才执行：
bash compatibility/run-api35.sh
```

原有不带 `reuseCandidate` 的本地消费者入口仍自动发布。封存后切勿再用默认入口重发候选；修改候选输入后应重新发布并封存，已有设备结果失效。CI 的干净 checkout SHA 标识源码；本地未提交修改还需结合工作区差异核对，不能仅凭 HEAD SHA 标识受测源码。

- core / Android / app JVM 测试和 release lint 通过，示例 release 必须启用 R8/minify。
- flowbus-core-2.0.0.jar、flowbus-2.0.0.aar、flowbus-compose-2.0.0.aar，以及三个候选坐标的 sources/javadoc、POM 与 module metadata 均存在。
- 逐项核对三个源码包与各模块 src/main/java、src/main/kotlin 下的 Kotlin 和 Java 源文件。路径、文件内容必须一致，拒绝遗漏、重复和混入的源码。仅 Android 模块允许额外的生成文件 com/logan/flowbus/BuildConfig.java。反例同步更新 Gradle 变体摘要，验证文件内容检查可以独立发现错误。
- 校验 POM 的名称、描述、包装类型及完整直接依赖。对照 Gradle 的 API、运行时、源码和文档变体，检查对应文件名、大小及 SHA-256。Core 的文档包是独立 Maven 附件。准备候选后执行 `python3 -B compatibility/verify_metadata_rejections.py build/candidate-maven`，在临时副本中逐项注入错误。每次须由预期的字段检查拒绝，最后重新核对候选清单。
- POM 中 license 和 developer 各一项，逐字段核对项目、SCM 和 issueManagement。检查 POM 和 module 的依赖范围与版本。core 暴露 Coroutines；Android 暴露同版本 core 和 Lifecycle runtime/viewmodel；可选 Compose 暴露同版本 core、Lifecycle runtime 和 Compose runtime 1.5.4，Compose UI 1.5.4 仅为运行时依赖。
- AAR 包含 classes.jar、proguard.txt；三个坐标均为 Java 8 字节码，不含消费者 fixture、Navigation 或本地配置。core/Android 不引入 Compose，Compose 依赖仅位于可选 flowbus-compose。
- 真实 Maven core 消费者在 JDK 8 运行；旧 core 消费者分别用 Central 固定原版 1.0.7、1.1.0、1.2.0、1.3.0、1.3.1、1.4.0 编译，相同字节码在独立 JVM 中依次运行原版、候选、原版，检查 `rollbackRun`；Android / Compose 消费者经过 release R8；1.3.0 Java/Kotlin/Composable fixture 只对原版编译，冻结 class/JAR 后交给候选运行，检查身份并完成真实设备阶段。
- core 与 Android 的 1.0.7、1.1.0、1.2.0 JVM 符号按各消费者 README 核对，保留 core/Android/Compose 1.3.0、1.3.1 与 1.4.0 公开符号基线。1.3.1 复用 1.3.0 core 调用源码但实际编译输入为固定 1.3.1 原版 JAR；三个 1.3.1 API 快照取自正式 tag。1.2.0 及后续 core 符号门禁采用各自固定原版 API 快照，同时保留 raw internal 差异；不把静态符号检查当作完整 ABI 或旧 Android/Composable 设备运行认证。
- remote dry-run 确认统一发布与清理顺序；它不执行 clean，也不代表上传或签名成功。Gradle 在 dry-run 配置阶段仍检查凭据是否存在，因此此命令显式传入无效占位值，普通验证无需真实 Central token。

## 设备与最低系统门禁

先确认专用设备的序列号、API 和启动状态。串行执行 instrumentation 与 UI driver。直接调用 am instrument 不会继承 Gradle 的 animationsDisabled。以下脚本先读取三个动画缩放值，再关闭动画并核对读数，命令退出时恢复并核对原值。恢复失败会阻止后续步骤，原测试失败码优先。运行前连续两次检查焦点，发现 SystemUI ANR 弹窗时保留错误并退出。执行前后还会从 events 缓冲区读取最近一次 SystemUI ANR（含时间戳）。即使测试全部成功，只要出现新记录就停止验收。旧日志不会被清空，也不会单独导致失败。CI 的模拟器启动器不再预先关闭动画。NavHost 在恢复后运行，验证真实过渡时须确认动画已开启。

```bash
adb devices -l
serial=device-serial
bash compatibility/with-instrumentation-animations.sh "$serial" \
  env ANDROID_SERIAL="$serial" ./gradlew :library-android:connectedDebugAndroidTest :app:connectedReleaseAndroidTest --warning-mode=all
```

1. 库 instrumentation 与示例 release instrumentation 覆盖主链路，示例走 R8/minify。
2. minSdk 21 必须有 API 21 库层和测试签名的 minified Maven 消费者设备证据；API 24 通过、APK 文件名或 D8 静态检查均不能替代。
3. [Android 消费者](../compatibility/android-consumer/README.md)八阶段、[Compose](../compatibility/compose-consumer/README.md)十二阶段 effect / 十一阶段参数错误取消、[Navigation](../compatibility/navigation-consumer/README.md)七阶段及[实际 NavHost](../compatibility/navhost-consumer/README.md)八阶段按版本分别验收。API 35 额外串行执行同一候选的 Android/Compose 三组 driver；driver 必须同时匹配本次 runId 日志、同包 UI 和全部阶段。
4. mock 只验证驱动协议；设备不可用、超时、缺阶段或旧结果均不能写为通过。
5. CI 已配置 API 21 与 API 35 设备门禁，远端成功记录需对应本次提交。

两条设备脚本都通过 `compatibility/verify_instrumentation.py` 核对 connected XML。API 21 要求库 debug 的 3 项测试，API 35 另需 Demo release 的 28 项。每个模块必须在本轮产生一份新报告或更新一份已有报告，测试类和方法逐项匹配 [用例清单](../compatibility/instrumentation/)。失败、跳过、重复、漏跑和额外用例均会阻止后续签名与消费者检查。增删或重命名测试时同步审查清单。旧 XML、模拟报告和其他设备的结果不能替代目标系统验收。

API 21 步骤会先记录并断言指定模拟器的实际 API 与启动状态，再执行测试。工作流各 job 无论成功或失败都会上传 `flowbus-verification-<job或kotlin版本>-<workflow SHA>-<attempt>` 独立报告，保留 14 天，包含单测、lint、instrumentation、JVM 符号及消费者当前运行日志/UI。排查时下载本次 run / attempt 的全部 `flowbus-verification-*` 报告，并保留同一 `flowbus-candidate-*` 及 Actions artifact digest；每份下游报告包含同一候选清单，比较其摘要后再整合证据。历史单一 artifact 名仅用于对应历史运行；缺少文件可能表示前置步骤尚未执行，不能视为通过。

emulator-runner 的 `script` 会按行分别启动 Shell，不支持跨行 heredoc 或续行命令。API 21 先用 `bash compatibility/prepare-api21.sh` 构建并分开保存 APK；模拟器内通过单条 `bash compatibility/run-api21.sh` 调用，设备身份检查、测试签名与消费者验收在同一脚本内执行；脚本遇到任何失败立即停止。维护时不要将复合命令重新内嵌到 Action 的 `script` 中。脚本回归以模拟 ADB 验证身份拒绝及失败停止，不代替设备验收。消费者测试签名由 JDK keytool 在 `build/api21-signing/` 生成，不依赖用户目录的 debug keystore；密钥不上传、不提交，也不用于正式发布。

API 35 在启动模拟器前执行 `bash compatibility/run-api35.sh --prepare`，检查封存候选、构建 instrumentation 与 Maven 消费者，并将默认 Android/Compose APK 分别保存到 `build/api35-apks/{android,compose}.apk`。设备就绪后不带参数执行同一脚本：显式唤醒并解除非安全锁屏，串行执行库层、示例 release 测试及三个消费者 driver。消费者使用 `build/api35-signing/` 专用测试签名，报告分别保存在 `build/api35-consumers/{android,compose-effects,compose-policies}/`。退出前保存 `build/api35-environment/window.txt` 与 `power.txt`；诊断不会覆盖原测试或 driver 退出码。

示例测试规则只记录 `RESUMED` 时的焦点和后续焦点变更，不等待、重试或主动获取焦点。测试或启动失败时，在 Activity 清理前将完整 `dumpsys window`、`dumpsys input`、`dumpsys activity activities`、截图及应用焦点时间线保存到设备 `/data/local/tmp/flowbus-ui-focus/<测试名>-<UUID>/`；API 35 退出时拉回 `build/api35-environment/flowbus-ui-focus/`，沿用现有 artifact 上传。每项诊断失败记录到原异常的 suppressed 列表；原测试异常和清理仍保留。优先检查该失败时现场，整批结束后的 Launcher 焦点不能单独证明失败占用方。`ShellLaunchedActivityRuleTest` 的 `controlledFailure` 目录来自主动抛错后捕获的回归自检，只证明采证与异常保留，不能当作真实失焦复现。

首页连续导航测试在主线程结束每个子页面，并等待其实际销毁后再确认首页恢复、点击下一入口。`RESUMED` 或主线程空闲不代表前一个窗口已经退出；若 logcat 出现 `InputDispatcher: No new touched window`，应检查点击与窗口退出的时序，不能仅延长 Activity 启动等待或重试点击。清理超时仍使测试失败，回归用例明确拒绝把被覆盖的未销毁 Activity 当作清理完成。可在已授权设备上用 `ANDROID_SERIAL=device-serial ./gradlew :app:connectedReleaseAndroidTest --rerun -Pandroid.testInstrumentationRunnerArguments.class=com.logan.flowbusapp.app.MainActivityTest --warning-mode=all` 定向验证；其他 API 的本地结果不能替代 API 35 云端门禁。

API 35 脚本在屏幕准备和 Gradle 之前记录 `build/api35-environment/device.json`，并断言实际 API=35、boot_completed=1；错误设备或未启动完成会停止，退出诊断仍保留。三项 mocked-ADB 回归覆盖正常准备后的原始测试失败、错误 API 拒绝及未完成启动拒绝；它们不是设备运行证据。channel 示例的 release instrumentation 增加 Activity 重建后配置幂等、新普通事件收集与不重放旧值的用例。

Google 模拟器的 Launcher ANR 系统窗口可能抢占示例焦点。测试规则在启动前检查窗口状态，仅在发现 `Application Not Responding: com.google.android.apps.nexuslauncher` 时保留现场并停止该 Launcher 进程，再正常启动示例。目标应用 ANR、其他系统错误和 Espresso 焦点断言仍按原规则失败；恢复环境本身不代表测试通过。

消费者共用设备协议将 UI 层级写入 `/data/local/tmp/` 下包含本次 runId 的文件，避免依赖旧模拟器共享存储或读到上次层级。采集输出保存在 `ui-dump.txt`；命令失败、输出 ERROR、层级缺失或 XML 无效均不能通过。出现采集失败时先检查该输出，再核对 `current.log` 和 `current-ui.xml`，不能仅凭日志 PASS 认定验收成功。

CI 的 SDK 初始化显式选择 `platform-tools`，命令行工具由 setup-android Action 准备；不要恢复其包含已下架 `tools` 包的默认安装列表。平台和 Build Tools 版本由后续安装步骤指定。

## 兼容性、源码与文档检查

基础版本保持 Kotlin 1.9.25、Coroutines 1.8.1、Lifecycle 2.6.2、AGP 8.6.1、Gradle 8.7、构建 JDK 17、Java 8 字节码、minSdk 21 / compileSdk 35 / targetSdk 35。Kotlin/compileSdk 消费者矩阵不能推导为所有旧工具链通过。

正式仓库解析成功后，同步根/模块 README 正式坐标、文档索引候选状态、本地候选说明及更新日志发布日期。保留历史版本说明和固定旧版 fixture，不全仓替换旧版本号。

核对根与模块 README 中英文、CHANGELOG、1.4.0 发布说明、API 注释、版本配置及 CI 路径，保留 1.3.1 及更早版本的历史正式记录。普通无人订阅、sticky replay、关闭等待、订阅建立通知、诊断观察、错误策略和协作取消说明必须与实现一致。

检查 git status、工作区与暂存区差异；不提交构建产物、测试签名、密钥、日志、个人环境配置、临时沟通记录或无关改动。保留必要 fixtures、API 基准和回归测试。三个发布模块都由主仓统一维护，不能含子仓 .git/.gitmodules 或独立发布配置。

## 远程发布与回退

远程操作另行授权后执行。先配置 Maven Central token 与 GPG 签名，确认最终门禁通过；不得将凭据写入仓库。

### 默认本机固定候选发布流程

日常发布使用当前电脑已有的 Central Portal token、本机 GPG keyring 和 GPG agent，不要求配置 GitHub 发布 environment、Actions secrets 或导出私钥。1.3.0 已按此流程完成发布，具体提交、run/attempt、签名指纹、deployment ID 和公开验证见[发布说明](release-notes-1.3.0.md#正式发布验收2026-11-10)。

1. 固定正式版本的成功 main push CI，核对提交、run ID、attempt、九项检查、artifact ZIP digest、候选 manifest 与逐文件 SHA-256。签名上传使用这份受测文件，不重新编译替换。
2. 当前发布范围为同版本的 core、Android、Compose 三个坐标，每个包含主制品、POM、module metadata、sources 和 javadoc，共 15 个文件；不上传 `maven-metadata-local.xml`。使用已核对完整指纹的本机 GPG 密钥签名，每份制品与签名生成 MD5/SHA-1/SHA-256/SHA-512。核验签名身份、校验和及 ZIP 完整性。
3. 通过 [Central Publisher API](https://central.sonatype.org/publish/publish-portal-api/) 或 Portal 上传同一个签名包，使用 `USER_MANAGED` 和项目批次名。认证仅发给 Sonatype 官方 HTTPS 接口；不要输出或保存 token 到日志、命令行参数、Git 或制品包。
4. 立即保存返回的 deployment ID。达到 `VALIDATED` 后，核对该 ID、三坐标，并回下载制品与签名，与固定包逐文件比对。上传响应丢失时先查询原部署，不盲目重复上传。
5. 已获正式发布授权时，对同一个已验收 deployment 执行 publish，等待 `PUBLISHED`。状态为 `PUBLISHING` 时继续查询原 ID；不要重复上传或重复发布。
6. 从公开 Maven Central 下载制品、签名和校验和，逐一比对固定包并验签。使用只从公开 Central 解析 FlowBus 坐标的独立 core/Android/Compose 消费者，核对实际版本、加载文件摘要、Java 8、Release R8 和设备自检。完成后同步安装文档及发布记录，再创建对应源码提交的标签和 GitHub Release。

本地恢复材料保存在被忽略的版本发布目录，不能作为可移植的仓库命令依赖；后续版本先核实当前入口与官方 API。其他项目的 `prepareCentralBundle` 不属于本仓库任务。下文保留的 Gradle 上传入口会构建或重新构建制品，不能直接替代上述固定 CI 文件发布。

### 签名前核对原始 CI 归档

在正式版本对应的干净检出目录执行。将同一轮 [GitHub Actions REST API](https://docs.github.com/en/rest/actions) 的原始响应保存在 Git 忽略的目录中，例如 `build/release-review/`。使用已核对的主分支运行编号与尝试次数。以下路径均相对于 `/repos/logan0817/FlowBus/actions/`。

| 本地文件 | GET 路径 |
|---|---|
| `run.json` | `runs/{run_id}` |
| `jobs.json` | `runs/{run_id}/attempts/{attempt}/jobs?per_page=100` |
| `artifacts.json` | `runs/{run_id}/artifacts?per_page=100` |
| `archives/{artifact_id}.zip` | `artifacts/{artifact_id}/zip`，按 `flowbus-candidate-{提交 SHA}-{attempt}` 选择，保留原始 ZIP |

列表必须完整，分页时合并所有页并保留总数。先从可信的 GitHub 记录确认来源、提交、运行编号、尝试次数和归档摘要。分别设置 `RUN_ID`、`ATTEMPT` 后在项目根目录执行：

```bash
python3 -B compatibility/verify_release_candidate.py build/release-review \
  --run-id "$RUN_ID" --attempt "$ATTEMPT" --version 2.0.0
```

命令仅读取本地材料。成功时输出 JSON，包含九项检查、归档与清单摘要，以及待签名的 15 个文件相对路径和 SHA-256。本地索引参与校验，排除在签名列表之外。后续取件时从原 ZIP 的 `candidate-maven/` 读取并再次逐文件比对。快照、旧格式清单、跨轮次结果、文件缺失或摘要不一致都会阻止生成列表。离线校验无法独立证明下载记录真实或仍为最新，也不代表签名、上传或发布已获授权。

### GPG 签名与上传凭据

三个发布模块使用 `signing { useGpgCmd() }`，由本机 GPG 命令行和现有 keyring 完成签名。当前 Gradle 8.7 的该签名实现读取 `signing.gnupg.*`，不会自动使用或转换传统 PGP 签名的 `signing.keyId`、`signing.password`、`signing.secretKeyRingFile`。不指定 `signing.gnupg.keyName` 时，密钥选择遵循 GPG 的配置与默认规则；发布前应核对实际签名密钥，而不是依据未生效的 `signing.keyId` 判断。

若需要明确选择签名密钥，可在用户级 `~/.gradle/gradle.properties` 设置以下配置，替换为自己的完整指纹；不要将私钥或口令写入项目配置：

```properties
# 可选：明确选择本机 keyring 中已有的签名密钥。
signing.gnupg.keyName=<完整密钥指纹>
```

默认由 GPG / `gpg-agent` 管理私钥解锁。手动执行和自动执行采用同一机制；agent 已缓存解锁口令时可能不再提示输入。签名任务为 `UP-TO-DATE` 时会复用已有签名，也不会重新解锁。没有密码框不能证明程序读取了 `signing.password`、口令泄露或签名任务实际执行；需要结合任务状态和 `.asc` 验证结果判断。需要口令时在本机 GPG 提示中输入；若解锁或签名失败，应先检查 GPG 错误和本机 agent/pinentry 环境，不通过关闭口令保护或将密码传入命令行绕过失败。

`signing.gnupg.passphrase` 是 GPG 命令行实现支持的显式口令属性，本项目不要求配置，优先使用本机 agent。发布插件还支持 `signingInMemoryKey` 等独立配置；设置该属性会切换到内存 PGP 签名，不再采用这里的 GPG 命令行路径。不要混用两种签名方式的配置来推断实际口令来源。

`mavenCentralUsername` / `mavenCentralPassword` 是 Central Portal user token 的两部分，仅用于向 Sonatype 官方 HTTPS 接口认证上传与查询，不用于解锁 GPG 私钥。长期凭据保存在用户级配置或受控 secrets 中，不打印属性值，不将口令、token、私钥或用户级配置文件纳入日志、Git 或发布包。上传的是制品、元数据、签名和校验文件；`.asc` 签名可以公开，不包含私钥或解锁口令。用户级凭据清理与口令轮换由维护者单独操作，不应通过发布脚本自动改写。

### 上传、验收与回退

上传批次名称采用 `GROUP-根项目名-VERSION_NAME`。历史正式版 1.4.0 批次为 `io.github.logan0817-FlowBus-1.4.0`，三个目标坐标为 `io.github.logan0817:flowbus-core:1.4.0`、`io.github.logan0817:flowbus:1.4.0`、`io.github.logan0817:flowbus-compose:1.4.0`；三个坐标均已公开，不得覆盖已发布版本。批次名本身不能证明上传或发布成功。版本切换后须重新生成候选并执行门禁和 dry-run。名称用于人工识别；查询、release 或 drop 必须使用本次上传返回的唯一 deployment ID 并核对批次内容。

发布插件 0.33.0 尚无公开的批次名称配置；根发布脚本只将三个 `createStagingRepository` 任务的暂存 artifact 标识统一为根项目名，让插件按同一个暂存标识生成名称，不修改 `MavenPublication` 或发布文件路径。单模块上传也使用同一项目名称，模块内容通过实际坐标区分。`verifyCentralDeploymentName` 在本地与 CI 核对三个暂存标识及实际发布坐标，并作为暂存任务的前置检查；该检查不执行签名或网络上传。升级发布插件后，必须重新核对其命名规则与暂存任务属性，并执行该检查及 remote dry-run。

命名修改不会自动处理已有批次。若要替换未发布批次，必须另行获得授权，按原 deployment ID 核对其状态与坐标后 drop，再上传并验收新批次；操作新批次必须使用新返回的 deployment ID。已经正式发布的坐标不能覆盖。

发布逻辑位于 gradle/release-publishing.gradle.kts，产物验证位于 gradle/release-verification.gradle.kts。publishToMavenCentral / releaseToMavenCentral 当前只上传 Central Portal deployment，不会自动 release。上传后逐个检查三个坐标及 sources/javadoc 的 .asc 签名与 checksum，再在 Portal 决定 release 或 drop。本地 Maven 产物不生成远程签名，不能用其替代签名验收。

正式发布且 Central 坐标可解析后，使用独立消费者从远端解析本次最终版本，完成 core/Android 普通与 sticky、Java 互通及可选 Compose effect smoke check；核对三个实际解析版本，避免本地候选仓库或旧缓存替代已发布产物。

2.0.0 回退目标为正式 **1.4.0**。同时还原调用方、原始来源映射与全部所用模块版本，重新编译并重启。详见[回退步骤](migration-2.0.md)。丢弃未发布的部署批次须另行授权。

## 保留的 1.3.0 门禁

```bash
./gradlew verifyMavenLocalBinaryCoreConsumer -Pflowbus.consumer.baselineVersion=1.2.0 "-Dmaven.repo.local=$PWD/build/candidate-maven" -Pflowbus.consumer.java=/path/to/jdk8/bin/java -Pflowbus.consumer.expectedJava=1.8
```

审查三个模块的 apiDump 新增项并保留旧描述符，不能用更新快照代替兼容验证。Compose AAR、POM/module metadata、sources/javadoc 与公开依赖须进入制品检查；Java 必须编译真实 .java 文件。API 36 本地结果不能替代 API 21/35 设备和完整云端 CI。发布 dry-run 仍不代表正式签名、上传或 release 已执行。
