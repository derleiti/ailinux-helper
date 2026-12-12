#!/usr/bin/env bash
set -euo pipefail
if [[ ${GITHUB_REF_TYPE:-} == tag ]]; then
    version=${GITHUB_REF_NAME#v}
elif [[ -n ${CANDIDATE_VERSION:-} ]]; then
    version=$CANDIDATE_VERSION
else
    printf '0.%s.%s\n' "$GITHUB_RUN_NUMBER" "${GITHUB_SHA:0:8}"
    exit 0
fi
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo 'Invalid release candidate version' >&2; exit 1; }
expected=$(sed -n 's/^  "version": "\([0-9.]*\)",$/\1/p' apps/desktop/package.json)
[[ "$version" == "$expected" ]] || { echo 'Candidate/tag does not match Helper desktop version' >&2; exit 1; }
printf '%s\n' "$version"
