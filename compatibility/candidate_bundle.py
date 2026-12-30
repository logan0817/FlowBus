"""将候选制品与检出的提交、发布输入及 Maven 仓库文件集合一起封存。"""

import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile


MODULES = {
    "flowbus-core": ("flowbus-core", "jar"),
    "library-android": ("flowbus", "aar"),
    "library-compose": ("flowbus-compose", "aar"),
}


def publication_inputs(root):
    # 直接读取磁盘，以覆盖未提交和新建的源文件。排除构建输出、本机设置及测试报告。
    patterns = ["*.gradle.kts", "gradle.properties", "gradlew", "gradle/**/*",
                "buildSrc/*.gradle.kts", "buildSrc/src/**/*"]
    for module in MODULES:
        patterns.extend(f"{module}/{pattern}" for pattern in (
            "build.gradle.kts", "*.pro", "src/main/**/*", "src/release/**/*"))
    paths = sorted(path for pattern in patterns for path in root.glob(pattern)
                   if path.is_file() and path.name != ".DS_Store")
    return {path.relative_to(root).as_posix(): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in paths}


def expected_files(root):
    properties = (root / "gradle.properties").read_text(encoding="utf-8")

    def field(key):
        values = re.findall(rf"^{key}=(.+)$", properties, re.MULTILINE)
        if len(values) != 1 or not values[0].strip():
            raise ValueError(f"Expected one {key} in gradle.properties")
        return values[0].strip()

    group = field("GROUP").replace(".", "/")
    version = field("VERSION_NAME")
    required = set()
    for artifact, extension in MODULES.values():
        folder = f"{group}/{artifact}"
        required.add(f"{folder}/maven-metadata-local.xml")
        if version.endswith("-SNAPSHOT"):
            required.add(f"{folder}/{version}/maven-metadata-local.xml")
        for suffix in (f".{extension}", ".pom", ".module", "-sources.jar", "-javadoc.jar"):
            required.add(f"{folder}/{version}/{artifact}-{version}{suffix}")
    return required


def snapshot(root):
    repository = root / "build/candidate-maven"
    if repository.is_symlink() or any(path.is_symlink() for path in repository.rglob("*")):
        raise ValueError("Candidate repository must not contain symlinks")
    files = {path.relative_to(repository).as_posix(): path
             for path in repository.rglob("*") if path.is_file()}
    required = expected_files(root)
    if files.keys() != required:
        raise ValueError(f"Candidate repository missing={sorted(required - files.keys())}, "
                         f"unexpected={sorted(files.keys() - required)}")
    return {
        "commit": subprocess.check_output(
            ["git", "rev-parse", "HEAD"], cwd=root, text=True
        ).strip(),
        "inputs": publication_inputs(root),
        "files": {name: hashlib.sha256(path.read_bytes()).hexdigest() for name, path in files.items()},
    }


def seal(root):
    manifest = root / "build/candidate-manifest.json"
    data = json.dumps(snapshot(root), indent=2, sort_keys=True) + "\n"
    with tempfile.TemporaryDirectory(dir=manifest.parent) as temp:
        pending = Path(temp) / manifest.name
        pending.write_text(data, encoding="utf-8")
        pending.replace(manifest)


def check(root):
    manifest = (root / "build/candidate-manifest.json").read_bytes()
    digest = hashlib.sha256(manifest).hexdigest()
    producer_digest = os.environ.get("FLOWBUS_CANDIDATE_MANIFEST_SHA256")
    if producer_digest is not None and digest != producer_digest:
        raise ValueError("Candidate manifest SHA-256 differs from the prepare job output")
    expected = json.loads(manifest)
    actual = snapshot(root)
    if actual["inputs"] != expected.get("inputs"):
        raise ValueError("Publication inputs differ from the sealed candidate. Rebuild and seal again.")
    if actual != expected:
        raise ValueError("Candidate commit, file set or SHA-256 differs from the sealed bundle")
    print(f"PASS candidate {expected['commit']}: {len(expected['files'])} files; "
          f"manifest sha256={digest}")


if __name__ == "__main__":
    if len(sys.argv) != 2 or sys.argv[1] not in ("seal", "check"):
        sys.exit("Usage: python3 -B compatibility/candidate_bundle.py seal|check (from repository root)")
    {"seal": seal, "check": check}[sys.argv[1]](Path.cwd())
