"""Offline release-side tests with mocked SDK output and synthetic APK bytes."""

from contextlib import redirect_stderr, redirect_stdout
import hashlib
import importlib.util
import io
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SCRIPT = Path(__file__).resolve().parents[1] / "inspect-android-release-apks.py"
spec = importlib.util.spec_from_file_location("apk_evidence", SCRIPT)
producer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(producer)

EDITIONS = {
    "android": "me.ailinux.workspace",
    "android-tv": "me.ailinux.workspace.tv",
    "android-quest": "me.ailinux.workspace.quest",
}


class SummaryTest(unittest.TestCase):
    def test_android_sdk_summary_order(self):
        self.assertEqual(producer.parse_summary("me.ailinux.workspace.tv 61 2.91.4\n",
                                                "me.ailinux.workspace.tv", "2.91.4"), 61)

    def test_missing_multiple_or_invalid_version_codes_fail_closed(self):
        for summary in (
            "me.ailinux.workspace.tv 2.91.4",
            "me.ailinux.workspace.tv 61 2.91.4\nme.ailinux.workspace.tv 61 2.91.4",
            "me.ailinux.workspace.tv 0 2.91.4",
            "me.ailinux.workspace.tv -1 2.91.4",
            "me.ailinux.workspace.tv 2147483648 2.91.4",
        ):
            with self.subTest(summary=summary), self.assertRaises(ValueError):
                producer.parse_summary(summary, "me.ailinux.workspace.tv", "2.91.4")

    def test_sdk_command_uses_apk_summary_and_no_shell(self):
        apk = Path("/fixture/path with spaces/helper.apk")
        tool = Path("/sdk/bin/apkanalyzer")
        result = subprocess.CompletedProcess(args=[], returncode=0, stdout="example 61 2.91.4\n")
        with patch.object(producer.subprocess, "run", return_value=result) as invoke:
            self.assertEqual(producer.run_analyzer(tool, apk), result.stdout)
        invoke.assert_called_once_with([str(tool), "apk", "summary", str(apk)], check=True,
                                       capture_output=True, encoding="utf-8", timeout=30)


