import groovy.json.JsonSlurper
import java.security.MessageDigest
import java.time.Duration

plugins { kotlin("jvm") version "1.9.25" }
repositories { mavenCentral() }
kotlin { jvmToolchain(17) }

// 复用刚完成三次字节码验证的两份 JAR，拒绝其他版本、过期报告或不同候选。
val repo = rootDir.resolve("../..").canonicalFile
val report = JsonSlurper().parse(repo.resolve(
    "build/maven-local-binary-core-consumer-1.4.0/build/reports/binary-compatibility.json"
)) as Map<*, *>
val baseline = (JsonSlurper().parse(rootDir.resolve("../core-binary-consumer/baselines.json")) as Map<*, *>)["1.4.0"] as Map<*, *>
check(report["baselineCoordinate"] == "io.github.logan0817:flowbus-core:1.4.0")
check(report["baselineSha256"] == baseline["coreSha256"] && report["sameCompiledClasses"] == true)
check(listOf("releasedRun", "candidateRun", "rollbackRun").all { report[it] == "passed" })
val candidate = file(providers.gradleProperty("candidateJar").get()).canonicalFile
check(candidate == file(report["candidateJar"] as String).canonicalFile) { "Candidate differs from binary verification" }

fun sha256(jar: File) = MessageDigest.getInstance("SHA-256").digest(jar.readBytes())
    .joinToString("") { "%02x".format(it.toInt() and 255) }

// 每个阶段有独立编译输出。回退阶段重新使用旧版业务源码和原版 JAR。
fun stage(name: String, modern: Boolean, previous: TaskProvider<JavaExec>? = null): TaskProvider<JavaExec> {
    val key = if (modern) "candidate" else "baseline"
    val jar = file(report[key + "Jar"] as String).canonicalFile
    val sources = sourceSets.create(name)
    kotlin.sourceSets.getByName(name).kotlin.srcDirs("common", if (modern) "modern" else "legacy")
    dependencies {
        add(sources.implementationConfigurationName, files(jar))
        add(sources.implementationConfigurationName, "org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    }
    tasks.named(sources.getCompileTaskName("kotlin")) {
        if (previous != null) dependsOn(previous)
    }
    return tasks.register<JavaExec>("run" + name.replaceFirstChar { it.uppercase() }) {
        dependsOn(sources.classesTaskName)
        classpath = sources.runtimeClasspath
        mainClass.set("SessionKt")
        args(name, jar.path)
        timeout.set(Duration.ofSeconds(30))
        doFirst { check(sha256(jar) == report[key + "Sha256"]) { "Core JAR changed for $name" } }
    }
}

val before = stage("before", false)
val upgrade = stage("upgrade", true, before)
val rollback = stage("rollback", false, upgrade)
tasks.register("verifySessionMigration") { dependsOn(rollback) }
