"""独立构造 connected XML，检查计数相同但内容错误、跳过和旧结果复用。"""

from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

from verify_instrumentation import run, verify_suite


class InstrumentationTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.path = Path(directory.name) / "TEST-emulator.xml"
        self.suite = ET.fromstring('''<testsuite tests="2" failures="0" errors="0" skipped="0">
          <testcase classname="example.A" name="one" />
          <testcase classname="example.B" name="two" />
        </testsuite>''')
        self.required = {"example.A#one", "example.B#two"}

    def verify(self):
        ET.ElementTree(self.suite).write(self.path)
        verify_suite(self.path, self.required)

    def test_exact_unique_case_set_in_any_order(self):
        self.suite[:] = list(reversed(self.suite))
        self.verify()

    def test_identical_total_cannot_hide_replaced_or_duplicate_tests(self):
        self.suite[1].set("classname", "example.A")
        with self.assertRaisesRegex(ValueError, "missing=.*example.B#two"):
            self.verify()
        self.suite[1].set("name", "one")
        with self.assertRaisesRegex(ValueError, "duplicate"):
            self.verify()

    def test_skips_and_errors_fail_even_when_totals_disagree(self):
        for tag in ("skipped", "error", "failure"):
            with self.subTest(tag=tag):
                child = ET.SubElement(self.suite[0], tag)
                with self.assertRaisesRegex(ValueError, "unsuccessful test"):
                    self.verify()
                self.suite[0].remove(child)
        for key in ("skipped", "errors", "failures", "tests"):
            with self.subTest(key=key):
                self.suite.set(key, "1")
                with self.assertRaises(ValueError):
                    self.verify()
                self.suite.set(key, "0")

    def test_untouched_report_cannot_prove_a_new_run(self):
        root = self.path.parent
        folder = root / "library-android/build/outputs/androidTest-results/connected/debug"
        folder.mkdir(parents=True)
        self.path = folder / self.path.name
        self.verify()
        with patch("verify_instrumentation.Path", side_effect=root.joinpath):
            with self.assertRaisesRegex(ValueError, "got 0"):
                run("21", [sys.executable, "-c", "pass"])

    def test_multiple_devices_cannot_contribute_partial_suites(self):
        reports = {self.path: 1, self.path.with_name("TEST-second.xml"): 2}
        with patch("verify_instrumentation.reports", side_effect=[{}, reports]):
            with self.assertRaisesRegex(ValueError, "got 2"):
                run("21", [sys.executable, "-c", "pass"])
