"""只在脚本回归测试的临时工程内生成 AGP 格式的假报告。"""

from pathlib import Path
import sys
import xml.etree.ElementTree as ET


if __name__ == "__main__":
    if Path.cwd() == Path(__file__).resolve().parents[2] or Path("settings.gradle.kts").exists():
        sys.exit("Mock reports require the temporary test workspace")
    for module in sys.argv[1:]:
        variant = {"app": "release", "library-android": "debug"}[module]
        folder = Path(module, "build/outputs/androidTest-results/connected", variant)
        folder.mkdir(parents=True, exist_ok=True)
        names = Path(__file__).with_name(f"{module}.txt").read_text().splitlines()
        suite = ET.Element("testsuite", tests=str(len(names)), skipped="0", failures="0", errors="0")
        for entry in names:
            owner, method = entry.split("#")
            ET.SubElement(suite, "testcase", classname=owner, name=method)
        ET.ElementTree(suite).write(folder / "TEST-emulator.xml")
