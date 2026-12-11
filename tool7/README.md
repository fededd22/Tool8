# ApkPatcher (Android)

Native Android (Kotlin + Jetpack Compose) rewrite of the `ApkPatcher` WebUI and inspection utilities (`fededd22/Tool7`).

## Features

- **Patcher Client**: Connects to a self-hosted `ApkPatcher` WebUI server (`/healthz`, `/api/jobs`, `/api/jobs/{id}`, `/api/jobs/{id}/download`), supporting `.apk`, `.apks`, `.apkm`, and `.xapk` uploads, mode selection (`default`, `ads`, `info`), addons (`-f`, `-p`, `-rmss`, `-rmusb`, `-pkg`, `-c`), global flags (`-a`, `-u`, `-e`, `-moon`), live streaming logs, and SAF file saving.
- **On-Device APK Inspector**: Offline ZIP archive verification, `AndroidManifest.xml` package/SDK/permission parsing, split-bundle (`.apks`/`.apkm`/`.xapk`) entry inspection and extraction, DEX/ABI/`libflutter.so`/`libpairipcore.so` detection, and signing certificate SHA-1/SHA-256 fingerprint inspection.
- **Certificate & NSC Studio**: Offline X.509 certificate parser (`.pem`, `.crt`, `.cer`, `.cert`, `.der`) and interactive `network_security_config.xml` generator with clipboard copy and SAF XML export.
- **Bilingual RTL/LTR & Adaptive UI**: Supports Arabic (RTL) and English (LTR), light/dark Material 3 themes, and adaptive `NavigationBar` / `NavigationRail` layouts.

## Build

- Language: Kotlin (Jetpack Compose, Material 3)
- Min SDK: 26, Compile/Target SDK: 36
- Build command: `./gradlew assembleDebug`