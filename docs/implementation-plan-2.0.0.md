# FlowBus 2.0 实施记录

**已发布 · 2.0.0**　[接入与迁移](migration-2.0.md) · [正式版 2.0.0](release-notes-2.0.0.md)

## 实施基线

正式对照采用 v1.4.0（a8e3c8a）原版制品及该标签的三份 API 快照。开发起点为 1741382，并保留本地未发布的 peek、Java 类型收紧和 Compose 清理改动。开始前已在该源码上运行 apiCheck 和 Core、Android 单测，241 + 96 项通过。

## 进度与设计决定

| 工作包 | 已实现内容 | 后续检查 |
|---|---|---|
| W0 基线 | 建立 1.4.0 三模块符号快照、制品摘要与旧字节码消费者 | 保留所有更早的基线 |
| W1 公开调用 | Kotlin、Java 8、Android、Compose 使用实际制品。负向 Java 用例覆盖只读发布、错误类型和普通事件访问回放 | 2.0.0 公开 API 已冻结 |
| W2 内核 | 抽取 ChannelRegistry，普通流仅返回只读视图。旧测试通过确定性的登记顺序或实际观察值同步 | 保留原 Sticky 发布临界区和关闭协调，避免同时重写并发算法 |
| W3 绑定对象 | 全局、独立、共享与独占来源统一使用 EventBus。新旧发送共用 FlowBusPostResult | 高频路径复用绑定对象，重复获取的分配单独测量 |
| W4 订阅 | EventSubscription 提供真实登记代次、取消和等待。来源与收集生命周期分离 | observeWhile 为实验性生命周期适配入口，适配器须串行执行 |
| W5 Android 与 Java | owner 来源、旧全局适配、Java 工厂与 SAM，命名通道 Demo 改用新入口 | 旧 Android 全局保持隔离，调用组必须一起切换 |
| W6 Replay | 三种历史选择、快照、整份消费和按提交时间计算的 TTL | 过期按访问惰性清理，无后台定时任务 |
| W7 Compose | 默认组合 owner、绑定视图、Replay 选择和稳定身份。可选模块增加 Compose UI 运行时依赖 | 本地 API 21 和 35 已通过消费者验收。两档 NavHost 在 API 36.1 运行，旧版另在 API 21 运行 |
| W8 迁移 | 中英文入口、迁移路径、兼容说明、Java 与 Compose 真实消费工程 | 已验证旧字节码回切和独立会话工程重编译回退，外部业务项目仍待演练 |
| W9 验收 | 使用隔离本地仓库进行验证，新增 1.4.0 兼容与新入口 JMH 冒烟检查 | 六档历史版本回归和本地 API 21/35 已完成。2.0.0 已通过主分支 CI 和公开制品验收 |

## 2026-12-30 正式发布

