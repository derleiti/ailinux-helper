# Notices

Copyright (c) 2026 Markus Leitermann / AILinux. All rights reserved where applicable.

This repository may depend on, bundle, generate, or interoperate with third-party software and assets. Those components remain governed by their own copyright and license terms. Package-manager lock files and generated third-party notice files are not relicensed by AILinux.

Repository license: **AILinux Proprietary Source License**. See `LICENSE` and any `LICENSE-HISTORY.md` or commercial-licensing note for details.

The Quest APK bundles Shizuku API and provider 13.1.5, Copyright (c) 2021 RikkaW, under the MIT License. The license text is included in `apps/android/questapp/src/main/assets/third_party/shizuku-api-LICENSE.txt`. The separately installed Shizuku manager is not bundled.

The opt-in Quest Nova A1 debug build includes Vosk Android 0.3.75 and
vosk-model-small-de-0.15 (Apache-2.0), JNA 5.18.1 (Apache-2.0 option)
and libffi. See assets/third_party/{vosk-apache,jna,libffi}.txt and
assets/vosk-model-small-de-0.15/COPYING in that APK. Sources and hashes
are recorded in apps/android/questapp/NOVA-A1.md.

The standalone Nova A1 Android and Quest debug APKs include whisper.cpp/ggml
v1.9.6 (commit 96ec4d9823e9d0211944172da35f9f29134af990, MIT) and the
OpenAI Whisper ggml-small-q5_1 model (MIT), SHA-256
ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb.
See assets/third_party/whisper-mit.txt in those APKs. The integrated opt-in
Quest debug panel keeps the Vosk build described above.
