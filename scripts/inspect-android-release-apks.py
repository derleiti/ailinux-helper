#!/usr/bin/env python3
"""Emit a separate Android release evidence sidecar; no signature or install checks."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile

EDITIONS = {
    "android": "me.ailinux.workspace",
    "android-tv": "me.ailinux.workspace.tv",
    "android-quest": "me.ailinux.workspace.quest",
}
TAG = re.compile(r"v([0-9]{1,5}\.[0-9]{1,5}\.[0-9]{1,5})(?:-test\.[1-9][0-9]{0,4})?")
MAX_VERSION_CODE = 2_147_483_647


def parse_summary(output, expected_package, expected_version):
    """Validate the one-line 'apkanalyzer apk summary' output."""
    lines = output.strip().splitlines()
    fields = lines[0].split() if len(lines) == 1 else []
    if len(fields) != 3:
        raise ValueError("invalid APK summary")
    package, raw_code, version = fields
    if package != expected_package:
        raise ValueError("APK package ID does not match edition")
    if version != expected_version:
        raise ValueError("APK versionName does not match release tag")
    if not re.fullmatch(r"[1-9][0-9]{0,9}", raw_code) or int(raw_code) > MAX_VERSION_CODE:
        raise ValueError("invalid APK versionCode")
    return int(raw_code)


def run_analyzer(analyzer, apk):
    return subprocess.run(
        [str(analyzer), "apk", "summary", str(apk)],
        check=True, capture_output=True, encoding="utf-8", timeout=30,
    ).stdout


def fingerprint(path):
    digest = hashlib.sha256()
    size = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
            size += len(chunk)
    return digest.hexdigest(), size


def inspect_artifact(analyzer, source, staged, expected_package, expected_version):
    try:
        # Keep the original artifact untouched. The private copy is both hashed and analyzed.
        if not stat.S_ISREG(source.lstat().st_mode):
            raise ValueError("expected an ordinary APK file (not a symlink)")
        shutil.copyfile(source, staged)
        sha256, size = fingerprint(staged)
        if size == 0:
            raise ValueError("empty APK")
        code = parse_summary(run_analyzer(analyzer, staged), expected_package, expected_version)
        # apkanalyzer should be read-only; never report evidence for bytes it changed.
        if fingerprint(staged) != (sha256, size):
            raise ValueError("APK changed during inspection")
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        # Do not echo tool output or local signing/build paths.
        if isinstance(error, subprocess.CalledProcessError):
            reason = f"apkanalyzer exited with status {error.returncode}"
        elif isinstance(error, subprocess.TimeoutExpired):
            reason = "apkanalyzer timed out"
        elif isinstance(error, UnicodeError):
            reason = "apkanalyzer returned non-UTF-8 output"
        elif isinstance(error, FileNotFoundError):
            reason = "APK or apkanalyzer not found"
        elif isinstance(error, OSError):
            reason = "could not read or stage APK"
        else:
            reason = str(error)
        raise ValueError(f"{source.name}: {reason}") from None
    return {
        "filename": source.name,
        "package_id": expected_package,
        "version_code": code,
        "version_name": expected_version,
        "sha256": sha256,
        "size": size,
    }


def build_evidence(tag, artifacts_dir, analyzer):
    match = TAG.fullmatch(tag)
    if not match:
        raise ValueError("expected vMAJOR.MINOR.PATCH or vMAJOR.MINOR.PATCH-test.N")
    version = match.group(1)
    artifacts = {}
    with tempfile.TemporaryDirectory(prefix="helper-apk-evidence-") as work:
        for edition, package in EDITIONS.items():
            filename = f"AILinux-Helper-{version}-{edition}.apk"
            artifacts[edition] = inspect_artifact(
                analyzer, artifacts_dir / filename, Path(work) / filename, package, version,
            )
    return {"schema_version": 1, "source_tag": tag, "artifacts": artifacts}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True, help="numeric stable or explicit test snapshot release tag")
    parser.add_argument("--artifacts-dir", type=Path, required=True, help="directory with the three canonical APKs")
    parser.add_argument("--apkanalyzer", type=Path, required=True, help="trusted Android SDK apkanalyzer executable")
    args = parser.parse_args(argv)
    try:
        evidence = build_evidence(args.tag, args.artifacts_dir, args.apkanalyzer.resolve())
    except ValueError as error:
        print(error, file=sys.stderr)
        return 1
    print(json.dumps(evidence, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())
