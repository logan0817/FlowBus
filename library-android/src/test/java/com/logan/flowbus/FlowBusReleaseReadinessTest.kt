package com.logan.flowbus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

class FlowBusReleaseReadinessTest {

    @Test
    fun `sample release build enables minify for consumer shrink validation`() {
        val appBuild = File("../app/build.gradle.kts").readText()

        assertTrue(appBuild.contains("getByName(\"release\")"))
        assertTrue(appBuild.contains("isMinifyEnabled = true"))
        assertTrue(appBuild.contains("testBuildType = \"release\""))
        assertTrue(appBuild.contains("signingConfig = signingConfigs.getByName(\"debug\")"))
        assertTrue(appBuild.contains("testProguardFiles(\"proguard-android-test.pro\")"))
        val appRules = File("../app/proguard-rules.pro").readText()
        assertTrue("Target app ProGuard rules must not keep all AndroidX classes.", !appRules.contains("androidx.**"))
        assertTrue("Target app ProGuard rules must not keep all Kotlin classes.", !appRules.contains("kotlin.**"))
        assertTrue(
            "Target app ProGuard rules must not keep all Guava listenablefuture classes.",
            !appRules.contains("com.google.common.util.concurrent.**")
        )
        assertTrue(appRules.contains("androidx.tracing.Trace"))
        assertTrue(appRules.contains("kotlin.LazyKt"))
        assertTrue(appRules.contains("kotlin.collections.**"))
        assertTrue(appRules.contains("kotlin.text.**"))
        assertTrue(appRules.contains("kotlin.jvm.internal.Reflection"))
        assertTrue(appRules.contains("kotlin.reflect.KClass"))
        assertTrue(appRules.contains("com.google.common.util.concurrent.ListenableFuture"))
        assertTrue(appRules.contains("**.R$*"))
        assertTrue(appRules.contains("com.logan.flowbusapp.**Activity"))
        val activityRule = File("../app/src/androidTest/java/com/logan/flowbusapp/testutil/ShellLaunchedActivityRule.kt")
            .readText()
        assertTrue(activityRule.contains("launchTargetApp(instrumentation, targetContext.packageName)"))
        assertTrue(activityRule.contains("packageName/.MainActivity"))
        assertTrue(activityRule.contains("targetContext.startActivity"))
        assertTrue(activityRule.contains("waitForResumedActivity"))
        assertTrue(
            "Release instrumentation launch must not depend on global idle from startActivitySync.",
            !activityRule.contains("startActivitySync")
        )
        assertTrue("Release instrumentation must only shell-launch the exported launcher activity.", !activityRule.contains("packageName/\${activityClass.name}"))
        assertTrue(!activityRule.contains("ActivityScenario.launchActivityForResult"))
        assertTrue(
            "Release instrumentation should use AndroidX Test bootstrap instead of a hand-rolled PendingIntent launcher.",
            !activityRule.contains("PendingIntent.getActivity")
        )
        val releaseManifest = File("../app/src/release/AndroidManifest.xml")
        assertTrue(
            "Release manifest must not export sample-only activities for instrumentation startup.",
            !releaseManifest.exists() || !releaseManifest.readText().contains("android:exported=\"true\"")
        )
        val androidTestRules = File("../app/proguard-android-test.pro").readText()
        assertTrue(androidTestRules.contains("javax.lang.model.element.Modifier"))
        assertTrue(androidTestRules.contains("androidx.tracing"))
    }

