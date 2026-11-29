# RabbitControl Android

[English](README.md) | 简体中文 | [更新日志](CHANGELOG_zh.md)

[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL--3.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(arm64--v8a)-green.svg)](#环境要求)
[![Core](https://img.shields.io/badge/Core-rabbitcontrol--core-orange.svg)](https://github.com/TokenBoom/rabbitcontrol-core)

**RabbitControl** 的官方 Android 客户端（同时支持作为被控端），采用 **Kotlin + Jetpack Compose (Material 3)** 与 **Rust 共享内核（JNI）** 构建。

底层核心由 [**TokenBoom/rabbitcontrol-core**](https://github.com/TokenBoom/rabbitcontrol-core) 驱动，提供 QUIC/mTLS 传输、信令、P2P/中继路由、会话状态机、输入批处理与远程工具引擎。

---

## 运行界面

| 我的设备 | 设备详情与快捷工具 | 远程协助 |
| :---: | :---: | :---: |
| <img src="docs/ui/devices.png" width="240" alt="我的设备" /> | <img src="docs/ui/device-detail.png" width="240" alt="设备详情与快捷工具" /> | <img src="docs/ui/assistance.png" width="240" alt="远程协助" /> |

| 个人中心与设置 | 远程控制（竖屏） | 画面解码与手势校验 |
| :---: | :---: | :---: |
| <img src="docs/ui/profile.png" width="240" alt="个人中心与设置" /> | <img src="docs/ui/control-portrait.png" width="240" alt="远程控制竖屏" /> | <img src="docs/ui/session.png" width="240" alt="画面解码与手势校验" /> |

| 远程控制（横屏） |
| :---: |
| <img src="docs/ui/control-landscape.png" width="760" alt="远程控制横屏" /> |

### 平板端（自适应大屏）

| 我的设备与详情双栏 | 远程协助双栏 |
| :---: | :---: |
| <img src="docs/ui/tablet-devices.png" width="400" alt="平板设备与详情双栏" /> | <img src="docs/ui/tablet-assist.png" width="400" alt="平板远程协助" /> |

| 个人中心与设置双栏 | 文件传输分栏工作区 |
| :---: | :---: |
| <img src="docs/ui/tablet-settings.png" width="400" alt="平板设置双栏" /> | <img src="docs/ui/tablet-transfer.png" width="400" alt="平板文件传输分栏" /> |

---

## 主要功能

- **平板端自适应大屏布局**：基于窗口宽度断点（`Compact` / `Medium` / `Expanded`）自动切换左侧 `NavigationRail`、设备与设置常驻双栏、远程协助左右分栏、文件传输 60/40 分栏与可折叠会话栏终端、居中自适应弹窗与就近服务器下拉气泡，并针对平板优化了远程桌面方向、控制面板抽屉与虚拟键盘尺寸。
- **服务器发现与安全热更新**：支持连接自建 RabbitControl 服务端（默认 API 端口 `21118`）、核对 64 位 SHA-256 CA 指纹，并支持 `rabbitcontrol-core` 统一 Release 通道独立热更新（ECDSA P-256 离线签名、SHA-256、16 KB 页对齐与崩溃自动回滚）。
- **账号与设备管理**：支持 RabbitControl 账号登录、查看已绑定设备列表、按在线状态筛选、移除设备、查看设备详情以及发送远程开机（Wake-on-LAN）指令。
- **连接策略与网络自适应**：支持「自动 / 仅 P2P / TCP 中继」连接模式配置与会中一键切换重连、SOCKS5 / HTTP 出站代理、UPnP / NAT-PMP 端口映射状态探测，以及基于系统网络切换回调的快速链路恢复。
- **低延迟远程桌面**：
  - 基于 Android `MediaCodec` / `SurfaceView` 的 H.264 / HEVC / AV1 视频解码与低延迟音频播放，支持硬解/软解热切换、HUD 实时编码监控、自动码率协商与高刷满帧建议。
  - 支持多显示器切换、保持原分辨率切换帧率 `(0, 0, fps)` 及虚拟显示器创建（含常用预设、匹配本机比例、HiDPI 逻辑显示 / 2x）与销毁。
  - 精准触控层（`PrecisionTouchLayer`），支持轻点左键、长按右键、单指拖动、像素级平滑双指滚动（`MouseWheelPixel`）、触控板/直触模式、全功能虚拟键盘与可定制按键映射浮层。
- **应用锁、防窥隐私与端到端加密**：支持客户端应用锁（4–6 位 PIN 与生物识别快捷解锁）、防窥隐私幕布（关闭 / 防窥 / 黑屏）、对方系统静音控制（断开自动恢复）；凭据使用 Android Keystore 加密存储，支持查看并复制 mTLS 对端设备证书 SHA-256 指纹。
- **远程工具箱**：内置文件传输（浏览、上传、下载、新建目录、重命名、确认删除）、ANSI 远程终端与端口映射页面，并实时遵循被控端权限策略。
- **Android 被控端与多语言界面**：支持通过 `MediaProjection` + 无障碍服务分享控制本机屏幕及实时上报远控开关状态，支持跟随系统 / 简体中文 / 繁體中文 / English 实时切换。

---

## 架构与目录结构

RabbitControl Android 将界面交互与核心协议清晰分层：

- **Kotlin / Jetpack Compose (`app/`)**：负责 UI 展示、页面导航、生命周期管理、`MediaCodec` 渲染表面、`MotionEvent` 手势识别与系统服务集成。
- **原生 Rust / JNI 内核（[`TokenBoom/rabbitcontrol-android-media`](https://github.com/TokenBoom/rabbitcontrol-android-media) + [`TokenBoom/rabbitcontrol-core`](https://github.com/TokenBoom/rabbitcontrol-core)）**：独立维护并在 `TokenBoom/rabbitcontrol-core` GitHub Release 中统一发布预编译 `librabbitcontrol_android-arm64-v8a.so`（构建时经 ECDSA P-256 验签、SHA-256 与 16 KB ELF 页对齐校验后落盘至 `vendor/jniLibs/`）。

| 路径 | 职责 |
| --- | --- |
| [`MainActivity.kt`](app/src/main/java/com/rabbitcontrol/android/MainActivity.kt) | Compose 根导航、主题切换与会话启动入口 |
| [`HomeScreen.kt`](app/src/main/java/com/rabbitcontrol/android/ui/screens/home/HomeScreen.kt) | 主界面三栏导航（设备、远程协助、我的） |
| [`DesktopSessionScreen.kt`](app/src/main/java/com/rabbitcontrol/android/ui/session/DesktopSessionScreen.kt) | 远程桌面会话画面、控制面板、键盘栏与浮层 |
| [`NativeVideoStageView.kt`](app/src/main/java/com/rabbitcontrol/android/core/video/NativeVideoStageView.kt) | `SurfaceView` 生命周期与原生视频渲染舞台 |
| [`PrecisionTouchLayer.kt`](app/src/main/java/com/rabbitcontrol/android/core/input/PrecisionTouchLayer.kt) | 触控/触控板手势识别与坐标归一化 |
| [`SessionManager.kt`](app/src/main/java/com/rabbitcontrol/android/core/session/SessionManager.kt) | 会话生命周期、状态订阅与前台服务桥接 |
| [`Core.kt`](app/src/main/java/com/rabbitcontrol/android/session/Core.kt) | 与 `TokenBoom/rabbitcontrol-android-media` 对齐的 Kotlin JNI 声明 |
| [`scripts/fetch-core-android.sh`](scripts/fetch-core-android.sh) | 拉取并验签预编译 `arm64-v8a` 原生内核至 `vendor/jniLibs/` |
| [`docs/architecture.md`](docs/architecture.md) | 架构设计与端到端集成说明 |
| [`docs/ui-design.md`](docs/ui-design.md) | 界面视觉规范、主题 Token 与手势规则 |
| [`docs/core-dynamic-update.md`](docs/core-dynamic-update.md) | `rabbitcontrol-core` 动态热更新、跨仓 ABI/JNI 升级与验签指南 |
| [`CHANGELOG_zh.md`](CHANGELOG_zh.md) | APK（`v*`）与内核版本更新日志（[English](CHANGELOG.md)） |

---

## 构建与运行

### 环境要求

- **JDK 17**
- **Android SDK Platform 36** 与 **Build Tools 36.0.0**
- **`curl`**、**`openssl`** 与 **`python3`**（用于运行 [`scripts/fetch-core-android.sh`](scripts/fetch-core-android.sh)）
- **Android 10+ (API 29+)** 的 **`arm64-v8a`** 真机或模拟器

### 拉取预编译内核并构建

本仓库不再在本地编译 Rust / NDK 代码。构建前先运行 [`scripts/fetch-core-android.sh`](scripts/fetch-core-android.sh) 拉取并校验最新的预编译 `librabbitcontrol_android.so` 至 `vendor/jniLibs/arm64-v8a/`：

```sh
# 1. 从 TokenBoom/rabbitcontrol-core Releases 拉取并验签最新预编译原生内核
./scripts/fetch-core-android.sh

# 2. 配置 ANDROID_HOME 或 local.properties 后构建 Debug APK
./gradlew :app:assembleDebug

# 3. 安装到已连接的 arm64 设备或模拟器
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

如需同时修改 [`TokenBoom/rabbitcontrol-android-media`](https://github.com/TokenBoom/rabbitcontrol-android-media) 与 Kotlin 代码做本地联调，可通过环境变量直接覆盖本地编译好的 `.so`：

```sh
RC_LOCAL_ANDROID_SO=/path/to/librabbitcontrol_android.so ./scripts/fetch-core-android.sh
```

### 运行测试

```sh
# 运行 Android 单元测试（原生 Rust/JNI 单元测试已迁移至 TokenBoom/rabbitcontrol-android-media）
./gradlew :app:testDebugUnitTest
```

---

## 相关项目

- [**TokenBoom/rabbitcontrol-core**](https://github.com/TokenBoom/rabbitcontrol-core) — RabbitControl 跨平台 Rust 核心引擎（共享协议、QUIC/mTLS 传输、调度器、媒体管线、会话状态机与工具引擎）。
- [**TokenBoom/rabbitcontrol-android-media**](https://github.com/TokenBoom/rabbitcontrol-android-media) — Android NDK 媒体解码/音频与 JNI 桥接层仓库（负责构建 `librabbitcontrol_android-arm64-v8a.so`）。

---

## 开源协议

本项目采用 **GNU Affero General Public License v3.0 (AGPL-3.0)** 开源协议，与 [`TokenBoom/rabbitcontrol-core`](https://github.com/TokenBoom/rabbitcontrol-core) 保持一致。完整协议文本请参见 [LICENSE](LICENSE)。
