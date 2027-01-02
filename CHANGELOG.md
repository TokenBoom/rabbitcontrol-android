# Changelog

English | [简体中文](CHANGELOG_zh.md)

All notable user-facing changes to **RabbitControl Android** are documented in this file in natural language, serving as the single source of truth for GitHub Releases:
- `v*`: Full Android APK releases
- `core-v*`: Standalone `rabbitcontrol-core` hot-update releases

---

## [Unreleased]

<!-- Move items into a version heading before releasing, e.g. ## [v0.2.2] - 2026-12-01 or ## [core-v0.1.24] - 2026-12-01 -->

---

## [v0.2.16] - 2027-01-02

This release bundles signed `rabbitcontrol-core v0.2.105`, syncs the error catalog to `spec v1.0.4`, and improves certificate expiration diagnostics, high-refresh-rate frame delivery, and standby efficiency.

### Changed & Added

- Sync the error catalog to `rabbitcontrol-spec v1.0.4` with `pki.peer_cert_expired` (wire alias `peer_cert_expired`) and `power.*` error codes (#77).
- Bundle signed `rabbitcontrol-core v0.2.105` (ABI v2), which also includes `v0.2.104` improvements: bounded buffering on cold wake for high-refresh-rate streams (≥90 FPS), elimination of duplicate encoder initialization on initial connect, and event-driven idle wakeup to reduce standby polling.
- Update the app to `0.2.16` (`versionCode = 40`).

### Fixed

- Report an expired remote device certificate accurately as "Peer device certificate expired" (`pki.peer_cert_expired`) instead of blaming the local device certificate, and flush TLS 1.3 fatal alerts during relayed E2EE handshake failures (#77).

---

## [v0.2.15] - 2026-12-26

This release adds automatic desktop unlock, simplifies video codec selection, and bundles signed `rabbitcontrol-core v0.2.102`.

### Changed & Added

- Save a computer’s system login password in Device Details and enable automatic unlock on connection. If you lock the computer during the session, it stays locked (#71).
- Manage saved passwords in Settings → Security. Passwords are encrypted on this phone and shared with the remote terminal. Signing out or switching servers clears them. Removing a device clears its password.
- Choose between AV1, HEVC, and H.264. The menu shows the active codec and puts unavailable options last. The app automatically selects a compatible codec when you connect (#69).
- Open a remote terminal on supported Windows hosts through ConPTY (#70).
- Update the app to `0.2.15` (`versionCode = 39`).

### Fixed

- Prevent large keyframes from being discarded mid-transmission and reduce unnecessary retries on static screens at low frame rates (#75).
- Clear leftover characters after pressing Backspace in a Windows remote terminal (#70).

---

## [v0.2.14] - 2026-12-15

This release bundles signed `rabbitcontrol-core v0.2.83` and adjusts how still frames are refined.

### Changed & Added

- Still-frame refinement defaults to off at target bitrates of 30 Mbps or higher and on below 30 Mbps. A manual setting takes precedence.
- Update the app to `0.2.14` (`versionCode = 38`).

### Fixed

- Reapply the refinement setting after reconnecting or switching to desktop control to avoid unnecessary keyframe requests on static screens.

---

## [v0.2.13] - 2026-12-14

This release bundles signed `rabbitcontrol-core v0.2.81` and improves window-mode control, video codec selection, and portrait keyboard handling.

### Changed & Added

- Control individual remote application windows, switch between shared windows, and connect directly to the desktop from a device card.
- Select supported video codecs during a session, with capability checks, switching feedback, and first-frame confirmation (#66).
- View connection details, use lockable right-click and drag modes, and control two-finger zoom and sidebar visibility.
- Improve portrait keyboard controls and keep the remote window above the keyboard and its operation bar.
- Update the app to `0.2.13` (`versionCode = 37`).

### Fixed

- Automatically switch to newly opened windows belonging to the active application.
- Keep the device list stable across refreshes and prevent remote actions on offline devices.
- Improve remote cursor rendering, disconnect handling, and the visibility of device and UPnP status.

---

## [v0.2.12] - 2026-12-12

This release bundles signed `rabbitcontrol-core v0.2.78` and `rabbitcontrol-android-media v0.2.78` (ABI v2). It improves screen streaming from Android hosts, local network discovery, connection security, and session diagnostics.

### Changed & Added

- Encode H.264 and HEVC directly in the native Android host encoder through a shared capture surface. The host reuses the same virtual display across resolution changes and reconnects, and retains the Kotlin encoder for compatibility. Diagnostic exports include the active encoder, profile tier, and frame counters (#56).
- Discover LAN peers with Android's system mDNS service. Improve IPv4 and IPv6 handling, show the host address as soon as hosting starts, and report NAT and direct-connection details in the session's connection panel (#44–#46, #55).
- Turn native debug logging on or off without restarting on supported cores. Diagnostic ZIPs use the native log directory and include HEVC decoder timing and buffer statistics when available (#55).
- Enforce mutual TLS 1.3 on all connection paths and require HTTPS for core download mirrors (#51, #53).
- Update the app to `0.2.12` (`versionCode = 25`).

### Fixed

- Send one Caps Lock toggle per completed press from an external keyboard. Ignore auto-repeat and discard unfinished presses when the app loses focus (#54).
- Block input and clipboard writes while watching a session, and keep window-stream events from interrupting the Android desktop session (#47, #48).
- Handle newer host screen and desktop-unlock status fields while retaining compatibility with older hosts (#49).
- Distinguish encoder initialization failures from screen-capture permission denials, guard the input preview against native errors, and show a localized message when an upload would overwrite an existing file (#50, #52, #53).

---

## [v0.2.11] - 2026-12-04

This release bundles `rabbitcontrol-android-media v0.2.50` (built on `rabbitcontrol-core v0.2.50`) and overhauls Android host accessibility touch/scroll gesture injection so macOS trackpad/mouse-wheel scrolling and swipe dragging feel smooth and responsive.

### Changed & Added
- Bundle signed `rabbitcontrol-android-media v0.2.50` native core (`coreVersion = 0.2.50`, `abiVersion = 2`) with in-queue `MouseMove` / `MouseWheel` coalescing, sub-line `MouseWheelPixel` accumulation with dominant-axis filtering, and unified horizontal scroll sign (#41, #42).
- Extract a dedicated pure-Kotlin `AccessibilityGestureController` state machine with unit test coverage for continuous wheel gesture chaining, multi-point drag path buffering, and fling-preserving release velocity (#41, #42).

### Fixed
- Replace per-event discrete 110ms scroll gestures in `RabbitAccessibilityService` with continuous `willContinue` / `continueStroke` scroll chaining, safe interior margins (avoiding Android 10+ edge-navigation zones), seamless edge re-anchoring with anti-phantom-tap guards, and 90ms idle finger lift—eliminating `ACTION_CANCEL` stuttering under high-frequency macOS trackpad/mouse-wheel input (#41, #42).
- Preserve native Android fling inertia on quick drag releases via velocity-preserving final stroke segments (snapshotted at pointer-up) while keeping slow or paused drags completely free of overshoot (#41, #42).
- Cache display metrics in `RabbitAccessibilityService` on the dedicated `inputHandler` thread (invalidated via `onConfigurationChanged` with a 1s fallback refresh) and guard gesture callbacks with monotonic tokens to prevent stale callback races (#41, #42).
- Update the app version to `0.2.11` (`versionCode = 13`).

---

## [v0.2.10] - 2026-12-04

This release bundles `rabbitcontrol-core v0.2.49`, eliminates the pre-first-frame black screen when connecting to macOS hosts, stabilizes the video stage across orientation/layout transitions, and fixes Android host streaming color & macroblock smearing issues.

### Changed & Added
- Bundle `rabbitcontrol-core v0.2.49` (including deferred initial pipeline startup, first-frame cold-start decoder draining, and GOP-atomic Android host passthrough queue protection).
- Gate the remote desktop loading overlay on real first-frame rendering (`firstFrameSeen`) with smooth fade-out and a 5-second timeout fallback (`Refresh Frame` / `View Canvas` / `Reconnect`), while keeping `tools_only` / terminal sessions unaffected (#37).
- Configure BT.709 Limited-Range SDR color metadata on primary Android host encoder tiers to match macOS Metal rendering, with clean fallback on compatibility tiers.
- Upgrade GitHub Actions CI and Release workflows to Node 24 action versions (#39).

### Fixed
- Lock `SessionActivity` screen orientation before `setContent` and unify `NativeVideoStageView` into a single persistent layout slot so orientation, split-trackpad, and sidebar toggles no longer destroy/recreate `SurfaceView` or trigger redundant IDR black flashes (#37).
- Guard `Surface` attach/detach against stale view callbacks and ensure media diagnostics are polled while waiting for the first frame even when the HUD is hidden (#37).
- Explicitly separate encoder and decoder entries in `HardwareCodecProbe` JSON output with the `encoder` field and add unit test coverage (#37).
- Harden Android host encoder CSD handling to preserve combined config+keyframe buffers and require complete `SPS+PPS` (`VPS+SPS+PPS` for HEVC) parameter sets.
- Update the app version to `0.2.10` (`versionCode = 12`).

---

## [v0.2.9] - 2026-12-04

This release bundles core `v0.2.44` and improves sessions, terminal tools, device information, and file transfer to Android hosts.

### Changed & Added
- Bundle `rabbitcontrol-core v0.2.44` with session takeover and connectivity improvements.
- Support taking over an existing session on an owned device (#21), and report Android hardware and system information (#23).
- Add local and remote terminal font selection (#22), and improve the tools-only session card and exit behavior (#20).
- Add a debug logging switch and export, and restore the single-line session HUD, connection status, and inline frame-rate choices.

### Fixed
- Fix a blank desktop and zero frame rate after browsing terminals and returning to the desktop.
- Fix permission errors caused by opening the filesystem root for Android host file transfers. The default is now an app-specific transfer directory.
- Improve device presence and session state synchronization and disconnect handling.
- Update the app version to `0.2.9` (`versionCode = 11`).

---

## [v0.2.8] - 2026-12-03

This release upgrades the bundled core engine to `rabbitcontrol-core v0.2.35`, adds real-time Android `ConnectivityManager` network interface snapshot reporting (`#16`), stabilizes host screen encoding & input latency (`#9`), overhauls accessibility keyboard editing across Compose/WebView apps (`#10`), adds two-tier host wallpaper preview capture (`#11`), and bumps the APK version to `0.2.8`.

### Changed & Added
- **Bundled Core v0.2.35 (`ce5dc76`, `CORE_ABI_VERSION = 2`) & Network Interface Snapshots (`#15`, `#16`)**:
  - Upgraded the prebuilt `librabbitcontrol_android-arm64-v8a.so` baseline to `v0.2.35` (including `v0.2.19` Pacer 384 KiB / `HudLossWindow`, `v0.2.33`–`v0.2.34` network interface discovery contract, and `v0.2.35` P2P aux-socket & dual-stack probe fixes).
  - Declared `Core.setNetworkInterfacesJson` and `Core.clearNetworkInterfaces` and wired `NetworkInterfaceSnapshotMonitor` to stream active Wi-Fi, Cellular, Ethernet, and VPN interface snapshots to the Rust core in real time.
- **Android Host Encoder & Streaming Stability (`#9`)**:
  - Added staged VBR/GOP `MediaCodec` configuration fallback, variable-frame-rate bitrate scaling, `1920p` stream resolution cap, deferred throttled IDR recovery, `1ms`/`4ms` host event polling, and live mouse drag streaming via `continueStroke()`.
- **Host Wallpaper Preview Capture (`#11`)**:
  - Implemented `HostWallpaperCapture` two-tier preview capture (safe optional system wallpaper + disk cache warm-up + zero-permission `MediaProjection` first-frame fallback, `<= 640×400` adaptive `<= 96 KB` JPEG) for `DisplayControlMsg::Wallpaper`.
- **Version Bump**: Bumped release version to `0.2.8` (`versionCode = 10`).

### Fixed
- **Remote Keyboard Editing Across Android Apps (`#10`)**:
  - Moved `RabbitAccessibilityService` key/gesture handling onto a dedicated `HandlerThread` to prevent same-process IPC deadlocks on RabbitControl UI fields, improved Compose/WebView/multi-window focus discovery, filtered stale macOS `Cmd` modifier bits, eliminated Compose `ACTION_SET_TEXT` + `ACTION_SET_SELECTION` text-revert races, added event-driven WebView cursor restore, and replaced `DeviceCodeVisualTransformation` with `DeviceCodeInputFormatter`.

---

## [v0.2.7] - 2026-11-29

This release upgrades the bundled core engine to `rabbitcontrol-core v0.2.15`, aligns client auto bitrate tiers and `14 Mbps` default startup, adds closed-loop rate control to the Android Host screen encoder, and bumps the APK version to `0.2.7`.

### Changed
- **Bundled Core v0.2.15 (`27e3c4c`, `CORE_ABI_VERSION = 2`)**:
  - Upgraded the prebuilt `librabbitcontrol_android-arm64-v8a.so` baseline to `v0.2.15` (incorporating `v0.2.14` and `v0.2.15`), bringing `RealtimeCc`, `AckFrequencyConfig` + DPLPMTUD (`mtu = 1280+`), FEC repair packet support (`FrameAssembler::with_fec`), a `750M px/s` HEVC encoder budget, and UDP P2P bitrate-cap & IDR de-duplication fixes.
- **Auto Bitrate Alignment & 14 Mbps Default Startup**:
  - Aligned `recommendedAutoBitrateBps` tiers to `10M / 14M / 16M / 24M / 36M` and standardized `14 Mbps` (`DEFAULT_AUTO_START_BITRATE_BPS`) as the default `"auto"` starting bitrate across `SessionManager`, `HostManager`, and `HostScreenEncoder`.
- **Android Host Closed-Loop Bitrate Control**:
  - Added `HostBitrateController` to `HostScreenEncoder` to converge peak overshoot (> `1.35× ceiling`) back within budget and step bitrate down during static/low-motion windows, with instant recovery on motion bursts or IDR requests.
- **Version Bump**: Bumped release version to `0.2.7` (`versionCode = 9`).

---

## [v0.2.6] - 2026-11-29

This release bundles `rabbitcontrol-core v0.2.12`, decouples the native Rust/NDK/JNI layer into `TokenBoom/rabbitcontrol-android-media` with verified prebuilt `.so` fetching, adds HiDPI / original-resolution refresh switching / auto bitrate / pixel-level smooth scrolling alignment, and fixes cold-start HEVC switching.

### Changed
- **Native Layer Split & Prebuilt Core Pipeline (`TokenBoom/rabbitcontrol-android-media`)**:
  - Migrated the Rust/NDK/JNI bridge from `native/` to `TokenBoom/rabbitcontrol-android-media`, removing `native/`, `release-core.yml`, and `build-core-manifest.sh` from this repository.
  - Added `scripts/fetch-core-android.sh` to fetch prebuilt `librabbitcontrol_android-arm64-v8a.so` from `TokenBoom/rabbitcontrol-core` Releases with ECDSA P-256 signature verification, `abiVersion == 2` check, SHA-256 & 16 KB ELF page alignment checks, and an optional `RC_LOCAL_ANDROID_SO` local co-dev override.
  - Streamlined CI and Release workflows (`.github/workflows/ci.yml`, `.github/workflows/release.yml`) to build without Rust, `cargo-ndk`, or Android NDK toolchains.
- **Bundled Core v0.2.12 & Display / Input Alignment**:
  - Upgraded the bundled core baseline to `rabbitcontrol-core v0.2.12` (`342455c`, `CORE_ABI_VERSION = 2`) with HiDPI logical display reporting, `(0, 0, fps)` original-resolution refresh switching, `Auto` bitrate negotiation, and `MouseWheelPixel` smooth two-finger scrolling.
- **Version Bump**: Bumped release version to `0.2.6` (`versionCode = 8`).

### Fixed
- **HEVC Hardware Decode Switching on Cold Start**: Pre-warmed the hardware decode capability cache (`hardware-caps-cache.json` and `PROCESS_HW_CAPS_STORE`) on Android runtime initialization so HEVC/AV1 decode capabilities are available immediately on the first session, aligned the Quality panel codec gating with session capabilities and hardware decode preference, and added localized toast feedback when blocked.

---

## [v0.2.5] - 2026-11-28

This release migrates the Android application ID and package namespace to `com.rabbitcontrol.android`, bundles `rabbitcontrol-core v0.2.7` with full P2P signaling lifecycle synchronization, and bumps the APK version to `0.2.5`.

### Breaking Changes
- **Package & Application ID Migration (`com.rabbitcontrol.android`)**: Migrated Android `applicationId`, Kotlin source/test packages, ProGuard keep rules, and all 33 Rust JNI exported symbols from `io.rabbitcontrol.android` to `com.rabbitcontrol.android`.
  - Installs as a new application alongside legacy `io.rabbitcontrol.android` installs (in-place upgrade is not supported; sign in again after installing and remove the legacy app manually if desired).
  - Future dynamic core hot-updates target `com.rabbitcontrol.android` and are not backward-compatible with legacy `io.rabbitcontrol.android` builds.

### Changed & Fixed
- **Bundled Core v0.2.7 & P2P Signaling Lifecycle Sync**:
  - Upgraded the bundled core baseline to `rabbitcontrol-core v0.2.7` (`UiSessionConfig` signal client & target device binding for P2P cross-site LAN fallback, symmetric punch lock, and live `P2pReprobe`).
  - Synchronized `HostHandle::set_signal_client` across the full signal lifecycle (`ensure_signal_started`, `on_network_changed`, `start_host`, `stop_host`, `stop_signal_and_session`) with lock-order safety and verified `dynamic_lan_discovery == true`.
- **Version Bump**: Bumped release metadata to `0.2.5` (`versionCode = 7`).

---

## [v0.2.4] - 2026-11-27

This release introduces full layered adaptive support for Android tablets, foldables, and multi-window/split-screen layouts while keeping phone layouts unchanged, refines tablet modal dialogs and remote session ergonomics, and resolves the Port Mapping dialog crash.

### Added
- **Adaptive Tablet & Large-Screen UI**:
  - Added window-size breakpoints (`Compact < 600dp`, `Medium 600–839dp`, `Expanded >= 840dp`) in `AdaptiveLayout.kt` and enabled `resizeableActivity="true"` on `MainActivity` for split-screen and freeform windows.
  - Replaced bottom navigation with an `80dp` left `NavigationRail` on `>= 600dp` screens, and introduced persistent List-Detail two-pane layouts for **Devices** and **Me / Settings** alongside a two-column **Remote Assistance** layout on `Expanded` screens.
  - Added split-pane tablet layouts for Remote Tools: 60/40 side-by-side directory browser & transfer queue in **File Transfer**, collapsible `280dp` session sidebar in **Remote Terminal**, and a 2-column rule grid in **Port Mapping**.
- **Tablet Modals & Remote Session Polish**:
  - Added `RabbitAdaptiveSheet` (`>= 600dp` centered rounded dialog, `< 600dp` bottom sheet) for Server Add/Edit and Device Detail tool ordering / power management, plus an anchored server switcher Popover on tablets.
  - Unlocked tablet orientation (`SCREEN_ORIENTATION_UNSPECIFIED`) in `SessionActivity`, defaulted tablet portrait sessions to fullscreen video, unified the Control Panel as a right-side drawer (`360–420dp`), and scaled up the tablet virtual keyboard and shortcut bar.

### Fixed & Docs
- **Port Mapping Dialog Crash & Large-Screen Polish**: Fixed nested `verticalScroll` crash when opening the Add Port Mapping Rule dialog, fixed reversed `fillMaxWidth().widthIn(...)` modifier order across auth/assist/session overlays, and centered tablet empty states (`420dp`) to avoid duplicate or over-stretched cards.
- **Documentation & Version Bump**: Added privacy-redacted bilingual Android tablet screenshots to `README.md` / `README_zh.md` and bumped APK version to `0.2.4` (`versionCode = 6`).

---

## [v0.2.3] - 2026-11-27

This release upgrades the bundled core baseline to `rabbitcontrol-core v0.2.3`, aligns desktop-class security, host policy, device management, and in-session controls, adds unified `rabbitcontrol-core` release-manifest core OTA updates, streamlines the **Me** settings menu, and resolves UPnP discovery state sync.

### Added
- **Client App Lock & Security Settings**: Added 4–6 digit PIN lock and Android `BiometricPrompt` quick unlock with configurable auto-lock timeouts (`Immediate` / `1 min` / `5 min` / `Never`) and manual **Lock Now**; added a dedicated **Security Settings** screen with default mTLS toggle, default lock-on-disconnect toggle, and local device mTLS certificate inspection and renewal.
- **Device Management, Tools-Only Session & Host Policies**:
  - Grouped controllable vs. non-controllable devices in the device list and added device alias renaming.
  - Added tools-only sessions (File Transfer / Terminal / Port Mapping without starting desktop video), Android Host verification modes (`Temp Code` / `Fixed Password` / `Approval Only`), locked-screen terminal OS password unlock with optional Android Keystore-encrypted per-device persistence, and per-device Port Mapping rule persistence with automatic restore on reconnect.
- **In-Session Controls & Remote Host Update**: Added custom privacy curtain wallpaper selection, mouse cursor mode (`Smart` / `Remote` / `Local`), `Auto` bitrate option, lock-remote-screen-on-disconnect option on exit, and owner-authorized remote host update checks and upgrades.

### Changed & Fixed
- **Unified Core OTA Updates**: Updated `CoreUpdateManager` to fetch from `TokenBoom/rabbitcontrol-core` unified `release-manifest.json` with SHA-256 and ECDSA P-256 signature verification, keeping legacy `core-v*` releases as fallback.
- **Settings Menu Consolidation**: Reorganized the **Me** tab from 13 rows into 8 rows across 3 semantic cards—merging Connection Mode, UPnP, and Outbound Proxy into **Network & Connection**, Appearance and Language into **General**, App and Core updates into **Versions & Updates**, and moving **Video & Touch Check** into **Remote Control Defaults → Diagnostics**.
- **UPnP Polling Fix & Version Bump**: Fixed UPnP status staying stuck on `Probing…` until leaving the page by continuously polling until discovery completes; bumped bundled `rabbitcontrol-core` baseline and APK version to `0.2.3` (`versionCode = 5`).

---

## [v0.2.2] - 2026-11-27

This release upgrades the bundled engine to `rabbitcontrol-core v0.2.2` with `rabbitcontrol-spec v1.0.0`, brings full alignment for connection strategies, multi-display & virtual displays, live codec/decode switching, privacy curtain, host mute, mTLS verification, remote file operations, multi-language support, a full virtual keyboard, and key fixes for Android host mode.

### Added
- **Multi-Language Localization & Full Virtual Keyboard**: Real-time switching across System Default, English, Simplified Chinese, and Traditional Chinese, plus a full virtual desktop keyboard and modifier combos during remote sessions.
- **Connection Mode, Outbound Proxy, UPnP & Wake-on-LAN**:
  - Added Connection Mode selection (`Auto` / `P2P Only` / `TCP Relay`) in both **Me → Connection Mode** and the in-session **Display** panel, persisted globally and reconnecting immediately when changed mid-session.
  - Added SOCKS5 / HTTP outbound proxy settings, UPnP / NAT-PMP port mapping diagnostics, and Wake-on-LAN support.
  - Added Android default network route monitoring (`NetworkRouteMonitor`) to refresh LAN discovery, reconnect signaling, and probe active QUIC sessions immediately on Wi-Fi/cellular transitions.
- **Live Codec / Decode Control & Multi-Display**:
  - Live HUD and Control Panel display the active video codec (`H.264` / `HEVC` / `AV1`) and hardware/software decode state, with in-session codec switching and hot-switchable HW/SW decoding.
  - Added High-Refresh Advisory banners (`DisplayConfig.advisory`) with one-tap HEVC or recommended resolution switching.
  - Added remote display switching as well as Virtual Display creation (presets, phone aspect-ratio match, custom size, HiDPI 2x) and removal.
- **Privacy Curtain, Host Mute & mTLS Verification**:
  - Added Privacy Curtain (`Off` / `Privacy` / `Black Screen`) and Remote Host Mute (auto-restored on exit) in the **Controls** tab.
  - Added an mTLS status badge in the session control header to inspect and copy the peer device certificate's SHA-256 fingerprint.
- **Remote File Rename & Delete**: Added rename and confirmed delete actions (`⋮` menu) on remote files and folders in File Transfer, alongside live tool-permission enforcement.

### Changed & Fixed
- **Core & Spec Upgrade**: Upgraded bundled `rabbitcontrol-core` to `v0.2.2` and integrated `rabbitcontrol-spec v1.0.0` unified error codes and error presentation.
- **Android Host Fixes**:
  - Fixed Android host mode not reporting `allow_remote_control` state to the signaling server on startup, toggle, and stop.
  - Fixed Android host black-screen regression after upgrading to v0.2.2 by declaring H.264-only host encode capabilities and replaying early encoder start commands.

---

## [v0.2.1] - 2026-11-26

This release decouples `rabbitcontrol-core` updates from Android APK releases so users can safely check for, verify, and apply precompiled native core updates directly inside the app without reinstalling the full APK, while also improving device identity stability and upstream core compatibility.

### Added
- **Dynamic Core Hot-Updates**: The app continues to bundle a baseline core for offline startup and fallback, and now allows manually checking and downloading newer `core-v*` core releases under **Me → Core Update** or **About → Core Version**. Verified updates can be applied immediately via app restart or on next launch, and users can revert to the built-in core at any time.
- **Offline Signature Verification & Android 14–16 Compliance**: Downloaded core manifests are verified offline with ECDSA P-256 (`SHA256withECDSA`), binaries are checked against SHA-256 and exact byte size, stored in private internal storage with read-only permissions prior to `System.load()`, and built with 16 KB ELF page alignment.
- **Automatic Crash-Loop Rollback**: Boot attempts are persisted synchronously before loading a dynamic core; if a new core fails ABI validation or crashes repeatedly during startup, the next launch automatically blacklists it and rolls back to the previous working version or the built-in baseline.
- **Optional Download Mirror Support**: Added an optional mirror prefix setting in the core update dialog to speed up GitHub Releases downloads where needed.
- **Device Removal**: Added support for removing a device from the device detail screen.

### Changed & Fixed
- **Device Identity Stability**: Migrated to a stable Android device key scheme with automatic cleanup of legacy duplicate device entries.
- **Upstream Core Alignment**: Aligned native JNI bridges with `rabbitcontrol-core` (v0.1.23) registration/login metadata (`app_version`, `arch`) and signaling options, and bumped the APK to `0.2.1` (`versionCode = 3`).

---

## [v0.2.0] - 2026-11-25

A major Jetpack Compose UI overhaul for RabbitControl Android, delivering full remote desktop controls, built-in remote tools, Android host mode, and in-app updates.

### Added
- **Jetpack Compose + Material 3 Redesign**: Rebuilt the device list, device detail, remote assistance, profile/settings screens, light/dark themes, and native splash screen with Compose.
- **Low-Latency Remote Desktop Control**:
  - Adaptive portrait and landscape layouts, quick sidebars, bottom keyboard bar, customizable key-mapping overlay, and precision trackpad/direct-touch modes.
  - Real-time floating HUD pill showing frame rate, resolution, latency, and P2P/relay route status.
- **Remote Tools & Android Host Mode**:
  - Built-in File Transfer, ANSI Terminal, and Port Mapping screens.
  - Android host mode via `MediaProjection` screen capture encoding and `AccessibilityService` input injection.
  - In-app GitHub Release update checker and APK installer.

### Changed
- **Core & Build Pipeline**: Aligned with upstream `rabbitcontrol-core` session/signaling APIs (including automatic token refresh and media bridge improvements), enabled Release R8 shrinking/obfuscation, and added GitHub Actions CI & signed release workflows.