[PR #20](https://github.com/logan0817/FlowBus/pull/20) 合并后的生产提交为 `c077c0a`。主分支首次 CI 九项通过。Demo release 设备测试通过 28 项，本地 API 35 与 36.1 复验未出现新的 System UI ANR。按原始 CI 文件签名发布后，公开仓库 150 份文件、15 份签名、三个独立消费工程及 31 项设备检查通过。摘要与性能取舍见[发布说明](release-notes-2.0.0.md)。外部业务应用仍需自行验证升级和回退。

下方保留各轮执行时的版本状态和待办，最终结果以上述发布记录为准。

## 第二十三轮 迁移断言与候选版本

独立会话演练之前只读取第一条登录通知。在隔离副本中连续发送两次，旧断言仍会通过。现在核对完整的登录通知与进度序列，并在收到实时进度 50 后再发送 75，避免默认只保留一条回放时覆盖尚未读取的值。分别重复登录通知和最终进度 100，升级阶段均能检出。正常的 1.4.0 → 2.0.0 → 1.4.0 三阶段通过。两次重复发送均为测试注入。

本地正式坐标的七组 JMH 冒烟共 95 行，已核对场景、运行模式、源码与实际加载的 JAR，以及发送路径中的收发计数。冒烟只检查基准能否按预期运行。旧兼容入口的性能取舍仍见第十九轮。

本次候选使用 2.0.0，公开安装示例保留 Maven Central 已发布的 1.4.0。合并前核对 PR 的 CI 和公开 API，合并后另行核对主分支固定提交的原始归档。外部应用试点、生产签名及上传尚未执行。

## 第二十二轮 签名前核对 CI 原始归档

新增 `compatibility/verify_release_candidate.py`。使用方式见[发布前清单](release-checklist.md#签名前核对原始-ci-归档)。在正式提交的干净检出目录中读取已下载的 GitHub Actions 记录和原始 ZIP，核对 main push、运行编号、尝试次数、九项任务、归档来源和摘要、候选提交与发布输入。检查全部 18 个仓库文件后，输出排除本地索引的 15 项待签名文件摘要。脚本不会解压、重新构建、签名或上传。

验证记录位于 `build/verification-2.0/preflight22/`。历史 1.4.0 的真实运行、任务、归档记录和 ZIP 相符，旧清单缺少 inputs，按预期在新版清单校验处停止。将第二十一轮 fixed1 受测文件按相同目录结构归档，重新计算的清单及 15 个文件摘要均与独立构建记录一致。两项验证分别覆盖历史下载材料和本地正式坐标演练，没有将两者拼接成一次真实发布记录。当前未提交的工作树无法通过正式入口。六组 Python 测试共 70 项通过，包括使用临时材料覆盖完整命令行路径及拒绝错误批次、重复条目和不匹配文件的情形。

本轮只改动发布核对工具、测试与文档。设备与运行库结果沿用第二十一轮。正式 2.0.0 的对应提交、真实 CI 记录与归档仍待取得。下载记录的真实性、时效和维护者对发布范围的确认须另行核对。

## 第二十一轮 候选封存与正式坐标演练

本轮在 `build/verification-2.0/release21/` 下用独立源码目录演练。开始时与第二十轮的 433 个工作树文件逐项核对。原工作树仍是 2.0.0-SNAPSHOT。隔离副本按 versions.txt 中的路径同步切换成 2.0.0，包含两项版本属性、版本目录、测试清单、版本期望和中英文调用示例。没有修改公开安装的 1.4.0 坐标，也没有生成新的 Git 提交。

### 候选检查

原清单记录 HEAD 与仓库文件摘要。本地保持同一 HEAD，修改 Core 源码、Android 规则、Compose 构建脚本、版本目录、Android 清单或新增源文件，复核均未发现差异。单独封存还会接受混入旧版本、缺少 Compose 文档包或与源码版本不符的仓库。这些情况在隔离副本中复现，见 before.log。

现在清单额外记录本轮 68 个库发布输入的相对路径与摘要，按当前版本要求单一版本的三个坐标、15 个发布文件和对应本地索引。提交、独立传递的清单摘要、文件集合与各文件校验仍保留。封存验证失败时不覆盖原清单。以上九项反例改为拒绝，正常仓库和恢复后的输入均通过。另在副本上验证 POM、模块元数据及源码包的 11 种错误，均因预期原因被拒绝，原仓库复核通过，见 rejections.log、after.log、test-fixed.log 及 snapshot-reuse.log。该机制检测封存后的变化，不能证明封存前源码与二进制一定对应，仍需先从受控工作区构建和验证制品。

### 分离构建与复现性

第十八轮两次本地打包复用了同一工作区的增量编译结果。本轮改用独立源码目录和独立输出。与旧结果相比，Core JAR 的 188 个条目中 4 个类发生变化，涉及内联代码。用 ASM 去掉调试信息和空操作指令后逐字节比对，包括跳转和异常处理，未见其他差异。额外的 8 个 NOP 仍会改变原始 JAR 摘要，见 control-flow.txt。没有修改编译器输出，也没有将不同摘要当成同一制品。

两次独立构建中，Android 文档的三处 ViewModelStore.clear 链接分别生成了不同锚点。改为链接到 ViewModelStore 类型并以代码格式标注方法。两个全新目录 fixed1 与 fixed2 关闭构建缓存后，15 个发布文件 SHA-256 逐一相同。仅发布文件参与复现性比较。含时间的本地索引依然逐个封存，不上传。见 compare-final.log 与 release-digests.json。

### 兼容和质量

- fixed1 运行 381 项 JVM 单测、三个 API 检查和三组 Release lint，均通过。工作树的 6 组 Python 测试共 68 项通过。
- 候选清单 SHA-256 为 `9488b56444d942c3852ca5b3ca423e2d6997403a74345def11a838f20c3db665`。Core、Android 和 Compose 的发布文件摘要见 release-digests.json。所有 Maven 消费者复用 fixed1 的候选。发布任务只执行 dry-run，三个模块的生产签名和上传均跳过。
- Java 8 分别运行 1.0.7、1.1.0、1.2.0、1.3.0、1.3.1、1.4.0 编译的调用代码，逐组核对原版、2.0.0 和回退后的实际 JAR，18 次运行通过。六组 Core、六组 Android 和三组 Compose 的符号检查通过。Core 最早两档没有公开 API 快照，按旧字节码引用验证。1.4.0 的三份快照中，受支持的 557、156 和 1 个公开成员均保留。Core 检查的 882 个描述符另有 12 项内部差异，见 matrix.txt。
- Kotlin 1.8.22、1.9.22、1.9.25、2.0.21 和 2.1.0 的 Core 消费者都通过 Java 8 运行。各档 Android 消费者均通过 compileSdk 35、旧版调用测试和 R8 构建。Compose 1.7.8 与 Navigation 2.8.3 的 NavHost 仅复测 R8 构建，见 consumers.txt 和 newnav.log。会话工程三次重编译和运行、快速接入 JVM 回执及 Android 构建均通过。
- 这份候选是本地版本演练。提交字段指向副本所属仓库的 HEAD，未提交的版本替换另见输入摘要，不能当作正式提交的 CI 结果。正式发布仍需维护者确认公开接口和性能取舍，固定正式源码，核对 PR 与主分支工作流。外部应用试点范围尚未指定。Gradle 8.7 构建仍有 compatibilityRuntimeClasspath 的 Gradle 9 弃用提示。

### 同批 APK 与真实 Maven 消费者

本轮使用 fixed1 生成的 Demo 和两份测试 APK，版本名均为 2.0.0，最低 API 21，目标 API 35。源码集成的库和 Demo 测试与 Maven 消费者分别计数。消费者从封存仓库构建并经 R8 压缩。APK 仅使用本地测试签名，摘要见 fixed.sha256 和 apks.sha256。

| 本机 ARM64 系统 | 库测试 | Demo 测试 | Maven 消费者 |
|---|---|---|---|
| API 21，Android 5.0.2 | 3/3 | 未运行 | 46/46，含 Kotlin 1.8.22 与 compileSdk 33、Compose 效果与策略、Navigation 和 NavHost 2.4.1 |
| API 35，Android 15 | 3/3 | 28/28，59.205 秒 | 31/31，含默认 Android 和两组 Compose 场景 |
| API 36.1，Android 16 | 3/3 | 28/28，67.463 秒 | 本轮未运行 |

API 21 和 35 的 connected 报告逐项匹配用例清单。API 36.1 在原故障系统上复测同一套 APK，核对每项的开始与成功状态。测试期间未发现 ANR，三个系统动画值均恢复。该结果只说明本轮未复现系统故障。本机 ARM64 的结果不能替代对应提交在 API 21 x86 和 API 35 x86_64 的 CI。独立消费者均比对同一运行编号的当前界面和日志。见 device-summary.txt、connected21-a、connected35-a 和 api36-a。API 21 不支持 additionalTestOutput，保留了原始 XML。旧 NavHost 的六项 Google Maven 依赖使用第十三轮已核验的官方缓存。

## 第二十轮 目标系统与发布前复核

证据目录为 `build/verification-2.0/platform20/`。开始时逐项核对第十九轮的 433 个工作树文件。本轮设备测试使用第十八轮 `review18/snap1/` 的本地 Maven 快照。消费者构建前后核对仓库 21 个文件，其中 15 个发布文件与原始清单逐项匹配。修复前的三个 APK 均与第十七轮相同。修复后仅 Demo 和 Demo 测试 APK 的摘要变化，见 initial.sha256 与 fixed.sha256。源码集成的 instrumentation 和从 Maven 坐标编译的独立消费者分开计数。

### 最低系统

Android 5.0.2（API 21，ARM64，default）冷启动后，库 debug 的 3 项测试全部通过，包含实际调用 inspect 读取通道与回放数量。随后依次运行 Kotlin 1.8.22 / compileSdk 33 Android 消费者 8 项、Compose 效果 12 项与策略 11 项、Navigation 2.4.1 的 7 项及同版 NavHost 8 项。共 46 个检查点通过。每组均比对独立 runId 的设备日志和当前界面。测试前后系统事件中没有 ANR，三项动画设置恢复为初始值。见 `test21a.log` 和 `api21-a/`。

API 21 首次离线运行缺少 Gradle 测试平台依赖，联网解析时又遇到读取超时。单独解析依赖后，离线执行 connectedDebugAndroidTest 生成 3 项全过的 XML，逐项匹配用例清单。此设备不支持 additionalTestOutput，原始 XML 和运行日志可用。见 `connected21-c/`。

### Android 15 和登录页修复

API 35 的 Google APIs 镜像首次启动时，两个 Google Play 服务进程启动超时。检查在安装前停止，见 `api35-a/boot.log`。系统初始化完成后重启，单独记录新启动的设备日志。没有清空事件缓冲或关闭弹窗。

第二次运行库 3 项通过，Demo 28 项有 2 项失败。注册与注册后重建用例都在点击注册按钮时失败。窗口仍有焦点，输入法占据屏幕 y=1048 到 1920 的区域，按钮的可见面积低于 Espresso 要求的 90%。这次没有 System UI ANR。截图、窗口和失败栈在 `api35-b/`。

登录页初次打开时隐藏软键盘，点击填入示例时主动收起键盘。登录与注册测试使用已有的 stableScrollTo 移到操作位置后执行标准点击，业务断言、可见性约束和超时不变。将原测试 APK 与修复后的 Demo 配对，原有 5 项登录测试全部通过，见 `regression35/test.log`。

用修复后的两份 APK 重新运行，库 3 项和 Demo 28 项全部通过。Demo 耗时 51.82 秒。Android 8 项、Compose 效果 12 项和策略 11 项通过。核对了每个方法、三组独立运行标识、界面、日志和动画恢复结果。见 `test35c.log` 和 `api35-c/`。

随后运行 Gradle 的 connectedDebugAndroidTest 和 connectedReleaseAndroidTest。两份新 XML 分别包含 3 项和 28 项，逐项核对方法、总数和结果，失败、错误和跳过均为零。Demo XML 耗时 53.128 秒。两次执行覆盖相同用例，不重复累计。见 `connected35-a/`。

### 原故障系统复测

API 36.1 使用相同的三份 APK 独立冷启动复测。库 3 项、Demo 28 项全部通过，Demo 用时 52.787 秒。启动、运行和关闭前的事件日志均未发现 ANR，三个缩放值恢复成功。见 `test36a.log` 和 `api36-a/`。该结果只说明本次运行没有复现系统故障。检测到系统界面无响应时，验收仍会停止。

### 接口与发布取舍

- 建议锁定当前 2.0 声明、来源、只读视图、发送、订阅就绪和回放签名。保留旧入口与 Android 旧全局来源。生命周期适配 observeWhile 继续标注实验性。新旧入口并排调用、负向编译及多档 Kotlin 的原始证据见第十六轮。兼容调用和 JVM 描述符复核见第十七、十八轮。
- 保留旧 Java 键的运行时类型保护。第十九轮同线程兼容发送的每条 CPU 时间中位数增幅为 4.88%，个别轮次吞吐差异超过调查线。复核后仍有波动，未采用实验性的额外缓存。建议新业务复用绑定流，不能据此保证端到端性能提升。
- 迁移回退已在独立会话工程完成三次编译与运行，见 `perf17/migration.log`。外部应用试点需由维护者确定应用、变更范围与回退责任人。当前未对外部应用作出验收结论。
- 本机使用 ARM64 系统镜像。云端 API 21 x86 和 API 35 x86_64 仍须通过对应提交的工作流。当前为开发快照，维护者确认接口、性能和试点范围后，需固定正式版本和源码，重新生成候选并按[发布清单](release-checklist.md)复核。尚未执行生产签名、上传或发布。

## 第十九轮 复核同线程挂起发送的 CPU 成本

证据位于 build/verification-2.0/perf19/。本轮以第十八轮 431 份工作树文件逐项核对为起点。未修改运行库或应用。使用 1.4.0 正式 Core 和第十八轮 snap1 中的候选 Core，实际摘要分别以 503fa89c 和 cf6ad7ca 开头。

### 修正早期配对测量的解读

之前的配对测试让两个候选入口共享同一份类，基线单独加载，各组共用协程运行时。这会影响 JIT 的类型统计及优化。本轮把三组全部换为同一份 1.4.0 和同一个 steady 入口，保留原来的加载方式。六种加载顺序下，每条分配中位数仍分别约为 123.88、147.88、147.88 字节。给每组独立加载基准、Core 与协程运行时后，三个同版本对照的分配约为 123.50、123.69、123.50 字节。详见 shared.txt、control.txt、separate.txt。

**更正。** 第十七、十八轮的原始读数保留作实验记录。不能据此认定框架改动消除了每条恰好 24 或 64 字节分配，也不能将 13% 至 15% 的 CPU 差值全部归因于 2.0。发布判断改用独立 JMH 进程的实际结果，不再用上述配对结果推算版本差值。

### 新测量方法

EmitPathBenchmark 在每轮开头和结尾读取工作线程 CPU 时间。使用单个同线程订阅者，每批检查 128 条事件的顺序和总数。每组 3 个独立 JVM，分别预热和测量各 5 轮，每轮 1 秒。按每个 JVM 的实际发送量折算 CPU 纳秒数，再取三个 JVM 的中位数和范围。包含收集、恢复和校验成本。见 [复现命令](../benchmarks/jvm/README.md) 和 report.txt。脚本同时验证报告身份、JVM 参数、轮次、分配及每轮真实收发量。没有删去慢样本。

| 版本和入口 | 正序 CPU ns/条 | 反序 CPU ns/条 | 正序吞吐 批/ms | 反序吞吐 批/ms |
|---|---:|---:|---:|---:|
| 1.4.0 旧入口 | 117.03 | 117.07 | 65.071 ± 2.893 | 65.068 ± 2.368 |
| 2.0 兼容入口 | 122.53 | 133.46 | 63.252 ± 2.119 | 57.113 ± 5.218 |
| 2.0 绑定入口 | 113.86 | 114.53 | 52.853 ± 25.600 | 66.615 ± 2.812 |

绑定入口正序的三次进程测量分别约为 110.03、255.50、113.86 ns/条。所有六组的每条分配中位数约为 121.88 至 122.25 字节。反序兼容入口的吞吐低于基线且误差区间未重叠，单独复查该路径。

### 兼容入口复查

追加候选、基线、基线、候选四组，依次为 62.209 ± 6.217、66.159 ± 2.180、70.512 ± 3.335、65.175 ± 1.268 批/ms。同一入口前后合计各 12 个独立 JVM，CPU 时间的进程中位数为 1.4.0 每条 116.99 ns、2.0 兼容入口每条 122.71 ns，增幅约 4.88%。单轮有超过 5% 的吞吐差异，不能据汇总值宣布没有回退。机器未独占，结果只适用于此 JVM 负载，不代表 Android 主线程或跨线程处理。数据见 repeat.txt、load.log。

### 实验结论与发布建议

在隔离副本中尝试给每个通道登记保存装箱类型，复用同一个类型对象时直接核对值并返回已登记策略。仅替换 ChannelRegistry 与 Entry 两个类，其他 179 个类保持相同。两类旧 Java 错误写入仍被拒绝，历史整数 42 未丢失。按当前、实验、实验、当前顺序，吞吐分别为 63.013 ± 1.379、63.340 ± 4.685、63.146 ± 6.268、58.725 ± 6.884 批/ms。每组 6 个 JVM 的每条 CPU 时间中位数为 124.64 与 120.30 ns，实验版低 3.48%，两轮吞吐误差均重叠。新增字段和另一条类型校验分支会增加维护成本。未采用这项实验改动，也未用实验包替换任何发布候选。详见 isolated/stats.txt、isolated/invalid.log。

建议保留现有类型保护和绑定入口，记录兼容调用的实测成本，由维护者确认取舍。上一轮四个隔离仓库各自的 15 份文件、库与应用源码均未更改。沿用第十七轮 API 36.1 和 23 的实际设备证据。本轮未安装 SDK、运行设备、触发云端工作流或发布。目标系统 API 21 和 35、对应提交的完整 CI、公开接口冻结及业务试点范围仍未确认。

## 第十八轮 发布附件与 API 复核

证据位于 `build/verification-2.0/review18/`。以第十七轮的 431 个工作树文件为起点，先比对文件清单、逐文件摘要、候选仓库与三个 APK。库、Demo 和设备测试源码未改。本轮只调整发布与验证脚本及有关文档。

### 源码附件

旧检查只要求源码包里至少有一个指定包下的 Kotlin 文件。向候选副本同时注入三种错误并重算 Gradle 变体大小及摘要后，旧检查仍通过。三种错误分别是 Core 缺少 EventStream.kt、Android 的 EventSourceAndroid.kt 内容过期、Compose 混入额外调用方源码。当前实际候选没发现这三种问题。对照见 before-broken.log、broken.txt 和 after-broken.log。

现在从当前检出版本的主源码目录读取 Kotlin 和 Java 文件，按路径和内容逐项比对，拒绝遗漏、重复、内容不一致和额外源码。Android 包允许插件生成的 BuildConfig.java。实际对照 Core 31 份、Android 17 份、Compose 1 份手写源码。新增反例在独立副本中同步更新文件摘要，逐项检查失败原因。快照及本地 2.0.0 各自通过正常检查并拒绝 11 个反例。详见 snapshot.log、production.log。

### 公开 API 复核

与 1.4.0 的三份 API 快照逐类比对，无公开类型删除。FlowBusPostResult 实现 PublishResult 后，getAccepted 和 getOverflowPolicy 的方法声明不再单独标记 final。对照原版与候选实际 JAR，两者均为 public，JVM 描述符相同，所属类仍为 final。保留现有声明。API 快照只说明支持的公开入口，内部符号差异及旧字节码实测见第十七轮。详见 api-review.txt、getters.txt。

### 低负载复测

复用第十七轮的 Core 主包、基线、工作负载和 JMH 参数。正反顺序各三次独立 JVM，逐次核对收发计数。按 1.4.0、2.0 兼容入口、2.0 绑定入口排列，单位为每毫秒处理的批数，每批 128 条。

| 顺序 | 1.4.0 | 兼容入口 | 绑定入口 |
|---|---:|---:|---:|
| 正序 | 64.768 ± 2.020 | 63.621 ± 3.620 | 66.392 ± 2.586 |
| 反序 | 59.347 ± 8.526 | 64.971 ± 4.950 | 65.715 ± 3.295 |

两组吞吐误差区间均重叠。一分钟负载采样从 6.54 至 10.47，测试环境未独占。同一进程内按六种加载顺序交替测量，兼容与绑定入口的调用线程 CPU 时间相对增幅中位数为 14.94% 和 13.10%，各组分别为 0.85% 至 17.34%、−2.86% 至 17.40%。三者每条分配中位数均为 123.88 字节。第十九轮同版本对照发现该配对方法受类加载影响。吞吐和 CPU 时间衡量不同指标，仍需维护者评审 CPU 开销，不能宣称全面持平或提速。见 lower-result.txt、lower-load.log、lower-paired.log。

### 文档可复现性

首次重新生成快照时，Compose 的 FlowBusEffectKt.html 有两处 Boolean 文档链接从 Oracle JDK 8 变为 Android 参考文档，导致文档包及 .module 的摘要变化。AGP 8.6.1 的 JavaDocGenerationTask 为 Dokka 同时提供这两个索引。归档时把 Android 模块 HTML 中指向 Oracle JDK 8 java.lang 的这类链接统一到 Android 参考文档。用两份真实 HTML 输入对照，归档后逐字节相同。见 probe-links.log。

在四个独立本地仓库分别构建两轮快照和两轮 2.0.0，每次强制重新生成并打包两个 Android 模块的文档。两轮快照各 15 份文件相同，两轮 2.0.0 也各 15 份相同。相对第十七轮，快照仅 Compose 文档包的上述链接及元数据中相应的大小、文件摘要变化，正式坐标 15 份均相同。全部主包、源码包与受测版本一致。见 digest-docs.log、snap-digests.json、published-digests.json。此项为同机工具链验证，未验证不同 Dokka 缓存或跨平台构建。

### 审核结论

本轮没有更换设备端运行代码。第十七轮 API 36.1 Demo 28 项、库 3 项、七组消费者 62 项及 API 23 库 3 项、消费者 8 项的结果按相同源码和制品复用，重新核对测试清单、回执和 APK 摘要。本轮新快照的文档和元数据发生变化，后续正式 CI 仍须封存整个新仓库并验收它对应的提交。API 21、35 实机或模拟器验收、维护者对性能取舍和公开 API 冻结的确认、外部业务回退演练范围以及对应提交的完整 CI 仍未完成。发布前审核保持待定。

## 第十七轮 挂起发送、版本检查和候选复核

本轮使用 `build/verification-2.0/perf17/` 下的独立本地仓库。Core JAR 的 SHA-256 为 `cf6ad7caa7f804038f912433106d6072f57c0ef4945ad4b44cf7227610d04825`。Demo 和库设备测试使用 `pack.sha256` 对应的 APK，前轮的设备结果不计入本轮。

### 发送路径与回归保护

- 对同一个活跃订阅者，每批核对 128 个事件的顺序与数量。新增的 `bound` 场景仅在 2.0 候选上运行，旧版和候选仍能运行相同的 `steady` 场景。
- 普通流和回放流各自保存不可变的指标键，每次发布仍从当前表取指标，保留移除单流和全部清理的语义。根和共享作用域直接转交挂起发送，独占作用域单独保留操作计数及 finally 清理。新增用例覆盖发送挂起后关闭、同名重开、原订阅者收到事件或发送者取消，验证计数释放与代次隔离。
- 未采用提前构造 subscriptionCount 和拆分指标表的尝试。前者改变惰性创建行为，后者在隔离实验中没有显示稳定收益。实验 JAR 只用于定位，验收以 Gradle 打包的制品为准。

### 发布检查

- 版本检查曾把 APP_VERSION_NAME 中的后缀当成 VERSION_NAME，也会接受被注释的声明和较长数字前缀。现按 Properties 最终值、版本目录中的声明及中英文清单的当前版本行核对。隔离实验中，旧规则放过的六种错误均被拒绝，正常样本通过。见 version-red.log、version-green.log。
- 六个历史版本的同一份旧字节码各完成原版、候选和回退三次 Java 8 运行。16 份符号报告均未发现受支持公开描述符删除。相对 1.4.0 的 12 个其他移除涉及内部诊断、绑定、流构造及回放快照。独立会话示例完成重编译迁移及回退。两种旧 Java 错误写入均被拒绝，原整数 42 仍能消费。见 matrix.txt、migration.log、oldSender.log。

### 设备和接入结果

- Kotlin 1.8.22、1.9.22、1.9.25、2.0.21 和 2.1.0 的独立消费者完成 Java 8 运行和 Android Release 构建。旧 Android 工程使用 compileSdk 33。NavHost 覆盖 Navigation 2.4.1 和 2.8.3，旧版从已对照官方元数据核验的本地依赖副本解析。三个 Release lint 报告均为零问题。构建使用 Gradle 8.7，仍有兼容源码集配置和旧插件的 Gradle 9 弃用提示。
- API 36.1 专用只读模拟器冷启动后检查窗口焦点和系统事件。库 3 项，Demo 28 项全部通过，Demo 用时 105.243 秒。每项的类名、方法名、开始和结束状态均与清单一致，未跳过或重复。两次运行后动画设置分别与原始值一致，包含未设置的 animator_duration_scale。启动后、instrumentation 后及消费者结束时均未观察到 ANR 事件。此结果覆盖本轮测试条件，无法保证所有系统环境均不发生 ANR。
- 恢复动画后，Android、Compose Effect、Compose 策略、新旧 NavHost、旧 Android、Navigation 七组共 62 项通过，逐组比对本次运行编号、界面和日志。快速接入页点击后，Kotlin、Java、Compose 同步显示 Inbox。API 23 另测库 3 项及 Android 消费者 8 项，全部通过。记录见 devices.txt、app-device.log、device-run.log 和 device-run23.log。
- 旧 APK 中可检出 KeySetView。新 Core、Demo、测试 APK 和六个 R8 消费者的 DEX 检查未检出该引用。详见 dex-summary.txt。API 21 和 35 仍需使用目标镜像运行。对应提交的 CI、正式版本冻结与发布审核仍待完成。

### 本地验收结果

| 检查 | 本轮结论 | 核对文件 |
|---|---|---|
| API 和测试 | 三模块 API 检查通过。Core 274、Android 104、Demo 3 项 JVM 测试均通过，无跳过。六组 Python 检查共 64 项通过 | quality.log、platform-final.txt、summary.txt |
| 重复打包 | 两个隔离仓库在相同工具链下重新打包本地 2.0.0。三坐标共 15 份发布文件摘要一致，三个主包和三个源码包也与快照完全相同 | payloads.log、release-digests.json |
| 元数据 | 快照和本地 2.0.0 坐标各自通过正常检查，分别拒绝 8 个错误副本 | final-snapshot-green.log、final-production-green.log |
| 正式坐标消费 | 五档 Kotlin 复核 Core，Java 8 运行成功。仅保留 POM 并禁止 Gradle 元数据重定向时，Core 消费者正常运行，快速接入 JVM 输出 Received Inbox，Android 工程从同一本地仓库解析三个坐标并完成 Debug 构建 | matrix-final.log、final-pom-consumer.log、final-quick-pom.log |
| 发布流程 | 仅运行离线 dry-run，publishToMavenCentral 和 releaseToMavenCentral 均显示 SKIPPED。源码仍为快照，未生产签名或上传 | central-dry.log |

### 性能结论与待审项

正反顺序运行 JMH 1.37，使用相同的 JDK 17、单线程、三个独立 JVM，每个 JVM 预热和测量各五次，每次一秒。1.4.0 旧入口、候选旧入口、候选绑定入口的正序吞吐分别为 62.205、38.078、36.044 批/ms，反序按相同列顺序为 27.496、47.951、42.505 批/ms。六组实际收发数一致。基线波动过大，不能用这些值推断稳定的吞吐提升或回退幅度。见 jmh-final.txt 和 final-load.log。

同一 JVM 交替测量，六种加载顺序各测 48 轮。包含调用和结果校验开销，按进程内中位数再取中位数，修改前每条分配约 123.88、147.88、187.88 字节，修改后三者均约 123.88 字节。该配对方法存在类加载影响，差异解释以第十九轮对照为准。与 1.4.0 配对的调用线程 CPU 时间增幅中位数仍为旧入口 9.16%、绑定入口 5.82%。这项差异仍需在稳定负载下复核和评审，不能从分配结果推出吞吐持平。详见 combined.txt、combined-final.txt 和 PairedEmit.java。

## 第十六轮 Maven 元数据与调用方冻结审核

本轮证据位于 `build/verification-2.0/audit16/`。修改范围为验证脚本、CI、消费者样例与文档。库和 Demo 的实现未改，设备证据沿用第十五轮对应的 APK。

### Maven 和 Gradle 的解析结果

- 原检查接受了组合错误副本，包括缺少描述、AAR 被声明为 JAR、重复依赖、Android 运行时引入 Compose、源码变体指向主 JAR。见 `before.log`。错误仅注入隔离副本，实际制品未发现这五处错误。
- 三模块改用同一套直接依赖清单，区分 Maven compile/runtime 与 Gradle java-api/java-runtime。Kotlin 协程在 JVM POM 中使用带 -jvm 的平台坐标，Gradle 使用多平台根坐标。检查源码和文档变体指向的实际附件。Core 的 Dokka 包单独核对，避免要求不存在的 Gradle 文档变体。
- 快照和本地正式坐标各执行一次正常校验和八个反例。新增的可选依赖、缺少文档变体和 Java 版本错误也被正确拒绝。见 `snapshot-green.log`、`production-green.log`。CI 在封存后测试临时副本，并在归档前再次比对原始摘要。
- 在不含 .module 文件的隔离仓库上，显式关闭 Gradle 元数据重定向。Java 8 运行 Core 消费者通过，快速接入 JVM 输出 Received Inbox。Android 示例从该仓库解析三个正式坐标的 JAR/AAR 并构建 Debug APK。见 `pom-consumer.log`、`quick-pom.log`。此项覆盖本地 POM 解析和构建，未把该 Debug APK 计为设备验收。

### 重复打包核对

Core 的主包、源码包和 Dokka 文档包原先保留文件时间戳。同一工作树重新打包后，即使条目内容相同，JAR 和引用它的 .module 摘要也会变化。首次仅配置默认 Jar 任务时，文档包仍存在时间戳差异。现在使用发布插件与 Gradle 共用的 org.gradle.jvm.tasks.Jar 基类，固定时间并采用可复现的文件顺序。

在同一台机器、同一工具链下，分两个独立本地仓库对主包、源码及文档归档任务逐一指定 --rerun。两次 2.0.0 三坐标的 15 份发布文件 SHA-256 完全一致。与上轮本地正式制品比较，Core 主包 188、源码包 37、文档包 553 个条目的解压内容一致，Core 模块元数据仅有文件摘要差异，两个 Android 坐标均逐字节一致。详见 release-digests.json 和 payloads.log。Maven 本地索引含更新时间，不属于这 15 份文件。未对跨机器重编译、生产签名或部署作结论。

### 公开调用建议

保留旧的 `bus.tryPostResult(key, value)`，已有调用方仍能读取完整旧结果。新代码先绑定通道，再用 `stream.tryPublish(value)`。Kotlin 读取 `.accepted`，Java 读取 `.getAccepted()`。信号用无参调用。使用方法引用时给出期望类型，例如 Kotlin 的 `() -> PublishResult` 或 Java 的 `Supplier<PublishResult>`，避免带 Unit 的继承重载产生歧义。

五档 Kotlin 编译器分别对本地正式坐标执行星号导入与显式导入编译，Java 8 运行验证了带值回放、无参数信号、旧入口和方法引用。另用 Kotlin 1.9.25 对错误值类型、只读发布、普通流读回放、只读清空回放、键类型矛盾检查具体编译错误，见 `matrix.log`、`Misuse.kt` 和 `misuse.log`。建议保留现有签名，不增加同义入口。正式冻结仍需处理上轮的性能取舍、目标系统与对应提交 CI 验收。

## 第十五轮旧 Java 调用与 Android 类型兼容

**仍在发布前审核。** 证据根目录为 build/verification-2.0/review15/，以 final/ 下的制品和测试结果为准。Core JAR 的 SHA-256 为 `3b176e92a76bcc1fa26591f9336f540e3892563038cec82db6bacfb68183a7f6`，封存清单 SHA-256 为 `1b6895d866f033efd1771a9a06d9a4992fb9d6cbf109aca584495de59a77def2`。旧快照的设备结果与性能数据仅供对照。

### 旧发送方的运行时检查

1. 使用正式 1.4.0 编译 Java 发送方。原构造器接受与泛型不一致的运行时类型，也可以不传类型。两种写法在修复前都能将字符串写入已保存整数的回放通道，消费时抛出 ClassCastException 并丢失原值。
2. 现在旧键在发送前检查实际值。已绑定通道拒绝不匹配的无类型写入，尚未绑定的无类型写入仅登记在途值的类，完成或取消时解除。登记时核对待发送值和历史，不在锁内挂起或执行用户回调。普通带类型发送保留直接调用路径。
3. 同一份 Java 字节码运行在 Java 8 上，修复后两种写入均在发送端抛出 IllegalArgumentException，整数 42 仍可消费。见 before.log、final/after.log 与 final/pack.sha256。回归测试同时覆盖错误首次发送、实时收集、挂起期间兼容和不兼容的类型登记及取消清理。此检查受 JVM 泛型擦除限制。

### Android 旧系统与迁移

- 编译器曾为注册表键集合推断出 ConcurrentHashMap.KeySetView，并在 getter 中插入强转。API 21 的 android.jar 没有该类型，旧 R8 消费者 DEX 中实际存在强转。API 23 旧消费者仍通过，未据此认定真实设备必然崩溃。
- 明确返回 Set 后，Core、库设备测试 APK 和独立 Android 消费者不再引用该类型。加入字节码回归并扩展现有平台测试，在清空回放前通过 inspect 检查名称和历史条数。API 23 实测库 3 项和独立 Android 消费者 8 个阶段通过。
- 六版旧字节码分别按原版、候选、原版顺序运行。受支持符号无删除，1.4.0 的 Core、Android、Compose 分别检查 557、156、1 项。会话升级与回退演练通过。详见 final/matrix.txt 和 final/migration.log。正式 API 21 和 35 设备及对应提交 CI 仍待完成，业务应用试点范围待确认。

### 设备复验和 SystemUI ANR

- 模拟测试期间新增 SystemUI ANR、测试结束时弹窗已经消失的场景。原脚本在 XML 完整时仍成功，见 final/anr-red.log。现在比较前后两次带时间戳的 am_anr 事件，出现新的 SystemUI 记录即使 runner 成功也中止。历史日志保持原样，原始失败码优先。两项新增回归分别覆盖新事件和历史记录。六组脚本检查共 64 项通过。
- 在单独冷启动的只读 API 36.1 模拟器运行最终 Demo Release，28 项全部通过（52.109 秒），库 3 项通过。按方法逐条核对开始和成功记录，两次运行均恢复三个缩放值，启动及结束日志均无 ANR。见 final/app-device.log、library-device.log、device-audit.txt 和 end.log。本次验证覆盖专用模拟器的运行条件，无法保证所有宿主机均不发生系统服务超时。
- Kotlin 1.8.22、1.9.22、1.9.25、2.0.21、2.1.0 的 Java 8 运行与 Android R8 通过。旧 NavHost 构建因 Gradle 守护进程元空间不足失败，改用独立 JVM 及 1 GiB 元空间后成功。继续复用已核验的六个 Google Maven 离线依赖，项目仓库设置不变。见 final/oldnav-metaspace.log 和 oldnav.log。
- API 36.1 的七组独立消费者共 62 个阶段通过，每组核对 runId、同包界面及日志。新版 NavHost 观察到真实动画。快速接入示例在 JVM 输出 Received Inbox，设备一次点击后显示 INBOX、Inbox、Compose Inbox。三组 Release lint 无问题。原始本地候选目录的 81 个文件和清单已按摘要核对恢复。

### 本地发布演练与性能取舍

- API 检查、Demo Debug 和 Release、JVM 全量测试通过。Core 273、Android 104、Demo 3 项均无跳过。Gradle 8.7 仍提示 Kotlin 插件创建 compatibility 源码集时重复设置 canBeResolved，升级 Gradle 9 前须重新检查。
- 通过临时参数生成本地 2.0.0 三个坐标共 15 份文件。与受测快照对照，Core JAR 的 188 个条目及两个 AAR 各 5 个条目内容一致，三个源码包内容也一致。核对文档包、元数据及批次名。Central 只执行 dry-run。详见 final/production.log、production-dry.log、files.log 和 local-release-digests.json。
- 七组 JMH 冒烟报告共 94 条结果，见 final/smoke-summary.txt。另用 JDK 17、JMH 1.37 比较正式 1.4.0 与候选的旧键 emit。各场景均运行 3 个独立 JVM，每个预热与测量各 5 次，每次 1 秒。每批 128 条，各次迭代收发计数一致。见 final/summary.txt、summary-reverse.txt 和对应的 *-15*.json。

| 发送场景与顺序 | 1.4.0 吞吐（批/ms） | 候选吞吐（批/ms） | 分配（B/批，原版 → 候选） |
|---|---:|---:|---:|
| 跨线程完整收发，原版先测 | 30.338 ± 2.169 | 35.447 ± 1.310 | 24044 → 15930 |
| 已有同线程订阅，原版先测 | 70.576 ± 3.691 | 65.387 ± 0.784 | 15617 → 15601 |
| 已有同线程订阅，候选先测 | 69.057 ± 1.103 | 65.257 ± 0.628 | 15633 → 15649 |

**需评审的取舍。** 已有同线程订阅的吞吐分别下降 7.4% 和 5.5%。按批次吞吐折算平均每条增加约 9 ns 和 7 ns，这一换算不能代表端到端延迟。未看到每条新增对象的分配迹象。两种加载顺序的同进程交替测量中，调用线程 CPU 时间增幅差异较大。隔离实验仅替换 EventKey 与 ChannelRegistry 两个类，预存装箱后的类型使同线程 CPU 时间中位数仅减少 0.92% 和 0.78%，未采用这项改动。见 final/paired.log 和 limited.log。现有证据不足以将下降全部归因于类型检查。建议保留错误写入防护，维护者冻结前评估该开销，不作整体提速承诺。

**仍待完成。** 维护者确认接口冻结、性能取舍和业务试点范围。正式候选应在对应提交上通过 API 21、API 35 和完整 CI。本地模拟器及模拟脚本不能替代这两档设备结果。未进行生产签名、上传、发布或公开消费验证。

## 第十四轮设备结果完整性审核

API 21 和 35 的设备脚本增加 connected XML 校验，保留 Gradle、动画恢复和设备检查失败码。库 3 项和示例 28 项的类名及方法名从当前测试源码整理，与上一轮 API 36.1 的原始 runner 日志逐项核对，每项各有一次开始和一次成功。用实际旧版报告核对解析器，库报告的 3 项结构匹配，只有 19 项的旧示例报告被拒绝。脚本回归另行覆盖未更新的报告、数量相同但替换用例、重复、跳过及多份报告。

本轮只涉及验收脚本、测试清单与文档，未更改库、Demo 及设备测试源码。证据位于 `build/verification-2.0/review14/`。API 36.1 沿用第十三轮结果。尚未在 API 21、35 运行本轮入口，保持暂缓发布。

## 第十三轮设备稳定性与发布演练

**审核结论为暂缓发布。** 本地仍为 2.0.0-SNAPSHOT，候选来自未提交工作树。审查证据在 build/verification-2.0/audit13/。没有改正式依赖版本、签名部署或上传。

### SystemUI ANR 复现与处置

- 在 API 36.1 冷启动期间，系统事件日志显示 KeyguardService 等待超过 20 秒，多项系统服务也超时。SystemUI 弹窗占据焦点，首项 Espresso 测试失败后终止该轮，保留 boot-anr.log、boot-window.txt 和 app-device.log。错开本项目构建后再次发生。新入口在运行测试前识别弹窗并退出，原始设置恢复成功，见 serial/。这两次均不计为通过。
- API 21 和 35 脚本共用 compatibility/with-instrumentation-animations.sh，记录和验证三个缩放值，只在 instrumentation 期间关闭动画。没有关闭系统进程或忽略测试失败。CI 模拟器启动器不再预先覆盖原值。失败后先查系统事件和焦点，等待设备恢复或在专用冷启动环境重新运行全套测试。
- 本机使用只读 Phone_API_36_1，启动参数增加 -gpu host -cores 4 -memory 3072，构建与设备测试分开，启动完成并检查前台后再安装。采用同一组 APK，完整 Demo Release 28/28（52.444 秒）和库 3/3 通过。两轮结束均核对 1.0、1.0、null 恢复，系统事件日志未发现 ANR。见 host/。这些条件一起变化，未单独证明某项参数能消除所有系统 ANR。

### 候选与消费者

- 旧校验器接受了重复的 license 和 developer。发布插件 0.33.0 已读取 POM 属性，移除三处重复声明并保留 repo 分发类型。新检查按路径核对唯一节点、依赖范围和 Gradle 变体的坐标、大小与 SHA-256。旧候选在 duplicate-check.log 中按预期失败，修复后 metadata.log 通过。
- 封存的 21 个文件清单 SHA-256 为 e08ec2f900ff2ac4bc7d906bfb0be516a260d554c5a40ab081fcd98a32efc9b7。JAR、AAR、源码、文档和 module 与第十二轮逐字节相同，见 payload.txt。重新核对了六版历史运行记录的类与制品摘要，沿用相同二进制的历史替换结果，见 abi-recheck.txt。
- Kotlin 1.8.22、1.9.22、1.9.25、2.0.21、2.1.0 消费者分别运行 Java 8 并完成 Android R8。额外构建 Kotlin 1.8.22 / compileSdk 33、Navigation 2.4.1 和两档 NavHost。旧 NavHost 的 Gradle 下载遇到 TLS 错误，从 Google Maven 获取原版五个 AAR 和一个 JAR，核对官方 module 所列 SHA-256，在生成的工程中用仅限这些坐标的临时仓库离线运行 assembleRelease 和 verifyLegacy130Identity。见 google.log 和 oldnav.log。
- API 36.1 七组消费者共 62 个阶段通过。默认与旧工具链 Android 各 8 项，Compose Effect 12 项、Policy 11 项，Navigation 2.4.1 为 7 项，两档 NavHost 各 8 项。每组核对本次 runId、同包 UI 和日志，2.8.3 额外确认 animatedWindow=true。见 device-*/。快速接入 JVM 输出 Received Inbox，独立 Android 示例点击一次后显示 INBOX、Inbox、Compose Inbox，见 before.xml 和 after.xml。
- 使用命令行参数临时指定 2.0.0，在独立目录生成未签名的正式坐标本地制品。三个模块元数据和批次名核对通过。两个 AAR 与快照逐字节相同，Core JAR 摘要不同，解包后的 187 个条目内容全部一致。文档、坐标和清单按版本区分。见 production.log、release-payload.txt、production-dry.log。Central 任务只执行 dry-run。
- CI 六组 Python 回归合计 55 项，包括 API 21 的原失败用例、API 35 环境恢复和异常拦截。Gradle 8.7 报告的重复设置 canBeResolved 来自 Kotlin 插件创建 compatibility 源码集，见 metadata.log。保留 Java 8 消费入口，升级 Kotlin 与 Gradle 时复查。

### 单订阅者性能复查

模拟器退出后，用同一工作负载按 1.4.0、候选、候选、1.4.0 的顺序运行 active1。Temurin 17、JMH 1.37，每轮 3 个独立 JVM，每个预热和测量各 5 次，每次 1 秒。每批 128 条，逐批核对实际接收数和内容摘要，并核对每次迭代的收发总数。完整报告和制品摘要见 audit13/*-13.json、*-13.identity.json 和 active-load.txt。

| 顺序 | 制品 | 吞吐（批/ms） | 分配（B/批） |
|---|---|---:|---:|
| 1 | 1.4.0 | 32.441 ± 3.686 | 24,014 ± 50 |
| 2 | 候选 | 32.045 ± 5.946 | 15,840 ± 17 |
| 3 | 候选 | 35.190 ± 1.255 | 15,941 ± 115 |
| 4 | 1.4.0 | 33.079 ± 0.904 | 23,977 ± 8 |

两对吞吐误差区间都重叠，未复现前轮大幅下降，不能据此宣称提速。两次候选平均每批分配比正式版低约 34%，仅限这一工作负载。

### 发布前仍需核对

- 用获授权的专用 API 21 和 35 环境执行完整设备门禁。当前本机可用镜像缺这两档。其他系统的成功不计入这两项。
- 维护者确认正式版本、API 冻结和业务试点范围。针对最终提交检查 PR 和主分支 CI，绑定同一提交的候选、制品清单和报告。未提交工作树的 HEAD 不足以标识受测版本。
- 此处验证不涉及生产私钥、Central 部署和公开消费。各项按发布清单与对应授权分步执行。

## 第十二轮普通发送路径与 API 冻结复核

版本保持 2.0.0-SNAPSHOT。本轮调整普通事件的挂起发送实现，不改三模块公开签名、Demo 界面、Replay 提交顺序或生命周期策略。证据目录为 build/verification-2.0/perf12/。

### 普通发送路径

对 1.4.0 和候选分别做了 12 秒 JFR 采样。两版的单订阅者场景都能采到挂起调用状态和发送结果对象，说明这部分开销并非全部由 2.0 新代码引入。JFR 用于定位，具体分配量以 JMH GC profiler 为准。

优化后 JFR 的前 14 项分配摘要未列出 FlowBusPostResult，仍能看到指标查询和通道身份查询。JFR 的对象采样是加权抽样，不能换算成精确字节数，这个结果只用于确认快速路径的方向。

- 普通 emit 先在当前流上尝试立即写入。首次尝试遇到背压时，继续在同一个流上等待，仍保留发送前采样的订阅数。
- 等待路径不把第一次失败当成 tryPublish 拒绝。取消、异常和真正完成仍分别走原有诊断事件。
- 未开启诊断时，成功发送直接更新指标，不创建 FlowBusPostResult。诊断开启时，先更新指标，再按原流身份通知观察者。
- 保留按事件名和普通或 Replay 模式汇总的计数表，避免同名流重建后丢失历史，也避免将挂起中的旧流结果写到新流。

新增回归测试在优化前后均通过。容量为 1 的通道阻塞第三条消息，随后移除并重建同名流，新流完成一次发送，再登记诊断观察者并解除阻塞。旧收集者按序收到前三条，诊断只看到原流的一次成功，回调读取到累计四次成功和零次拒绝。取消发送、零容量拒绝、重建流身份和指标时序沿用原有测试。

### 定向性能测量

benchmarks/jvm 新增 EmitPathBenchmark，报告单独保存在 build/verification-2.0/perf12/，不混入完整矩阵。JDK 17、JMH 1.37，每项 3 个 fork，每个 fork 预热和测量各 5 次，每次 1 秒。每批发送 128 条并逐条校验接收顺序与数量。

下表每格依次为吞吐量（操作/ms）和分配量（B/操作）。发送场景的一次操作为一批，subscribe 仅登记并取消。原始数值见 perf12/metrics-check.log。

| 场景 | 1.4.0 | 2.0 优化前 | 2.0 优化后 |
|---|---:|---:|---:|
| 已有同线程订阅 steady | 55.00 / 15,601 | 54.97 / 15,633 | 54.03 / 15,617 |
| 登记并取消 subscribe | 559.51 / 1,864 | 596.51 / 1,864 | 308.10 / 1,864 |
| 同线程完整收发 inlineBatch | 24.90 / 28,299 | 23.53 / 28,360 | 12.95 / 28,305 |
| 跨线程完整收发 active1 | 14.61 / 24,088 | 20.93 / 24,050 | 3.44 / 15,959 |

候选结果在本机高负载期间采集，JMH 误差较大，不能据此宣称整体提速。优化后候选的 active1 报告受同一高负载环境影响更明显，因此只保留为诊断记录，未纳入版本结论。任何性能发布结论都应在低负载、交替顺序的环境复测。

随后在主机负载约 3～4 的窗口进行了同一进程交替配对测量，每组 steady 192 批、active1 96 批，检查每组最后一批的发送数、接收数和摘要。稳定同线程场景的中位 CPU 时间变化为 +5.39%，本轮候选内部反向顺序复测为 -0.52%。跨线程 active1 的中位 CPU 时间变化为 -8.72%，反向顺序复测为 -10.07%。配对结果仅反映调用线程的 CPU 时间，不能证明分配量或端到端延迟。原始数据在 perf12/paired-lowload.log、before-cpu.csv 和 after-cpu.csv。

### API 与制品门禁

本轮保持 Kotlin bus[spec]、Java stream(spec)、只读接收端，以及 Android 和 Compose 生命周期适配。awaitAllSubscribed 用于等待共同登记，发送确认和业务回执仍需分别处理。observeWhile 保留实验标记。

- Core 269 项、Android 104 项、Demo 3 项 JVM 测试通过。
- 三模块 apiCheck、Maven 制品校验、Java 8 旧字节码替换、两个独立 Android/Compose 消费工程和 R8、三个 Release lint 通过。
- 会话迁移工程完成 1.4.0 原版、2.0 候选、1.4.0 回退三次运行。
- 本轮新 Core JAR SHA-256 为 3d273df63ab6514e550de16d11f01ecc83a8ae7b31c358313e41f21abecc3202。Android AAR 和 Compose AAR 与第十一轮制品逐字节一致，摘要见 perf12/identity.txt。
- 使用本轮 APK 在专用 API 36.1 模拟器上安装成功，库 instrumentation 通过 3/3。Demo instrumentation 首项开始前出现 com.android.systemui ANR，Espresso 报根窗口 10 秒未获得焦点，随后测试被同一系统状态拖住。该结果没有业务断言失败，不能计为 Demo 设备通过。日志保存在 perf12/app-device.log，设备已停止，现有其他模拟器未操作。
- 直接调用 am instrument 时不会继承 Gradle 的 testOptions.animationsDisabled。API 36.1 曾在动画开启时出现 SystemUI ANR，关闭动画后复测通过。冷启动状态和主机负载也发生变化，无法据此判定唯一原因。API 21/35 脚本现在先记录三个全局动画缩放值，测试前全部设为 0，退出时恢复原值。兼容性脚本回归 9/9 通过。
- 使用修复后的动画预处理在专用 API 36.1 模拟器上重新安装当前 APK，Demo Release instrumentation 完整通过 28/28，耗时 151.027 秒，日志为 perf12/app-device-anim0.log。库 instrumentation 同一制品通过 3/3。测试期间没有 SystemUI ANR，结束后已恢复设备动画设置并关闭专用模拟器。
- 发布前脚本回归 17 项兼容性测试全部通过，包含 API 35 失败传播、候选复用、顺序执行和动画缩放恢复。重新执行的 Core 269、Android 104、Demo 3 项 JVM 测试和三模块 API 检查均通过。
- verifyCentralDeploymentName 输出 io.github.logan0817-FlowBus-2.0.0-SNAPSHOT，releaseToMavenCentral dry-run 通过且未执行上传。当前隔离 Maven 仓库的三份制品、sources/javadoc、POM、Gradle module metadata、Java 8 字节码和 AAR 内容审计通过，摘要见 perf12/artifact-audit.txt。
- API 21 消费者准备阶段在本地完成了 Kotlin 1.8.22 / compileSdk 33 的 Android、Compose 和 Navigation 2.4.1 三份 APK。NavHost 2.4.1 阶段因本机缓存缺少旧版 Compose/Navigation 依赖，访问 Google Maven 时 TLS 握手失败，未把该阶段写成通过。APK 摘要为 android 2ce75be4849847f432b2b4f5b8d41b6d881cc6bbaff1f1c71552554a9abbaf2b、compose 2e0fd739066d8abe17ff93394104346097e7f125c80835f495373cba9f484c82、navigation 772440ebd0fe6e7f19acc6704161ac4439f926e9a321a82f6cd36dd2cae35250，日志位于 perf12/api21-prepare-*.log。

本轮尚未正式冻结或发布 RC。API 21、API 35、物理设备、稳定负载下的性能复测和指定业务项目迁移仍是发布前工作。原有暂存区未改变。

## 第十一轮历史回退与宽屏接入验收

本轮保留 2.0.0-SNAPSHOT。三个库的公开 API 未变，重新构建后的 JAR/AAR 与第十轮逐字节一致。新 Demo 重新打包，独立验证。证据目录为 `build/verification-2.0/rc11/`。

### 公开 API 评审

- 暂保留现有入口。Kotlin 的索引与 Java 的 stream 解析同一份声明。Java 的 Events.replay 使用毫秒，Kotlin 的 replayEvent 使用 Duration。避免再增加同义方法。旧 EventKey 和旧 Android 全局来源用于渐进迁移。
- 共享作用域视图有稳定身份，已取得的 Flow 绑定到取流时的存储。会话切换期间仍在组合中的页面应替换独占来源，不能依靠重组重新取得同名共享视图。[迁移指南](migration-2.0.md)已补充说明。
- 就绪通知、底层接受、业务回执是三个独立信号。保留 observeWhile 的实验标记，暂不承诺其长期签名。正式冻结前仍要验证目标系统和实际业务调用。

### 历史兼容与迁移

对 1.0.7、1.1.0、1.2.0、1.3.0、1.3.1、1.4.0 的 Core 分别编译原版消费者，每一组在 Java 8 上以同一批 class 顺序运行原版、候选、恢复原版。18 次执行全部通过，核对类文件和实际加载的 JAR 摘要。六版 Core、六版 Android 及三版 Compose 的 JVM 符号检查未发现门禁范围内的缺失，1.4.0 公开描述符分别为 557、156、1。另有 11 项 Core 内部 JVM 移除与第十轮相同。参见 `summary.txt` 和 `runtime-*.json`。

新增[会话演练](../compatibility/session-migration/README.md)并接入本地 CI 配置。旧、新、恢复后的旧调用分别编译，在三个独立 JVM 中通过同一套登录通知、进度回放、消费、退出与重进断言。传入内容相同但路径与旧字节码报告不符的候选时，校验按预期失败。参见 `migration.log` 和 `wrong-path.log`。未操作外部业务工程，未触发云端 CI。

### Demo 显示和设备

| Before | After | Why |
|---|---|---|
| 横屏手机首屏仅能看到场景标题 | 窗口宽度达到 720dp 时并排显示试发区、工具和场景 | 可直接进入场景，两列可以分开滚动 |
| 宽屏详情按钮和代码块横跨整个页面 | 在系统安全区域内居中，详情最大宽度 680dp，首页 1080dp | 缩短阅读行长，系统栏仍与窗口背景连续 |
| 手机与宽屏需要一致的操作 | 四个共用布局复用同一套监听器，窄屏保留单列 | 避免重复维护入口和回调 |

[中文深色宽屏](demo/wide-zh.png) · [英文浅色宽屏](demo/wide-en.png)。API 36.1 使用专用手机模拟器调整窗口尺寸和密度，覆盖 1280×800dp、约 811×358dp、320dp 宽配合 1.6 倍字体和默认竖屏。实测手机场景单轮 28/28，平板宽度下首页 3/3。低版本 API 23 的首页 3/3，全局通知收到两个回调。两台模拟器使用同一份调试签名的 Release APK，SHA-256 为 `c8e6a5662b1e554dcfcf449ddb3f8b1fb239959eb23a9089ebc0dfb9c39593a1`。Demo JVM 3/3，Release lint 无问题。

API 23 使用已核对摘要的第十轮消费者 APK 新跑 Android 8 项、Compose Effect 12 项、策略 11 项及新版 NavHost 8 项，均核对本次运行标识、日志和同包界面。API 21、35 镜像缺失，未安装额外系统。物理手机、平板与外部业务迁移仍待验证。

10 张最终 APK 截图的状态栏与标题区取样一致，浅色为 #F3F6F8，深色为 #10171D。原图和像素记录见 `after-*.png`、`home23.png`、`detail23.png` 和 `bars.txt`。

### 最终制品定向性能

关闭本轮模拟器后，依次测量 1.4.0 和本轮候选。JMH 1.37，JDK 17，每项 3 个 fork，各预热和测量 5 次，每次 1 秒。每个操作是 128 条一批。单订阅者包括启动、注册、发送、接收、校验和退出，回放发送没有在线接收者。吞吐与时间来自两次独立模式，分配量取自吞吐模式。

| 场景 | 吞吐（批/ms，原版 → 候选） | 采样均值（µs/批） | 采样 p99（µs/批） | 分配（B/批） |
|---|---|---|---|---|
| 单订阅者 | 32.42 ± 1.81 → 29.34 ± 4.21 | 32.45 → 35.44 | 54.53 → 95.67 | 24,067 → 24,114 |
| 回放发送 | 78.90 ± 1.11 → 79.09 ± 5.32 | 12.76 → 13.24 | 14.70 → 29.34 | 10,280 → 9,256 |

单订阅者吞吐低 9.49%，采样均值高 9.23%。候选三个 fork 的吞吐分别为 27.03、29.14、31.85 批/ms，波动大于原版。候选阶段的主机一分钟平均负载由 3.86 升到 13.40。两组尾延迟均有上升，无法据此区分实现成本与调度干扰。后续在隔离主机上交替运行并采样线程热点。报告、摘要校验及负载记录见 `*-rc11.json`、`*-rc11.identity.json`、`metrics.txt` 与 `load.txt`。

### 最终检查

最初的候选构建日志与性能日志重名。已将性能记录单独保存，另用隔离仓库执行 API、Maven 制品、三个 Release lint 及全量 JVM 检查，Core 268、Android 104、Demo 3 项均通过。复核三个库制品与设备 APK 的 SHA-256。完整日志见 `final-gates.log`，汇总见 `verification.txt`。Gradle 8.7 提示存在面向 Gradle 9 的过时用法，未升级工具链。

## 第十轮会话隔离、性能复核与冻结前检查

### 挂起发送与同名会话

用零容量、挂起溢出的通道挡住第二次发送，旧会话同时保存一条 sticky 状态。永久关闭旧句柄并立即打开同名新会话。在新会话尚未写入时，旧实现的 `peekStickyLatest` 返回了 `previous`，新流的 `peekLatest` 则返回 `null`。旧会话清理要等待发送结束，按名称查询曾直接读到底层表项。

现在 FlowBus 的共享存储查询、通道检查与两类诊断快照统一通过 `activeScopedStore` 查找可用代次。ScopedFlowBus 的旧 peek 复用现有查询，删除独立读取闭包和强转。保留 1.4.0 已有通道检查入口。回归用例验证共享视图、新独占句柄、新流、整体与单会话快照都跳过旧代，读操作不创建存储，旧发送取消后新值仍保留。原有挂起发送、永久关闭与可撤销关闭的时序继续由原状态机管理。

### API 冻结评审清单

本清单记录当前建议，正式冻结仍待验收。参见[发布说明草稿](release-notes-2.0.0.md)。

| 范围 | 拟保持的行为 | 冻结前证据或剩余工作 |
|---|---|---|
| 声明和来源 | Kotlin 索引与 Java stream 等价，只有首次使用才登记。新声明同名同策略，旧双流保留 | API 快照、Java 编译正反例。迁移时盘点旧全局来源及同名双流 |
| 收发和订阅 | 只读视图隔离发布。登记代次、接收回执、关闭来源和取消收集各自独立 | 复核多订阅交集、提前终止、回调取消。observeWhile 继续标记实验性 |
| 缓存和关闭 | TTL 从提交计时，按访问清理。只读查询跳过已永久关闭的旧代。按句柄清理只作用于本代 | 覆盖停留在途的发送、同名重开、逆序恢复和取消。检查旧调用是否依赖按名称删除 |
| Android 和 Compose | 来源与生命周期分开。默认组合 owner、重组身份和回放策略保持稳定 | 检查 API 21、35 和导航组合。普通 Android 不引入 Compose UI |
| 兼容性与交付 | 支持的旧描述符不丢失，文档依赖与源码同版 | 最终固定源码后重跑历史矩阵、目标设备、独立消费者和业务迁移回退。区分 API 快照与其他 JVM 符号 |

### 性能检查

对照 1.4.0，每个操作是 128 条一批。单收集者场景包含注册、协程调度、发送、接收、校验和退出。回放发送没有活跃收集者。

- 修改前对第九轮制品运行定向 JMH，3 个 fork、5 次预热和 5 次测量，每次 1 秒。单订阅者吞吐下降 56.5%，独立采样均值却降低 66.7%。回放吞吐下降 7.3%，采样均值降低 50.4%。不同时间窗口的结果方向不一致，主机一分钟平均负载从 8.51 升至 17.47。回放吞吐测量的分配从每批约 10,280 B 降至 9,256 B。
- 本轮修复后的制品与正式 JAR 放入独立类加载器，复用同一 Workload 和协程运行时。共 6 个 JVM，两种加载次序各 3 次。每场景预热 25 轮，再做 64 轮 ABBA / BAAB 配对，分别读取单次取样窗口的墙钟时间和调用线程 CPU 时间。以每轮两次窗口的均值比计算差值，再取每个 JVM 的中位数。单订阅者每个窗口 96 批，回放发送 512 批。
- 单订阅者的批耗时中位差范围为 −1.43% 到 +5.88%，调用线程 CPU 差为 −1.36% 到 +14.87%。回放发送耗时为 −6.76% 到 −1.74%。调用线程 CPU 不包含 Default 工作线程。未稳定重现数倍延迟，尚无法排除较小的开销。隔离主机全场景对照与热点采样仍待完成。

### 本轮本地验收

第十轮证据放在 `build/verification-2.0/release10/`。修改前失败用例见 `isolation-before.xml`。定向 JMH 见 `metrics.txt`、身份文件与原始 JSON。最终制品的交替对照见 `Paired.java`、`Reversed.java` 与 paired、reversed 各三份 CSV。开发制品摘要及体积见 `size.txt`。

- Core 268、Android 104、Demo 3 项单测通过。API 检查、三个 Release lint、Java 8、R8、Maven 元数据和 1.4.0 旧字节码替换与回退通过。受支持的公开描述符 557、156、1 均无删除，Core 的其他 JVM 移除仍为 11 项。独立探针回收了跟踪的 224 个对象。
- Core JAR 为 348,370 B，Android AAR 为 131,931 B，可选 Compose AAR 为 26,160 B。与正式版分别相差 +90,106、+9,381、+9,955 B。仅可选模块增加 Compose UI 运行时依赖。以上为压缩制品大小，应用安装体积受 R8、资源裁剪和共享依赖影响。两个 AAR 均声明 minSdk 21。
- CI 的 consumers 在核对封存制品后执行快速开始，校验依赖、双语片段、独立 JVM 的实际回执和 Android 构建。生成器加入双语分歧及双语文档同时引用旧版本的失败测试。本地兼容脚本顶层 16 项通过，独立工程输出 `Received Inbox`。未触发云端任务。
- Kotlin 1.8.22（compileSdk 33）、1.9.22、1.9.25、2.0.21、2.1.0 的 Core 与 Android 消费者均通过。额外四组以及 Compose 1.7.8 与 Navigation 2.8.3 的 NavHost 构建在隔离仓库生成的三个 JAR/AAR 均与本轮候选逐字节一致。
- API 36.1 的库 instrumentation 3/3，Demo Release 单轮 28/28，耗时 419.853 秒。使用调试签名，APK SHA-256 为 `fda087c62a4b3d4f498f340af691a9ef857a8171a1be8b221c42bd66192f6e52`。尚未在 API 21、35 或物理设备上执行本轮回归。

- 同一模拟器上，独立 Android 8 项、Compose Effect 12 项、策略 11 项、NavHost 8 项全部通过。文档工程点击一次，Fragment、Java、Compose 三个接收方均从等待变为显示 Inbox。结果及运行标识见 `summary.txt`。

### Demo 显示复核

本轮沿用现有主题，查看同一 APK 的中文竖屏截图，未改页面布局。浅色登录页软键盘弹出，第一次返回收起键盘。核对实际焦点并回到首页后续采诊断与指南页。截图验证与单轮设备测试分开记录。

| Before | After | Why |
|---|---|---|
| 历史反馈为黑色状态栏与页面割裂 | 10 页浅色状态栏和标题区取样均为 `#F3F6F8`，10 页深色均为 `#10171D` | 逐页确认系统栏与标题区连续，同时检查时钟图标对比度 |
| 只看发送结果无法判断接收情况 | 发送一次后，独立会话 A / B 计数为 1 / 0，接入指南的三个接收方各为 1 | 用实际回调核对隔离与分发 |

完整截图见证据目录下的 `light-*.png` 与 `dark-*.png`，前台页面和取样值见 `pages.log` 与 `bars.txt`。横屏、平板及其他语言未在本轮复测。

## 第九轮公开入口与首次接入

### API 评审结论

| 用途 | 新项目推荐 | 兼容与边界 |
|---|---|---|
| 声明 | Kotlin 用 event、signal、replayEvent。Java 用 Events.event、Events.signal、Events.replay | 旧 EventKey、EventChannel 和按类型扩展继续支持。Kotlin 优先用 Duration，Java TTL 使用毫秒 |
| 解析来源 | Kotlin 用 `bus[spec]`，Java 用 `bus.stream(spec)`。Android 分别用 `activity.eventBus` 和 `FlowBusJava.eventBus(activity)` | 早期快照的 Java 调用方须迁移 get 和 EventSourceAndroidKt.getEventBus。两个 JVM 入口保留并标为 synthetic。正式版 1.4.0 没有这些入口 |
| 生命周期 | 接收端获得 asSource()。协程和页面使用 observe，组合使用 FlowBusEffect | observeWhile 保留实验标记。Android 来源的 ViewModelStore 和观察者的 Lifecycle 可分别指定。旧 Android 全局仍用 legacyGlobal 过渡 |
| 发送与就绪 | 按背压需求选择 tryPublish 或 emit。需要确定先后顺序才用 awaitSubscribed 或 awaitAllSubscribed | 发送结果与登记均无法确认业务处理。回放和持久状态分开管理 |
| 会话 | 共享名称用 scope，独占句柄用 openScope | 保留 1.x 的 scoped，避免破坏已有调用。按名称移除与按代次移除分开验证 |

本轮仅为 Java 补齐 Android 来源入口，保留 1.x 正式接口和 Kotlin 用法。针对同名异型事件，新声明的只读查询和发布都会在首次冲突时给出作用域、名称和已绑定类型 → 请求类型，异常不输出事件内容。修复前的行为和 Java 重复入口验证见 `repro.log` 与同目录的两份测试 XML。接口可供业务试用，暂缓冻结。仍待外部业务升级与回退、API 21/35 设备和低负载性能复核。

### 从文档接入并验证

[快速开始](quick-start-2.0.md) 与[迁移指南](migration-2.0.md) 分开维护。运行[文档消费者生成器](../compatibility/prepare_quick_start.py) 会比较中英文代码和依赖，并在 `build/quick-start-consumer/` 下生成独立工程。仅对可信工作树中的示例执行构建。使用本地快照仓库时可从项目根目录复验。

```bash
./gradlew publishToMavenLocal "-Dmaven.repo.local=$PWD/build/flowbus-local"
python3 -B compatibility/prepare_quick_start.py
./gradlew -p build/quick-start-consumer "-PflowbusRepo=$PWD/build/flowbus-local" :jvm:run :app:assembleDebug
```

JVM 应输出 `Received Inbox`。Android 测试 APK 位于 `build/quick-start-consumer/app/build/outputs/apk/debug/app-debug.apk`。测试宿主只提供验证入口，安装后可用 `adb -s SERIAL shell am start -W -n example.titles/.ExampleActivity` 打开。点击 Send title 后，Fragment 按钮、Java TextView、Compose 三处应同时显示 Inbox。该宿主独立于正式 Demo，不加入根工程和发布制品。

### 第九轮本地结果

- 本地证据位于 `build/verification-2.0/adoption9/`。Temurin 17.0.18、Gradle 8.7、Kotlin 1.9.25。Core 候选 JAR 的 SHA-256 为 `84f5466c1fd24b6a9aa0314afdaa1af199403aa206f91b022a52aec9d75ecaed`。
- apiCheck、Core 267、Android 104、Demo 3 项单测通过，无跳过。三项 Release lint、示例 Release 构建、隔离 Maven 元数据、Java 8 消费者、1.4.0 原版 → 候选 → 原版及 Android、Compose R8 构建通过。1.4.0 三模块的 557、156、1 个公开描述符没有删除。Core 的 11 项其他 JVM 变化与第八轮一致。
- 独立工程直接使用文档的设置、依赖和源码。JVM 按预期退出。API 36.1 上一次点击前后的应用 UI 层级分别为 SEND TITLE / Java waiting / Compose waiting 和 INBOX / Inbox / Compose Inbox。修正生成工程重复加载插件的警告后重新构建，APK 与设备实测文件逐字节一致。另有 Android 消费者 8、Compose 效果 12、策略 11 个阶段通过。核对了安装报告、运行标识、前台 UI 和 APK 摘要。
- 证据包括 `quality.log`、`package.log`、`guideFinal.log`、`before.xml`、`after.xml`、`device.log`、`summary.txt`。本轮未跑完整 Demo 与库设备用例、导航、其他历史版本、额外编译器矩阵、JMH 或实体设备。上一轮相关数据不代表本轮新制品。

## 第八轮并发关闭、资源释放与回退

本轮保留 2.0 公开 API。Core 候选 JAR 的 SHA-256 为 `e0a74578512c7dd50eafcb5d4f29d5dd12c288996a405f7fdf0e3d5b815caee8`。证据根目录为本机 `build/verification-2.0/reliability8/`，下述最终结果位于其 `final/` 子目录。根目录保留中间版和故障记录。

### 并发和资源

- [FlowBusScopeCloseTest](../flowbus-core/src/test/java/com/logan/flowbus/core/FlowBusScopeCloseTest.kt) 固定 Job 已登记、绑定句柄尚未保存的窗口。此时启动可回滚的关闭再取消等待，旧实现返回可用句柄，却解除了生命周期绑定。修复前的失败见 `repro.xml`。现在只有句柄已永久关闭或清理任务已被领取，才会在登记结束时直接解除绑定。
- 关闭时将清理任务交给唯一执行者并清空句柄上的引用。独立 JVM 用强引用保留总线、父 Job、已关闭句柄、流和已终止订阅，跟踪 32 组各 7 个对象。第七轮 JAR 有 32 个已脱离的 store 留存，最终版的 224 个跟踪对象均进入引用队列，覆盖 store、未保留的关闭句柄、订阅和诊断回调捕获对象、关闭或消费后的历史值。见 `retention-api7.log`、`final/RetentionProbe.java` 与 `final/retention-final.log`。此结果只说明被测引用路径。已持有的 Flow 仍由接收方取消，TTL 仍按访问清理。
- [FlowBusScopePublicationRaceTest](../flowbus-core/src/test/java/com/logan/flowbus/core/FlowBusScopePublicationRaceTest.kt) 用四个线程将发布固定在提交与操作退出之间，交替由 Job 完成或显式关闭旧会话。重开同名会话并发布后才允许旧操作退出。逐轮核对实时顺序、旧历史清空、新代次身份和新历史、订阅数及最终注销。常规测试 100 轮，另外直接加载最终 JAR 重复 100 次，共额外 10,000 轮、40,000 次旧会话发布，见 `stress.log`。

### 兼容与回切

- [二进制消费者](../compatibility/core-binary-consumer/README.md) 在原有两次运行后增加原版回切。对 1.0.7、1.1.0、1.2.0、1.3.0、1.3.1、1.4.0 分别用原版编译，Java 8 的三个独立进程加载原版、候选、原版。核对类来源、消费者字节码和制品摘要。六组共 18 次运行通过，报告含 `rollbackRun`。
- 中间版的回放记录移到顶层，导致 1.0.7 和 1.1.0 的严格 JVM 检查各报两个旧伴生对象方法签名缺失。保留原检查器和规则，恢复 `FlowBusStore.StickyValue` 嵌套类型名，历史逻辑仍由 ReplayHistory 管理。六档 Core、六档 Android 和三档 Compose 符号检查通过。对照 1.4.0 的 557、156、1 个支持范围内的描述符均无删除。Core 仍有 11 项其他 JVM 变化，涉及内部诊断、通道绑定及历史快照。旧 Android、Compose 的静态检查无法证明所有历史 APK 行为。见 `matrix-summary.txt`、`runtime-*.json` 与 `*-abi.json`。
- 另在隔离工程 `final/drill/` 用同一组断言验证账户会话。在 1.4.0 使用 EventKey，切换到 2.0 绑定流，再同时还原旧调用和旧 JAR。三次独立编译和进程启动均验证离线普通事件不补发、就绪后接收、同步进度回放与消费、Job 完成和同名重开无旧历史。见 `drill.log`。未修改外部业务项目，真实业务升级、状态恢复和回退仍待验收。
- Temurin 17.0.18 与 Gradle 8.7 下 `apiCheck` 通过。Core 265、Android 103、Demo 3 项单测均无失败、错误或跳过。三个模块的 Release lint、本地 Maven 元数据、Java 8 消费者、Android 和 Compose R8、Release APK 与测试 APK 构建通过。见 `quality.log`、`package.log`、`apk.log`。额外四档 Kotlin 编译器矩阵属于第七轮记录，本轮使用 Kotlin 1.9.25。

### 定向性能对照

[基准工程](../benchmarks/jvm/README.md) 的 BusBenchmark 每批 128 次，比较新旧版本相同的旧入口。Apple M1、Temurin 17、JMH 1.37、512 MiB 堆、3 个 fork，每个 fork 预热和测量各 5 × 1 秒。首轮使用本轮最初对固定正式 JAR 测得的 1.4.0 数据和修改后的最终候选数据，两者之间有中间版测量和构建。复测用最终版先跑，随后跑 1.4.0。两次都核对基准源码和运行制品的摘要。下表两列均按 1.4.0 → 2.0 顺序展示，吞吐单位为批/ms，采样均值单位为 µs/批。

| 场景与轮次 | 吞吐 | 采样均值 |
|---|---|---|
| 无订阅者 | 175.91 ± 32.25 → 180.62 ± 15.97 | 5.55 → 5.75 |
| 回放发送 | 76.43 ± 5.59 → 73.33 ± 10.97 | 12.46 → 13.98 |
| 回放发送复测 | 78.42 ± 1.21 → 68.50 ± 12.63 | 12.49 → 30.49 |
| 单订阅者 | 32.18 ± 3.14 → 30.61 ± 1.40 | 31.80 → 82.80 |
| 单订阅者复测 | 18.04 ± 10.68 → 31.62 ± 1.89 | 28.37 → 214.22 |

- 中间版回放发送的吞吐模式分配约 11,304 B/批。提交状态的唯一写入方已在同一历史锁内，改用 volatile 字段供锁外读取，移除逐条分配的 AtomicBoolean。两次最终对照均为 10,280 → 9,256 B/批，每次发送平均少约 8 B。
- 单订阅者包含协程调度、订阅建立、128 次真实接收、校验与取消。最终候选两轮采样均值都偏高，回放发送复测吞吐下降 12.7%。本机同时有其他工作负载，复测期间一分钟负载均值从 10.91 升到 16.25 再降至 6.55。吞吐快慢关系随轮次变化，不能认定性能持平、稳定提速或已查明回退原因。发布前应在空闲、可控的同一环境复测这两个场景并检查慢样本。详情见 `metrics.txt`、`reverse.txt`、`load.txt` 和对应的 JSON 与 identity 文件。本轮没有覆盖完整三组基准或 Android ART 性能。

### 设备与公开 API 评审

- API 36.1 使用独立只读模拟器，Compose UI 1.7.8 和 Navigation 2.8.3 组合要求真实动画窗口。NavHost 8、Android 8、Compose 效果 12、策略 11 个阶段通过。NavHost 首次运行被系统无响应提示遮住，保留失败目录。恢复后用同一 APK、新运行标识核对日志与前台页面。库 instrumentation 3 项通过。见 `device-*/`、`resume.log`、`library.log`。
- Demo Release APK 使用本地调试签名，SHA-256 为 `b6aa69fd51a992345e70107a0249f110559044e9b873f0431bd07d586d5502a9`。中间版首页跳转测试出现一次诊断页销毁超时，最终版以原有时限通过。最终版首次运行完成 15 项后模拟器宿主进程在 gRPC 回调中异常退出。新只读实例关闭 WiFiPacketStream 与 Uwb，完整运行 28 项，25 项成功。系统无响应弹窗遮住前三项，均报 RootViewWithoutFocusException。恢复焦点后同 APK 单独复测这三项，3/3 通过。按类名与方法名核对共覆盖 28 项，未取得一次运行全绿的结果。5 份 APK 摘要复核一致。见 `app-first15.log`、`recovered-tests.log`、`recover-screen.png`、`retry-tests.log`、`targeted.log` 和 `apks.sha256`。
- **冻结建议**　可将当前的事件声明、来源、收发、回放和订阅等待接口作为 2.0 候选进行业务验证，暂缓正式冻结。`observeWhile` 保留实验标记。业务评审需明确全局来源映射、按名称或按句柄清理、调用者持有订阅和进程重启后历史失效的边界。未执行 API 21、35 或实体设备验收，未复测旧版 NavHost。发布前还需完成真实业务升级与回退、低负载性能复核和目标设备验证。

## 第七轮公开 API 与会话安全

围绕第六轮调用方进行评审。新增一个挂起函数，扩展现有信号工厂，保留单订阅代次、旧 Android 全局来源与历史接口。未新增会话管理类，也未把取消旧 Flow 收集者的责任转交给来源。旧入口保持可用，迁移按事件分组进行。本轮没有冻结 2.0 API。

| 问题与复现 | 修改和约定 |
|---|---|
| 先等待 A 再等待 B。A 停止后 B 才启动，逐个等待也会结束 | [awaitAllSubscribed](../flowbus-core/src/main/java/com/logan/flowbus/core/EventSubscription.kt) 同时观察所有登记状态，复核每个登记对象的代次和任务状态。任一订阅提前结束会唤醒等待者并保留原始失败。取消等待不取消订阅，不承诺返回后的业务送达。 |
| 旧独占句柄关闭后同名作用域重建。再次传入旧句柄清理，新会话的回放被删除 | [removeScope](../flowbus-core/src/main/java/com/logan/flowbus/core/FlowBus.kt) 仅关闭本总线登记的同一独占句柄。外部总线句柄与旧句柄无效。字符串和普通命名 owner 仍按名称清理。这是与 1.x 有差异的行为，见[清理会话](migration-2.0.md#清理会话)。 |
| 同一个信号通过泛型 EventSpec 绑定后，SignalStream 变为普通流，视图相等性改变 | 泛型入口保留信号和回放的专用实现，避免仅由绑定方式切换引起的重订阅。静态类型仍由调用方声明决定。信号新增 buffer、overflow 参数，保留 Java 和 Kotlin 单参数调用。 |
| 同名声明冲突只指出字段，难以核对继承的默认值 | 首个冲突字段同时报告已绑定与请求的值。TTL 使用纳秒，缺省为 none。异常不含事件内容。 |

登录、后台任务、全局事件和接入指南使用组合等待。Java 返回的 EventSubscription 可交给 Kotlin 协程一起等待，Java 不需要阻塞主线程。Compose 使用原有 onSubscribed。独立会话示例把流收集和关闭放在同一任务内，退出时取消任务，由 finally 关闭该次句柄。演示操作仍在主线程串行发起。

### 第七轮验证

- 环境为 Temurin 17.0.18、Gradle 8.7。先用回归测试复现旧行为，记录为本机 `build/verification-2.0/api7/` 下的 `core-before.xml`、`android-before.xml`、`stale-before.xml`。修复后的 `apiCheck` 和重新执行的 Core 263 项、Android 103 项、Demo 3 项单测通过，失败、错误与跳过均为 0。新增 API 的 Dokka 页面已随制品生成。
- 通过三个模块的本地 Maven 元数据检查、Java 8 消费者、1.4.0 旧字节码替换、Android 与 Compose 独立消费者 R8 和三项 Release lint。Core JAR 的 SHA-256 为 `517d61656971cd70cdbec1ea31afc05f066d4bbbd3d796a06c16a9f4bd1d16a3`。与 1.4.0 对照，Core、Android、Compose 的 557、156、1 个受支持公开描述符无删除。Core 的 26 处其他 JVM 移除与第四轮列表一致。符号检查不能验证行为兼容。
- API 36.1 临时模拟器启动时系统界面出现无响应提示，选择等待并确认已返回桌面后才执行验证。Android 消费者 8 个阶段、Compose 效果 12 个阶段与策略 11 个阶段的运行标识、前台页面及日志一致。库 3 项和 Demo 28 项设备测试通过。5 份 APK 在运行后复核摘要一致。Demo 使用本地调试签名，APK SHA-256 为 `5a295aed69e267b8bb3d1e0f4a9981058824d8024716ca149e277ce4e05b2c74`。
- Kotlin 1.9.25 为主构建版本。另用 1.8.22、1.9.22、2.0.21、2.1.0 运行 `verifyMavenLocalCoreConsumer` 和 `verifyMavenLocalConsumer`。每档的 Java 8 Core 运行和 Android R8 构建均通过，独立目录中的 Core JAR、Android AAR 逐字节等同于主验证制品。额外四档未单独运行设备测试。
- 证据包括 `quality.log`、`platform.log`、`*-abi.json`、`device.log`、`library.log`、`app-tests.log`、`apks.sha256`。本轮未复跑 API 23、实体设备、API 21/35、NavHost 与正式性能对照。实际业务升级回退和发布候选评审仍待完成。

## 第六轮业务示例与真实接入

本轮改动集中在 [app](../app)。保留 ViewBinding 页面，接入指南单独嵌入 ComposeView，使用项目已有的 Compose UI 和编译器版本。三个库的发布依赖和公开 API 均未改动。所有流程使用本机模拟数据，页面重建指同一进程内的 Activity 重建，未提供进程重启后的状态恢复。

| 场景 | 之前 | 本轮行为与验证重点 |
|---|---|---|
| 独立会话 | 缺少同名事件在不同会话间的对照 | 两间聊天室在同一总线上分别打开独占作用域。退出时先取消并等待订阅结束，再关闭会话。重开 A 后 A 归零，B 保持计数。 |
| 登录流程 | 依赖旧的延时发送，回调直接引用 Activity | 在 ViewModel 内等待注册和登录的订阅登记。注册成功触发登录，直接登录跳过注册。密码只在界面判空，禁止随控件保存。 |
| 后台任务 | 指令在会话内发送，回执经全局事件按名称筛选。Worker 完成就显示成功 | 两个处理组件和回执监听器都就绪后开放发送。按本次任务编号接收结果，拒绝重复和过期回执，等待两方完成。时间线展示相对耗时与回执发送线程。 |
| 全局事件 | 单个回调显示刷新结果 | 一次模拟登录触发个人资料和收件箱两个订阅，两份回执齐全后更新状态。只展示最新一次操作。 |
| 接入指南 | 三个静态片段 | Kotlin、Java 的 Runnable 与 FlowBusEffect 同时监听一个信号，三个回调独立计数。代码可复制到剪贴板。下方说明 Android 旧全局来源与 Core 全局来源的迁移区别。 |
| 事件诊断 | 逐行读取最近 40 条记录 | 可筛选投递问题和隐藏通道详情。切换筛选保留原始元数据，清空后不再显示旧记录。 |

实现入口见 [会话](../app/src/main/java/com/logan/flowbusapp/SessionCaseActivity.kt)、[登录](../app/src/main/java/com/logan/flowbusapp/login/event/LoginComponent.kt)、[同步](../app/src/main/java/com/logan/flowbusapp/nonui/NonUiCaseViewModel.kt) 与 [接入指南](../app/src/main/java/com/logan/flowbusapp/DecisionGuideActivity.kt)。

### 第六轮验证

在同一份本地调试签名的 Release APK 上检查，SHA-256 为 `85c7725183552a39a89916e3e5dda11b360f4060796b4a80cf833f773f546732`。测试 APK 和应用 APK 的摘要在设备测试后均已复核。

- 通过项目 Wrapper 和 Temurin 17 执行 `:app:assembleRelease :app:assembleReleaseAndroidTest :app:lintRelease :app:testDebugUnitTest -Pflowbus.verification.freshTests=true --console=plain --continue`。R8、Release 构建、Lint 和 3 项 Demo 单元测试通过。初次 Lint 报告两处英文计数可能需要复数形式，改为标签在前，计数在后。201 个中英文可翻译文案的键与格式参数一致。
- API 36.1 临时模拟器通过 28 项 Release 设备测试。新增会话隔离与重开、登录中重建、同步中重建与再次发起、三种接入方式重组和重建测试。既有用例补查双订阅、直接登录跳过注册和诊断筛选。
- API 23 临时模拟器抽查英文首页、接入指南、模拟注册登录、同步完成及 320dp 宽度和 1.24 倍字体的会话页面。两台模拟器分别验证接入指南退到后台后再次发送，三个计数均从 1 变为 2。共 16 张含系统栏的截图取样，状态栏与标题区浅色均为 #F3F6F8，深色均为 #10171D。
- 本地证据在 `build/verification-2.0/demo6/`，见 `polished.log`、`polished-tests.log`、`polished.sha256`、`api23-bars.txt` 和 `final-bars.txt`。本轮未复跑库兼容矩阵、实体设备、API 21 和 API 35。当前仍是开发快照。

[独立会话](demo/session-zh.png) · [深色会话](demo/session-dark.png) · [同步时间线](demo/sync-zh.png) · [注册与登录](demo/login-zh.png) · [接入指南](demo/guide-zh.png) · [深色指南](demo/guide-dark.png)

## 第五轮示例应用与接入体验

第五轮在 [app](../app) 中直接运行 2.0 的源码。保留原生 Android View 和 ViewBinding，沿用 AppCompat 的昼夜主题。当时的 Compose 示例仅在[独立消费工程](../compatibility/compose-consumer/)运行，第六轮已接入应用。

| 页面 | 操作与预期结果 |
|---|---|
| 首页 | 首次登记后才启用发送按钮。每次实际收到信号时更新次数。进入其他示例再返回，单击仍只增加一次。 |
| 全局事件、页面通信 | 对照触发和接收时间。切换到页面通信后，可以只刷新 Fragment，也可以通过宿主的 eventBus 通知 Activity。 |
| 回放与过期 | 在同一 Activity 作用域内分别保存工具栏状态和有效期 10 秒的记录。重建页面后，限时记录自然过期，工具栏状态仍可回放。 |
| 命名通道、后台任务 | 相同的字符串类型按名称隔离。后台任务通过独占作用域下的两个实际登记通知判断就绪，作用域随 ViewModel 结束。 |
| 登录流程 | 虚构账号可用于模拟注册和登录。密码只在本地检查是否为空。 |
| 事件诊断 | 显示当前流的总线、存储、流 ID 和订阅数。可触发四种情况，查看最近 40 条元数据或清空记录。 |
| 接入指南 | 通过同一信号对照 Kotlin、Java 与 Compose 片段。可以长按选择代码。 |

所有页面共用 `DemoWindow.kt`。窗口和内容使用同一背景，根布局统一避让系统栏、刘海与输入法。API 21、22 使用深色主题以适配白色状态栏图标，API 23 至 25 的浅色页面保留深色底部导航区。API 23 首次打开详情时，可选中的代码块曾抢占焦点并把说明滚出视口。现由内容容器接收初始焦点，手动长按仍可选中代码。

本轮仅改动示例及配套文档，验证针对本地调试签名的 Release APK（SHA-256 为 `48dea2ba72e58a6a583b8df4cb18c6eef64d2b05e3cc8dd3a5befb80b2609f92`）。

- 使用 Temurin 17、Gradle 8.7 执行 `:app:assembleRelease :app:assembleReleaseAndroidTest :app:lintRelease :app:testDebugUnitTest -Pflowbus.verification.freshTests=true`，构建、Lint 和 2 项单元测试通过。
- API 36.1 模拟器通过 24 项设备测试，复核中英文、切换深色模式、320dp 宽度和 1.24 倍字体。API 23 模拟器复核了首页、详情初始位置及代码选择菜单。两台模拟器安装的应用摘要相同。
- 截图取样显示，状态栏和标题区域的浅色底均为 `#F3F6F8`，深色底均为 `#10171D`。保留[浅色首页](demo/home-zh.png)、[深色首页](demo/home-dark.png)、[回放](demo/detail-dark.png)和[诊断结果](demo/inspect-zh.png)供对照。
- 本地验证记录位于 `build/verification-2.0/demo-v2/`，包括 `final.log`、`release-tests.log`、`release-bars.txt` 和 `release.sha256`。实体设备、API 21 和 API 35 尚未验证。

## 第四轮回放内核与诊断

**使用变化。** 发送端、只读源和指定回放模式的视图都能调用 `diagnosticChannel()`。查询不会创建流或开启监听，按需为当前流分配与诊断通知共用的进程内身份。已取得的旧 Flow 仍可能绑定到旧代次。对照方法见[迁移指南](migration-2.0.md#对照收发两端的流身份)。

| 变更 | 约束和回归 |
|---|---|
| 回放历史 | `ReplayHistory.kt` 管理发布顺序、提交时间、TTL、清理代次与历史快照。每条回放流仍用同一个监视器协调发布与快照，延后恢复和重入逻辑保留在 `FlowBusStore`。容量为 1 时不创建 TreeMap。 |
| 发布结果 | 普通与回放的 tryPublish 和 emit 共用结果、指标和诊断记录逻辑。继续使用实际发送时的流，保留拒绝、挂起取消和异常的区分。 |
| 同步取消 | 先复现 Started 观察器同步取消后仍执行就绪回调，再在观察器返回后检查收集上下文。普通与回放均核对无就绪通知、无值、同一订阅 ID 的取消结束记录以及零残留订阅。 |
| 流身份 | 复核未知作用域、仅有另一分流、旧 Flow、清空历史、移除重建、同名作用域重建、跨实例和独占句柄关闭。Java 和 Kotlin 独立消费工程均调用新增方法。 |

本轮 Core JAR SHA-256 为 `ea876cc8ac97855b380a77b305bee623048bb4a9305a480fccb114fd23f1153c`。使用 Temurin 17、Gradle 8.7 和隔离仓库 `build/verification-2.0/kernel-maven/` 生成候选。

- `:flowbus-core:apiDump :flowbus-core:test` 及后续 `apiCheck :library-android:testDebugUnitTest :app:testDebugUnitTest` 通过。Core 259 项、Android 101 项、Demo 2 项，共 362 项，无失败或跳过。
- 三项 Release Lint、Maven 元数据、Java 8、1.4.0 旧字节码替换、Android 和 Compose 独立消费工程 R8 通过。相对 1.4.0 的 557、156、1 个受支持公开描述符均保留。Core 另有 26 处内部描述符移除，相比第三轮增加的 20 处分别来自回放类型迁移 19 处和诊断会话启动参数 1 处。
- API 36.1 临时只读模拟器通过 Android 8、Compose Effect 12 和策略 11 个检查阶段，均核对运行标识、日志和前台界面。库 3 项、Demo Release 22 项设备测试通过。核验 5 份 APK 摘要后关闭模拟器。
- `selfCheck`、`selfCheckDiagnostics` 和 EventStreamBenchmark、DiagnosticsBenchmark 的 JMH 冒烟验证通过。已核对 `benchmarks/jvm/build/reports/kernel-smoke.identity.json` 的候选和报告摘要。该结果仅作功能与负载检查。
- Dokka 下载 Kotlin 和 Android 外部文档索引时出现警告。已确认 Core 文档包包含新增方法页面，外部链接完整性未验证。

本机日志位于 `build/verification-2.0/`，包括 `kernel-cancel-before.log`、`kernel-identity.log`、`kernel-replay.log`、`kernel-platform.log`、`kernel-smoke.log`、`*-kernel-abi.json` 和 `kernel-device.rNDXcg/`。API 21/35 镜像仍缺失，本轮未执行额外 Kotlin 与导航组合、完整历史版本矩阵、正式性能对照或外部业务回退。

## 第三轮公开 API 与生命周期复核

本轮候选为 `2.0.0-SNAPSHOT`，Core JAR SHA-256 为 `94ebaabd6cd14a4c7c9bf82395043aa82cba1d07486e74505067c65faccc213c`。以下验证针对本轮源码和隔离仓库 `build/verification-2.0/review-final-maven/`。

| 场景 | 调整与核验 |
|---|---|
| 协程订阅归属 | 自定义 CoroutineScope 缺少 Job 时，旧实现仍能启动独立订阅。回归测试先复现，再验证 observe 与生命周期适配共用的启动入口会在创建收集任务前同步拒绝，未知共享作用域未登记。已取消的父任务仍返回可观察终止状态的句柄。 |
| Java 无参信号 | 同一份 Java 8 代码在第二轮制品上无法将只读信号和 Runnable 传给 observe。本轮接收 EventSource<Unit>，保留可写信号的源码用法。真实消费工程编译两种调用，生命周期测试检查激活前、激活后和取消后的投递。使用旧开发版 Runnable 重载的字节码需重新编译，正式 1.4.0 无该方法。 |
| 同名声明冲突 | 按 mode、replay、buffer、overflow、ttl 的顺序报告第一个不匹配字段。用例核对事件名、作用域、字段和原历史，确认错误不包含业务值。类型冲突仍单独校验。 |
| Compose | 在既有 12 个效果阶段内核对新入口。仅更新回调不重订，切到 NONE 后只收新值，切换总线后旧来源订阅数归零，切到 ALL 后按顺序回放新来源中的 40 和 41。 |

本轮重新执行 apiCheck、Core 256 项、Android 101 项、Demo 2 项，共 359 项单测无失败或跳过。三项 release lint、Maven 元数据、Java 8 运行、Android 与 Compose 独立消费者 R8、1.4.0 Core 旧字节码替换通过。三模块对照 1.4.0 的受支持公开描述符无删除，Core 仍有 6 处内部差异。构建与符号报告位于 `build/verification-2.0/` 下的 `review-final.log` 和 `*-review-final-abi.json`。失败复现见 `review-job-before.log` 和 `java-review/fast-maven.log`。

首次验证在回调更新后的切换阶段超时，失败记录保留在 `review-device.ws3AUy`。验证代码改用 onSubscribed 通知等待重新登记，旧来源退出检查按帧让出主线程。保留 30 秒超时和逐条投递断言。复测使用相同的三模块制品和重新构建的 Compose 独立消费工程。

API 36.1 临时模拟器通过 Android 8 个阶段、Compose 效果 12 个阶段及策略 11 个阶段，每次均核对运行标识、日志与前台页面。库 3 项和示例 release 22 项设备测试通过。设备记录位于 `build/verification-2.0/review-device.M03jXj/`。

尚未在本轮候选上执行 API 21 和 35、额外 Kotlin 编译器与导航组合、更早版本完整矩阵、正式性能对照和外部业务回退。前两轮数据仅对应各自的制品。

## 第二轮开发与验证

本轮沿用 2.0.0-SNAPSHOT，Core JAR SHA-256 为 `6c34a423c66656a23d7940617ae62b23c93763b7af2571ca361c0dff3197c343`。第一轮使用了不同的 Core JAR，历史结果单独列在下节。

- 新入口的 tryPublish、emit 和 flow 使用本次登记直接返回的有效策略。旧入口与新入口共用后续实现，发一次只更新一次统计。每次都向当前 store 查询登记。同一个不可变声明可复用已核对的策略，其他声明仍比较类型、模式、配置与 TTL。没有在句柄中缓存具体流或共享 store。
- 逆序恢复测试让第 4 条先提交，第 3 条晚 5 纳秒提交。先看见 [3, 4]，第 4 条到期时仅保留 3，再过 5 纳秒缓存为空。若在两次提交之间清空历史，旧代次的第 3 条不可重新出现。
- 共享作用域测试覆盖移除单流后保留 TTL、同名重建后拒绝策略冲突，以及再次重建后按声明恢复 TTL。
- apiCheck 与本次重新执行的单测通过。Core 254、Android 100、Demo 2 项，共 356 项，无失败或跳过。三模块本地 Maven 元数据、Java 8 消费、1.4.0 旧字节码替换通过。与 1.4.0 对照，三模块受支持公开描述符无删除。取流方法恢复旧签名，余下 6 个内部描述符移除。报告位于本机 build/verification-2.0/fast-tests.log 和同目录的 *-fast-abi.json。
- 本轮 Android 与 Compose 独立消费工程均完成 R8 构建，三个 release lint 通过。两份隔离 Maven 目录下的 JAR、AAR、POM 和 Gradle 元数据字节一致。平台构建日志为 fast-platform.log。第一轮额外的四档 Kotlin 与新版导航构建没有在此次 Core 改动后重跑。
- 临时 API 36.1 模拟器首次运行被系统界面无响应对话框遮挡，日志通过但前台内容不符，保留该轮失败记录。弹窗消失后使用相同 APK 和新 runId 重跑，Android 8 个阶段、Compose 效果 12 个阶段和策略 11 个阶段均通过日志及页面检查。库 3 项和 Demo release 22 项 instrumentation 也均通过。证据见 fast-device-* 下的 result.txt、library-fast-instrumentation.log 和 app-fast-instrumentation.log。API 21 和 35 仍待单独验证。

### 第二轮性能复核

采用下节相同的 JMH 参数，普通事件每批 128 次。对照使用同一候选的两个入口，均读取 accepted。新增 activeLegacy 和 activeBound 共用相同的收集方式，单个同步收集者逐项检查 0～127，收满 128 条才算成功。三次完整运行均核验 Core JAR、生产源码和结果文件摘要。结果单位为批/ms，误差取自 JMH。

| 报告名与条件 | 旧 tryPostResult | 复用 tryPublish |
|---|---:|---:|
| single-pass，先测旧入口，无订阅者，高负载 | 55.223 ± 22.390 | 87.261 ± 20.195 |
| single-pass-reverse，先测新入口，无订阅者，高负载 | 67.704 ± 33.033 | 58.419 ± 14.083 |
| single-pass-reverse，先测新入口，1 个同步收集者 | 45.712 ± 13.460 | 45.027 ± 16.831 |
| single-pass-paired，先测旧入口，无订阅者，负载下降后 | 156.912 ± 5.296 | 174.437 ± 6.070 |

第一组使用上一轮的无订阅者场景，后两次增加了可选的活跃收集检查。无订阅者时两入口分配都约 40 B/次，单个收集者时约 144 B/次，均含实际基准工作量。高负载下两轮结果方向不一，不能据此宣布稳定提速。完整报告及其 .identity.json 位于 benchmarks/jvm/build/reports/。正式发布前仍需在负载稳定的机器上复测，并与正式 1.4.0 作版本对照。

另用本机 build/verification-2.0/PairedCost.java 辅助定位。分别对第一轮和第二轮 JAR 按旧制品、新制品、新制品、旧制品顺序启动四个 JVM。在同线程用 ThreadMXBean 交替测量 ABBA 与 BAAB，每段 131072 次，预热 24 轮后采集 48 轮，逐轮计算新入口相对旧入口的 CPU 耗时差，再取中位数。第一轮制品两次为 +25.87% 和 +25.41%，第二轮制品为 −6.53% 和 −6.21%。同线程诊断支持重复查找开销已下降的判断，不能用于估算 Android 墙钟时间。原始数据为同目录的 cost-*.csv。

## 第一轮本地验收记录

对应 2026-12-16 的开发工作树。以下数字不随代码自动更新，变更后需重新核对。原始日志保存在本机 build/verification-2.0 下，未纳入版本控制。

| 范围 | 实测结果 | 原始依据 |
|---|---|---|
| 源码和 API | apiCheck 通过。Core 252、Android 100、Demo 2 项，合计 354 项无失败或跳过 | quality-final.log 和各模块 XML |
| 制品 | 三个本地 Maven 坐标和元数据检查通过，Java 8 运行、Android 与 Compose 独立消费者 R8 构建、三项 release lint 通过 | optimized.log |
| Kotlin 和导航组合 | 默认 Kotlin 1.9.25 及额外的 1.8.22、1.9.22、2.0.21、2.1.0 均通过 Core 的 Java 8 运行与 Android R8 构建。Compose 1.7.8 + Navigation 2.8.3 + NavHost 构建通过，导航设备场景未执行 | matrix-*.log。1.8.22 首次依赖下载超时，重试见 matrix-1.8.22-retry.log |
| 旧版调用 | 同一批 1.4.0 编译的 Core 字节码在旧版和候选上均成功。三模块分别核查 557、156、1 个受支持公开描述符，无删除。另有 7 个内部描述符发生移除，涉及 Store 的登记类、取流和 Sticky 实现 | flowbus-core-runtime-abi.json、flowbus-abi.json、flowbus-compose-abi.json |
| API 36.1 模拟器 | Android 消费者 8 个阶段、Compose 效果 12 个阶段和策略 11 个阶段均通过。库 3 项与 Demo release 22 项 instrumentation 通过 | device-android、device-effects、device-policies 下的 result.txt 及两个 optimized-instrumentation.log |

### 发送分配与限制

Core JAR SHA-256 为 305d9430f68bebe0cf16110c849715fffa9232086a91a3a6ce9d0fbcb5391f44。用 JDK 17、JMH 1.37、3 个 fork，每个 fork 预热与测量各 5 × 1 秒。单线程、普通事件、无订阅者、每批检查 128 次发布均接受。以下为吞吐模式的归一化分配，单位为每批字节。

| 2.0 候选上的调用 | B/批 | 折算 B/次 |
|---|---:|---:|
| 旧布尔 post | 0.051 | 约 0 |
| 复用 stream 后 tryPublish | 5120.056 | 约 40 |
| 每次重新获取 stream 后 tryPublish | 22528.090 | 约 176 |

JFR 的复用路径分配采样指向 FlowBusStore.postResult 创建的 FlowBusPostResult。新版共用该对象，仍有结果对象成本。高频发送建议复用绑定对象。另行用旧 tryPostResult 与新 tryPublish 对照，见下文。此处旧 post 只返回布尔值，不能据此推断两个版本间的性能差异。测试期间部分时段同时进行模拟器回归，吞吐与延迟不作正式结论。JFR 独立采样仅用来定位对象。原始报告在 benchmarks/jvm/build/reports/bound-allocation.json 及同名 identity 文件。

两轮比较均使用同一候选 JAR，分别先测旧入口和新入口。每轮直接读取 accepted，报告位于 benchmarks/jvm/build/reports/paired-result.json 和 paired-reverse.json。此项比较仅适用于 JVM，无订阅者，不代表实际 Android 页面表现。

| 测量顺序 | 旧 tryPostResult 吞吐（批/ms） | 复用 tryPublish 吞吐（批/ms） | 每次发送分配 |
|---|---:|---:|---|
| 旧入口优先 | 168.547 ± 2.176 | 108.205 ± 27.672 | 均约 40 B |
| 新入口优先 | 168.755 ± 2.034 | 128.512 ± 3.468 | 均约 40 B |

**第一轮性能差距**　即使交换测量顺序，复用新入口的吞吐仍低约 24%～36%。首轮波动较大。这个差距发生在同一开发版内，并非 1.4.0 与 2.0 的版本对比。第二轮针对重复绑定做了调整，复测结果见上节。

## 场景覆盖与后续工作

- A01～A05 由 EventStreamTest、EventSourceAndroidTest、EventKeyJavaTypeSafetyTest 和独立消费者覆盖主要路径。已覆盖类型、模式和策略冲突的顺序使用与并发首次登记，并检查失败方未污染胜出方的配置和发送统计。
- A06～A09 保留原有 sticky 重入、取消、逆序恢复与关闭竞态测试。新增订阅就绪、已关闭来源、多个等待者、非协作回调和重复激活场景。已复核共享来源跨代次的配置冲突与重新绑定。
- A10～A12 用真实流和可控的单调时钟检查历史选择、到期边界、慢回放、挂起提交和旧接口读取。已补充带 TTL 的逆序恢复及清理竞态。
- A13～A15 结合 Compose 效果、错误策略、Java 8、R8、旧二进制和静态描述符检查。保留 API 21 和 35 的独立设备验收要求。新模块未发布，公开 Maven Central 的旧结论不能外推。
- A16 在库内检查混用和回切路径。真实应用仍需独立确认范围、重新构建并重启，验证普通事件与历史的整组升级回退。
- 示例应用覆盖 Activity 与 Fragment 通信、独立会话、TTL、订阅就绪、诊断和三种接入方式。示例内的流程仍需与外部项目的迁移和回退验收分开记录。

## 复核方式

1. 使用 `apiCheck :flowbus-core:test :library-android:testDebugUnitTest :app:testDebugUnitTest -Pflowbus.verification.freshTests=true`，并检查 Android、Compose、Demo 的 release lint。
2. 依照[发布清单](release-checklist.md)使用独立 Maven 目录验证三个制品和实际消费者。对照 `-Pflowbus.consumer.baselineVersion=1.4.0`，保留原版和候选的摘要与同一批 class 运行记录。Core 的内部登记类和 Store 方法变化要与受支持符号分开审查。
3. 新增测试集中在 EventStreamTest、EventSourceAndroidTest 和 EventKeyJavaTypeSafetyTest。原有重入、关闭、取消、诊断、应用 UI 和二进制夹具继续运行。Compose 效果验证同步检查新视图的 LATEST、重组不重复登记以及最新回调。
4. 使用[性能工程](../benchmarks/jvm/README.md)运行 EventStreamBenchmark。单批 128 次，比较旧布尔与结果两种调用、复用绑定对象、反复查找、Replay 和 TTL。短时冒烟仅验证测量路径和暴露分配问题。
5. 以实际设备和候选身份记录结果。API 36.1 本地回归属于额外覆盖。独立库测试 APK 在新系统上需要显式目标 API，使用 testOptions.targetSdk = 35，最低系统仍为 21。

未引入持久化、自动双发、后台清理线程、独立测试制品或全局调试面板。
