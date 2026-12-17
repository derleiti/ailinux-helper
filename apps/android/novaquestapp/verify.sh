#!/usr/bin/env bash
# Run from apps/android after the standalone Quest build.
set -euo pipefail
bash novaapp/verify.sh novaquestapp me.ailinux.nova.a1.quest Nova-A1-Quest-arm64.apk
