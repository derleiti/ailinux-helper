# Helper 2.91.5 candidate-version preflight

**Status: not a release or build.** No production version declaration was
changed. The next candidate must be cut from an authorized integration
commit that preserves the published snapshot work and current master fixes.

| Android package | Stable v2.91.3 | Snapshot v2.91.4-test.1 | Proposed next candidate |
| --- | --- | --- | --- |
| `me.ailinux.workspace` | 2.91.3 / 60 | 2.91.4 / 61 | 2.91.5 / 62 |
| `me.ailinux.workspace.tv` | 2.91.3 / 60 | 2.91.4 / 61 | 2.91.5 / 62 |
| `me.ailinux.workspace.quest` | 2.91.3 / 60 | 2.91.4 / 61 | 2.91.5 / 62 |

The [Stable release](https://github.com/derleiti/ailinux-helper/releases/tag/v2.91.3) and [Snapshot release](https://github.com/derleiti/ailinux-helper/releases/tag/v2.91.4-test.1) APKs were inspected on the release host with Android SDK tools: all six package IDs and version codes matched the table; their SHA-256 values matched GitHub and all six used the same signer. The [sidecar prototype](https://github.com/derleiti/ailinux-helper/pull/28) reproduced the same metadata on those six APKs without installing them.

Values are `versionName / versionCode`. Treat each application ID independently:
62 is the minimum next build for each of the three known edition paths, not a
shared allocation scheme. If newer packaged evidence turns up for an edition,
raise that edition above its actual high-water mark. Do not change application
IDs, signing identities or require an uninstall to make a candidate fit.

At audit time, master `dae2bb713aa229432c7e6926407ab5f76202f82f` has the
2.91.3 / 60 declarations. The open 2.91.4 hardware PR #24 and published test
snapshot are on `d1dfbe9278d471c9425485864f46710202fed00e`, with 2.91.4 / 61.
GitHub comparison shows the snapshot line 41 commits ahead and 2 behind master,
so neither ref alone is a complete candidate base. Use package-metadata evidence,
not a displayed version or filename, to update the floors in this table.

Separate Nova A1 packages from #25 (`me.ailinux.nova.a1` and
`me.ailinux.nova.a1.quest`, current source code 2) are not migrations from
Helper. Do not derive their version codes from the Helper matrix.

## Candidate gates

1. Record the exact integration commit and verify it contains both audited
   source lines (or document equivalent rebased work and review the exact diffs).
   Do not relabel an unintegrated master or an old test APK.
2. On that base update app, tvapp and questapp build
   declarations independently. For a full platform candidate update Desktop's
   package.json and package-lock root version, and reconcile the bundled WebMCP
   version and cache contract. Do not assume every URL query suffix is an app
   version; check the existing WebMCP source contracts.
3. Run `python3 scripts/check-android-candidate-version.py --root /path/to/candidate` and check its source matrix. This intentionally fails on both audited current refs and does not prove ancestry or any built APK. Before any workflow dispatch, verify
   `CANDIDATE_VERSION=2.91.5 bash scripts/resolve-artifact-version.sh` on the
   actual candidate checkout returns 2.91.5. It compares the input against
   Desktop's version; Android-only version changes alone are not sufficient.
4. Verify the signed final APK bytes for each target: exact package ID and
   candidate versionName, explicitly known newer versionCode, expected signer,
   size, digest, and update-in-place eligibility. Read metadata with
   `apkanalyzer apk summary` (or `aapt dump badging` for the same fields) and
   use `apksigner verify --print-certs` with the existing trusted signer pin.
   Record the SHA-256 for the same inspected bytes per edition.
5. Keep build artifacts isolated until approved. Release or deployment and any
   device installation are separate decisions. The existing stable
   `release.json` and release URLs are not changed by this preflight.
