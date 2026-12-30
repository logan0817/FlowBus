"""在消费者启动前核对本轮单设备 connected 测试的完整结果。"""

from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET


CASES = Path(__file__).resolve().parent / "instrumentation"


def reports(folder):
    # 不删除旧报告，也不依赖模拟器和宿主机的时钟同步。
    return {path: path.stat().st_mtime_ns for path in folder.glob("TEST-*.xml")}


def verify_suite(path, required):
    suite = ET.parse(path).getroot()
    cases = suite.findall("testcase")
    if suite.tag != "testsuite" or not cases or suite.get("tests") != str(len(cases)):
        raise ValueError(f"{path}: missing or inconsistent test count")
    for status in ("skipped", "failures", "errors"):
        if suite.get(status) != "0":
            raise ValueError(f"{path}: {status}={suite.get(status)}")
    seen = set()
    for case in cases:
        name = f"{case.get('classname')}#{case.get('name')}"
        if not case.get("classname") or not case.get("name") or name in seen:
            raise ValueError(f"{path}: invalid or duplicate test {name}")
        if any(case.find(tag) is not None for tag in ("skipped", "failure", "error")):
            raise ValueError(f"{path}: unsuccessful test {name}")
        seen.add(name)
    if not required or seen != required:
        raise ValueError(f"{path}: missing={sorted(required - seen)}, unexpected={sorted(seen - required)}")


def run(api, command):
    modules = {"library-android": "debug"}
    if api == "35":
        modules["app"] = "release"
    folders = {module: Path(module, "build/outputs/androidTest-results/connected", variant)
               for module, variant in modules.items()}
    before = {module: reports(folder) for module, folder in folders.items()}
    result = subprocess.run(command)
    if result.returncode:
        return result.returncode
    for module, folder in folders.items():
        fresh = [p for p, stamp in reports(folder).items() if before[module].get(p) != stamp]
        if len(fresh) != 1:
            raise ValueError(f"{folder}: expected one fresh connected test report, got {len(fresh)}")
        required = (CASES / f"{module}.txt").read_text().splitlines()
        if not required or len(set(required)) != len(required):
            raise ValueError(f"Invalid instrumentation case list for {module}")
        verify_suite(fresh[0], set(required))
        print(f"PASS {fresh[0]}: {len(required)} tests")
    return 0


if __name__ == "__main__":
    if len(sys.argv) < 3 or sys.argv[1] not in ("21", "35"):
        sys.exit("Usage: verify_instrumentation.py 21|35 COMMAND [ARG...]")
    try:
        sys.exit(run(sys.argv[1], sys.argv[2:]))
    except (ValueError, OSError, ET.ParseError) as error:
        sys.exit(f"Instrumentation verification failed: {error}")