    @Test
    fun `maven local verification checks public dependency metadata`() {
        val releaseVerification = File("../gradle/release-verification.gradle.kts").readText()

        listOf(
            "pom = corePom",
            "module = coreModule",
            "pom = androidPom",
            "module = androidModule",
            "org.jetbrains.kotlinx",
            "kotlinx-coroutines-core",
            "androidx.lifecycle",
            "lifecycle-runtime-ktx",
            "lifecycle-viewmodel-ktx",
            "compile",
            "prepareMavenLocalConsumer",
            "verifyMavenLocalConsumer",
            "prepareMavenLocalCoreConsumer",
            "verifyMavenLocalCoreConsumer",
            "POM_LICENSE_NAME",
            "POM_DEVELOPER_ID",
            "android.useAndroidX=true",
            "kotlinOptions",
            "compatibility/android-consumer/app/src/main/java/com/logan/flowbus/consumer/ConsumerActivity.kt",
            "copyTo(sourceDir.resolve(\"ConsumerActivity.kt\"), overwrite = true)"
        ).forEach { expected ->
            assertTrue("Missing release metadata gate: $expected", releaseVerification.contains(expected))
        }

        // 消费者源码已提取为 fixture，门禁同时检查脚本接入与实际调用。
        val consumer = File(
            "../compatibility/android-consumer/app/src/main/java/com/logan/flowbus/consumer/ConsumerActivity.kt"
        ).readText()
        listOf("collectEvent", "onEvent", "postScopedEvent").forEach { api ->
            assertTrue("Missing legacy consumer import: $api", consumer.contains("import com.logan.flowbus.$api"))
        }
        listOf("owner.collectEvent(", "owner.onEvent<Int>(", "owner.postScopedEvent(").forEach { call ->
            assertTrue("Missing legacy consumer call: $call", consumer.contains(call))
        }
    }

    @Test
    fun `ci runs maven local artifact and minified consumer gates`() {
        val ci = File("../.github/workflows/ci.yml").readText() +
            File("../.github/actions/setup-verification/action.yml").readText()

        assertTrue(ci.contains("permissions:"))
        assertTrue(ci.contains("contents: read"))
        assertTrue(ci.contains("cache-read-only: false"))
        assertTrue("SDK setup must not use the removed tools package.", ci.contains("packages: platform-tools"))
        assertTrue(ci.contains("verifyMavenLocalArtifacts"))
        assertTrue(ci.contains("verifyMavenLocalConsumer"))
        assertTrue(ci.contains("verifyMavenLocalCoreConsumer"))
        assertTrue(ci.contains("bash compatibility/run-api35.sh"))
        val api35Script = File("../compatibility/run-api35.sh").readText()
        assertTrue(api35Script.contains(":app:connectedReleaseAndroidTest"))
        assertTrue(api35Script.contains("wm dismiss-keyguard"))
        assertTrue(ci.contains("bash compatibility/run-api21.sh"))
        val api21Script = File("../compatibility/run-api21.sh").readText()
        assertTrue(api21Script.contains("set -euo pipefail"))
        assertTrue(api21Script.contains("ANDROID_SERIAL=emulator-5554 ./gradlew :library-android:connectedDebugAndroidTest"))
        assertTrue(api21Script.contains("properties[\"ro.build.version.sdk\"] == \"21\""))
        assertTrue(ci.contains("if: always()"))
        assertTrue(ci.contains("uses: actions/upload-artifact@v4"))
        listOf(
            "library-android/build/outputs/androidTest-results/",
            "build/api21-environment/",
            "build/android-consumer-device/",
            "build/compose-effects-device/",
            "build/compose-policies-device/",
            "build/navigation-device/",
            "build/navhost-device/"
        ).forEach { path ->
            assertTrue("CI must preserve device evidence: $path", ci.contains(path))
        }
    }

