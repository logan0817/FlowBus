import groovy.json.JsonSlurper
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.GradleBuild

val artifactGroup = providers.gradleProperty("GROUP").get()
val artifactVersion = providers.gradleProperty("VERSION_NAME").get()
val groupPath = artifactGroup.replace('.', '/')
val mavenRepositoryRoot = System.getProperty("maven.repo.local")
    ?.let { file(it) }
    ?: file("${System.getProperty("user.home")}/.m2/repository")
val mavenLocalRoot = mavenRepositoryRoot.resolve(groupPath)
// 生成消费者固定使用本轮发布目录，防止回退到机器上旧的同版本产物。
val consumerRepositoryUri = mavenRepositoryRoot.toURI().toASCIIString()
val libsCatalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

// CI 下游只验收归档候选；默认本地入口仍先发布，保持既有使用方式。
val reuseCandidate = providers.gradleProperty("flowbus.verification.reuseCandidate")
    .map { value ->
        require(value == "true" || value == "false") { "reuseCandidate must be true or false." }
        value.toBoolean()
    }.orElse(false).get()
val candidatePrerequisite = if (reuseCandidate) "verifyExistingCandidate" else "publishToMavenLocal"
val verifyExistingCandidate = tasks.register<Exec>("verifyExistingCandidate") {
    group = "verification"
    description = "Verify archived candidate identity and digests without publishing again."
    commandLine("python3", "-B", rootProject.file("compatibility/candidate_bundle.py"), "check")
    doFirst {
        check(mavenRepositoryRoot.canonicalFile == rootProject.file("build/candidate-maven").canonicalFile) {
            "Archived candidates require -Dmaven.repo.local=<root>/build/candidate-maven."
        }
    }
}

tasks.withType<GradleBuild>().configureEach {
    // 外层任务跟踪候选内容；嵌套构建继续使用独占 Maven 仓库解析同一坐标。
    inputs.files(fileTree(mavenLocalRoot)).withPropertyName("candidateArtifacts")
}

fun VersionCatalog.version(alias: String): String {
    val candidates = listOf(alias, alias.replace('_', '-'), alias.replace('_', '.'))
    candidates.forEach { candidate ->
        val version = findVersion(candidate)
        if (version.isPresent) {
            return version.get().requiredVersion
        }
    }
    error("Missing version catalog alias: $alias")
}

fun Task.trackConsumerAndroidBaseline(compileSdk: Int = libsCatalog.version("compile_sdk_version").toInt()) {
    inputs.property("minSdk", libsCatalog.version("min_sdk_version"))
    inputs.property("compileSdk", compileSdk)
    inputs.property("targetSdk", libsCatalog.version("target_sdk_version"))
}

// 仅控制 core/Android 消费者编译器，库自身以及 Compose 编译器配对保持仓库基线。
val consumerKotlinVersion = providers.gradleProperty("flowbus.consumer.kotlinVersion")
    .orElse(libsCatalog.version("kotlin")).get()

// 独立评估普通 Android 消费者的编译 SDK，不改变基础库、targetSdk 或 Compose 配置。
val consumerAndroidCompileSdk = providers.gradleProperty("flowbus.consumer.compileSdk")
    .map { it.toInt().also { sdk -> require(sdk > 0) { "Consumer compileSdk must be positive." } } }
    .orElse(libsCatalog.version("compile_sdk_version").toInt()).get()

// Maven 与 Gradle 读取不同的元数据。按同一份依赖契约校验全部直接依赖，保留重复项。
data class DirectDependency(val group: String, val artifact: String, val version: String) {
    override fun toString() = "$group:$artifact:$version"
}

fun checkDependencies(source: String, actual: List<DirectDependency>, expected: List<DirectDependency>) {
    check(actual.size == expected.size && actual.toSet() == expected.toSet()) {
        "$source expected dependencies $expected, found $actual"
    }
}

fun org.w3c.dom.Node.children(name: String) = (0 until childNodes.length)
    .map { childNodes.item(it) }.filter { it.nodeName == name }

// 与当前 checkout 比较，避免源码包与 .module 一起过期时仍通过摘要检查。
fun verifySources(archive: File, module: String) {
    val main = rootProject.file("$module/src/main")
    val expected = mutableMapOf<String, File>()
    for (root in listOf(main.resolve("java"), main.resolve("kotlin"))) {
        root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.forEach { file ->
            val name = file.relativeTo(root).invariantSeparatorsPath
            check(expected.put(name, file) == null) { "Duplicate source path $name in $module" }
        }
    }
    check(expected.isNotEmpty()) { "No main sources for $module" }
    ZipFile(archive).use { zip ->
        val seen = mutableSetOf<String>()
        for (entry in zip.entries()) {
            val name = entry.name
            if (!name.endsWith(".kt") && !name.endsWith(".java")) continue
            check(seen.add(name)) { "${archive.name} has duplicate source $name" }
            // Android 插件生成的 BuildConfig 不属于手写源码，复用候选时也无需先构建 Android 模块。
            if (module == "library-android" && name == "com/logan/flowbus/BuildConfig.java") continue
            val file = expected.remove(name) ?: error("${archive.name} has unexpected source $name")
            check(zip.getInputStream(entry).use { it.readBytes() }.contentEquals(file.readBytes())) {
                "${archive.name} differs from source $name"
            }
        }
    }
    check(expected.isEmpty()) { "${archive.name} missing sources ${expected.keys.sorted()}" }
}

