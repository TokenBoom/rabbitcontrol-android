# 更新日志 (Changelog)

[English](CHANGELOG.md) | 简体中文

本文件采用自然语言记录 **RabbitControl Android** 的所有重要版本变更，并作为 GitHub Releases 的唯一更新说明来源：
- `v*`：Android 客户端完整安装包（APK）发布
- `core-v*`：`rabbitcontrol-core` 独立内核热更新发布

---

## [未发布]

<!-- 发版前将对应内容归入具体版本标题，例如：## [v0.2.2] - 2026-12-01 或 ## [core-v0.1.24] - 2026-12-01 -->

---

## [v0.2.12] - 2026-12-12

本次更新内置签名版 `rabbitcontrol-core v0.2.78` 和 `rabbitcontrol-android-media v0.2.78`（ABI v2），改进安卓被控端画面传输、局域网发现、连接安全和会话诊断。

### 改进与新增

- 安卓被控端通过共享采集 Surface 直接在原生层进行 H.264 和 HEVC 硬件编码。切换分辨率或重连时复用同一个虚拟显示，并保留 Kotlin 编码器作为兼容回退。诊断包包含当前编码器、配置档位和帧统计（#56）。
- 使用 Android 系统 mDNS 发现局域网设备。完善 IPv4 和 IPv6 双栈支持，被控服务启动后立即显示地址，并在会话的连接详情中提供 NAT 和直连诊断（#44–#46、#55）。
- 支持在新版内核中即时开关原生日志，无需重启。诊断 ZIP 从原生日志目录取文件，并在有数据时附带 HEVC 解码耗时和缓冲区统计（#55）。
- 所有连接路径强制使用双向 TLS 1.3，内核下载镜像必须使用 HTTPS（#51、#53）。
- 客户端版本升级为 `0.2.12`（`versionCode = 25`）。

### 修复

- 外接键盘每完成一次 Caps Lock 按键只切换一次大小写状态。过滤长按重复事件，应用失焦时丢弃未完成的按键（#54）。
- 观看模式下禁止操控输入和写入远端剪贴板，避免窗口流事件干扰安卓远程桌面会话（#47、#48）。
- 接入新版被控端的屏幕和桌面解锁状态，旧版被控端缺少这些字段时使用默认值（#49）。
- 区分编码器初始化失败与录屏授权被拒，处理输入预览中的原生错误，并在上传遇到同名文件时显示本地化提示（#50、#52、#53）。

---

## [v0.2.11] - 2026-12-04

本次更新内置 `rabbitcontrol-android-media v0.2.50`（基于 `rabbitcontrol-core v0.2.50`），重构安卓被控端无障碍滚轮与拖拽手势注入架构，彻底解决 macOS 控制安卓端时滚轮卡顿不可用与滑动不够丝滑的问题。

### 改进与新增
- 内置签名版 `rabbitcontrol-android-media v0.2.50` 原生内核（`coreVersion = 0.2.50`、`abiVersion = 2`），包含高频 `MouseMove` / `MouseWheel` 队列原地合并、像素滚轮亚行累加与主轴过滤，以及横向滚轮方向统一（#41、#42）。
- 新增纯 Kotlin 手势状态机 `AccessibilityGestureController` 及完整单元测试，统一管理滚轮持续续接、拖拽多点折线轨迹缓冲与抬手速度保真（#41、#42）。

### 修复
- 将 `RabbitAccessibilityService` 滚轮注入从逐条派发独立 110ms 手势重构为 `willContinue` + `continueStroke` 持续手势状态机，增加安全内框边距避开 Android 10+ 系统边缘手势区、触边自动重锚（含防误触点击最小位移保护）及 90ms 静止平滑抬手，根除高频 macOS 触控板/滚轮下的 `ACTION_CANCEL` 踩踏卡死（#41、#42）。
- 修复快速拖拽松手后惯性被 `0.5px / 16ms` 尾段刹死的问题：按松手瞬间快照的滑动速度生成 12ms 速度保真收尾段以恢复原生 Fling 惯性，同时保证慢拖/停顿定格零过冲（#41、#42）。
- 在 `RabbitAccessibilityService` 单一 `inputHandler` 线程内缓存屏幕尺寸与密度（`onConfigurationChanged` 标脏 + 1 秒兜底刷新），并以单调 `activeToken` 严格隔离拖拽/点击/滚轮异步回调，消除高频 `WindowManager` IPC 与回调串台风险（#41、#42）。
- 客户端版本升级为 `0.2.11`（`versionCode = 13`）。

