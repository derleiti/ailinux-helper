#!/usr/bin/env python3
"""Check planned 2.91.5 source labels; this is not APK or release verification."""
import argparse
import json
from pathlib import Path
import re
import sys

VERSION = "2.91.5"
# Highest published per-package codes inspected from Stable/Snapshot APKs.
FLOORS = {
    "app": ("me.ailinux.workspace", 61),
    "tvapp": ("me.ailinux.workspace.tv", 61),
    "questapp": ("me.ailinux.workspace.quest", 61),
}


def require_literal(source, name, value_pattern):
    lines = re.findall(rf"(?m)^[ \t]*{name}\b[^\n]*", source)
    if len(lines) != 1:
        raise ValueError(f"{name} must appear exactly once as a literal")
    match = re.fullmatch(rf"[ \t]*{name}\s+{value_pattern}[ \t]*", lines[0])
    if not match:
        raise ValueError(f"{name} must be a supported literal")
    return match.group(1)


def check_editions(sources):
    result = {}
    for edition, (expected_package, floor) in FLOORS.items():
        try:
            source = sources[edition]
            package = require_literal(source, "applicationId", r"['\"]([a-zA-Z0-9._]+)['\"]")
            version = require_literal(source, "versionName", r"['\"]([0-9]+\.[0-9]+\.[0-9]+)['\"]")
            code = int(require_literal(source, "versionCode", r"([1-9][0-9]{0,9})"))
            if package != expected_package:
                raise ValueError(f"expected package {expected_package}")
            if version != VERSION:
                raise ValueError(f"expected versionName {VERSION}")
            if not floor < code <= 2_147_483_647:
                raise ValueError(f"versionCode must exceed published floor {floor}")
        except (KeyError, ValueError) as error:
            raise ValueError(f"{edition}: {error}") from None
        result[edition] = {"package_id": package, "version_name": version, "version_code": code}
    return result


def check_desktop(package, lock):
    try:
        labels = (package["version"], lock["version"], lock["packages"][""]["version"])
    except (KeyError, TypeError):
        raise ValueError("Desktop package/lock versions missing") from None
    if any(label != VERSION for label in labels):
        raise ValueError(f"Desktop package and both lock versions must be {VERSION}")


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path.cwd(), help="candidate checkout")
    args = parser.parse_args(argv)
    try:
        root = args.root
        editions = check_editions({
            edition: (root / "apps" / "android" / edition / "build.gradle").read_text(encoding="utf-8")
            for edition in FLOORS
        })
        desktop = root / "apps" / "desktop"
        check_desktop(
            json.loads((desktop / "package.json").read_text(encoding="utf-8")),
            json.loads((desktop / "package-lock.json").read_text(encoding="utf-8")),
        )
    except (OSError, ValueError) as error:
        print(f"Candidate source preflight failed: {error}", file=sys.stderr)
        return 1
    print(json.dumps({"candidate_version": VERSION, "android_source": editions}, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