fun verifyMetadata(
    pom: File,
    module: File,
    binary: File,
    artifactId: String,
    api: List<DirectDependency>,
    runtimeOnly: List<DirectDependency> = emptyList()
) {
    val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(pom).documentElement
    fun org.w3c.dom.Node.field(path: String): String {
        var node = this
        for (name in path.split('/')) {
            node = node.children(name).singleOrNull()
                ?: error("${pom.name} requires exactly one $name in $path")
        }
        return node.textContent.trim().also { check(it.isNotBlank()) { "${pom.name} has empty $path" } }
    }
    fun requireField(path: String, expected: String) {
        check(root.field(path) == expected) { "${pom.name} has unexpected $path" }
    }
    requireField("modelVersion", "4.0.0")
    requireField("groupId", artifactGroup)
    requireField("artifactId", artifactId)
    requireField("version", artifactVersion)
    root.field("name")
    root.field("description")
    // 未声明 packaging 的 Maven 项目默认按 jar 解析。
    if (binary.extension != "jar" || root.children("packaging").isNotEmpty()) {
        requireField("packaging", binary.extension)
    }
    mapOf(
        "url" to "POM_URL",
        "scm/url" to "POM_SCM_URL",
        "scm/connection" to "POM_SCM_CONNECTION",
        "scm/developerConnection" to "POM_SCM_DEV_CONNECTION",
        "issueManagement/url" to "POM_ISSUE_URL",
        "issueManagement/system" to "POM_ISSUE_SYSTEM",
        "licenses/license/name" to "POM_LICENSE_NAME",
        "licenses/license/url" to "POM_LICENSE_URL",
        "licenses/license/distribution" to "POM_LICENSE_DIST",
        "developers/developer/id" to "POM_DEVELOPER_ID",
        "developers/developer/name" to "POM_DEVELOPER_NAME",
        "developers/developer/email" to "POM_DEVELOPER_EMAIL"
    ).forEach { (path, property) -> requireField(path, providers.gradleProperty(property).get()) }
    val dependencies = root.children("dependencies").singleOrNull()
        ?: error("${pom.name} requires one dependencies section")
    val pomDeps = dependencies.children("dependency").map { node ->
        check(node.children("optional").isEmpty() || node.field("optional") == "false") {
            "${pom.name} has unexpected optional dependency ${node.field("artifactId")}"
        }
        val scope = node.field("scope")
        check(scope == "compile" || scope == "runtime") { "${pom.name} has unexpected scope $scope" }
        scope to DirectDependency(node.field("groupId"), node.field("artifactId"), node.field("version"))
    }
    // Kotlin Multiplatform 的 JVM POM 指向平台坐标，Gradle 元数据指向根坐标。
    val pomApi = api.map { dependency ->
        if (dependency.group == "org.jetbrains.kotlinx" && dependency.artifact == "kotlinx-coroutines-core") {
            dependency.copy(artifact = "kotlinx-coroutines-core-jvm")
        } else dependency
    }
    checkDependencies("${pom.name} compile", pomDeps.filter { it.first == "compile" }.map { it.second }, pomApi)
    checkDependencies("${pom.name} runtime", pomDeps.filter { it.first == "runtime" }.map { it.second }, runtimeOnly)

    val metadata = JsonSlurper().parse(module) as Map<*, *>
    val component = metadata["component"] as Map<*, *>
    check(component["group"] == artifactGroup && component["module"] == artifactId &&
        component["version"] == artifactVersion) { "${module.name} has incorrect coordinates" }
    val variants = (metadata["variants"] as List<*>).map { it as Map<*, *> }
    val seen = mutableSetOf<String>()
    for (variant in variants) {
        val attributes = variant["attributes"] as Map<*, *>
        val library = attributes["org.gradle.category"] == "library"
        val role = if (library) {
            check(attributes["org.gradle.libraryelements"] == binary.extension) {
                "${module.name} has incorrect library elements"
            }
            if (binary.extension == "jar") {
                check(attributes["org.gradle.jvm.version"] == 8) { "${module.name} must target Java 8" }
            }
            val usage = attributes["org.gradle.usage"] as String
            check(usage == "java-api" || usage == "java-runtime") { "${module.name} has unexpected usage $usage" }
            usage
        } else {
            val type = attributes["org.gradle.docstype"]
            check(attributes["org.gradle.category"] == "documentation" &&
                attributes["org.gradle.usage"] == "java-runtime" && (type == "sources" || type == "javadoc")) {
                "${module.name} has unexpected documentation attributes $attributes"
            }
            type as String
        }
        check(seen.add(role)) { "${module.name} has duplicate $role" }
        val expected = when (role) {
            "java-api" -> api
            "java-runtime" -> api + runtimeOnly
            "sources", "javadoc" -> emptyList()
            else -> error("${module.name} has unexpected variant $role")
        }
        val declared = (variant["dependencies"] as? List<*>).orEmpty().map { value ->
            val dep = value as Map<*, *>
            val version = dep["version"] as Map<*, *>
            DirectDependency(dep["group"] as String, dep["module"] as String, version["requires"] as String)
        }
        checkDependencies("${module.name} $role", declared, expected)
        val entry = (variant["files"] as List<*>).single() as Map<*, *>
        val file = if (library) binary else binary.resolveSibling("${binary.nameWithoutExtension}-$role.jar")
        check(entry["name"] == file.name && entry["url"] == file.name) {
            "${module.name} $role must reference ${file.name}"
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
        check(hash == entry["sha256"] && file.length() == (entry["size"] as Number).toLong()) {
            "${module.name} size or SHA-256 differs for ${file.name}"
        }
    }
    // Core 的 Dokka 包作为 Maven 附件发布，当前插件未为它生成独立 Gradle 变体。
    val required = setOf("java-api", "java-runtime", "sources") +
        if (binary.extension == "aar") setOf("javadoc") else emptySet()
    check(seen.containsAll(required)) { "${module.name} missing variants ${required - seen}" }
}

tasks.register("verifyMavenLocalArtifacts") {
    group = "verification"
    description = "Verify core, Android and optional Compose Maven artifacts and metadata."
    dependsOn(candidatePrerequisite)

    doLast {
        val coreBase = mavenLocalRoot.resolve("flowbus-core/$artifactVersion/flowbus-core-$artifactVersion")
        val androidBase = mavenLocalRoot.resolve("flowbus/$artifactVersion/flowbus-$artifactVersion")
        val composeBase = mavenLocalRoot.resolve("flowbus-compose/$artifactVersion/flowbus-compose-$artifactVersion")
        val composeAar = composeBase.resolveSibling("${composeBase.name}.aar")
        val composePom = composeBase.resolveSibling("${composeBase.name}.pom")
        val composeModule = composeBase.resolveSibling("${composeBase.name}.module")
        val composeSourcesJar = composeBase.resolveSibling("${composeBase.name}-sources.jar")
        val composeJavadocJar = composeBase.resolveSibling("${composeBase.name}-javadoc.jar")
        val coreJar = coreBase.resolveSibling("${coreBase.name}.jar")
        val corePom = coreBase.resolveSibling("${coreBase.name}.pom")
        val coreModule = coreBase.resolveSibling("${coreBase.name}.module")
        val coreSourcesJar = coreBase.resolveSibling("${coreBase.name}-sources.jar")
        val coreJavadocJar = coreBase.resolveSibling("${coreBase.name}-javadoc.jar")
        val androidAar = androidBase.resolveSibling("${androidBase.name}.aar")
        val androidPom = androidBase.resolveSibling("${androidBase.name}.pom")
        val androidModule = androidBase.resolveSibling("${androidBase.name}.module")
        val androidSourcesJar = androidBase.resolveSibling("${androidBase.name}-sources.jar")
        val androidJavadocJar = androidBase.resolveSibling("${androidBase.name}-javadoc.jar")

        fun requireFile(file: File, description: String) {
            check(file.isFile) { "Missing $description: ${file.absolutePath}" }
        }

        fun requireZipEntry(file: File, description: String, predicate: (String) -> Boolean) {
            ZipFile(file).use { zip ->
                val entries = zip.entries().asSequence().map { it.name }.toList()
                check(entries.any(predicate)) {
                    "$description has no expected entries: ${file.absolutePath}"
                }
            }
        }

        requireFile(coreJar, "flowbus-core jar")
        requireFile(corePom, "flowbus-core pom")
        requireFile(coreModule, "flowbus-core Gradle module metadata")
        requireFile(coreSourcesJar, "flowbus-core sources jar")
        requireFile(coreJavadocJar, "flowbus-core javadoc jar")
        requireFile(androidAar, "flowbus aar")
        requireFile(androidPom, "flowbus pom")
        requireFile(androidModule, "flowbus Gradle module metadata")
        requireFile(androidSourcesJar, "flowbus sources jar")
        requireFile(androidJavadocJar, "flowbus javadoc jar")
        listOf(composeAar, composePom, composeModule, composeSourcesJar, composeJavadocJar).forEach {
            requireFile(it, "flowbus-compose artifact")
        }
        verifySources(composeSourcesJar, "library-compose")
        requireZipEntry(composeJavadocJar, "flowbus-compose javadoc jar") {
            it.endsWith("index.html") || it.endsWith("package-list") || it.endsWith("element-list")
        }
        verifySources(coreSourcesJar, "flowbus-core")
        requireZipEntry(coreJavadocJar, "flowbus-core javadoc jar") {
            it.endsWith("index.html") || it.endsWith("package-list") || it.endsWith("element-list")
        }
        verifySources(androidSourcesJar, "library-android")
        requireZipEntry(androidJavadocJar, "flowbus javadoc jar") {
            it.endsWith("index.html") || it.endsWith("package-list") || it.endsWith("element-list")
        }

        val stdlib = DirectDependency("org.jetbrains.kotlin", "kotlin-stdlib", libsCatalog.version("kotlin"))
        val core = DirectDependency(artifactGroup, "flowbus-core", artifactVersion)
        val lifecycle = libsCatalog.version("lifecycle_version")
        val runtime = DirectDependency("androidx.lifecycle", "lifecycle-runtime-ktx", lifecycle)
        val compose = libsCatalog.version("compose_runtime")
        verifyMetadata(
            pom = corePom, module = coreModule, binary = coreJar, artifactId = "flowbus-core",
            api = listOf(stdlib, DirectDependency("org.jetbrains.kotlinx", "kotlinx-coroutines-core",
                libsCatalog.version("kotlinx_coroutines")))
        )
        verifyMetadata(
            pom = androidPom, module = androidModule, binary = androidAar, artifactId = "flowbus",
            api = listOf(stdlib, core, runtime, DirectDependency("androidx.lifecycle", "lifecycle-viewmodel-ktx", lifecycle))
        )
        verifyMetadata(
            pom = composePom, module = composeModule, binary = composeAar, artifactId = "flowbus-compose",
            api = listOf(stdlib, core, runtime, DirectDependency("androidx.compose.runtime", "runtime", compose)),
            runtimeOnly = listOf(DirectDependency("androidx.compose.ui", "ui", compose))
        )

        // 真实产物门禁同时检查字节码和样例隔离，避免只验证源码构建目标。
        ZipFile(coreJar).use { jar ->
            val entries = jar.entries().asSequence().toList()
            check(entries.none { it.name.startsWith("com/logan/flowbus/compatibility/") }) {
                "Compatibility consumer must not be packaged in the core artifact."
            }
            val classes = entries.filter { it.name.endsWith(".class") }
            check(classes.isNotEmpty()) { "Core artifact contains no classes." }
            classes.forEach { entry ->
                java.io.DataInputStream(jar.getInputStream(entry)).use { input ->
                    check(input.readInt() == 0xCAFEBABE.toInt()) { "Invalid class: ${entry.name}" }
                    input.readUnsignedShort()
                    check(input.readUnsignedShort() == 52) { "Non-Java-8 class: ${entry.name}" }
                }
            }
        }
        listOf(androidAar, composeAar).forEach { artifact ->
            ZipFile(artifact).use { aar ->
                check(aar.getEntry("classes.jar") != null) { "${artifact.name} is missing classes.jar" }
                check(aar.getEntry("proguard.txt") != null) { "${artifact.name} is missing proguard.txt" }
                var classCount = 0
                ZipInputStream(aar.getInputStream(aar.getEntry("classes.jar"))).use { classes ->
                    var entry = classes.nextEntry
                    while (entry != null) {
                        if (entry.name.endsWith(".class")) {
                            check(!entry.name.contains("/consumer/") && !entry.name.contains("/composeconsumer/")) {
                                "Consumer fixture must not be packaged in ${artifact.name}."
                            }
                            val header = java.io.DataInputStream(classes)
                            check(header.readInt() == 0xCAFEBABE.toInt()) { "Invalid class: ${entry.name}" }
                            header.readUnsignedShort()
                            check(header.readUnsignedShort() == 52) { "Non-Java-8 class: ${entry.name}" }
                            classCount++
                        }
                        entry = classes.nextEntry
                    }
                }
                check(classCount > 0) { "${artifact.name} contains no classes." }
            }
        }
    }
}

val prepareMavenLocalCoreConsumer = tasks.register("prepareMavenLocalCoreConsumer") {
    group = "verification"
    description = "Generate a small Kotlin/JVM consumer project that depends on the Maven local flowbus-core coordinate."
    val consumerDir = layout.buildDirectory.dir("maven-local-core-consumer")
    inputs.property("artifactGroup", artifactGroup)
    inputs.property("artifactVersion", artifactVersion)
    inputs.property("repository", consumerRepositoryUri)
    inputs.property("kotlin", consumerKotlinVersion)
    inputs.file(rootProject.file(
        "flowbus-core/src/compatibility/kotlin/com/logan/flowbus/compatibility/CoreRuntimeConsumer.kt"
    ))
    inputs.file(rootProject.file(
        "flowbus-core/src/compatibility/java/com/logan/flowbus/compatibility/CoreJavaConsumer.java"
    ))
    outputs.dir(consumerDir)
    doLast {
        val root = consumerDir.get().asFile
        root.deleteRecursively()
        root.mkdirs()
        root.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    mavenCentral()
                    gradlePluginPortal()
                }
            }

            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    exclusiveContent {
                        forRepository { maven { url = uri("$consumerRepositoryUri") } }
                        filter { includeGroup("$artifactGroup") }
                    }
                    mavenCentral()
                }
            }

            rootProject.name = "FlowBusCoreMavenLocalConsumer"
            include(":app")
            """.trimIndent()
        )
        root.resolve("build.gradle.kts").writeText("")
        val appDir = root.resolve("app")
        appDir.mkdirs()
        val sourceDir = appDir.resolve("src/main/kotlin/com/logan/flowbus/coreconsumer")
        sourceDir.mkdirs()
        appDir.resolve("build.gradle.kts").writeText(
            """
            import java.time.Duration

            plugins {
                kotlin("jvm") version "$consumerKotlinVersion"
                application
            }

            kotlin {
                jvmToolchain(17)
            }

            java {
                sourceCompatibility = JavaVersion.VERSION_1_8
                targetCompatibility = JavaVersion.VERSION_1_8
            }

            tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
                kotlinOptions.jvmTarget = "1.8"
            }

            application {
                mainClass.set("com.logan.flowbus.compatibility.CoreRuntimeConsumer")
            }

            tasks.named<JavaExec>("run") {
                providers.gradleProperty("flowbus.consumer.java").orNull?.let { executable = it }
                providers.gradleProperty("flowbus.consumer.expectedJava").orNull?.let {
                    systemProperty("flowbus.consumer.expectedJava", it)
                }
                timeout.set(Duration.ofSeconds(30))
            }

            dependencies {
                implementation("$artifactGroup:flowbus-core:$artifactVersion")
            }
            """.trimIndent()
        )
        sourceDir.resolve("CoreConsumer.kt").writeText(
            """
            package com.logan.flowbus.coreconsumer

            import com.logan.flowbus.core.*
            import kotlinx.coroutines.flow.Flow

            data class CoreConsumerEvent(val value: String)

            class CoreConsumer {
                private val bus = FlowBus()
                private val channel = eventChannel<CoreConsumerEvent>("consumer.core")

                // 与旧扩展函数共用星号导入。显式导入的调用另见 CoreRuntimeConsumer。
                val notifyRefresh: () -> PublishResult = bus[signal("consumer.refresh")]::tryPublish
                val publish: (CoreConsumerEvent) -> PublishResult = bus[event<CoreConsumerEvent>("consumer.core")]::tryPublish

                fun sendGlobal(): Boolean {
                    return CoreConsumerEvent("global").send()
                }

                fun sendLocal(): Boolean {
                    return bus.post(CoreConsumerEvent("local"))
                }

                fun observeGlobal(): Flow<CoreConsumerEvent> {
                    return DefaultFlowBus.flow()
                }

                fun observeChannel(): Flow<CoreConsumerEvent> {
                    return channel.flowOn(bus)
                }
            }
            """.trimIndent()
        )
        val runtimeSource = rootProject.file(
            "flowbus-core/src/compatibility/kotlin/com/logan/flowbus/compatibility/CoreRuntimeConsumer.kt"
        )
        runtimeSource.copyTo(sourceDir.resolve("CoreRuntimeConsumer.kt"), overwrite = true)
        val javaSourceDir = appDir.resolve("src/main/java/com/logan/flowbus/compatibility")
        javaSourceDir.mkdirs()
        rootProject.file(
            "flowbus-core/src/compatibility/java/com/logan/flowbus/compatibility/CoreJavaConsumer.java"
        ).copyTo(javaSourceDir.resolve("CoreJavaConsumer.java"), overwrite = true)
    }
}

// 原版 Android fixture 的编译输入独立于候选消费者的运行图。
val legacyAndroidArtifacts = configurations.create("legacyAndroidArtifacts") {
    isCanBeResolved = true
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    add(legacyAndroidArtifacts.name, "$artifactGroup:flowbus:1.1.0@aar")
    add(legacyAndroidArtifacts.name, "$artifactGroup:flowbus-core:1.1.0")
}

// 原版 1.3.0 只用于 fixture 编译；候选应用运行图仅使用封存候选。
val released130Artifacts = configurations.create("released130Artifacts") {
    isCanBeResolved = true
    isCanBeConsumed = false
    isTransitive = false
}
dependencies {
    add(released130Artifacts.name, "$artifactGroup:flowbus-core:1.3.0")
    add(released130Artifacts.name, "$artifactGroup:flowbus:1.3.0@aar")
    add(released130Artifacts.name, "$artifactGroup:flowbus-compose:1.3.0@aar")
}

fun prepareLegacy130(root: File, role: String, compileSdk: Int) {
    val legacy = root.resolve("legacy130")
    rootProject.file("compatibility/$role-consumer/legacy130").copyRecursively(legacy, overwrite = true)
    val baseline = legacy.resolve("baseline").apply { mkdirs() }
    val metadata = (JsonSlurper().parse(rootProject.file("compatibility/core-binary-consumer/baselines.json"))
        as Map<*, *>)["1.3.0"] as Map<*, *>
    val selected = if (role == "android") setOf("flowbus-core", "flowbus") else setOf("flowbus-core", "flowbus-compose")
    val digests = linkedMapOf<String, String>()
    val classes = linkedMapOf<String, String>()
    fun digest(file: File): String = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    released130Artifacts.resolvedConfiguration.resolvedArtifacts.filter { it.name in selected }.forEach { artifact ->
        val key = when (artifact.name) {
            "flowbus-core" -> "coreSha256"
            "flowbus" -> "androidSha256"
            else -> "composeSha256"
        }
        check(digest(artifact.file) == metadata[key]) { "Unexpected published 1.3.0 artifact: ${artifact.file.name}" }
        digests[artifact.file.name] = digest(artifact.file)
        val jar = baseline.resolve("${artifact.name}.jar")
        if (artifact.extension == "aar") ZipFile(artifact.file).use { zip ->
            jar.writeBytes(zip.getInputStream(checkNotNull(zip.getEntry("classes.jar"))).readBytes())
        } else artifact.file.copyTo(jar, overwrite = true)
        classes[jar.name] = digest(jar)
    }
    check(classes.size == selected.size) { "Missing published 1.3.0 fixture inputs" }
    baseline.resolve("identity.json").writeText(groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(
        mapOf("artifactsSha256" to digests, "classesSha256" to classes)
    )) + "\n")
    legacy.resolve("src/main/AndroidManifest.xml").writeText("<manifest />")
    val runtimeModules = if (role == "android") listOf("flowbus-core", "flowbus")
        else listOf("flowbus-core", "flowbus", "flowbus-compose")
    val replacements = mapOf(
        "@AGP@" to libsCatalog.version("agp"),
        "@KOTLIN@" to if (role == "android") consumerKotlinVersion else libsCatalog.version("kotlin"),
        "@ROLE@" to role, "@COMPILE_SDK@" to compileSdk.toString(),
        "@LIFECYCLE@" to libsCatalog.version("lifecycle_version"), "@GROUP@" to artifactGroup,
        "@CANDIDATE_VERSION@" to artifactVersion,
        "@COMPOSE_CONFIG@" to if (role == "compose")
            "buildFeatures { compose = true }; composeOptions { kotlinCompilerExtensionVersion = \"1.5.15\" }" else "",
        "@COMPOSE_DEPENDENCY@" to if (role == "compose")
            "compileOnly(\"androidx.compose.runtime:runtime:1.5.4\")" else "",
        "@RUNTIME_MODULES@" to runtimeModules.joinToString(", ") { "\"$it\"" },
        "@CANDIDATE_ARTIFACTS@" to runtimeModules.joinToString(", ") {
            val extension = if (it == "flowbus-core") "jar" else "aar"
            "\"$it\" to \"${mavenLocalRoot.resolve("$it/$artifactVersion/$it-$artifactVersion.$extension").invariantSeparatorsPath}\""
        }
    )
    legacy.resolve("build.gradle.kts").writeText(replacements.entries.fold(
        rootProject.file("compatibility/legacy130-build.gradle.kts.template").readText()
    ) { script, (token, value) -> script.replace(token, value) })
}

val prepareMavenLocalConsumer = tasks.register("prepareMavenLocalConsumer") {
    group = "verification"
    description = "Generate a small Android consumer project that depends on the Maven local flowbus coordinate."
    val consumerDir = layout.buildDirectory.dir("maven-local-consumer")
    inputs.property("artifactGroup", artifactGroup)
    inputs.property("artifactVersion", artifactVersion)
    inputs.property("repository", consumerRepositoryUri)
    inputs.property("agp", libsCatalog.version("agp"))
    inputs.property("kotlin", consumerKotlinVersion)
    inputs.dir(rootProject.file("compatibility/android-consumer/app/src/main/java"))
    inputs.dir(rootProject.file("compatibility/android-consumer/legacy/src"))
    inputs.dir(rootProject.file("compatibility/android-consumer/legacy130"))
    inputs.file(rootProject.file("compatibility/legacy130-build.gradle.kts.template"))
    inputs.file(rootProject.file("compatibility/core-binary-consumer/baselines.json"))
    inputs.files(released130Artifacts)
    trackConsumerAndroidBaseline(consumerAndroidCompileSdk)
    outputs.dir(consumerDir)
    doLast {
        val root = consumerDir.get().asFile
        root.deleteRecursively()
        root.mkdirs()
        root.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }

            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    exclusiveContent {
                        forRepository { maven { url = uri("$consumerRepositoryUri") } }
                        filter { includeGroup("$artifactGroup") }
                    }
                    google()
                    mavenCentral()
                }
            }

            rootProject.name = "FlowBusMavenLocalConsumer"
            include(":app", ":legacy", ":legacy130")
            """.trimIndent()
        )
        root.resolve("build.gradle.kts").writeText("")
        root.resolve("gradle.properties").writeText(
            """
            android.useAndroidX=true
            """.trimIndent()
        )
        val legacy = root.resolve("legacy")
        legacy.resolve("baseline").mkdirs()
        legacyAndroidArtifacts.files.forEach { artifact ->
            val expected = if (artifact.extension == "aar")
                "bc7eb2750832da36f49f6be797ea76e922b864093b8ff0d3513b41a3f3450b6a"
            else "ffafa4c77ed1e7b8183f53de26a14904b37a5d6958b49fa6930d2273173fcb9f"
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(artifact.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            check(digest == expected) { "Unexpected legacy compile artifact: ${artifact.name}" }
            if (artifact.extension == "aar") ZipFile(artifact).use { zip ->
                legacy.resolve("baseline/android.jar").writeBytes(zip.getInputStream(zip.getEntry("classes.jar")).readBytes())
            } else artifact.copyTo(legacy.resolve("baseline/core.jar"), overwrite = true)
        }
        rootProject.file("compatibility/android-consumer/legacy/src").copyRecursively(legacy.resolve("src"), overwrite = true)
        legacy.resolve("src/main/AndroidManifest.xml").writeText("<manifest />")
        legacy.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("com.android.library") version "${libsCatalog.version("agp")}"
                kotlin("android") version "$consumerKotlinVersion"
            }
            android {
                namespace = "com.logan.flowbus.consumer.legacy"
                compileSdk = $consumerAndroidCompileSdk
                defaultConfig { minSdk = 21 }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_1_8
                    targetCompatibility = JavaVersion.VERSION_1_8
                }
                kotlinOptions { jvmTarget = "1.8" }
            }
            dependencies {
                compileOnly(files("baseline/core.jar", "baseline/android.jar"))
                compileOnly("androidx.lifecycle:lifecycle-runtime-ktx:${libsCatalog.version("lifecycle_version")}")
                compileOnly("androidx.lifecycle:lifecycle-viewmodel-ktx:${libsCatalog.version("lifecycle_version")}")
                testImplementation("$artifactGroup:flowbus:$artifactVersion")
                testImplementation("junit:junit:4.13.2")
                testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:${libsCatalog.version("kotlinx_coroutines")}")
            }
            tasks.withType<Test>().configureEach {
                outputs.upToDateWhen { false }
                outputs.doNotCacheIf("Runtime compatibility must execute for this invocation") { true }
                inputs.files(
                    "${mavenLocalRoot.resolve("flowbus-core/$artifactVersion/flowbus-core-$artifactVersion.jar").invariantSeparatorsPath}",
                    "${mavenLocalRoot.resolve("flowbus/$artifactVersion/flowbus-$artifactVersion.aar").invariantSeparatorsPath}"
                ).withPropertyName("candidateArtifacts")
                doFirst { layout.buildDirectory.file("reports/binary-android-compatibility.txt").get().asFile.delete() }
                classpath = classpath.filter { !it.canonicalPath.startsWith(file("baseline").canonicalPath + File.separator) }
                systemProperty("flowbus.candidate.core", "${mavenLocalRoot.resolve("flowbus-core/$artifactVersion/flowbus-core-$artifactVersion.jar").invariantSeparatorsPath}")
                systemProperty("flowbus.candidate.android", "${mavenLocalRoot.resolve("flowbus/$artifactVersion/flowbus-$artifactVersion.aar").invariantSeparatorsPath}")
                systemProperty("flowbus.legacy.classes", layout.buildDirectory.dir("tmp/kotlin-classes/release").get().asFile.absolutePath)
                systemProperty("flowbus.legacy.report", layout.buildDirectory.file("reports/binary-android-compatibility.txt").get().asFile.absolutePath)
            }
            """.trimIndent()
        )
        prepareLegacy130(root, "android", consumerAndroidCompileSdk)
        val appDir = root.resolve("app")
        appDir.mkdirs()
        val sourceDir = appDir.resolve("src/main/java/com/logan/flowbus/consumer")
        sourceDir.mkdirs()
        appDir.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("com.android.application") version "${libsCatalog.version("agp")}"
                kotlin("android") version "$consumerKotlinVersion"
            }

            android {
                namespace = "com.logan.flowbus.consumer"
                compileSdk = $consumerAndroidCompileSdk

                defaultConfig {
                    applicationId = "com.logan.flowbus.consumer"
                    minSdk = ${libsCatalog.version("min_sdk_version")}
                    targetSdk = ${libsCatalog.version("target_sdk_version")}
                    versionCode = 1
                    versionName = "1.0"
                }

                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_1_8
                    targetCompatibility = JavaVersion.VERSION_1_8
                }

                kotlinOptions {
                    jvmTarget = "1.8"
                }

                buildTypes {
                    getByName("release") {
                        isMinifyEnabled = true
                        proguardFiles(
                            getDefaultProguardFile("proguard-android-optimize.txt"),
                            "proguard-rules.pro"
                        )
                    }
                }
            }

            dependencies {
                implementation("$artifactGroup:flowbus:$artifactVersion")
                implementation(project(":legacy"))
                implementation(files(rootProject.project(":legacy130").layout.buildDirectory.file("frozen/legacy130-android.jar"))
                    .builtBy(":legacy130:freezeLegacy130"))
            }
            """.trimIndent()
        )
        appDir.resolve("proguard-rules.pro").writeText("")
        appDir.resolve("src/main").mkdirs()
        appDir.resolve("src/main/AndroidManifest.xml").writeText(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <application android:name=".ConsumerApplication">
                    <activity android:name=".ConsumerActivity" android:exported="true">
                        <intent-filter>
                            <action android:name="android.intent.action.MAIN" />
                            <category android:name="android.intent.category.LAUNCHER" />
                        </intent-filter>
                    </activity>
                </application>
            </manifest>
            """.trimIndent()
        )
        sourceDir.resolve("ConsumerApplication.kt").writeText(
            """
            package com.logan.flowbus.consumer

            import android.app.Application
            import com.logan.flowbus.eventChannel
            import com.logan.flowbus.tryPost

            class ConsumerApplication : Application() {
                override fun onCreate() {
                    super.onCreate()
                    val channel = eventChannel<String>("consumer.smoke")
                    channel.tryPost("ready")
                }
            }
            """.trimIndent()
        )
        rootProject.file(
            "compatibility/android-consumer/app/src/main/java/com/logan/flowbus/consumer/ConsumerActivity.kt"
        ).copyTo(sourceDir.resolve("ConsumerActivity.kt"), overwrite = true)
        rootProject.file("compatibility/android-consumer/app/src/main/java/com/logan/flowbus/consumer")
            .listFiles { file -> file.extension == "java" }.orEmpty().forEach {
                it.copyTo(sourceDir.resolve(it.name), overwrite = true)
            }
    }
}

tasks.register<GradleBuild>("verifyMavenLocalConsumer") {
    group = "verification"
    description = "Build a minified Android consumer from Maven local coordinates."
    dependsOn(candidatePrerequisite, prepareMavenLocalConsumer)
    dir = layout.buildDirectory.dir("maven-local-consumer").get().asFile
    tasks = listOf(":legacy:testReleaseUnitTest", ":app:assembleRelease", ":legacy130:verifyLegacy130Identity")
    doFirst { dir.resolve("legacy130/build/reports/binary-compatibility.json").delete() }
}

tasks.register<GradleBuild>("verifyMavenLocalCoreConsumer") {
    group = "verification"
    description = "Compile and run a Kotlin/JVM consumer from the Maven local flowbus-core coordinate."
    dependsOn(candidatePrerequisite, prepareMavenLocalCoreConsumer)
    dir = layout.buildDirectory.dir("maven-local-core-consumer").get().asFile
    tasks = listOf(":app:compileKotlin", ":app:run")
    // GradleBuild 不自动继承 -P 参数，显式传递运行 JVM，避免 Java 8 门禁实际在构建 JVM 上运行。
    startParameter.projectProperties = startParameter.projectProperties + listOf(
        "flowbus.consumer.java", "flowbus.consumer.expectedJava"
    ).mapNotNull { name -> providers.gradleProperty(name).orNull?.let { name to it } }.toMap()
}

val binaryConsumerBaselinesFile = rootProject.file("compatibility/core-binary-consumer/baselines.json")
val binaryConsumerBaselines = JsonSlurper().parse(binaryConsumerBaselinesFile) as Map<*, *>
val binaryConsumerBaselineVersion = providers.gradleProperty("flowbus.consumer.baselineVersion").orElse("1.0.7").get()
require(binaryConsumerBaselines.containsKey(binaryConsumerBaselineVersion)) { "Unsupported binary consumer baseline: $binaryConsumerBaselineVersion" }
val binaryConsumerDirectory = layout.buildDirectory.dir(
    if (binaryConsumerBaselineVersion == "1.0.7") "maven-local-binary-core-consumer"
    else "maven-local-binary-core-consumer-$binaryConsumerBaselineVersion"
)

val prepareMavenLocalBinaryCoreConsumer = tasks.register("prepareMavenLocalBinaryCoreConsumer") {
    group = "verification"
    description = "Generate a consumer compiled only against the published $binaryConsumerBaselineVersion core JAR."
    val consumerDir = binaryConsumerDirectory
    val templateDir = rootProject.file("compatibility/core-binary-consumer")
    val candidateJar = mavenLocalRoot.resolve("flowbus-core/$artifactVersion/flowbus-core-$artifactVersion.jar")
    inputs.dir(templateDir.resolve("src"))
    inputs.dir(templateDir.resolve("src-1.1.0"))
    inputs.dir(templateDir.resolve("src-1.2.0"))
    inputs.dir(templateDir.resolve("src-1.3.0"))
    inputs.dir(templateDir.resolve("src-1.4.0"))
    inputs.file(binaryConsumerBaselinesFile)
    inputs.property("baselineVersion", binaryConsumerBaselineVersion)
    inputs.file(templateDir.resolve("build.gradle.kts.template"))
    inputs.property("artifactGroup", artifactGroup)
    inputs.property("candidateJar", candidateJar.absolutePath)
    inputs.property("kotlin", consumerKotlinVersion)
    inputs.property("stdlib", libsCatalog.version("kotlin"))
    inputs.property("coroutines", libsCatalog.version("kotlinx_coroutines"))
    outputs.dir(consumerDir)
    doLast {
        val root = consumerDir.get().asFile
        root.mkdirs()
        root.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories { mavenCentral() }
            }
            rootProject.name = "FlowBusBinaryCoreConsumer"
            """.trimIndent()
        )
        templateDir.resolve("src").copyRecursively(root.resolve("src"), overwrite = true)
        if (binaryConsumerBaselineVersion in setOf("1.1.0", "1.2.0", "1.3.0", "1.3.1", "1.4.0")) {
            templateDir.resolve("src-1.1.0").copyRecursively(root.resolve("src"), overwrite = true)
        }
        if (binaryConsumerBaselineVersion in setOf("1.2.0", "1.3.0", "1.3.1", "1.4.0")) {
            templateDir.resolve("src-1.2.0").copyRecursively(root.resolve("src"), overwrite = true)
        }
        // 1.3.1 没有新增公开 API，复用调用源码；编译输入与报告仍按所选原版独立。
        if (binaryConsumerBaselineVersion in setOf("1.3.0", "1.3.1", "1.4.0")) {
            templateDir.resolve("src-1.3.0").copyRecursively(root.resolve("src"), overwrite = true)
        }
        if (binaryConsumerBaselineVersion == "1.4.0") {
            templateDir.resolve("src-1.4.0").copyRecursively(root.resolve("src"), overwrite = true)
        }
        val consumerSource = root.resolve("src/main/kotlin/com/logan/flowbus/binaryconsumer/BinaryCoreConsumer.kt")
        consumerSource.writeText(consumerSource.readText().replace(
            "// @VERSION_SPECIFIC_CHECK@",
            when (binaryConsumerBaselineVersion) {
                "1.1.0" -> "BinaryCoreConsumer110.verify()"
                "1.2.0" -> "BinaryCoreConsumer110.verify(); BinaryCoreConsumer120.verify()"
                "1.4.0" -> "BinaryCoreConsumer110.verify(); BinaryCoreConsumer120.verify(); BinaryCoreConsumer130.verify(); BinaryCoreConsumer140.verify()"
                "1.3.0", "1.3.1" -> "BinaryCoreConsumer110.verify(); BinaryCoreConsumer120.verify(); BinaryCoreConsumer130.verify()"
                else -> ""
            }
        ))
        val baselineMetadata = checkNotNull(binaryConsumerBaselines[binaryConsumerBaselineVersion]) as Map<*, *>
        val replacements = mapOf(
            "@GROUP@" to artifactGroup,
            "@KOTLIN@" to consumerKotlinVersion,
            "@STDLIB@" to libsCatalog.version("kotlin"),
            "@COROUTINES@" to libsCatalog.version("kotlinx_coroutines"),
            "@BASELINE@" to binaryConsumerBaselineVersion,
            "@BASELINE_SHA256@" to checkNotNull(baselineMetadata["coreSha256"]).toString(),
            "@CANDIDATE@" to candidateJar.absolutePath.replace('\\', '/')
        )
        val script = replacements.entries.fold(templateDir.resolve("build.gradle.kts.template").readText()) {
            text, (token, value) -> text.replace(token, value)
        }
        root.resolve("build.gradle.kts").writeText(script)
    }
}