---

## [v0.2.10] - 2026-12-04

本次更新内置 `rabbitcontrol-core v0.2.49`，消除首连 macOS 首帧前裸黑屏观感，稳定横竖屏及布局切换期间的视频舞台复用，并协同修复 macOS 远控安卓端花屏变色拖影问题。

### 改进与新增
- 内置 `rabbitcontrol-core v0.2.49`（含首连延迟建流、首帧冷启排空优化，以及安卓被控端预编码透传 GOP 原子化队列防花屏修复）。
- 远控桌面加载遮罩接入真实首帧门控（`firstFrameSeen`）并平滑淡出，提供 5 秒超时兜底（「刷新画面 / 查看画布 / 重新连接」），纯工具与终端模式不受影响（#37）。
- 安卓被控端编码器主档位显式声明 BT.709 Limited SDR 色彩元数据以对齐 macOS Metal 渲染，兼容档位保留自动回退。
- 升级 CI 与 Release 工作流至 Node 24 Actions 版本，消除过时警告（#39）。

### 修复
- 在 `SessionActivity.onCreate` 调用 `setContent` 之前锁定屏幕方向，并将 `NativeVideoStageView` 统一为单一恒定布局槽位，消除横竖屏、分屏触控板及侧边栏切换引起的 `SurfaceView` 重建与二次 IDR 黑闪（#37）。
- 为 `Surface` 绑定与解绑增加实例比对防串台，修复关闭 HUD 时等待首帧无法轮询 `media` 诊断导致遮罩不消失的问题（#37）。
- 规范化 `HardwareCodecProbe` 编解码分离输出，统一显式上报 `encoder` 字段并补齐单测（#37）。
- 加固安卓被控端编码器参数集处理，防止 config+keyframe 同帧被吞并严格校验完整 `SPS+PPS`（HEVC 为 `VPS+SPS+PPS`）。
- 客户端版本升级为 `0.2.10`（`versionCode = 12`）。

---

## [v0.2.9] - 2026-12-04

本次更新升级内置核心至 `v0.2.44`，改善会话连接、终端、设备信息和安卓被控端文件传输。

### 改进与新增
- 内置 `rabbitcontrol-core v0.2.44`，同步会话接管与连接能力。
- 支持同账号设备会话接管（#21），上报 Android 设备硬件和系统信息（#23）。
- 终端支持选择本地和远程字体（#22），优化纯工具会话卡片和退出行为（#20）。
- 增加调试日志开关与导出，恢复单行会话 HUD、连接状态及帧率快捷选择。

### 修复
- 修复浏览终端后返回桌面时画面不显示、帧率为零的问题。
- 修复 Android 被控端文件传输默认访问系统根目录导致权限拒绝的问题，默认使用应用专用传输目录。
- 改善设备在线状态与会话状态同步，以及断开连接时的处理。
- 客户端版本升级为 `0.2.9`（`versionCode = 11`）。

---

## [v0.2.8] - 2026-12-03

本次更新将内置预编译内核升级至 `rabbitcontrol-core v0.2.35`，接入 `ConnectivityManager` 实时网卡快照上报（`#16`），优化 Android 被控端硬件编码、高分低码率与输入延迟（`#9`），全面重构无障碍键盘编辑与光标选区恢复（`#10`），增强被控端背景预览图采集与缓存（`#11`），并将客户端版本升级为 `0.2.8`。

### 改进与新增
- **内置核心升级至 `v0.2.35`（`ce5dc76`，`CORE_ABI_VERSION = 2`）与实时网卡快照上报（`#15`、`#16`）**：
  - 预编译 `librabbitcontrol_android-arm64-v8a.so` 同步升级至 `v0.2.35`（整合 `v0.2.19` Pacer 384 KiB 保底 / `HudLossWindow` 滑窗、`v0.2.33`–`v0.2.34` 跨平台网络接口发现与 `v0.2.35` P2P 辅口及双栈探活修复）。
  - 在 `Core.kt` 声明 `setNetworkInterfacesJson` / `clearNetworkInterfaces`，新增 `NetworkInterfaceSnapshotMonitor` 实时监听 Wi-Fi、蜂窝、以太网与 VPN 状态并向 Rust 内核推送规范化网卡快照。
