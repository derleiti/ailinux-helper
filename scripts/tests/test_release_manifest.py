import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'generate-release-manifest.py'
spec = importlib.util.spec_from_file_location('release_manifest', SCRIPT)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class ReleaseManifestTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.artifacts = self.root / 'artifacts'
        self.artifacts.mkdir()
        self.version = '2.90.44'
        self.output = self.root / 'release.json'
        for name, _ in module.ARTIFACTS.values():
            (self.artifacts / name.format(v=self.version)).write_bytes(name.encode())
        self.pyodide = self.root / 'apps/web/vendor/pyodide' / module.PYODIDE_VERSION
        self.pyodide.mkdir(parents=True)
        for name in module.PYODIDE_FILES:
            (self.pyodide / name).write_bytes(name.encode())

    def generate(self):
        return subprocess.run([sys.executable, str(SCRIPT), '--version', self.version,
            '--release-dir', str(self.artifacts), '--repo-root', str(self.root),
            '--output', str(self.output)], capture_output=True, text=True)

    def test_complete_matrix_has_matching_version_and_digests(self):
        result = self.generate()
        self.assertEqual(result.returncode, 0, result.stderr)
        manifest = json.loads(self.output.read_text())
        self.assertEqual(len(manifest['artifacts']), 17)
        self.assertIn('android-quest', manifest['artifacts'])
        for spec in manifest['artifacts'].values():
            data = (self.artifacts / spec['filename']).read_bytes()
            self.assertEqual(spec['version'], self.version)
            self.assertEqual(spec['size'], len(data))
            self.assertEqual(spec['sha256'], hashlib.sha256(data).hexdigest())

        web_files = manifest['webmcp']['pyodide']['files']
        self.assertEqual(set(web_files), set(module.PYODIDE_FILES))
        for name, spec in web_files.items():
            data = (self.pyodide / name).read_bytes()
            self.assertEqual(spec['size'], len(data))
            self.assertEqual(spec['sha256'], hashlib.sha256(data).hexdigest())

    def test_missing_or_empty_pyodide_asset_cannot_write_manifest(self):
        asset = self.pyodide / 'pyodide.asm.wasm'
        for condition in ('missing', 'empty'):
            for previous in (None, b'previous release manifest\n'):
                with self.subTest(condition=condition, previous=previous is not None):
                    if condition == 'missing':
                        asset.unlink(missing_ok=True)
                    else:
                        asset.write_bytes(b'')
                    if previous is None:
                        self.output.unlink(missing_ok=True)
                    else:
                        self.output.write_bytes(previous)

                    result = self.generate()

                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(asset.name, result.stderr)
                    if previous is None:
                        self.assertFalse(self.output.exists())
                    else:
                        self.assertEqual(self.output.read_bytes(), previous)

    def test_mixed_release_is_rejected(self):
        preview = self.version + "-rc.1"
        for platform in ("android-quest", "android-tv"):
            template = module.ARTIFACTS[platform][0]
            (self.artifacts / template.format(v=self.version)).rename(
                self.artifacts / template.format(v=preview))
        result = self.generate()
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.output.exists())

    def test_missing_quest_cannot_replace_manifest(self):
        self.output.write_text('prior')
        (self.artifacts / module.ARTIFACTS['android-quest'][0].format(v=self.version)).unlink()
        result = self.generate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn('android-quest.apk', result.stderr)
        self.assertEqual(self.output.read_text(), 'prior')

    def test_empty_artifact_cannot_replace_manifest(self):
        (self.artifacts / module.ARTIFACTS['freebsd'][0].format(v=self.version)).write_bytes(b'')
        result = self.generate()
        self.assertNotEqual(result.returncode, 0)
        self.assertFalse(self.output.exists())


class CandidateVersionTest(unittest.TestCase):
    def run_resolver(self, **updates):
        root = SCRIPT.parents[1]
        env = dict(os.environ, GITHUB_REF_TYPE='branch', GITHUB_REF_NAME='feature',
                   GITHUB_RUN_NUMBER='123', GITHUB_SHA='abcdef1234567890', CANDIDATE_VERSION='')
        env.update(updates)
        return subprocess.run(['bash', str(root / 'scripts/resolve-artifact-version.sh')], cwd=root,
                              env=env, capture_output=True, text=True)

    def test_candidate_requires_matching_source_version(self):
        expected = json.loads((SCRIPT.parents[1] / 'apps/desktop/package.json').read_text())['version']
        result = self.run_resolver(CANDIDATE_VERSION=expected)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip(), expected)
        self.assertNotEqual(self.run_resolver(CANDIDATE_VERSION='9.9.9').returncode, 0)
        self.assertNotEqual(self.run_resolver(CANDIDATE_VERSION='invalid').returncode, 0)
        self.assertEqual(self.run_resolver(GITHUB_REF_TYPE='tag', GITHUB_REF_NAME='v'+expected).stdout.strip(), expected)

    def test_all_source_editions_match_release_version(self):
        root = SCRIPT.parents[1]
        version = json.loads((root / 'apps/desktop/package.json').read_text())['version']
        codes = set()
        import re
        for edition in ('app', 'tvapp', 'questapp'):
            gradle = (root / 'apps/android' / edition / 'build.gradle').read_text()
            self.assertEqual(re.search(r"versionName '([^']+)'", gradle).group(1), version)
            codes.add(re.search(r'versionCode (\d+)', gradle).group(1))
        self.assertEqual(len(codes), 1)
        lock = json.loads((root / 'apps/desktop/package-lock.json').read_text())
        self.assertEqual(lock['version'], version)
        self.assertEqual(lock['packages']['']['version'], version)
        self.assertIn('VERSION="' + version + '"', (root / 'apps/android/app/src/main/java/me/ailinux/workspace/ProtocolClient.java').read_text())
        self.assertIn("EXECUTOR_VERSION='" + version + "-browser'", (root / 'apps/web/app.js').read_text())

    def test_normal_branch_artifacts_are_not_release_versions(self):
        self.assertEqual(self.run_resolver().stdout.strip(), '0.123.abcdef12')