    @Test
    fun `release checklist documents shrink and dependency metadata gates`() {
        val checklist = File("../docs/release-checklist.md").readText()
        val englishChecklist = File("../docs/en/release-checklist.md").readText()
        val releaseNotes = File("../docs/release-notes-1.2.0.md").readText()
        val englishReleaseNotes = File("../docs/en/release-notes-1.2.0.md").readText()
        val changelog = File("../CHANGELOG.md").readText()

        listOf(checklist to "依赖", englishChecklist to "dependency").forEach { (text, dependencyText) ->
            assertTrue(text.contains("R8"))
            assertTrue(text.contains("POM"))
            assertTrue(text.contains("module metadata"))
            assertTrue(text.contains("verifyMavenLocalConsumer"))
            assertTrue(text.contains("verifyMavenLocalCoreConsumer"))
            assertTrue(text.contains(":app:connectedReleaseAndroidTest"))
            assertTrue("Release notes/checklist must not point release validation at app debug instrumentation.", !text.contains(":app:connectedDebugAndroidTest"))
            assertTrue(text.contains(dependencyText))
        }
        listOf(releaseNotes, englishReleaseNotes).forEach { text ->
            assertTrue(text.contains(":app:connectedReleaseAndroidTest"))
            assertTrue("Release notes must not point release validation at app debug instrumentation.", !text.contains(":app:connectedDebugAndroidTest"))
        }
        listOf("verifyMavenLocalCoreConsumer", "verifyMavenLocalConsumer", "license", "developer").forEach { expected ->
            assertTrue("CHANGELOG must summarize release gate: $expected", changelog.contains(expected))
        }
    }

    @Test
    fun `published versions and installation examples remain consistent`() {
        val releaseVersion = "2.0.0"
        val sourceVersion = "2.0.0"
        val versionNotes = File("../docs/release-notes-2.0.0.md").readText()
        val englishVersionNotes = File("../docs/en/release-notes-2.0.0.md").readText()
        val gradleProperties = Properties().apply {
            File("../gradle.properties").reader().use { load(it) }
        }
        val versionCatalog = File("../gradle/libs.versions.toml").readText()
        val rootReadme = File("../README.md").readText()
        val rootEnglishReadme = File("../README_EN.md").readText()
        val coreReadme = File("../flowbus-core/README.md").readText()
        val coreEnglishReadme = File("../flowbus-core/README_EN.md").readText()
        val androidReadme = File("../library-android/README.md").readText()
        val androidEnglishReadme = File("../library-android/README_EN.md").readText()
        val checklist = File("../docs/release-checklist.md").readText()
        val englishChecklist = File("../docs/en/release-checklist.md").readText()
        val releaseNotes = File("../docs/release-notes-1.2.0.md").readText()
        val englishReleaseNotes = File("../docs/en/release-notes-1.2.0.md").readText()
        val changelog = File("../CHANGELOG.md").readText()

        // APP_VERSION_NAME 包含 VERSION_NAME，必须分别核对生效值及清单中当前版本的整项声明。
        val versions = mapOf(
            "VERSION_NAME" to sourceVersion, "APP_VERSION_NAME" to sourceVersion, "APP_VERSION_CODE" to "14"
        )
        for ((name, version) in versions) {
            assertEquals("gradle.properties $name", version, gradleProperties.getProperty(name))
        }
        for (text in listOf(checklist, englishChecklist)) {
            val fields = text.lineSequence().first { it.contains(" · ") }.split(" · ").drop(1)
            assertEquals("Current release checklist", versions.map { (k, v) -> "$k=$v" }, fields)
        }
        val catalogVersions = versionCatalog.substringAfter("[versions]").substringBefore("[libraries]")
        val entries = catalogVersions.lineSequence().map { it.substringBefore('#').trim() }
            .filter { it.substringBefore('=').trim() == "flowbus_version" }
            .map { it.substringAfter('=').trim() }.toList()
        assertEquals("Catalog flowbus_version", listOf("\"$sourceVersion\""), entries)

        listOf(
            rootReadme to "flowbus:$releaseVersion",
            rootReadme to "flowbus-core:$releaseVersion",
            rootEnglishReadme to "flowbus:$releaseVersion",
            rootEnglishReadme to "flowbus-core:$releaseVersion",
            coreReadme to "flowbus-core:$releaseVersion",
            coreEnglishReadme to "flowbus-core:$releaseVersion",
            androidReadme to "flowbus:$releaseVersion",
            androidEnglishReadme to "flowbus:$releaseVersion",
            File("../library-compose/README.md").readText() to "flowbus-compose:$releaseVersion",
            File("../library-compose/README_EN.md").readText() to "flowbus-compose:$releaseVersion",
            versionNotes to "**$releaseVersion**",
            englishVersionNotes to "**$releaseVersion**",
            releaseNotes to "FlowBus 1.2.0",
            englishReleaseNotes to "FlowBus 1.2.0",
            changelog to "## 1.3.0"
        ).forEach { (text, expected) ->
            assertTrue("Release target must include `$expected`.", text.contains(expected))
        }
        listOf("../app/src/androidTest/AndroidManifest.xml", "../library-android/src/androidTest/AndroidManifest.xml")
            .forEach { path ->
                val manifest = File(path).readText()
                assertTrue(manifest.contains("android:versionName=\"$sourceVersion\""))
                assertTrue(manifest.contains("android:versionCode=\"3\""))
            }
    }