class SidecarTest(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.tool = self.root / "mock-apkanalyzer"
        self.packages = {}
        self.write_fixtures("2.91.3", 60)
        self.write_fixtures("2.91.4", 61)

    def write_fixtures(self, version, base_code):
        for offset, (edition, package) in enumerate(EDITIONS.items()):
            # Bytes are deliberately not APKs; the mocked SDK owns the metadata check.
            path = self.root / f"AILinux-Helper-{version}-{edition}.apk"
            path.write_bytes(f"synthetic:{edition}:{version}".encode())
            self.packages[path.read_bytes()] = (package, base_code + offset, version)

    def sdk_summary(self, tool, apk):
        self.assertEqual(tool, self.tool)
        self.assertNotEqual(apk.parent, self.root)
        package, code, version = self.packages[apk.read_bytes()]
        return f"{package} {code} {version}\n"

    def test_stable_and_snapshot_bind_archive_metadata_and_digest_per_edition(self):
        for tag, version, first_code in (("v2.91.3", "2.91.3", 60), ("v2.91.4-test.1", "2.91.4", 61)):
            with self.subTest(tag=tag), patch.object(producer, "run_analyzer", self.sdk_summary):
                evidence = producer.build_evidence(tag, self.root, self.tool)
                self.assertEqual(evidence["schema_version"], 1)
                self.assertEqual(evidence["source_tag"], tag)
                self.assertEqual(set(evidence["artifacts"]), set(EDITIONS))
                for offset, (edition, package) in enumerate(EDITIONS.items()):
                    filename = f"AILinux-Helper-{version}-{edition}.apk"
                    data = (self.root / filename).read_bytes()
                    self.assertEqual(evidence["artifacts"][edition], {
                        "filename": filename, "package_id": package,
                        "version_code": first_code + offset, "version_name": version,
                        "sha256": hashlib.sha256(data).hexdigest(), "size": len(data),
                    })

    def test_same_filename_with_wrong_package_is_rejected(self):
        phone = self.root / "AILinux-Helper-2.91.3-android.apk"
        tv = self.root / "AILinux-Helper-2.91.3-android-tv.apk"
        phone.write_bytes(tv.read_bytes())
        with patch.object(producer, "run_analyzer", self.sdk_summary):
            with self.assertRaisesRegex(ValueError, "package ID does not match edition"):
                producer.build_evidence("v2.91.3", self.root, self.tool)

    def test_version_name_disagreement_with_tag_is_rejected(self):
        phone = self.root / "AILinux-Helper-2.91.3-android.apk"
        newer = self.root / "AILinux-Helper-2.91.4-android.apk"
        phone.write_bytes(newer.read_bytes())
        with patch.object(producer, "run_analyzer", self.sdk_summary):
            with self.assertRaisesRegex(ValueError, "versionName does not match release tag"):
                producer.build_evidence("v2.91.3", self.root, self.tool)

    def test_original_file_change_does_not_invalidate_private_snapshot_binding(self):
        original = self.root / "AILinux-Helper-2.91.3-android.apk"
        captured = original.read_bytes()

        def rewrite_input(tool, staged):
            if staged.name == original.name:
                original.write_bytes(b"new local content")
            return self.sdk_summary(tool, staged)

        with patch.object(producer, "run_analyzer", rewrite_input):
            output = producer.build_evidence("v2.91.3", self.root, self.tool)
        self.assertEqual(output["artifacts"]["android"]["sha256"], hashlib.sha256(captured).hexdigest())
        self.assertNotEqual(original.read_bytes(), captured)

    def test_analyzer_mutation_of_staged_bytes_fails_closed(self):
        def modify_snapshot(tool, staged):
            summary = self.sdk_summary(tool, staged)
            staged.write_bytes(b"changed")
            return summary

        with patch.object(producer, "run_analyzer", modify_snapshot):
            with self.assertRaisesRegex(ValueError, "changed during inspection"):
                producer.build_evidence("v2.91.3", self.root, self.tool)

    def test_disallowed_tags_do_not_invoke_analyzer(self):
        with patch.object(producer, "run_analyzer") as invoke:
            for tag in ("2.91.3", "v2.91.3-rc1", "v2.91.3-test.0", "v2.91.3/../../apk"):
                with self.subTest(tag=tag), self.assertRaisesRegex(ValueError, "expected vMAJOR"):
                    producer.build_evidence(tag, self.root, self.tool)
        invoke.assert_not_called()

    def test_missing_edition_produces_no_partial_sidecar(self):
        (self.root / "AILinux-Helper-2.91.3-android-quest.apk").unlink()
        out, err = io.StringIO(), io.StringIO()
        with patch.object(producer, "run_analyzer", self.sdk_summary), redirect_stdout(out), redirect_stderr(err):
            code = producer.main(["--tag", "v2.91.3", "--artifacts-dir", str(self.root),
                                  "--apkanalyzer", str(self.tool)])
        self.assertEqual(code, 1)
        self.assertEqual(out.getvalue(), "")
        self.assertIn("android-quest.apk: APK or apkanalyzer not found", err.getvalue())

    def test_sdk_error_produces_no_partial_sidecar_or_raw_output(self):
        failure = subprocess.CalledProcessError(2, [], stderr="private sdk path")
        out, err = io.StringIO(), io.StringIO()
        with patch.object(producer, "run_analyzer", side_effect=failure), redirect_stdout(out), redirect_stderr(err):
            code = producer.main(["--tag", "v2.91.3", "--artifacts-dir", str(self.root),
                                  "--apkanalyzer", str(self.tool)])
        self.assertEqual(code, 1)
        self.assertEqual(out.getvalue(), "")
        self.assertIn("apkanalyzer exited with status 2", err.getvalue())
        self.assertNotIn("private sdk path", err.getvalue())

    def test_empty_or_symlink_input_fails_without_reading_it(self):
        phone = self.root / "AILinux-Helper-2.91.3-android.apk"
        tv = self.root / "AILinux-Helper-2.91.3-android-tv.apk"
        with patch.object(producer, "run_analyzer") as invoke:
            phone.write_bytes(b"")
            with self.assertRaisesRegex(ValueError, "empty APK"):
                producer.build_evidence("v2.91.3", self.root, self.tool)
            phone.unlink()
            phone.symlink_to(tv)
            with self.assertRaisesRegex(ValueError, "not a symlink"):
                producer.build_evidence("v2.91.3", self.root, self.tool)
        invoke.assert_not_called()

    def test_successful_cli_prints_only_json(self):
        out, err = io.StringIO(), io.StringIO()
        with patch.object(producer, "run_analyzer", self.sdk_summary), redirect_stdout(out), redirect_stderr(err):
            code = producer.main(["--tag", "v2.91.4-test.1", "--artifacts-dir", str(self.root),
                                  "--apkanalyzer", str(self.tool)])
        self.assertEqual(code, 0)
        self.assertEqual(err.getvalue(), "")
        self.assertEqual(json.loads(out.getvalue())["source_tag"], "v2.91.4-test.1")


if __name__ == "__main__":
    unittest.main()
