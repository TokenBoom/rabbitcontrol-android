# RabbitControl Android

English | [简体中文](README_zh.md) | [Changelog](CHANGELOG.md)

[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(arm64--v8a)-green.svg)](#prerequisites)
[![Core](https://img.shields.io/badge/Core-rabbitcontrol--core-orange.svg)](https://github.com/TokenBoom/rabbitcontrol-core)

The official Android client (and host) for **RabbitControl**, built with **Kotlin + Jetpack Compose (Material 3)** and a **Rust shared core** via JNI.

Powered by [**TokenBoom/rabbitcontrol-core**](https://github.com/TokenBoom/rabbitcontrol-core) for QUIC/mTLS transport, signaling, P2P/relay routing, session state management, input batching, and remote tools.

---

## Screenshots

| Devices | Device Detail & Tools | Remote Assistance |
| :---: | :---: | :---: |
| <img src="docs/ui/en/devices.png" width="240" alt="My Devices" /> | <img src="docs/ui/en/device-detail.png" width="240" alt="Device Detail & Tools" /> | <img src="docs/ui/en/assistance.png" width="240" alt="Remote Assistance" /> |

| Profile & Settings | Remote Control (Portrait) | Decoder & Touch Verification |
| :---: | :---: | :---: |
| <img src="docs/ui/en/profile.png" width="240" alt="Profile & Settings" /> | <img src="docs/ui/en/control-portrait.png" width="240" alt="Remote Control Portrait" /> | <img src="docs/ui/en/session.png" width="240" alt="Decoder & Touch Verification" /> |

| Remote Control (Landscape) |
| :---: |
| <img src="docs/ui/en/control-landscape.png" width="760" alt="Remote Control Landscape" /> |

### Tablet (Adaptive Large Screen)

| Devices & Detail (Two-Pane) | Remote Assistance (Two-Column) |
| :---: | :---: |
| <img src="docs/ui/en/tablet-devices.png" width="400" alt="Tablet Devices and Detail Two-Pane" /> | <img src="docs/ui/en/tablet-assist.png" width="400" alt="Tablet Remote Assistance" /> |

| Profile & Settings (Two-Pane) | File Transfer (Split Workspace) |
| :---: | :---: |
| <img src="docs/ui/en/tablet-settings.png" width="400" alt="Tablet Profile and Settings" /> | <img src="docs/ui/en/tablet-transfer.png" width="400" alt="Tablet File Transfer" /> |

---

## Features

- **Adaptive Tablet & Large-Screen UI**: Responsive window-size breakpoints (`Compact` / `Medium` / `Expanded`) switching to a slim `NavigationRail`, persistent List-Detail two-pane layouts for Devices & Settings, two-column Remote Assistance, split-pane File Transfer & collapsible-sidebar Terminal, centered adaptive dialogs (`RabbitAdaptiveSheet`), anchored server popover, and tablet-scaled remote session controls.
- **Server Discovery & PKI Verification**: Connect to self-hosted RabbitControl servers (default API port `21118`) with 64-character SHA-256 CA fingerprint verification and dynamic core hot-updates (from unified `TokenBoom/rabbitcontrol-core` Releases, verified via ECDSA P-256, SHA-256, and 16 KB page alignment with automatic rollback).
- **Account & Device Management**: Sign in with RabbitControl credentials, manage bound devices, filter by online status, remove devices, inspect details, and send Wake-on-LAN (WoL) packets.
- **Connection Strategy & Networking**: Configurable connection mode (`Auto` / `P2P Only` / `TCP Relay`) with immediate in-session switching, SOCKS5 / HTTP outbound proxy support, UPnP / NAT-PMP port mapping diagnostics, and automatic network route-change recovery (`NetworkRouteMonitor`).
- **Low-Latency Remote Desktop**:
  - Hardware-accelerated H.264 / HEVC / AV1 video decoding via Android `MediaCodec` / `SurfaceView` with hot-switchable HW/SW decode, live HUD codec telemetry, `Auto` bitrate negotiation, and High-Refresh Advisory prompts.
  - Multi-display switching, original-resolution FPS switching `(0, 0, fps)`, and virtual display creation/removal (`DisplaysState`, HiDPI logical display reporting / 2x, phone aspect ratio preset).
  - Precision touch layer (`PrecisionTouchLayer`) supporting tap (left-click), long-press (right-click), single-finger drag, pixel-level smooth two-finger scrolling (`MouseWheelPixel`), trackpad/direct modes, full virtual keyboard, desktop key combos, and customizable key-mapping overlay.
- **App Lock, Privacy, Mute & mTLS Security**: Client App Lock (4–6 digit PIN & `BiometricPrompt` quick unlock), in-session Privacy Curtain (`Off` / `Privacy` / `Black Screen`), Remote Host Mute (auto-restored on disconnect), Android Keystore credential storage, and mTLS peer certificate SHA-256 fingerprint viewer.
- **Remote Tools**: Built-in File Transfer (browse, upload, download, mkdir, rename, delete), ANSI Terminal, and Port Mapping screens backed by `rc-tools` with live host permission enforcement.
- **Android Host Mode & Multi-Language UI**: Screen capture encoding (`MediaProjection` + `HostScreenEncoder`) and input injection (`AccessibilityService`) for sharing the Android screen with live host capability reporting, plus System / English / Simplified Chinese / Traditional Chinese localization.

---

## Architecture & Project Structure

RabbitControl Android splits responsibilities cleanly between Kotlin/Compose and Rust:

- **Kotlin / Jetpack Compose (`app/`)**: UI, navigation, lifecycle, `MediaCodec` surface management, `MotionEvent` gesture handling, and Android system services.
- **Native Rust / JNI Core ([`TokenBoom/rabbitcontrol-android-media`](https://github.com/TokenBoom/rabbitcontrol-android-media) + [`TokenBoom/rabbitcontrol-core`](https://github.com/TokenBoom/rabbitcontrol-core))**: Maintained in a dedicated repository and distributed as a prebuilt `librabbitcontrol_android-arm64-v8a.so` alongside [`TokenBoom/rabbitcontrol-core`](https://github.com/TokenBoom/rabbitcontrol-core) GitHub Releases (verified via ECDSA P-256 + SHA-256 + 16 KB ELF alignment).

| Path | Responsibility |
| --- | --- |
| [`MainActivity.kt`](app/src/main/java/com/rabbitcontrol/android/MainActivity.kt) | Root Compose navigation, theme management, and session launch |
| [`HomeScreen.kt`](app/src/main/java/com/rabbitcontrol/android/ui/screens/home/HomeScreen.kt) | Main 3-tab UI (Devices, Remote Assistance, Profile) |
| [`DesktopSessionScreen.kt`](app/src/main/java/com/rabbitcontrol/android/ui/session/DesktopSessionScreen.kt) | Remote desktop stage, control panel, keyboard bar, and overlays |
| [`NativeVideoStageView.kt`](app/src/main/java/com/rabbitcontrol/android/core/video/NativeVideoStageView.kt) | `SurfaceView` lifecycle and native video rendering stage |
| [`PrecisionTouchLayer.kt`](app/src/main/java/com/rabbitcontrol/android/core/input/PrecisionTouchLayer.kt) | Touch/trackpad gesture recognition and pointer normalization |
| [`SessionManager.kt`](app/src/main/java/com/rabbitcontrol/android/core/session/SessionManager.kt) | Session lifecycle, state observation, and foreground service bridge |
| [`Core.kt`](app/src/main/java/com/rabbitcontrol/android/session/Core.kt) | Kotlin JNI declarations matching `TokenBoom/rabbitcontrol-android-media` |
| [`scripts/fetch-core-android.sh`](scripts/fetch-core-android.sh) | Fetches & verifies prebuilt `arm64-v8a` native core into `vendor/jniLibs/` |
| [`docs/architecture.md`](docs/architecture.md) | Detailed architecture notes and integration design |
| [`docs/ui-design.md`](docs/ui-design.md) | UI design specification, theme tokens, and gesture rules |
| [`docs/core-dynamic-update.md`](docs/core-dynamic-update.md) | Core hot-update architecture, cross-repo ABI/JNI workflow, and signing |
| [`CHANGELOG.md`](CHANGELOG.md) | Release history for APK (`v*`) and core updates ([中文](CHANGELOG_zh.md)) |

---

## Build & Run

### Prerequisites

- **JDK 17**
- **Android SDK Platform 36** & **Build Tools 36.0.0**
- **`curl`**, **`openssl`**, and **`python3`** (for [`scripts/fetch-core-android.sh`](scripts/fetch-core-android.sh))
- Target device or emulator running **Android 10+ (API 29+)** on **`arm64-v8a`**

### Setup & Build

This repository no longer compiles Rust locally. Run [`scripts/fetch-core-android.sh`](scripts/fetch-core-android.sh) to fetch and verify the prebuilt `librabbitcontrol_android.so` into `vendor/jniLibs/arm64-v8a/` before building:

```sh
# 1. Fetch and verify the latest prebuilt native core from TokenBoom/rabbitcontrol-core Releases
./scripts/fetch-core-android.sh

# 2. Configure ANDROID_HOME or local.properties, then build the debug APK
./gradlew :app:assembleDebug

# 3. Install on a connected arm64 device or emulator
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

For local Rust + Kotlin co-development against [`TokenBoom/rabbitcontrol-android-media`](https://github.com/TokenBoom/rabbitcontrol-android-media), you can override the `.so` path without cutting a release:

```sh
RC_LOCAL_ANDROID_SO=/path/to/librabbitcontrol_android.so ./scripts/fetch-core-android.sh
```

### Tests

```sh
# Run Android unit tests (Rust JNI tests live in TokenBoom/rabbitcontrol-android-media)
./gradlew :app:testDebugUnitTest
```

---

## Related Projects

- [**TokenBoom/rabbitcontrol-core**](https://github.com/TokenBoom/rabbitcontrol-core) — Cross-platform Rust core engine (protocol, QUIC/mTLS transport, scheduler, media pipeline, session state machine, and tools).
- [**TokenBoom/rabbitcontrol-android-media**](https://github.com/TokenBoom/rabbitcontrol-android-media) — Android NDK media codec / audio / JNI bridge crate building `librabbitcontrol_android-arm64-v8a.so`.

---

## License

This project is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)**, consistent with [`TokenBoom/rabbitcontrol-core`](https://github.com/TokenBoom/rabbitcontrol-core). See [LICENSE](LICENSE) for the full license text.