    @Test
    fun `root readme keeps user usage path before release maintenance details`() {
        val readme = File("../README.md").readText()
        val englishReadme = File("../README_EN.md").readText()

        listOf(
            "## 功能点",
            "## 直接安装",
            "## 5 分钟上手",
            "## 常用场景",
            "## API 选择速记",
            "## 兼容与发布状态"
        ).forEach { expected ->
            assertTrue("Root README is missing user-facing section: $expected", readme.contains(expected))
        }
        assertTrue("Root README should not duplicate repository structure.", readme.headingCount("## 仓库结构") <= 1)
        readme.assertSectionOrder("## 功能点", "## 直接安装")
        readme.assertSectionOrder("## 直接安装", "## 5 分钟上手")
        readme.assertSectionOrder("## 5 分钟上手", "## 常用场景")
        readme.assertSectionOrder("## 常用场景", "## API 选择速记")
        readme.assertSectionOrder("## API 选择速记", "## 兼容与发布状态")
        listOf(":flowbus-core:test", ":library-android:testDebugUnitTest", ":library-android:lintRelease").forEach { expected ->
            assertTrue("Root README release gate should match CI/checklist task: $expected", readme.contains(expected))
        }

        listOf(
            "## Features",
            "## Install",
            "## 5-minute quick start",
            "## Common scenarios",
            "## API selection cheat sheet",
            "## Compatibility and release status"
        ).forEach { expected ->
            assertTrue("English root README is missing user-facing section: $expected", englishReadme.contains(expected))
        }
        assertTrue("English root README should not duplicate repository layout.", englishReadme.headingCount("## Repository layout") <= 1)
        englishReadme.assertSectionOrder("## Features", "## Install")
        englishReadme.assertSectionOrder("## Install", "## 5-minute quick start")
        englishReadme.assertSectionOrder("## 5-minute quick start", "## Common scenarios")
        englishReadme.assertSectionOrder("## Common scenarios", "## API selection cheat sheet")
        englishReadme.assertSectionOrder("## API selection cheat sheet", "## Compatibility and release status")
        listOf(":flowbus-core:test", ":library-android:testDebugUnitTest", ":library-android:lintRelease").forEach { expected ->
            assertTrue("English root README release gate should match CI/checklist task: $expected", englishReadme.contains(expected))
        }
    }

    @Test
    fun `release sources do not keep debug apk artifacts`() {
        val gitignore = File("../.gitignore").readText()

        assertTrue("Debug APK artifacts must stay ignored.", !gitignore.contains("!/app/apk/app-debug.apk"))
        assertTrue("Debug APK artifact must not be kept in release sources.", !File("../app/apk/app-debug.apk").exists())
    }

    private fun String.headingCount(heading: String): Int {
        return lineSequence().count { it == heading }
    }

    private fun String.assertSectionOrder(before: String, after: String) {
        val beforeIndex = indexOf(before)
        val afterIndex = indexOf(after)

        assertTrue("Missing README section: $before", beforeIndex >= 0)
        assertTrue("Missing README section: $after", afterIndex >= 0)
        assertTrue("README section `$before` must appear before `$after`.", beforeIndex < afterIndex)
    }
}
