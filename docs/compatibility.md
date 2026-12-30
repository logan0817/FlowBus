# FlowBus 兼容性说明

[English](en/compatibility.md) · [文档索引](README.md)

正式 2.0.0 提供 Kotlin/JVM core、Android 适配和可选 Compose 三个坐标。Android 和 Compose 坐标传递依赖同版本 core，不提供 Kotlin Multiplatform、跨进程或 Navigation 制品。

## 2.0.0 正式发布验收

[2.0.0 公开制品、设备验收与回退](release-notes-2.0.0.md)

三个坐标需使用同一版本。Core 仍面向 JVM 8，Android 最低 API 21。可选 Compose 模块为默认 LifecycleOwner 新增 Compose UI 运行时依赖。1.4.0 的公开符号与 2.0.0 逐模块核对。普通 Flow 现在使用只读包装，依赖强转为 MutableSharedFlow 的调用需改用 inspect 或订阅就绪通知。旧 Android 全局与 Core 默认实例继续隔离。[迁移指南](migration-2.0.md)和[实施记录](implementation-plan-2.0.0.md)列出了验证范围，下面的历史结果仅对应原版本。

## 1.4.0 正式发布验收

**1.4.0** 已公开发布到 Maven Central。固定生产 main CI 43786039022 attempt 1 九项通过：327 项 JVM、三模块 API/lint、Java8、四 Kotlin、release R8、五版 core 不变字节码及 12 份受支持公开符号报告。API21/35 Android/effect/policy 8/12/11 阶段均核对本轮日志、runId 和同包 UI；API21 另含 Navigation 七阶段/NavHost 八阶段，API35 示例 instrumentation 22 项。公开文件、签名、独立消费者及真实设备范围见[发布说明](release-notes-1.4.0.md)。

1.4.0 的诊断观察属于新增 API，默认关闭，不向现有 `FlowBusConfig` 主构造追加字段；投递、错误与取消的原有契约保留。新增 1.3.1 原版 core 编译运行及三个模块的固定公开符号基线，保留所有旧基线。回退到 1.3.1 需移除新诊断调用及类型引用并重新编译，不应只替换运行时制品。

实施、实际成本和验收历史见 [1.4.0 方案](implementation-plan-1.4.0.md)及[发布说明](release-notes-1.4.0.md)。后续源码或文档输入变化仍须重跑受影响验证；下方历史结果不作为后续本地修改的验收。

<a id="131-发布验收"></a>

## 1.3.1 历史正式发布验收

正式 1.3.1 保持生产依赖、最低 SDK、Java 字节码与构建基线。最终 main 九项 CI 检查通过：284 项 JVM 测试、API/lint、四个 Kotlin 版本、Java8、历史 core 字节码、1.3.0 Android/Compose 冻结消费者与 release R8；API21/35 的 Android/effect/policy 为 8/12/11 阶段。公开 Maven 文件、签名与仅解析 Central 的消费者通过，包含 Java8 和 API33 8/12/11 阶段。固定 commit/run/attempt、制品摘要及限制见 [1.3.1 发布说明](release-notes-1.3.1.md)。

非法生命周期阈值现在同步拒绝；旧 inline/reified 调用可能内嵌旧行为，获得完整修复须重新编译消费者。合法阈值与现有公共签名保持兼容。

## 1.3.0 历史发布验收

历史 1.3.0 的发布验收如下。基础 minSdk 21、Java 8、Kotlin 1.9.25、Coroutines 1.8.1 与 Lifecycle 2.6.2 保持；可选 Compose 使用 runtime 1.5.4/compiler 1.5.15，不进入既有两个基础坐标。新增正式 1.2.0 core 同字节码和 Android 符号基线。最终 main CI 九项检查全部通过，包含 Kotlin 1.8.22 / 1.9.22 / 2.0.21 / 2.1.0、Java 8、真实 Maven/R8 及 API 21/35 设备验证。公开文件与消费者验收见[发布说明](release-notes-1.3.0.md)。

## 接入要求与默认依赖

Android minSdk 为 21，三个坐标均输出 Java 8 字节码。构建本仓库需要 JDK 17 与 Gradle Wrapper；库自身构建版本不等于所有消费者工具链的最低版本。依赖解析可能提升传递依赖版本，排查时应核对消费者实际依赖图。

## 1.1.0 历史矩阵

基础库保持 Kotlin 1.9.25、Coroutines 1.8.1、Lifecycle 2.6.2、AGP 8.6.1、Gradle 8.7、构建 JDK 17、Java 8 字节码及 minSdk 21 / compileSdk 35 / targetSdk 35。消费者可以使用自己的兼容工具链；库的构建配置不等于全部消费者的最低要求。

下表记录 1.1.0 的历史验证，不推导为任意组合均受支持，也不能单独证明后续源码修改已验收。1.2.0 的历史验证证据单独列于下节。

