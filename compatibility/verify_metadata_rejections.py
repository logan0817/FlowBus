"""用本轮 Maven 产物的临时副本逐一验证错误元数据会被拒绝。"""

import hashlib
import io
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
import zipfile


def cases(repo):
    def file(artifact, suffix):
        path, = (repo / "io/github/logan0817" / artifact).glob(f"*/*.{suffix}")
        return path

    def pom(artifact, mutate, message):
        path = file(artifact, "pom")
        root = ET.parse(path).getroot()
        ET.register_namespace("", "http://maven.apache.org/POM/4.0.0")
        mutate(root)
        return {path: ET.tostring(root, encoding="utf-8")}, f"{path.name} {message}"

    def module(artifact, mutate, message):
        path = file(artifact, "module")
        data = json.loads(path.read_bytes())
        mutate(data["variants"])
        return {path: json.dumps(data).encode()}, f"{path.name} {message}"

    def variant(variants, role):
        return next(v for v in variants if v["attributes"].get("org.gradle.docstype",
                    v["attributes"]["org.gradle.usage"]) == role)

    def duplicate(root):
        dependencies = root.find("{*}dependencies")
        dependencies.append(dependencies.find("{*}dependency"))

    def optional(root):
        dep = root.find("{*}dependencies/{*}dependency")
        ET.SubElement(dep, "{http://maven.apache.org/POM/4.0.0}optional").text = "true"

    def sources(artifact, mutate, message):
        # 同步更新变体摘要，确保由源码内容检查拦截，而非因为 .module 已失效。
        metadata = file(artifact, "module")
        data = json.loads(metadata.read_bytes())
        entry, = variant(data["variants"], "sources")["files"]
        archive, = metadata.parent.glob("*-sources.jar")
        assert archive.name == entry["name"]
        with zipfile.ZipFile(archive) as source:
            files = {name: source.read(name) for name in source.namelist()}
        mutate(files)
        buffer = io.BytesIO()
        with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as output:
            for name, contents in files.items():
                output.writestr(name, contents)
        payload = buffer.getvalue()
        entry["size"] = len(payload)
        for algorithm in ("sha512", "sha256", "sha1", "md5"):
            entry[algorithm] = hashlib.new(algorithm, payload).hexdigest()
        return {archive: payload, metadata: json.dumps(data).encode()}, f"{archive.name} {message}"

    yield pom("flowbus", lambda root: root.find("{*}packaging").clear(), "has empty packaging")
    yield pom("flowbus-core", lambda root: root.remove(root.find("{*}description")), "requires exactly one description")
    yield pom("flowbus-compose", duplicate, "compile expected dependencies")
    yield pom("flowbus", optional, "has unexpected optional dependency")
    yield module("flowbus", lambda vs: variant(vs, "java-runtime")["dependencies"].append(
        {"group": "androidx.compose.ui", "module": "ui", "version": {"requires": "1.5.4"}}),
        "java-runtime expected dependencies")
    yield module("flowbus-core", lambda vs: variant(vs, "sources").update(files=variant(vs, "java-api")["files"]),
                 "sources must reference")
    yield module("flowbus-compose", lambda vs: vs.remove(variant(vs, "javadoc")), "missing variants [javadoc]")
    yield module("flowbus-core", lambda vs: variant(vs, "java-runtime")["attributes"].update(
        {"org.gradle.jvm.version": 17}), "must target Java 8")
    missing = "com/logan/flowbus/core/EventStream.kt"
    stale = "com/logan/flowbus/EventSourceAndroid.kt"
    extra = "com/logan/flowbus/compose/ConsumerFixture.kt"
    yield sources("flowbus-core", lambda files: files.pop(missing), f"missing sources [{missing}]")
    yield sources("flowbus", lambda files: files.update({stale: b"// stale"}), f"differs from source {stale}")
    yield sources("flowbus-compose", lambda files: files.update({extra: b"// fixture"}), f"has unexpected source {extra}")


def main(source, gradle):
    with tempfile.TemporaryDirectory(dir="build") as temp:
        repo = shutil.copytree(source, Path(temp) / "maven").resolve()
        # 仅验证已复制的文件，禁止发布任务覆盖反例。先验证原样副本，避免把环境故障误判为拦截。
        command = [*gradle, ":verifyMavenLocalArtifacts", "-x", ":publishToMavenLocal", "--offline",
                   "--console=plain", f"-Dmaven.repo.local={repo}"]
        subprocess.run(command, check=True)
        for changes, message in cases(repo):
            originals = {path: path.read_bytes() for path in changes}
            try:
                for path, contents in changes.items():
                    path.write_bytes(contents)
                result = subprocess.run(command, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            finally:
                for path, contents in originals.items():
                    path.write_bytes(contents)
            if (not result.returncode or "Execution failed for task ':verifyMavenLocalArtifacts'" not in result.stdout
                    or message not in result.stdout):
                raise RuntimeError(f"Expected {message}\n{result.stdout}")
            print(f"PASS rejected {message}", flush=True)


if __name__ == "__main__":
    main(Path(sys.argv[1]), sys.argv[2:] or ["./gradlew"])
