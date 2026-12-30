# 登录会话升级与回退演练

在仓库根目录使用项目 Wrapper 和 JDK 17。先执行 1.4.0 的[旧字节码验证](../core-binary-consumer/README.md)，再对同一个候选执行本工程。下面的路径仅用于本地，构建会更新该目录里的候选坐标。CI 使用已封存仓库。

```bash
repo="$PWD/build/migration-maven"
version=$(sed -n 's/^VERSION_NAME=//p' gradle.properties)
./gradlew verifyMavenLocalBinaryCoreConsumer "-Dmaven.repo.local=$repo" -Pflowbus.consumer.baselineVersion=1.4.0
./gradlew -p compatibility/session-migration verifySessionMigration "-PcandidateJar=$repo/io/github/logan0817/flowbus-core/$version/flowbus-core-$version.jar"
```

| 阶段 | 编译输入 | 预期运行时 |
|---|---|---|
| before | [旧版调用](legacy/Login.kt) | 1.4.0 |
| upgrade | [新版调用](modern/Login.kt) | 当前候选 |
| rollback | 再次编译旧版调用 | 1.4.0 |

三组独立编译输出，每阶段启动新的 JVM。任务复用上一步生成的 `build/maven-local-binary-core-consumer-1.4.0/build/reports/binary-compatibility.json`，要求候选路径与报告相同、原版摘要与固定基线相同，并检查两个 JAR 的实际摘要和每次运行的类加载来源。CI 在外层另行检查整个封存仓库。切换候选后先重新生成报告。

三个阶段均执行[同一套断言](common/Session.kt)。普通通知只应收到订阅就绪后的新值，晚到的进度订阅应读到最新值，消费后历史为空。结束所属 Job 会关闭会话，同名重进不能读到上一轮进度。成功日志应依次包含 `PASS session before`、`PASS session upgrade` 和 `PASS session rollback`。

这项检查验证源码迁移和重新编译回退。原有旧字节码检查继续要求同一批 class 在三个阶段完全不变。实际应用仍需验证账号状态、持久化数据及界面生命周期。
