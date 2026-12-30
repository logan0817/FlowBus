from contextlib import redirect_stdout
import hashlib
import io
import json
import os
import shutil
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import warnings
import zipfile

from candidate_bundle import check, seal
from verify_release_candidate import main, read_artifact, verify_archive


class CandidateBundleTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.repository = self.root / "build/candidate-maven"
        self.manifest = self.root / "build/candidate-manifest.json"
        mock_git = patch("candidate_bundle.subprocess.check_output", return_value="commit-a\n")
        self.git = mock_git.start()
        self.addCleanup(mock_git.stop)
        env = patch.dict(os.environ)
        env.start()
        self.addCleanup(env.stop)
        os.environ.pop("FLOWBUS_CANDIDATE_MANIFEST_SHA256", None)
        self.release("2.0.0")

    def release(self, version):
        (self.root / "gradle.properties").write_text(f"GROUP=io.github.logan0817\nVERSION_NAME={version}\n")
        for name in ("flowbus-core", "flowbus", "flowbus-compose"):
            folder = self.repository / "io/github/logan0817" / name / version
            folder.mkdir(parents=True)
            (folder.parent / "maven-metadata-local.xml").write_text("metadata")
            if version.endswith("-SNAPSHOT"):
                (folder / "maven-metadata-local.xml").write_text("snapshot")
            for suffix in (".jar" if name == "flowbus-core" else ".aar", ".pom", ".module",
                           "-sources.jar", "-javadoc.jar"):
                (folder / f"{name}-{version}{suffix}").write_bytes(b"candidate")

    def test_same_commit_rejects_new_changed_and_removed_publication_inputs(self):
        source = self.root / "flowbus-core/src/main/kotlin/Example.kt"
        source.parent.mkdir(parents=True)
        source.write_text("class Example")
        seal(self.root)
        for path in (source, self.root / "library-android/consumer-rules.pro",
                     self.root / "library-compose/build.gradle.kts", self.root / "gradle/libs.versions.toml"):
            with self.subTest(path=path):
                path.parent.mkdir(exist_ok=True)
                path.write_text("changed")
                with self.assertRaisesRegex(ValueError, "input"):
                    check(self.root)
                path.unlink()
                if path == source:
                    with self.assertRaisesRegex(ValueError, "input"):
                        check(self.root)
                    source.write_text("class Example")
        (self.root / "build/report.txt").touch()
        check(self.root)

    def test_seal_requires_one_complete_version_and_keeps_previous_manifest_on_failure(self):
        seal(self.root)
        saved = self.manifest.read_bytes()
        doc = next(self.repository.rglob("*-javadoc.jar"))
        doc.unlink()
        with self.assertRaisesRegex(ValueError, "missing"):
            seal(self.root)
        self.assertEqual(self.manifest.read_bytes(), saved)
        doc.write_bytes(b"candidate")
        self.release("2.0.0-SNAPSHOT")
        with self.assertRaisesRegex(ValueError, "unexpected"):
            seal(self.root)
        for directory in self.repository.glob("io/github/logan0817/*/2.0.0"):
            shutil.rmtree(directory)
        seal(self.root)
        check(self.root)
        (self.root / "gradle.properties").write_text("GROUP=io.github.logan0817\nVERSION_NAME=2.0.0\n")
        with self.assertRaisesRegex(ValueError, "missing"):
            seal(self.root)

    def test_roundtrip_and_reject_changed_commit_content_missing_or_extra_files(self):
        root = self.root
        artifact = next(self.repository.rglob("*.aar"))
        metadata = next(self.repository.rglob("maven-metadata-local.xml"))
        repository = self.repository
        seal(root)
        digest = hashlib.sha256((root / "build/candidate-manifest.json").read_bytes()).hexdigest()
        with patch.dict(os.environ, FLOWBUS_CANDIDATE_MANIFEST_SHA256=digest):
            check(root)
        for invalid_digest in ("", "0" * 64):
            with patch.dict(os.environ, FLOWBUS_CANDIDATE_MANIFEST_SHA256=invalid_digest):
                with self.assertRaises(ValueError):
                    check(root)
        check(root)
        self.git.return_value = "commit-b\n"
        with self.assertRaises(ValueError):
            check(root)
        self.git.return_value = "commit-a\n"
        artifact.write_bytes(b"other")
        with self.assertRaises(ValueError):
            check(root)
        artifact.write_bytes(b"candidate")
        metadata.unlink()
        with self.assertRaises(ValueError):
            check(root)
        metadata.write_text("metadata")
        extra = repository / "extra"
        extra.touch()
        with self.assertRaises(ValueError):
            check(root)
        extra.unlink()
        check(root)

    def test_release_archive_checks_identity_and_every_entry_before_selecting_payloads(self):
        seal(self.root)
        manifest = json.loads(self.manifest.read_bytes())
        entries = [("candidate-maven/" + name, (self.repository / name).read_bytes()) for name in manifest["files"]]

        def verify(files, version="2.0.0", commit="commit-a"):
            data = io.BytesIO()
            with zipfile.ZipFile(data, "w") as archive:
                archive.writestr("candidate-manifest.json", self.manifest.read_bytes())
                for name, payload in files:
                    archive.writestr(name, payload)
            return verify_archive(self.root, data.getvalue(), commit, version)

        report = verify(entries)
        self.assertEqual(len(report["files"]), 15)
        self.assertFalse(any(name.endswith(".xml") for name in report["files"]))
        self.assertEqual(report["manifestSha256"], hashlib.sha256(self.manifest.read_bytes()).hexdigest())
        with self.assertRaisesRegex(ValueError, "version"):
            verify(entries, version="2.0.1")
        with self.assertRaisesRegex(ValueError, "commit"):
            verify(entries, commit="other")
        with self.assertRaisesRegex(ValueError, "Payload"):
            verify([(name, b"stale" if name.endswith(".xml") else data) for name, data in entries])
        with self.assertRaisesRegex(ValueError, "Payload"):
            verify([(name, b"stale" if name.endswith(".aar") else data) for name, data in entries])
        link = zipfile.ZipInfo(entries[0][0])
        link.external_attr = 0o120777 << 16
        with self.assertRaisesRegex(ValueError, "regular"):
            verify([(link, entries[0][1]), *entries[1:]])
        with warnings.catch_warnings():
            warnings.filterwarnings("ignore", "Duplicate name:", UserWarning)
            for files in [entries[:-1], entries + [entries[0]], entries + [("unexpected", b"extra")]]:
                with self.assertRaisesRegex(ValueError, "ZIP entries"):
                    verify(files)
        manifest.pop("inputs")
        self.manifest.write_text(json.dumps(manifest))
        with self.assertRaisesRegex(ValueError, "inputs"):
            verify(entries)

    def test_release_requires_one_main_run_and_attempt_with_all_jobs_and_original_zip(self):
        repo = {"id": 1, "full_name": "logan0817/FlowBus"}
        identity = dict(head_sha="commit-a", head_branch="main")
        success = dict(status="completed", conclusion="success", run_attempt=2, **identity)
        run = dict(id=7, repository=repo, head_repository=repo, path=".github/workflows/ci.yml", event="push", **success)
        names = ["prepare", "api21", "api35", "consumers", "verify",
                 "kotlin (1.8.22)", "kotlin (1.9.22)", "kotlin (2.0.21)", "kotlin (2.1.0)"]
        jobs = [dict(run_id=7, name=name, **success) for name in names]
        seal(self.root)
        data = io.BytesIO()
        with zipfile.ZipFile(data, "w") as bundle:
            for path in [self.manifest, *self.repository.rglob("*")]:
                if path.is_file():
                    bundle.write(path, path.relative_to(self.root / "build"))
        content = data.getvalue()
        owner = dict(id=7, repository_id=1, head_repository_id=1, **identity)
        artifact = dict(id=42, workflow_run=owner, name="flowbus-candidate-commit-a-2", size_in_bytes=len(content),
                        digest="sha256:" + hashlib.sha256(content).hexdigest())
        archive = self.root / "archives/42.zip"
        archive.parent.mkdir()
        archive.write_bytes(content)

        def read():
            (self.root / "run.json").write_text(json.dumps(run))
            (self.root / "jobs.json").write_text(json.dumps(dict(total_count=len(jobs), jobs=jobs)))
            (self.root / "artifacts.json").write_text(json.dumps(dict(total_count=1, artifacts=[artifact])))
            return read_artifact(self.root, "commit-a", 7, 2)

        self.assertEqual(read(), (artifact, content))
        args = ["verify_release_candidate.py", str(self.root), "--version", "2.0.0", "--run-id", "7", "--attempt", "2"]
        self.git.side_effect = [b"", "commit-a\n"]
        with patch("sys.argv", args), patch.object(Path, "cwd", return_value=self.root), redirect_stdout(io.StringIO()) as out:
            main()
        report = json.loads(out.getvalue())
        self.assertEqual(report["artifactId"], 42)
        self.assertEqual(report["jobs"], sorted(names))
        self.assertEqual(set(report["files"]), {p.relative_to(self.repository).as_posix()
                                               for p in self.repository.rglob("*") if p.is_file() and p.suffix != ".xml"})
        for item, changes in [(run, dict(event="pull_request")), (run, dict(head_branch="master")),
                              (run, dict(run_attempt=1)), (run, dict(head_sha="other")),
                              (jobs[1], dict(conclusion="skipped")), (jobs[-1], dict(name=names[-2])),
                              (jobs[0], dict(run_attempt=1)), (owner, dict(id=8)),
                              (artifact, dict(name="flowbus-candidate-commit-a-1"))]:
            with self.subTest(changes=changes), patch.dict(item, changes), self.assertRaises(ValueError):
                read()
        archive.write_bytes(content[:-1] + bytes([content[-1] ^ 1]))
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            read()

    def test_empty_or_symlink_repository_is_rejected(self):
        moved = self.repository.with_name("moved")
        self.repository.rename(moved)
        with self.assertRaises(ValueError):
            seal(self.root)
        self.repository.symlink_to(moved, target_is_directory=True)
        with self.assertRaisesRegex(ValueError, "symlink"):
            seal(self.root)
        self.repository.unlink()
        moved.rename(self.repository)
        (self.repository / "link").symlink_to(__file__)
        with self.assertRaisesRegex(ValueError, "symlink"):
            seal(self.root)


if __name__ == "__main__":
    unittest.main()
