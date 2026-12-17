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
    required = {"lib/arm64-v8a/libvosk.so": "06965ebb4e5eb3a9e4a815755e178d9553392e3fe8d3d368ac46952ad3694173",
                "lib/arm64-v8a/libjnidispatch.so": "abc26e994517bcaa3309acdb0a27373864086c7569c89d3087b8626fada9ef06"}
    if libs != set(required):
        raise SystemExit("Unexpected native library set")
    lines = apk.read("assets/nova.sha256").decode().splitlines()
    if len(lines) != 15:
        raise SystemExit("Unexpected model file count")
    for line in lines:
        digest, name = line.split()
        required["assets/" + name] = digest
    for name, digest in required.items():
        if hashlib.sha256(apk.read(name)).hexdigest() != digest:
            raise SystemExit("Hash mismatch " + name)
PY
cp "$apk" "$out/$output"
(cd "$out" && sha256sum "$output" | tee SHA256SUMS && cat signer.txt)