| 已测组合 | 结果与边界 |
| --- | --- |
| Kotlin 1.8.22 / 1.9.22 / 1.9.25 / 2.0.21 / 2.1.0 消费者，AGP 8.6.1 / Gradle 8.7 | core/Android 编译、真实 JDK 8 core 运行、Android release R8 通过；实际 stdlib 最低解析为 1.9.25，不能理解为降低发布依赖版本 |
| Kotlin 1.8.22 + compileSdk 33，AGP 8.6.1 | Android 编译、AAR metadata 与 R8 通过；完整依赖图的最高 minCompileSdk 为 33 |
| AGP 7.2.2 / Gradle 7.4.2 / Kotlin 1.8.22 / JDK 17 实验 | 编译与 R8 成功，但 lint 存在 Kotlin metadata 解析诊断，不能认证完整旧工具链 |
| 已发布 1.0.7 core 二进制消费者 | 同一 Kotlin/Java 字节码在原版与候选上真实 JDK 8 运行通过；46 个稳定类的 631 个 JVM 描述符保留 |
| 已发布 1.0.7 Android AAR 静态符号 | 公开快照的 88 个成员保留；原始比较保留一处非 PublishedApi Kotlin internal 方法变化，详见 Android 消费者说明 |
| API 24 设备 | 库 instrumentation 3 项、示例 release instrumentation 17 项、普通 Maven 消费者 4 阶段通过 |
| Compose 1.5.4 / Lifecycle 2.6.2 | 编译/R8、API 24 十阶段交互、九阶段 effect、八阶段错误与取消自检通过 |
| Compose 1.7.8 / Lifecycle 2.8.3 | 同类独立验证通过；新版消费者实际提高 Lifecycle，不影响基础坐标 |
| Navigation 2.4.1 / Compose 1.5.4，以及 2.8.3 / 1.7.8 | 两组 API 24 自定义 Navigator 七阶段、实际 NavHost 八阶段通过；新版 NavHost 覆盖默认动画生命周期阈值，两组覆盖 Activity 配置重建 |

二进制验证不是完整 ABI 认证；Android 静态符号不等于旧消费者字节码在设备上运行。NavHost 配置重建使用同一进程的 retained ViewModel，不能当作进程死亡恢复或 sticky 持久化。

<a id="120-候选验证"></a>

## 1.2.0 验证

1.2.0 保持基础依赖、Java 8 字节码、minSdk 21，以及旧公开构造器、copy/component 描述符。通道配置为新增 API；使用新入口后回退 1.1.0，需同时移除对应调用。

| 范围 | 已记录的验证证据 |
| --- | --- |
| core 二进制消费者 | 1.0.7、1.1.0 原版编译的 Kotlin/Java 字节码在 Java 8 运行；保留 631/681 个 JVM 描述符 |
| Android 二进制消费者 | 固定原版 AAR 符号检查、1.1.0 原版挂起/实例 class 配合候选 runtime 运行，以及 API 21 minified 设备验收 |
| 消费者工具链 | Kotlin 1.8.22/1.9.22/2.0.21/2.1.0，AGP 8.6.1/Gradle 8.7；compileSdk 33；release R8 |
| 设备 | API 21 库和 minified Maven 消费者；API 35 库/示例 instrumentation |
| 可选接入 | 默认 Compose/Navigation，以及较新 Navigation 2.8.3 + Compose 1.7.8/NavHost 消费者构建 |

受测提交和 CI 批次统一记录在 [1.2.0 发布说明](release-notes-1.2.0.md)。这些提交之后的本地文档修改不继承已有 CI 结论；合并或发布前须重新检查受影响范围和当前 head 的 CI。

## 边界与复现

描述符检查与选定消费者运行不是完整 ABI 认证。Android 静态符号不能证明所有旧路径在设备上执行。NavHost 配置重建使用同进程 retained ViewModel，不证明进程死亡恢复或 sticky 持久化。完整旧工具链和 AGP 9.x 尚未认证。

- [发布清单](release-checklist.md)：API、lint、R8、元数据、API 21/API 35 与发布任务图。
- [core 二进制消费者](../compatibility/core-binary-consumer/README.md)：固定原版编译和候选替换运行。
- [Android 消费者](../compatibility/android-consumer/README.md)：测试签名、逐阶段设备验收、原版 AAR 符号。
- [Compose](../compatibility/compose-consumer/README.md)、[Navigation](../compatibility/navigation-consumer/README.md)、[NavHost](../compatibility/navhost-consumer/README.md)：独立消费者与命令。
- [历史 JVM 性能分析](../benchmarks/jvm/results/current/analysis.md)：对应旧版报告的实测成本与边界，不作为 1.4.0 验收，也不包含 Android ART 或跨框架排名。
