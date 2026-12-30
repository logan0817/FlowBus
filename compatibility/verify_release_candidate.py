"""只读核对 main CI 下载材料，输出待签名文件的摘要，不解压、不签名、不上传。"""

import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import stat
import subprocess
import zipfile

from candidate_bundle import expected_files, publication_inputs
from ci_result import REQUIRED


KOTLIN = ("1.8.22", "1.9.22", "2.0.21", "2.1.0")
JOBS = (REQUIRED - {"kotlin"}) | {"verify"} | {f"kotlin ({v})" for v in KOTLIN}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def read_artifact(evidence, commit, run_id, attempt):
    def read(name):
        return json.loads((evidence / f"{name}.json").read_bytes())

    run = read("run")
    require(run["repository"]["full_name"] == run["head_repository"]["full_name"] == "logan0817/FlowBus"
            and run["path"] == ".github/workflows/ci.yml" and run["event"] == "push"
            and run["head_branch"] == "main", "Expected FlowBus main push CI")
    require(run_id > 0 and attempt > 0 and run["id"] == run_id and run["run_attempt"] == attempt
            and run["head_sha"] == commit and run["status"] == "completed" and run["conclusion"] == "success",
            "Run, attempt or checkout mismatch, or CI did not succeed")
    response = read("jobs")
    jobs = response["jobs"]
    require(response["total_count"] == len(jobs) == len(JOBS) and {j["name"] for j in jobs} == JOBS,
            "Expected the full CI job set including the Kotlin matrix")
    for job in jobs:
        require(job["run_id"] == run_id and job["run_attempt"] == attempt and job["head_sha"] == commit
                and job["status"] == "completed" and job["conclusion"] == "success",
                f"Unsuccessful or unrelated job: {job['name']}")

    response = read("artifacts")
    name = f"flowbus-candidate-{commit}-{attempt}"
    matches = [a for a in response["artifacts"] if a["name"] == name]
    require(response["total_count"] == len(response["artifacts"]) and len(matches) == 1,
            "Expected a complete artifact list and one matching candidate")
    artifact = matches[0]
    owner = artifact["workflow_run"]
    require(owner["id"] == run_id and owner["head_sha"] == commit and owner["head_branch"] == "main"
            and owner["repository_id"] == owner["head_repository_id"] == run["repository"]["id"],
            "Candidate belongs to another workflow run")
    artifact_id = artifact["id"]
    require(type(artifact_id) is int and artifact_id > 0, "Invalid artifact ID")
    # 对同一份字节做摘要和解析，避免重开文件时选中另一份 ZIP。
    data = (evidence / "archives" / f"{artifact_id}.zip").read_bytes()
    require(len(data) == artifact["size_in_bytes"] and "sha256:" + hashlib.sha256(data).hexdigest() == artifact["digest"],
            "Artifact ZIP size or SHA-256 mismatch")
    return artifact, data


def verify_archive(root, data, commit, version):
    files = expected_files(root)
    require(re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version) and len(files) == 18
            and f"io/github/logan0817/flowbus-core/{version}/flowbus-core-{version}.jar" in files,
            "Expected a matching final FlowBus version, not a snapshot")
    expected = {"candidate-manifest.json"} | {"candidate-maven/" + name for name in files}
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        members = archive.infolist()
        require(len(members) == len(expected) and {m.orig_filename for m in members} == expected,
                "Unexpected, missing or duplicate ZIP entries")
        require(all(stat.S_IFMT(m.external_attr >> 16) in (0, stat.S_IFREG) for m in members),
                "Expected only regular ZIP entries")
        raw = archive.read("candidate-manifest.json")
        manifest = json.loads(raw)
        require(manifest["commit"] == commit, "Manifest commit mismatch")
        require(manifest.get("inputs") == publication_inputs(root), "Manifest publication inputs mismatch")
        require(manifest["files"].keys() == files, "Manifest file set mismatch")
        for name, digest in manifest["files"].items():
            content = archive.read("candidate-maven/" + name)
            require(content and hashlib.sha256(content).hexdigest() == digest, f"Payload mismatch: {name}")
    payloads = {k: v for k, v in manifest["files"].items() if not k.endswith("/maven-metadata-local.xml")}
    require(len(payloads) == 15, "Expected 15 publication files")
    return {"manifestSha256": hashlib.sha256(raw).hexdigest(), "files": payloads}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("evidence", type=Path, help="run.json, jobs.json, artifacts.json, archives/<id>.zip")
    parser.add_argument("--run-id", type=int, required=True)
    parser.add_argument("--attempt", type=int, required=True)
    parser.add_argument("--version", required=True)
    args = parser.parse_args()
    root = Path.cwd()
    changes = subprocess.check_output(["git", "--no-optional-locks", "status", "--porcelain"])
    require(not changes, "Use a clean checkout of the selected main commit")
    commit = subprocess.check_output(["git", "rev-parse", "HEAD"], text=True).strip()
    artifact, data = read_artifact(args.evidence, commit, args.run_id, args.attempt)
    report = verify_archive(root, data, commit, args.version)
    report.update(commit=commit, version=args.version, runId=args.run_id, attempt=args.attempt,
                  artifactId=artifact["id"], artifactDigest=artifact["digest"], jobs=sorted(JOBS))
    print(json.dumps(report, indent=2, sort_keys=True))


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, AttributeError, zipfile.BadZipFile) as error:
        raise SystemExit(f"Candidate verification failed: {error}") from error