- **被控端画面编码与操控链路稳定性（`#9`）**：
  - 为 `HostScreenEncoder` 增加分档 VBR/GOP 编码参数降级回退、自适应帧率码率缩放与 `1920p` 流分辨率上限，新增节流延迟 IDR 恢复、`1ms`/`4ms` 宿主事件轮询及 `continueStroke()` 实时拖拽流控。
- **被控端背景预览图采集与缓存（`#11`）**：
  - 强化 `HostWallpaperCapture` 两级兜底机制（安全尝试读取系统壁纸 + 磁盘缓存预热 + 零额外权限 `MediaProjection` 首帧截取，`<= 640×400` 且自适应压缩至 `<= 96 KB` JPEG）以支持控制端展示 `DisplayControlMsg::Wallpaper`。
- **版本升级**：客户端版本升级为 `0.2.8`（`versionCode = 10`）。

### 修复
- **远程控制安卓端键盘输入与退格删除体验全面修复（`#10`）**：
  - 将 `RabbitAccessibilityService` 迁移至独立 `HandlerThread` 消除同进程主线程 IPC 死锁，完善 Jetpack Compose / WebView / 多窗口焦点查找，过滤 macOS 切换残留的 `MOD_GUI` 位，解决 Compose 异步 `ACTION_SET_TEXT` 后选区回滚竞态，新增事件驱动即时光标归位，并将首页设备码框改为 `DeviceCodeInputFormatter` 直接格式化。

---

## [v0.2.7] - 2026-11-29

本次更新将内置预编译内核升级至 `rabbitcontrol-core v0.2.15`，对齐自动推荐码率档位与 `14 Mbps` 默认起步值，为 Android 被控端画面编码器引入闭环码率控制，并将客户端版本升级为 `0.2.7`。

### 改进与新增
- **内置核心升级至 `v0.2.15`（`27e3c4c`，`CORE_ABI_VERSION = 2`）**：
  - 预编译 `librabbitcontrol_android-arm64-v8a.so` 同步至 `v0.2.15`（涵盖 `v0.2.14` 与 `v0.2.15`），带来 `RealtimeCc` 实时拥塞控制、`AckFrequencyConfig` + DPLPMTUD（`mtu = 1280` 起步探测）、FEC 抗丢包修复、`750M px/s` HEVC 高分高刷预算以及 UDP P2P 带宽上限 / IDR 去重与乱序驱逐修复。
- **自动码率档位与 `14 Mbps` 默认起步对齐**：
  - 将 `recommendedAutoBitrateBps` 推荐档位同步为 `10M / 14M / 16M / 24M / 36M`，并统一使用 `DEFAULT_AUTO_START_BITRATE_BPS`（`14 Mbps`）作为 `SessionManager`、`HostManager` 与 `HostScreenEncoder` 默认起步码率。
- **Android 被控端闭环控码**：
  - 为 `HostScreenEncoder` 新增 `HostBitrateController`，实现 `> 1.35× ceiling` 峰值回压收敛以及静止/低变动窗口自动降码率，并在大帧运动或 IDR 请求时立即恢复上限。
- **版本升级**：客户端版本升级为 `0.2.7`（`versionCode = 9`）。

---

## [v0.2.6] - 2026-11-29

本次更新内置升级至 `rabbitcontrol-core v0.2.12`，完成原生 Rust/NDK/JNI 层独立拆仓至 `TokenBoom/rabbitcontrol-android-media` 并切换为已验签预编译 `.so` 拉取，对齐 HiDPI 逻辑显示、原分辨率高刷切换、自动码率与像素级平滑滚动，并修复冷启动下画质面板切换 HEVC 无响应的问题。

### 改进与重构
- **原生层拆仓与预编译内核拉取链路（`TokenBoom/rabbitcontrol-android-media`）**：
  - 将原 `native/` 下的 Rust/NDK/JNI 桥接层迁移至独立仓库 `TokenBoom/rabbitcontrol-android-media`，移除本仓 `native/` 目录、`release-core.yml` 及 `build-core-manifest.sh`。
  - 新增 `scripts/fetch-core-android.sh`，从 `TokenBoom/rabbitcontrol-core` Release 拉取预编译 `librabbitcontrol_android-arm64-v8a.so`，依次执行 ECDSA P-256 签名校验、`abiVersion == 2` 校验、SHA-256 与 16 KB ELF 页对齐校验，并保留 `RC_LOCAL_ANDROID_SO` 本地联调覆盖入口。
  - 精简 `.github/workflows/ci.yml` 与 `.github/workflows/release.yml`，构建测试与发版不再依赖 Rust、`cargo-ndk` 及 Android NDK。
