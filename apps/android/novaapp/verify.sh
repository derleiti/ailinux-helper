#!/usr/bin/env bash
# Run from apps/android after the standalone build.
# Args: module package output-apk (defaults: Android smartphone/tablet APK).
module="${1:-novaapp}"
package="${2:-me.ailinux.nova.a1}"
output="${3:-Nova-A1-Android-arm64.apk}"
set -euo pipefail
sdk="$ANDROID_HOME/build-tools/35.0.0"
apk="$module/build/outputs/apk/debug/$module-debug.apk"
out="$module/build/verified"
mkdir -p "$out"
"$sdk/apksigner" verify --print-certs "$apk" | grep 'certificate SHA-256' > "$out/signer.txt"
"$sdk/zipalign" -c -P 16 4 "$apk"
"$sdk/aapt" dump permissions "$apk" > "$out/permissions.txt"
python3 - "$apk" "$out" "$package" <<'PY'
import hashlib, pathlib, sys, zipfile
expected = {"package: " + sys.argv[3],
            "uses-permission: name='android.permission.RECORD_AUDIO'",
            "uses-permission: name='android.permission.ACCESS_NETWORK_STATE'"}
actual = set((pathlib.Path(sys.argv[2]) / "permissions.txt").read_text().splitlines())
if actual != expected:
    raise SystemExit("Unexpected permissions or package")
with zipfile.ZipFile(sys.argv[1]) as apk:
    libs = {n for n in apk.namelist() if n.endswith(".so")}
    if libs != {"lib/arm64-v8a/libnova-whisper.so"}:
        raise SystemExit("Unexpected native library set: " + repr(sorted(libs)))
    required = {}
    lines = apk.read("assets/nova.sha256").decode().splitlines()
    if lines != ["ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb ggml-small-q5_1.bin"]:
        raise SystemExit("Unexpected model index")
    for line in lines:
        digest, name = line.split()
        required["assets/" + name] = digest
    for name, digest in required.items():
        if hashlib.sha256(apk.read(name)).hexdigest() != digest:
            raise SystemExit("Hash mismatch " + name)
PY
cp "$apk" "$out/$output"
(cd "$out" && sha256sum "$output" | tee SHA256SUMS && cat signer.txt)
