"""模拟 CI 准备与设备，验证候选复用、串行消费者、诊断和原始失败传播。"""

import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


class VerifyApi35Test(unittest.TestCase):
    def run_script(self, *, api="35", boot="1", prepare=False, connected_exit="42",
                   prepare_exit="0", failed_driver="", signing_exit="0", candidate_exit="0",
                   diagnostic_exit="0", animator_value="1.0", animation_error="", demo_report=True):
        script = Path(__file__).with_name("run-api35.sh").resolve()
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            tools = root / "tools"
            tools.mkdir()
            adb = tools / "adb"
            adb.write_text('''#!/bin/sh
echo "adb $*" >> commands.txt
case "$*" in
  *"getprop ro.build.version.sdk") echo "$FLOWBUS_TEST_API" ;;
  *"getprop sys.boot_completed") echo "$FLOWBUS_TEST_BOOT" ;;
  *"getprop ro.build.version.release") echo 15 ;;
  *"logcat -b events"*)
    if [ "$FLOWBUS_ANIMATION_ERROR" = history ] || [ "$FLOWBUS_ANIMATION_ERROR" = during ]; then
      echo "12-21 10:00:00.112  100  123 I am_anr  : [0,1678,com.android.systemui,0,old]"
    fi
    if [ "$FLOWBUS_ANIMATION_ERROR" = during ] && grep -q '^gradle .*connected' commands.txt; then
      echo "12-21 10:01:00.112  100  123 I am_anr  : [0,1678,com.android.systemui,0,new]"
    fi ;;
  *"dumpsys window")
    if [ "$FLOWBUS_ANIMATION_ERROR" = anr ]; then
      echo "mCurrentFocus=Window{123 u0 Application Not Responding: com.android.systemui}"
    else echo "mCurrentFocus=Window{123 u0 Launcher}"; fi ;;
  *"settings get global "*)
    if [ -f "$7" ]; then cat "$7"
    elif [ "$7" = animator_duration_scale ]; then echo "$FLOWBUS_TEST_ANIMATOR"
    else echo 0.5; fi ;;
  *"settings put global "*)
    if [ "$7" = transition_animation_scale ]; then
      case "$FLOWBUS_ANIMATION_ERROR:$8" in
        ignore:0) exit 0 ;;
        restore:0.5) exit 44 ;;
      esac
    fi
    echo "$8" > "$7" ;;
  *"settings delete global "*) echo null > "$7" ;;
  *"getprop ro.product.cpu.abi") echo x86_64 ;;
  *"pull /data/local/tmp/flowbus-ui-focus"*) exit "$FLOWBUS_TEST_DIAGNOSTIC_EXIT" ;;
  *) echo diagnostic ;;
esac
''')
            adb.chmod(0o755)
            gradle = root / "gradlew"
            gradle.write_text('''#!/usr/bin/env python3
import os
from pathlib import Path
import sys
with Path("commands.txt").open("a") as log:
    log.write("gradle " + " ".join(sys.argv[1:]) + "\\n")
if ":library-android:connectedDebugAndroidTest" in sys.argv:
    assert os.environ["ANDROID_SERIAL"] == "emulator-5554"
    for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
        assert Path(key).read_text().strip() == "0", key
    if os.environ["FLOWBUS_TEST_CONNECTED_EXIT"] == "0":
        import subprocess
        modules = ["library-android"]
        if os.environ["TEST_DEMO_REPORT"] == "1":
            modules.append("app")
        subprocess.run([sys.executable, "-B", os.environ["TEST_REPORTS"], *modules], check=True)
    sys.exit(int(os.environ["FLOWBUS_TEST_CONNECTED_EXIT"]))
if os.environ["FLOWBUS_TEST_PREPARE_EXIT"] != "0":
    sys.exit(int(os.environ["FLOWBUS_TEST_PREPARE_EXIT"]))
for consumer, content in (("consumer", "android"), ("compose-consumer", "compose")):
    apk = Path("build/maven-local-" + consumer + "/app/build/outputs/apk/release/app-release-unsigned.apk")
    apk.parent.mkdir(parents=True, exist_ok=True)
    apk.write_text(content)
''')
            gradle.chmod(0o755)
            java_home = root / "jdk"
            (java_home / "bin").mkdir(parents=True)
            keytool = java_home / "bin/keytool"
            keytool.write_text('''#!/usr/bin/env python3
from pathlib import Path
import sys
with Path("commands.txt").open("a") as log:
    log.write("keytool " + " ".join(sys.argv[1:]) + "\\n")
Path(sys.argv[sys.argv.index("-keystore") + 1]).write_text("local test key")
''')
            keytool.chmod(0o755)
            android_home = root / "sdk"
            signer = android_home / "build-tools/35.0.0/apksigner"
            signer.parent.mkdir(parents=True)
            signer.write_text('''#!/usr/bin/env python3
import os
from pathlib import Path
import sys
with Path("commands.txt").open("a") as log:
    log.write("apksigner " + " ".join(sys.argv[1:]) + "\\n")
if os.environ["FLOWBUS_TEST_SIGNING_EXIT"] != "0":
    sys.exit(int(os.environ["FLOWBUS_TEST_SIGNING_EXIT"]))
Path(sys.argv[sys.argv.index("--out") + 1]).write_bytes(Path(sys.argv[-1]).read_bytes())
''')
            signer.chmod(0o755)
            compatibility = root / "compatibility"
            compatibility.mkdir()
            (compatibility / "candidate_bundle.py").write_text('''import os
from pathlib import Path
import sys
assert sys.argv[1:] == ["check"]
with Path("commands.txt").open("a") as log:
    log.write("candidate check\\n")
sys.exit(int(os.environ["FLOWBUS_TEST_CANDIDATE_EXIT"]))
''')
            for consumer, filename, role in (
                ("android-consumer", "verify-device.py", "android"),
                ("compose-consumer", "verify-effects-device.py", "effects"),
                ("compose-consumer", "verify-policies-device.py", "policies"),
            ):
                driver = compatibility / consumer / filename
                driver.parent.mkdir(exist_ok=True)
                driver.write_text(f'''import os
from pathlib import Path
import sys
role = {role!r}
args = sys.argv[1:]
with Path("commands.txt").open("a") as log:
    log.write("driver " + role + " " + " ".join(args) + "\\n")
assert args[args.index("--serial") + 1] == "emulator-5554"
assert args[args.index("--expected-api") + 1] == "35"
apk = Path(args[args.index("--apk") + 1])
assert apk.read_text() == ("android" if role == "android" else "compose")
report = Path(args[args.index("--report-dir") + 1])
report.mkdir(parents=True)
(report / "current.log").write_text("diagnostic")
if os.environ["FLOWBUS_TEST_FAILED_DRIVER"] == role:
    sys.exit(43)
''')
            if not prepare:
                apks = root / "build/api35-apks"
                apks.mkdir(parents=True)
                for variant in ("android", "compose"):
                    (apks / f"{variant}.apk").write_text(variant)
            result = subprocess.run(
                ["bash", str(script), *(["--prepare"] if prepare else [])], cwd=root,
                env=dict(os.environ, PATH=str(tools) + os.pathsep + os.environ["PATH"],
                         JAVA_HOME=str(java_home), ANDROID_HOME=str(android_home),
                         FLOWBUS_TEST_API=api, FLOWBUS_TEST_BOOT=boot,
                         FLOWBUS_TEST_CONNECTED_EXIT=connected_exit,
                         TEST_REPORTS=str(script.parent / "instrumentation/mock_reports.py"),
                         TEST_DEMO_REPORT="1" if demo_report else "0",
                         FLOWBUS_TEST_PREPARE_EXIT=prepare_exit,
                         FLOWBUS_TEST_FAILED_DRIVER=failed_driver,
                         FLOWBUS_TEST_SIGNING_EXIT=signing_exit,
                         FLOWBUS_TEST_DIAGNOSTIC_EXIT=diagnostic_exit,
                         FLOWBUS_TEST_CANDIDATE_EXIT=candidate_exit,
                         FLOWBUS_ANIMATION_ERROR=animation_error,
                         FLOWBUS_TEST_ANIMATOR=animator_value),
                capture_output=True, text=True, timeout=10,
            )
            commands = (root / "commands.txt").read_text()
            if not prepare:
                device = json.loads((root / "build/api35-environment/device.json").read_text())
                self.assertEqual(device["ro.build.version.sdk"], api)
                self.assertEqual(device["sys.boot_completed"], boot)
                self.assertIn("mCurrentFocus=Window{", (root / "build/api35-environment/window.txt").read_text())
                self.assertEqual((root / "build/api35-environment/power.txt").read_text().strip(), "diagnostic")
            files = {str(path.relative_to(root)): path.read_text() for path in (root / "build").rglob("*")
                     if path.is_file()}
            return result, commands, files

    def test_preparation_and_diagnostics_preserve_test_failure(self):
        result, commands, _ = self.run_script()
        self.assertEqual(result.returncode, 42, result.stderr)
        self.assertLess(commands.index("getprop sys.boot_completed"), commands.index("keyevent 224"))
        self.assertLess(commands.index("keyevent 224"), commands.index("wm dismiss-keyguard"))
        self.assertLess(commands.index("wm dismiss-keyguard"), commands.index(":app:connectedReleaseAndroidTest"))
        self.assertNotIn("apksigner", commands)
        self.assertNotIn("driver ", commands)
        self.assertIn("pull /data/local/tmp/flowbus-ui-focus build/api35-environment/", commands)
        for key in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            value = "1.0" if key == "animator_duration_scale" else "0.5"
            self.assertIn(f"settings put global {key} {value}", commands)

    def test_system_ui_anr_stops_before_runner_and_restores_animation_scales(self):
        result, commands, files = self.run_script(animation_error="anr")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SystemUI ANR before instrumentation", result.stderr)
        self.assertIn("com.android.systemui", files["build/api35-environment/window.txt"])
        self.assertIn("settings put global animator_duration_scale 1.0", commands)
        self.assertNotIn(":app:connected", commands)
        self.assertNotIn("force-stop", commands)

    def test_invalid_snapshot_stops_before_any_write(self):
        result, commands, _ = self.run_script(animator_value="Permission denied")
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("settings put", commands)
        self.assertNotIn(":app:connected", commands)

    def test_new_system_ui_anr_blocks_even_a_complete_report(self):
        result, commands, _ = self.run_script(connected_exit="0", animation_error="during")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("SystemUI ANR during instrumentation", result.stderr)
        self.assertIn(":app:connected", commands)
        self.assertIn("settings put global animator_duration_scale 1.0", commands)
        self.assertNotIn("apksigner", commands)

    def test_old_system_ui_log_does_not_invalidate_current_run(self):
        result, commands, _ = self.run_script(connected_exit="0", animation_error="history")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("driver policies", commands)
        self.assertNotIn("logcat -c", commands)

    def test_silent_write_failure_restores_snapshot_and_stops_before_gradle(self):
        result, commands, _ = self.run_script(animation_error="ignore")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("settings put global window_animation_scale 0.5", commands)
        self.assertNotIn(":app:connected", commands)

    def test_restore_failure_attempts_remaining_keys_and_preserves_test_errors(self):
        for test_exit, expected in [("0", 1), ("42", 42)]:
            with self.subTest(test_exit=test_exit):
                result, commands, _ = self.run_script(connected_exit=test_exit, animation_error="restore")
                self.assertEqual(result.returncode, expected, result.stderr)
                self.assertIn("Failed to restore transition_animation_scale", result.stderr)
                self.assertIn("settings put global animator_duration_scale 1.0", commands)
                self.assertNotIn("apksigner", commands)

    def test_wrong_api_is_recorded_and_rejected_before_preparation_or_gradle(self):
        result, commands, _ = self.run_script(api="24")
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("keyevent", commands)
        self.assertNotIn("connected", commands)
        self.assertNotIn("driver ", commands)

    def test_null_animation_scale_is_deleted_when_restoring_device_state(self):
        result, commands, _ = self.run_script(connected_exit="0", animator_value="null")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("settings delete global animator_duration_scale", commands)

    def test_diagnostic_pull_failure_preserves_original_test_status(self):
        for connected_exit in ("0", "42"):
            with self.subTest(connected_exit=connected_exit):
                result, commands, _ = self.run_script(connected_exit=connected_exit, diagnostic_exit="47")
                self.assertEqual(result.returncode, int(connected_exit), result.stderr)
                self.assertIn("pull /data/local/tmp/flowbus-ui-focus", commands)

    def test_incomplete_boot_is_recorded_and_rejected_before_preparation_or_gradle(self):
        result, commands, _ = self.run_script(boot="0")
        self.assertNotEqual(result.returncode, 0)
        self.assertNotIn("keyevent", commands)
        self.assertNotIn("connected", commands)
        self.assertNotIn("driver ", commands)

    def test_prepare_reuses_candidate_and_saves_default_consumers_before_device(self):
        result, commands, files = self.run_script(prepare=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(files["build/api35-apks/android.apk"], "android")
        self.assertEqual(files["build/api35-apks/compose.apk"], "compose")
        calls = commands.splitlines()
        self.assertEqual(len(calls), 3)
        self.assertEqual(calls[0], "candidate check")
        self.assertEqual(calls[2], "candidate check")
        self.assertIn("-Pflowbus.verification.reuseCandidate=true", calls[1])
        self.assertIn("-Dmaven.repo.local=", calls[1])
        self.assertIn("/build/candidate-maven", calls[1])
        self.assertIn(":app:assembleReleaseAndroidTest", calls[1])
        self.assertIn(":library-android:assembleDebugAndroidTest", calls[1])
        self.assertIn("verifyMavenLocalConsumer verifyMavenLocalComposeConsumer", calls[1])
        self.assertNotIn("navigationVersion", calls[1])
        self.assertNotIn("adb ", commands)

    def test_prepare_failure_never_continues_to_device_or_successful_seal(self):
        for options, expected_exit in (({"prepare_exit": "42"}, 42), ({"candidate_exit": "44"}, 44)):
            with self.subTest(options=options):
                result, commands, files = self.run_script(prepare=True, **options)
                self.assertEqual(result.returncode, expected_exit, result.stderr)
                self.assertEqual(commands.count("candidate check"), 1)
                self.assertNotIn("build/api35-apks/android.apk", files)
                self.assertNotIn("adb ", commands)

    def test_success_without_demo_report_stops_before_signing_and_drivers(self):
        result, commands, _ = self.run_script(connected_exit="0", demo_report=False)
        self.assertEqual(result.returncode, 1)
        self.assertIn("app/build/outputs/androidTest-results/connected/release", result.stderr)
        self.assertNotIn("keytool ", commands)
        self.assertNotIn("driver ", commands)

    def test_consumers_are_signed_and_run_serially_after_instrumentation(self):
        result, commands, files = self.run_script(connected_exit="0")
        self.assertEqual(result.returncode, 0, result.stderr)
        restored = commands.index("settings put global animator_duration_scale 1.0")
        self.assertLess(commands.index(":app:connectedReleaseAndroidTest"), restored)
        self.assertLess(restored, commands.index("keytool "))
        self.assertLess(commands.index("apksigner "), commands.index("driver android "))
        self.assertLess(commands.index("driver android "), commands.index("driver effects "))
        self.assertLess(commands.index("driver effects "), commands.index("driver policies "))
        self.assertIn("build/api35-signing/debug.keystore", commands)
        for name in ("android", "compose-effects", "compose-policies"):
            self.assertEqual(files[f"build/api35-consumers/{name}/current.log"], "diagnostic")
        self.assertEqual(files["build/android-consumer-api35.apk"], "android")
        self.assertEqual(files["build/compose-effects-api35.apk"], "compose")
        self.assertIn("dumpsys window", commands)
        self.assertIn("dumpsys power", commands)

    def test_consumer_failures_keep_original_status_and_stop_later_drivers(self):
        roles = ("android", "effects", "policies")
        for index, role in enumerate(roles):
            with self.subTest(role=role):
                result, commands, files = self.run_script(connected_exit="0", failed_driver=role)
                self.assertEqual(result.returncode, 43, result.stderr)
                for later in roles[index + 1:]:
                    self.assertNotIn(f"driver {later} ", commands)
                self.assertTrue(any(name.startswith("build/api35-consumers/") for name in files))
                self.assertIn("dumpsys window", commands)
                self.assertIn("dumpsys power", commands)

    def test_signing_failure_is_not_reported_as_success(self):
        result, commands, _ = self.run_script(connected_exit="0", signing_exit="45")
        self.assertEqual(result.returncode, 45, result.stderr)
        self.assertNotIn("driver ", commands)


if __name__ == "__main__":
    unittest.main()