- **内置核心 v0.2.12 与显示 / 输入体验对齐**：
  - 内置 `rabbitcontrol-core` 基线升级至 `v0.2.12`（`342455c`，`CORE_ABI_VERSION = 2`），支持 HiDPI 逻辑分辨率上报、`(0, 0, fps)` 保持原分辨率切换帧率、`Auto` 自动码率协商及 `MouseWheelPixel` 像素级平滑双指滚动。
- **版本升级**：客户端版本升级为 `0.2.6`（`versionCode = 8`）。

### 修复
- **冷启动切换 HEVC 硬解无响应**：在 Android 运行时初始化阶段预热硬件解码能力缓存（`hardware-caps-cache.json` 与 `PROCESS_HW_CAPS_STORE`），使首次会话即可正确识别客户端 HEVC/AV1 硬解能力；对齐画质面板编解码可用条件并在受限时提供多语言 Toast 提示。

---

## [v0.2.5] - 2026-11-28

本次更新将 Android 应用包名正式迁移至 `com.rabbitcontrol.android`，内置升级至 `rabbitcontrol-core v0.2.7` 并补齐 P2P 信令全生命周期同步，同时将客户端版本升级为 `0.2.5`。

### 破坏性变更
- **包名与 `applicationId` 迁移（`com.rabbitcontrol.android`）**：将 Android `applicationId`、`namespace`、全部 Kotlin 源码/测试包名、混淆保留规则与 33 个 Rust JNI 导出符号统一从 `io.rabbitcontrol.android` 迁移为 `com.rabbitcontrol.android`。
  - 由于应用包名变更，安装 `v0.2.5` 将作为全新应用安装（不支持覆盖旧版 `io.rabbitcontrol.android`），需重新登录服务端并可按需手动卸载旧包。
  - 后续发布的动态内核热更新仅适配 `com.rabbitcontrol.android`，不再向下兼容旧版 `io.rabbitcontrol.android`。

### 改进与修复
- **内置核心 v0.2.7 与 P2P 信令生命周期同步**：
  - 内置 `rabbitcontrol-core` 升级至 `v0.2.7`（补齐 `UiSessionConfig` 信令句柄与目标设备 ID 绑定，支持 P2P 跨站局域网兜底、对称打洞锁及实时 `P2pReprobe`）。
  - 补全 `HostHandle::set_signal_client` 在信令启动、复用、网络切换重连、启停被控端及退出/断开全生命周期内的同步与锁序安全，并确认启用多网卡/IPv6 动态局域网发现（`dynamic_lan_discovery == true`）。
- **版本升级**：客户端版本升级为 `0.2.5`（`versionCode = 7`）。

---

## [v0.2.4] - 2026-11-27

本次更新正式带来面向 Android 平板、折叠屏与分屏多窗口的全量自适应分层布局（手机端体验保持不变），优化平板端弹窗、气泡菜单与远程桌面会话交互，并修复端口映射新增规则弹窗闪退问题。

### 新增
- **平板端自适应大屏布局**：
  - 新增窗口宽度分级（`Compact < 600dp` / `Medium 600–839dp` / `Expanded >= 840dp`），并为 `MainActivity` 开启 `resizeableActivity="true"` 以完整支持分屏与自由窗口。
  - 在 `>= 600dp` 宽度下将底部导航栏切换为左侧 `80dp` `NavigationRail`；在宽屏（`Expanded`）下为「我的设备」与「我的/设置」提供常驻左右双栏，为「远程协助」提供左右平衡双栏。
  - 工具页全面大屏化：**文件传输**支持左目录（60%）+ 右队列（40%）同屏并行；**远程终端**支持可收起左侧 `280dp` 会话栏 + 全高 PTY；**端口映射**支持居中双列规则网格。
- **平板弹窗规范与远控会话优化**：
  - 新增 `RabbitAdaptiveSheet` 自适应容器（平板端转为居中圆角细边框弹窗，手机端保留底部抽屉）用于服务器表单与设备详情排序/电源弹窗；平板顶部服务器切换改为就近锚定的下拉气泡菜单。
  - `SessionActivity` 在平板上放开强制方向锁定以跟随系统旋转与分屏；平板竖屏默认全屏直显远端画面，控制面板统一由右侧滑出（`360–420dp`），并放大平板端虚拟键盘与快捷键栏尺寸。

