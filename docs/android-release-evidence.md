# Android release evidence prototype

Use this offline producer on the three already-built release APKs, after
signing and checking the expected production signature separately. It neither
builds nor downloads/publishes packages. The existing `release.json` schema,
release workflow, and updater are unchanged.

```bash
python3 scripts/inspect-android-release-apks.py \
  --tag v2.91.3 \
  --artifacts-dir /path/to/packaged-release \
  --apkanalyzer "$ANDROID_HOME/cmdline-tools/latest/bin/apkanalyzer"
```

The command prints the separate evidence JSON only after all three editions
pass. It accepts a numeric stable tag or an explicit `vMAJOR.MINOR.PATCH-test.N`
snapshot. For snapshots the APK filenames and `versionName` still use the
numeric base version. The exact phone, TV, and Quest package IDs must match;
the reported positive `versionCode` comes from
[Android SDK APK Analyzer](https://developer.android.com/tools/apkanalyzer),
not a filename, Gradle declaration, or release note.

The producer stages each APK privately and binds the SDK metadata to the
SHA-256 and length of those staged bytes. Before distribution a consumer
must independently match the APK being published to the evidence digest
and length. This sidecar is metadata, not a signature, signer trust,
attestation, Store channel classification, or authorization to install.
A consuming Android updater must still authenticate the source/channel and
verify the actual package ID, signer, version code and bytes.

`python3 -m unittest discover -s scripts/tests` exercises the schema, all
editions, stable/snapshot versions, metadata and digest binding, and
failure cases with synthetic bytes and mocked SDK output. These fixtures
do not qualify any published APK or handset.
