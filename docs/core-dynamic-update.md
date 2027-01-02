# `rabbitcontrol-core` 动态更新方案与发版指南

本文档说明 Android 端独立更新 `rabbitcontrol-core`（预编译 `librabbitcontrol_android.so`）的架构、密钥管理、发版流水线和端侧验收方法。

---

## 1. 整体架构

- **原生层跨仓拆分**：原 Rust / NDK / JNI 桥接层现独立维护于 [`TokenBoom/rabbitcontrol-android-media`](https://github.com/TokenBoom/rabbitcontrol-android-media)。当 `TokenBoom/rabbitcontrol-core` 发版时，会自动派发至 `rabbitcontrol-android-media` 编译 16 KB 页对齐的 `librabbitcontrol_android-arm64-v8a.so`、生成 `core-manifest.json` 并用组织私钥签名后回传至 `TokenBoom/rabbitcontrol-core` Release。
- **APK 基线内核**：构建本仓 APK 前先通过 [`scripts/fetch-core-android.sh`](../scripts/fetch-core-android.sh) 从固定的 GitHub Release 下载预编译 `.so`（校验 ECDSA P-256 签名、`abiVersion`、SHA-256 与 16 KB 页对齐后写入 `vendor/jniLibs/arm64-v8a/`），并将其内置到 APK 中用于离线首次启动和异常回滚兜底。如果安装了更新的 APK 且其内置内核版本 ≥ 本地动态内核版本，App 会自动切换回 APK 内置内核。
- **动态内核包**：随 `TokenBoom/rabbitcontrol-core` 统一 Release（及历史 `core-v*` 兜底）发布，包含：
  - `release-manifest.json`（统一多平台清单，索引 `platforms.android.artifacts`）
  - `librabbitcontrol_android-arm64-v8a.so`（强制 16 KB ELF 页对齐）
  - `core-manifest.json`（含 `coreVersion`、`coreGitSha`、`abiVersion`、`minAppVersion`、`sha256`、`sizeBytes`）
  - `core-manifest.json.sig`（ECDSA P-256 `SHA256withECDSA` 离线签名）
- **安全与合规（`targetSdk = 36`）**：
  - 所有动态内核保存在应用私有内部目录 `filesDir/core_runtime/<version>/librabbitcontrol_android.so`。
  - 加载前强制通过 ECDSA P-256 验签 + SHA-256/文件大小校验，并在 `System.load()` 前剥离写权限（`chmod 555`）。
  - 加载前同步 `fsync` 写入启动标记；若连续启动失败（含原生闪退），下次冷启动自动拉黑该版本并回滚到上一可用版本或 APK 内置内核。

---

## 2. 一次性生成 ECDSA P-256 签名密钥

在仓库根目录执行（正常轮换仅当需要更换签名密钥对时执行；`build-core-manifest.sh` 已随原生层迁至 `TokenBoom/rabbitcontrol-android-media`）：

```bash
chmod +x scripts/gen-core-signing-key.sh
./scripts/gen-core-signing-key.sh
```

脚本会生成：
1. `core-signing-private.pem`（已被 `.gitignore` 忽略，**切勿提交到仓库**）：完整内容配置到 GitHub 组织（`TokenBoom`）的 Settings → Secrets and variables → Actions → Organization secrets → **`CORE_SIGNING_PRIVATE_KEY_PEM`**（授权给 `rabbitcontrol-android` 等相关仓库；GitHub Actions 同样通过 `${{ secrets.CORE_SIGNING_PRIVATE_KEY_PEM }}` 读取，无需再配置同名仓库级 Secret 覆盖）。
2. `app/core-signing-public.pem`：**提交到仓库**，Gradle 会在构建时自动读取并注入 `BuildConfig.CORE_SIGNING_PUBLIC_KEY_B64`。

> 也可通过 GitHub Secret `CORE_SIGNING_PUBLIC_KEY_B64` 或 `-PcoreSigningPublicKey=...` 覆盖公钥。如果公钥为空，App 会拒绝安装任何在线内核（fail-closed）。

---

## 3. 如何发布与拉取新版内核

- **统一发版主链路（`TokenBoom/rabbitcontrol-core` → `TokenBoom/rabbitcontrol-android-media`）**：
  1. 在 [`TokenBoom/rabbitcontrol-core`](https://github.com/TokenBoom/rabbitcontrol-core) 打 `v*` Tag 或触发发布工作流；
  2. `core` 流水线派发至 [`TokenBoom/rabbitcontrol-android-media`](https://github.com/TokenBoom/rabbitcontrol-android-media) 编译 `arm64-v8a` `.so`、生成 `core-manifest.json` 并使用组织级 `CORE_SIGNING_PRIVATE_KEY_PEM` 签名，回传产物至 `rabbitcontrol-core` Release；
  3. Android 端（[CoreUpdateManager.kt](../app/src/main/java/com/rabbitcontrol/android/core/update/CoreUpdateManager.kt)）优先从 `https://github.com/TokenBoom/rabbitcontrol-core/releases/latest/download/release-manifest.json` 获取更新；
  4. 构建 Android APK 时执行 `./scripts/fetch-core-android.sh`。默认拉取 `TokenBoom/rabbitcontrol-core` 的签名产物 `v0.2.105`（ABI v2，对应 `spec v1.0.4`）。该版本新增规范错误码 `pki.peer_cert_expired`（线协议别名 `peer_cert_expired`），在 mTLS / 中继 E2EE 握手中精确区分对端设备证书过期、本机证书过期、服务端证书过期与 CRL 过期，并在中继 E2EE 握手失败时冲刷 TLS 1.3 fatal alert，避免远端被控端证书过期时误报「本机证书已过期」；同时包含 `v0.2.104` 的 ≥90 FPS 静屏冷唤醒 80ms 有界缓冲、建连首建双启消除与跨平台纯待机零轮询降耗。

     历史版本说明（`v0.2.102` 修复大关键帧在发送队列中被自身分片淘汰的问题，减少低帧率静屏时因新分片仍在传输而误触发的看门狗重传，`[1S CLIENT]` 日志中的 `wd_src` 分别统计 `2s`、`inp`、`idr` 和 `unh` 四类触发来源；`v0.2.94` 新增保存被控端系统登录密码后在连接时自动解锁的状态机，以及取消解锁、在线预校验密码的控制消息，保留 ABI v2 兼容；含 `v0.2.93` 按需剪贴板拉取与原始码流旁路；含 `v0.2.92` 剪贴板获焦即时同步；含 `v0.2.91` 无显示器被控端虚拟屏恢复与低帧率静屏 IDR 风暴修复；含 `v0.2.90` 消除连续远控 70 分钟的定时闪断；含 `v0.2.89` `HostScreenState` 无显示输出提示字段；含 `v0.2.88` 空闲与多窗口性能优化；含 `v0.2.87` 远程终端改用跨平台 PTY 抽象，配合 Windows `v0.2.34+` 的 ConPTY 被控端；含 `v0.2.86` 单应用窗口虚拟屏能力会话内刷新；含 `v0.2.84`–`v0.2.85` 被控端在断连、离流和切入只读观看时释放仍按下的键鼠；含 `v0.2.83` 静止画面文字锐化在目标码率 ≥ 30 Mbps 时默认关闭并在重连后重新同步，抑制静态画面 IDR 重试风暴；含 `v0.2.82` 自动选择严格按 `AV1 > HEVC > H.264` 选取双端硬编硬解格式，`codec_choice_v1` 选项预排序、不支持硬编或硬解的项禁用并沉底，无可用硬件组合时回退 H.264 软编软解；含 `v0.2.81` `codec_choice_v1` 能力协商、手动重试和首帧确认；含 `v0.2.79` 关键帧背压与快速重连、减少探测统计分配与多分片收包复制；android-media 同版新增控制端单应用窗口模式 JNI（`attachWindowSurface` / `sendWindowInput` / `startWindowFileDrop` 与 `window_ctrl` / `window_text` / `window_cancel_file_drop` / `desktop_unlock` 会话指令），会话 V1 与 JNI ABI v2 不变；含 `v0.2.78` 支持免重启切换调试日志、双栈展示地址与 HEVC 解码统计；含 `v0.2.75` 强制 HTTPS TLS 1.3（JNI 固定 `use_https = true`）、文件传输 `ConflictPolicy` 默认 `Fail` 返回 `file.already_exists`、P2P 严格鉴权与全套安全加固；含 `v0.2.74` 全部 JNI 入口双层 `catch_unwind` 防 panic：写操作抛结构化 `UiError`，轮询入口返回 `null`，纯查询入口降级 `"{}"`/`"[]"`；三域时钟与长连加固；含 `v0.2.73` 全路径强制 mTLS 1.3、移除明文与裸 IP 回退，缺证书 fail-closed 返回 `pki.cert_missing`；含 `v0.2.71` 被控端硬件管线错误分流：录屏权限拒绝与 `codec.encoder_init_failed` 编码器初始化失败区分上报，首连非 H.264 透明回落 H.264；含 `v0.2.63` 扩展 `HostScreenState` 登录窗/用户名/桌面解锁能力字段与 `DesktopUnlockResult` 事件；含 `v0.2.62` 多流传输稳定性修复与 `watch_only` 协议层输入/剪贴板写入阻断；含 `v0.2.59` 单应用无缝窗口模式多流协议与 `SessionUpdate::Window*` 事件族，Android 端暂未通告窗口模式能力，相关事件安全忽略），在 IPv6 双栈 P2P、RFC 8305 Happy Eyeballs、双栈 QUIC 监听与 ULA/mDNS IPv6 发现基础上，新增双随机对称 NAT 受限 Phase 1 直探、自适应 Relay-first、`RCSP v3` NAT 过滤探测与独立 `SessionUpdate::NetworkDiagnostics` 低频诊断推送。设备注册时沿用 Core 的 REST 和信令 `register` 上报。可通过 `RC_CORE_TAG` 指定其他 Core 发布版本，或用 `RC_LOCAL_ANDROID_SO=/path/to/librabbitcontrol_android.so` 本地联调。

---

## 4. 跨仓 JNI 签名与 ABI 版本升级流程

- `CORE_ABI_VERSION` 同时定义在 `TokenBoom/rabbitcontrol-android-media` 的 `src/lib.rs` 与本仓 [app/build.gradle.kts](../app/build.gradle.kts)（当前为 `2`）。
- **仅修复/优化 `rabbitcontrol-core` 或 `rabbitcontrol-android-media` 内部逻辑**：保持 `CORE_ABI_VERSION` 不变，旧版 App 可直接热更新下载生效。更新 APK 基线时，先核对新发布产物，再更新脚本中固定的版本。
- **修改了 [Core.kt](../app/src/main/java/com/rabbitcontrol/android/session/Core.kt) 的 JNI 签名或改变了 Kotlin 侧依赖的 JSON 结构**：
  1. 在 `TokenBoom/rabbitcontrol-android-media` 同步修改 JNI 接口并递增 `CORE_ABI_VERSION`（例如 `2 -> 3`），发版产出对应 `abiVersion = 3` 的预编译 `.so`；
  2. 在本仓同步更新 [Core.kt](../app/src/main/java/com/rabbitcontrol/android/session/Core.kt)、递增 [app/build.gradle.kts](../app/build.gradle.kts) 中的 `coreAbiVersion`（与 [scripts/fetch-core-android.sh](../scripts/fetch-core-android.sh) 默认或传参期望值一致），拉取新产物验证后发布新版 APK。
  3. 旧版 App 会继续忽略高于自身 `CORE_ABI_VERSION` 的内核并提示用户升级 App，避免不兼容崩溃。

---

## 5. 真机与本地验证清单

1. **16 KB 页对齐检查**：
   ```bash
   "$ANDROID_HOME/ndk/28.2.13676358/toolchains/llvm/prebuilt/"*"/bin/llvm-readelf" -l \
     vendor/jniLibs/arm64-v8a/librabbitcontrol_android.so | grep -E "LOAD|Align"
   ```
   确认所有 `LOAD` 段对齐均为 `0x4000`（或 `0x10000`）。
2. **功能自检**：
   - 在真机「我的 → 内核更新」或「关于我们 → 内核版本」检查更新并手动下载，确认弹窗提示「立即重启生效 / 下次启动生效」；
   - 重启后确认来源标签从 `内置` 变为 `已热更新`，且远控会话/投屏功能正常；
   - 点击「恢复内置内核」并重启，确认切回 `内置`；
   - 模拟崩溃回滚：将动态 `.so` 替换为无效字节或未对齐文件，连续重启两次应自动回滚至内置内核并展示回滚提示。
