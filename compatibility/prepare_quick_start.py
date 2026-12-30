"""从中英文快速开始生成独立消费工程，复用文档中的仓库、依赖和源代码。"""
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "build/quick-start-consumer"


def examples(path):
    text = path.read_text(encoding="utf-8")
    blocks = re.findall(r"^```(?:kotlin|java)\n(.*?)\n```$", text, re.M | re.S)
    dependencies = re.findall(r'`(implementation\("io.github.logan0817:flowbus[^"]*"\))`', text)
    return blocks, dependencies


def write(name, body):
    file = OUT / name
    file.parent.mkdir(parents=True, exist_ok=True)
    file.write_text(body.strip() + "\n", encoding="utf-8")


def main():
    blocks, deps = examples(ROOT / "docs/quick-start-2.0.md")
    if (blocks, deps) != examples(ROOT / "docs/en/quick-start-2.0.md"):
        raise ValueError("中英文快速开始的可执行示例或依赖不一致")
    properties = (ROOT / "gradle.properties").read_text(encoding="utf-8")
    version = re.search(r"^VERSION_NAME=(.+)$", properties, re.M).group(1).strip()
    expected = [f'implementation("io.github.logan0817:{artifact}:{version}")'
                for artifact in ("flowbus-core", "flowbus", "flowbus-compose")]
    if deps != expected:
        raise ValueError(f"快速开始的坐标必须按 Core、Android、Compose 顺序引用当前版本 {version}")
    repositories, jvm, fragment, java, effect = blocks
    core, android, compose = deps
    write("settings.gradle.kts", '''
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
''' + repositories + '''
rootProject.name = "QuickStartConsumer"
include(":jvm", ":app")
''')
    write("build.gradle.kts", '''
plugins {
    id("com.android.application") version "8.6.1" apply false
    kotlin("android") version "1.9.25" apply false
    kotlin("jvm") version "1.9.25" apply false
}
''')
    write("gradle.properties", "android.useAndroidX=true")
    write("jvm/build.gradle.kts", '''
plugins { kotlin("jvm"); application }
dependencies { ''' + core + ''' }
application { mainClass.set("MainKt") }
''')
    write("jvm/src/main/kotlin/Main.kt", jvm)
    write("app/build.gradle.kts", '''
plugins {
    id("com.android.application")
    kotlin("android")
}
android {
    namespace = "example.titles"
    compileSdk = 35
    defaultConfig { minSdk = 21; targetSdk = 35 }
    buildFeatures { compose = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.15" }
    kotlinOptions { jvmTarget = "1.8" }
}
dependencies {
    implementation("androidx.fragment:fragment-ktx:1.8.3")
    implementation("androidx.compose.ui:ui:1.5.4")
    ''' + android + '''
    ''' + compose + '''
}
''')
    for name, source in [("TitleFragment.kt", fragment), ("TitleListener.java", java), ("TitleEffect.kt", effect)]:
        write("app/src/main/java/example/titles/" + name, source)
    write("app/src/main/AndroidManifest.xml", '''
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:theme="@android:style/Theme.Material.Light.NoActionBar" android:allowBackup="false">
        <activity android:name=".ExampleActivity" android:exported="true" />
    </application>
</manifest>
''')
    write("app/src/main/res/values/ids.xml", '<resources><item name="panel" type="id" /></resources>')
    write("app/src/main/java/example/titles/ExampleActivity.kt",
          (Path(__file__).parent / "quick-start/ExampleActivity.kt").read_text(encoding="utf-8"))
    print(OUT)


if __name__ == "__main__":
    main()