tasks.register<GradleBuild>("verifyMavenLocalBinaryCoreConsumer") {
    group = "verification"
    description = "Run unchanged $binaryConsumerBaselineVersion Kotlin/Java consumer bytecode on published and candidate core JARs."
    dependsOn(candidatePrerequisite, prepareMavenLocalBinaryCoreConsumer)
    dir = binaryConsumerDirectory.get().asFile
    tasks = listOf("verifyBinaryCompatibility")
    startParameter.projectProperties = startParameter.projectProperties + listOf(
        "flowbus.consumer.java", "flowbus.consumer.expectedJava"
    ).mapNotNull { name -> providers.gradleProperty(name).orNull?.let { name to it } }.toMap()
}

val prepareMavenLocalComposeConsumer = tasks.register("prepareMavenLocalComposeConsumer") {
    group = "verification"
    description = "Generate an isolated Compose consumer using the current candidate Maven coordinates."
    val consumerDir = layout.buildDirectory.dir("maven-local-compose-consumer")
    // 默认先验证与 Lifecycle 2.6.2 基线接近的消费者；较新 Compose 作为独立实验选择。
    val composeVersion = providers.gradleProperty("flowbus.consumer.composeVersion").orElse("1.5.4").get()
    // 导航验证仅在显式选择时加入消费者，默认组合保持原有依赖与源码。
    val navigationVersion = providers.gradleProperty("flowbus.consumer.navigationVersion").orNull
    val navHostEnabled = providers.gradleProperty("flowbus.consumer.navHost").map { value ->
        when (value) {
            "true" -> true
            "false" -> false
            else -> error("flowbus.consumer.navHost must be true or false.")
        }
    }.orElse(false).get()
    require(!navHostEnabled || navigationVersion != null) {
        "NavHost verification requires flowbus.consumer.navigationVersion."
    }
    inputs.dir(rootProject.file("compatibility/compose-consumer/app"))
    inputs.dir(rootProject.file("compatibility/compose-consumer/legacy130"))
    inputs.file(rootProject.file("compatibility/legacy130-build.gradle.kts.template"))
    inputs.file(rootProject.file("compatibility/core-binary-consumer/baselines.json"))
    inputs.files(released130Artifacts)
    if (navigationVersion != null) {
        inputs.dir(rootProject.file("compatibility/navigation-consumer/app"))
    }
    if (navHostEnabled) inputs.dir(rootProject.file("compatibility/navhost-consumer/app"))
    inputs.property("artifactGroup", artifactGroup)
    inputs.property("artifactVersion", artifactVersion)
    inputs.property("repository", consumerRepositoryUri)
    inputs.property("agp", libsCatalog.version("agp"))
    inputs.property("kotlin", libsCatalog.version("kotlin"))
    inputs.property("lifecycle", libsCatalog.version("lifecycle_version"))
    inputs.property("composeVersion", composeVersion)
    inputs.property("navigationVersion", navigationVersion ?: "none")
    inputs.property("navHost", navHostEnabled)
    trackConsumerAndroidBaseline()
    outputs.dir(consumerDir)
    doLast {
        val root = consumerDir.get().asFile
        root.deleteRecursively()
        root.mkdirs()
        rootProject.file("compatibility/compose-consumer/app")
            .copyRecursively(root.resolve("app"), overwrite = true)
        if (navigationVersion != null) {
            rootProject.file("compatibility/navigation-consumer/app")
                .copyRecursively(root.resolve("app"), overwrite = true)
        }
        if (navHostEnabled) {
            rootProject.file("compatibility/navhost-consumer/app")
                .copyRecursively(root.resolve("app"), overwrite = true)
            root.resolve("app/src/main/java/com/logan/flowbus/composeconsumer/NavHostVerificationProfile.kt").writeText(
                """
                package com.logan.flowbus.composeconsumer

                // 仅对本轮已选择的新版组合要求观察默认动画期间的真实 owner 阈值。
                internal const val NAV_HOST_EXPECT_ANIMATED_TRANSITION = ${navigationVersion == "2.8.3"}
                """.trimIndent()
            )
        }
        root.resolve("settings.gradle.kts").writeText(
            """
            pluginManagement {
                repositories {
                    google()
                    mavenCentral()
                    gradlePluginPortal()
                }
            }
            dependencyResolutionManagement {
                repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
                repositories {
                    exclusiveContent {
                        forRepository { maven { url = uri("$consumerRepositoryUri") } }
                        filter { includeGroup("$artifactGroup") }
                    }
                    google()
                    mavenCentral()
                }
            }
            rootProject.name = "FlowBusComposeMavenLocalConsumer"
            include(":app", ":legacy130")
            """.trimIndent()
        )
        root.resolve("build.gradle.kts").writeText("")
        root.resolve("gradle.properties").writeText("android.useAndroidX=true")
        prepareLegacy130(root, "compose", libsCatalog.version("compile_sdk_version").toInt())
        root.resolve("app/build.gradle.kts").writeText(
            """
            plugins {
                id("com.android.application") version "${libsCatalog.version("agp")}"
                kotlin("android") version "${libsCatalog.version("kotlin")}"
            }
            android {
                namespace = "com.logan.flowbus.composeconsumer"
                compileSdk = ${libsCatalog.version("compile_sdk_version")}
                defaultConfig {
                    applicationId = "com.logan.flowbus.composeconsumer"
                    minSdk = ${libsCatalog.version("min_sdk_version")}
                    targetSdk = ${libsCatalog.version("target_sdk_version")}
                    versionCode = 1
                    versionName = "1.0"
                }
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_1_8
                    targetCompatibility = JavaVersion.VERSION_1_8
                }
                kotlinOptions { jvmTarget = "1.8" }
                buildFeatures { compose = true }
                composeOptions { kotlinCompilerExtensionVersion = "1.5.15" }
                buildTypes {
                    getByName("release") {
                        isMinifyEnabled = true
                        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
                    }
                }
            }
            dependencies {
                implementation("$artifactGroup:flowbus:$artifactVersion")
                implementation("$artifactGroup:flowbus-compose:$artifactVersion")
                implementation(files(rootProject.project(":legacy130").layout.buildDirectory.file("frozen/legacy130-compose.jar"))
                    .builtBy(":legacy130:freezeLegacy130"))
                implementation("androidx.activity:activity-compose:1.8.2")
                implementation("androidx.compose.runtime:runtime:$composeVersion")
                implementation("androidx.compose.ui:ui:$composeVersion")
                implementation("androidx.lifecycle:lifecycle-runtime-ktx:${libsCatalog.version("lifecycle_version")}")
                ${navigationVersion?.let { "implementation(\"androidx.navigation:navigation-runtime:$it\")" } ?: ""}
                ${if (navHostEnabled) "implementation(\"androidx.navigation:navigation-compose:$navigationVersion\")" else ""}
            }
            """.trimIndent()
        )
    }
}

tasks.register<GradleBuild>("verifyMavenLocalComposeConsumer") {
    group = "verification"
    description = "Build a minified Compose consumer; Compose dependencies stay outside the base library."
    dependsOn(candidatePrerequisite, prepareMavenLocalComposeConsumer)
    dir = layout.buildDirectory.dir("maven-local-compose-consumer").get().asFile
    tasks = listOf(":app:assembleRelease", ":legacy130:verifyLegacy130Identity")
    doFirst { dir.resolve("legacy130/build/reports/binary-compatibility.json").delete() }
}