### 修复与文档
- **端口映射闪退与大屏排版修复**：修复点击「新增端口映射规则」因 `RabbitDialog` 内部重复嵌套 `verticalScroll` 导致的崩溃；修复多处 `fillMaxWidth().widthIn(...)` 修饰符顺序反转导致铺满全宽的问题；统一收窄并居中平板空状态卡片，消除双空面板。
- **文档与版本升级**：更新中英文 README 并补充脱敏后的平板端界面截图；将 APK 版本升级至 `0.2.4`（`versionCode = 6`）。

---

## [v0.2.3] - 2026-11-27

本次更新将内置核心基准升级至 `rabbitcontrol-core v0.2.3`，全面对齐客户端安全锁、被控验证策略、设备管理与会中操控能力，支持从统一 `release-manifest.json` 拉取内核热更新，精简重组「我的」二级设置结构，并修复 UPnP 探测状态同步问题。

### 新增
- **客户端应用锁与安全设置**：新增 4–6 位 PIN 码应用锁与系统生物识别（指纹 / 面容）快捷解锁，支持后台自动锁定时间配置（`立即` / `1 分钟` / `5 分钟` / `永不`）与「立即锁定应用」；新增「安全设置」页面，支持默认开启 mTLS 加密、断开时默认锁屏勾选、以及本机 mTLS 设备证书状态查看与续签。
- **设备管理、纯工具会话与被控策略**：
  - 设备列表新增「可控设备」与「未开启被控的设备」分组展示，支持修改设备备注名。
  - 支持不拉取桌面视频流的纯工具会话（文件传输 / 远程终端 / 端口映射），新增手机被控端验证策略（`临时验证码` / `固定密码` / `仅手动审批`）、远端锁屏状态下的终端系统密码校验（支持 Android Keystore 加密按设备记住），以及端口映射规则按设备持久化与重连自动恢复。
- **会中操控与被控端远程升级**：控制面板新增自定义防窥壁纸选择、鼠标光标模式（`智能` / `远端` / `本地`）、码率 `自动` 档、退出远控时锁定远端屏幕选项，以及授权检查与升级远端被控主机版本。

### 改进与修复
- **统一内核热更新源**：内核更新切换至优先拉取 `TokenBoom/rabbitcontrol-core` 统一 `release-manifest.json`，校验证书签名（ECDSA P-256）与 SHA-256 哈希，保留旧版 `core-v*` Releases 作为降级兜底。
- **「我的」二级菜单精简重构**：将「我的」页面由 13 项精简为 8 项（3 张语义分组卡片），合并连接模式、UPnP 与出站代理为「网络与连接」，合并外观主题与语言为「通用设置」，合并应用与内核更新为「版本与更新」，并将「画面与手势校验」收纳至「远控默认设置 → 诊断与自检」。
- **UPnP 状态同步修复与版本升级**：修复 UPnP 探测完成后「我的」页面状态仍停留在“探测中…”的问题；将客户端版本与内置核心基准更新为 `0.2.3`（`versionCode = 5`）。

---

## [v0.2.2] - 2026-11-27

本次更新正式内置升级至 `rabbitcontrol-core v0.2.2` 与 `rabbitcontrol-spec v1.0.0`，全面补全移动端远控在连接策略、多屏管理、画质编解码、防窥隐私、安全验证与远端文件管理上的能力，并完善多语言、全键盘与 Android 被控端稳定性。

### 新增
- **多语言国际化与全功能虚拟键盘**：支持「跟随系统 / 简体中文 / 繁體中文 / English」实时切换；远控界面新增全功能虚拟键盘与桌面级组合键支持。
- **连接模式、出站代理、UPnP 与远程开机**：
  - 支持在控制面板「画质」页与「我的 → 连接模式」中切换连接模式（`自动` / `仅 P2P` / `TCP 中继`），持久化保存并在会中切换后立即按新模式重连。
  - 新增 SOCKS5 / HTTP 出站代理配置、UPnP / NAT-PMP 自动端口映射状态探测以及远程开机（Wake-on-LAN）。
  - 新增 Android 默认网络路由切换监听，在 Wi-Fi 与移动网络切换时自动刷新局域网发现、重连信令并快速探测活动会话链路。
- **画质、编解码与多显示器管理**：
  - 实时 HUD 与控制面板新增当前视频编码格式（H.264 / HEVC / AV1）与硬解/软解状态展示，支持会中切换编码格式及硬解/软解热切换。
  - 新增高刷满帧编码/分辨率建议（`DisplayConfig.advisory`）及一键切换入口。
  - 支持查看与切换远端多显示器，并支持在控制面板中创建（含常用预设、匹配本机比例、HiDPI 2x）与销毁虚拟显示器。
- **防窥隐私、系统静音与端到端加密**：
  - 操控页新增防窥隐私幕布（关闭 / 防窥 / 黑屏）与对方系统静音控制（结束会话自动恢复）。
  - 控制面板顶部新增 mTLS 加密状态徽章，点击可查看并一键复制对端设备证书 SHA-256 指纹。
- **远端文件管理增强**：文件传输页支持对远端文件或目录进行重命名与确认删除，并实时遵循被控端下发的工具权限更新。

### 改进与修复
- **内核与错误规范同步**：内置升级至 `rabbitcontrol-core v0.2.2` 并集成 `rabbitcontrol-spec v1.0.0` 统一错误码与 UI 报错提示。
- **Android 被控端修复**：
  - 修复开启 Android 被控端时未向信令服务端上报 `allow_remote_control` 允许远控状态的问题。
  - 修复升级内核后 Android 被控端因误报 HEVC 编码能力导致远控画面黑屏的问题，明确仅声明 H.264 编码能力并补发早期启动采集指令。

---

## [v0.2.1] - 2026-11-26

本次更新重点将 `rabbitcontrol-core` 内核与 App 壳解耦，支持在应用内安全地手动检查、校验并热更新预编译内核，无需每次升级都重新安装完整 APK；同时完善了设备身份稳定性与上游核心协议对齐。

### 新增
- **支持内核独立热更新**：现在可以将内核更新与 App 版本分离。App 仍内置基线内核保障离线首次启动，当 GitHub Releases 发布新的 `core-v*` 内核版本时，可在「我的 → 内核更新」或「关于我们 → 内核版本」中主动查看更新日志并手动下载，下载完成后支持选择「立即重启生效」或「下次启动生效」，也随时支持「恢复内置内核」。
- **离线签名与系统安全合规**：所有在线内核包均通过 ECDSA P-256 离线签名及 SHA-256 完整性校验，仅存放于应用私有目录并在加载前强制设为只读权限；原生动态库现已支持 16 KB ELF 页对齐，完整适配 Android 14–16 系统规范。
- **启动崩溃自动回滚**：加载动态内核前会同步记录启动状态；如果新内核在初始化过程中出现不兼容或连续启动异常，下次启动将自动拉黑该版本并回滚至上一个可用版本或 APK 内置基线内核。
- **支持可选下载镜像加速**：在内核更新弹窗中新增可选的镜像前缀配置，方便在受限网络环境下加速拉取 GitHub Releases 产物。
- **支持移除设备**：在设备详情页新增移除设备能力。

### 改进与修复
- **设备标识稳定性**：迁移至基于稳定设备标识的密钥生成策略，在切换为新设备 ID 后自动清理旧版重复设备记录。
- **同步上游内核协议**：对齐 `rabbitcontrol-core`（v0.1.23）最新的注册/登录参数（含应用版本与架构信息）以及信令客户端控制选项，并将 APK 版本升级至 `0.2.1`（`versionCode = 3`）。

---

## [v0.2.0] - 2026-11-25

RabbitControl Android 客户端正式迎来 Jetpack Compose 全新重构，补全桌面控制、远程工具箱、手机被控端模式与应用内更新体验。

### 新增
- **Jetpack Compose + Material 3 全新界面**：采用 Compose 全面重写设备列表、设备详情、远程协助、个人中心、深浅色主题与原生启动页（Splash Screen）。
- **低延迟远程桌面控制**：
  - 支持竖屏与横屏自适应布局、左右快捷侧边栏、底部快捷键盘栏、按键映射浮层与精密触控板/直触模式。
  - 实时悬浮 HUD 状态胶囊，直观展示帧率、分辨率、延迟与 P2P/中继路由状态。
- **远程工具箱与 Android 被控端模式**：
  - 内置文件传输、ANSI 远程终端与端口映射页面。
  - 新增 Android 被控端支持（基于 `MediaProjection` 的屏幕采集编码与无障碍服务远程输入注入）。
  - 新增应用内版本更新检查与 APK 安装支持。

### 改进
- **内核与工程体系升级**：对齐 `rabbitcontrol-core` 最新会话与信令接口（含令牌自动刷新与媒体桥接优化），启用 Release R8 混淆与资源压缩，并接入 GitHub Actions CI 自动测试与签名发布流水线。
