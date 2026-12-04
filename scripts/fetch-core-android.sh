#!/usr/bin/env bash
# 从 GitHub Release 拉取预编译 Android 原生内核（librabbitcontrol_android-arm64-v8a.so），
# 校验 ECDSA P-256 清单签名、abiVersion、SHA-256 与 16 KB ELF 页对齐后落盘至 vendor/jniLibs/（不再本地编译 Rust 源码）。
#
# 用法:
#   ./scripts/fetch-core-android.sh [--force]
#
# 参数:
#   --force         忽略本地已缓存的同 SHA-256 版本，强制重新下载并校验
#   -h, --help      显示帮助信息
#
# 环境变量:
#   RC_CORE_REPO             指定 GitHub 仓库（单独指定 RC_CORE_TAG 时使用 TokenBoom/rabbitcontrol-core）
#   RC_CORE_TAG              指定 Release 标签（可用 latest；单独指定 RC_CORE_REPO 时使用 v0.2.44）
#   GH_TOKEN / GITHUB_TOKEN  可选令牌（公开仓库无需配置，CI 中传入可避免限流）
#   RC_EXPECTED_ABI_VERSION  期望匹配的 CORE_ABI_VERSION（默认 2）
#   RC_LOCAL_ANDROID_SO      本地预编译 .so 路径（设置后跳过远端下载，方便 Rust 与 Kotlin 联合调试）
#   RC_LOCAL_CORE_VERSION    配合 RC_LOCAL_ANDROID_SO 使用的本地 coreVersion（默认随预编译版本）
#   RC_LOCAL_CORE_GIT_SHA    配合 RC_LOCAL_ANDROID_SO 使用的本地 coreGitSha（默认 local）
set -euo pipefail

FORCE=0
for arg in "$@"; do
    case "$arg" in
        --force) FORCE=1 ;;
        -h|--help)
            sed -n '2,19p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "error: 未知参数: $arg" >&2
            exit 1
            ;;
    esac
done

ANDROID_REPO="$(cd "$(dirname "$0")/.." && pwd)"
VENDOR_DIR="$ANDROID_REPO/vendor"
JNILIBS_ABI_DIR="$VENDOR_DIR/jniLibs/arm64-v8a"
DEST_SO="$JNILIBS_ABI_DIR/librabbitcontrol_android.so"
DEST_MANIFEST="$VENDOR_DIR/core-manifest.json"
DEST_SIG="$VENDOR_DIR/core-manifest.json.sig"
STAMP_FILE="$VENDOR_DIR/.release-sha256"
PUBLIC_KEY_PEM="$ANDROID_REPO/app/core-signing-public.pem"

ABI="arm64-v8a"
EXPECTED_ABI_VERSION="${RC_EXPECTED_ABI_VERSION:-2}"
BUNDLED_CORE_TAG="v0.2.44"
if [[ -n "${RC_CORE_REPO:-}" || -n "${RC_CORE_TAG:-}" ]]; then
    CORE_REPO="${RC_CORE_REPO:-TokenBoom/rabbitcontrol-core}"
    CORE_TAG="${RC_CORE_TAG:-$BUNDLED_CORE_TAG}"
else
    CORE_REPO="TokenBoom/rabbitcontrol-android-media"
    CORE_TAG="android-v0.2.44-session-takeover.1"
fi
LOCAL_SO_OVERRIDE="${RC_LOCAL_ANDROID_SO:-}"

verify_so_elf_alignment() {
    local so_path="$1"
    python3 - "$so_path" <<'PY'
import pathlib
import struct
import sys

p = pathlib.Path(sys.argv[1])
data = p.read_bytes()
if len(data) < 64:
    raise SystemExit(f"error: ELF 文件过小: {p} ({len(data)} bytes)")
if data[:4] != b"\x7fELF":
    raise SystemExit(f"error: 非法 ELF 魔数: {p}")
ei_class, ei_data = data[4], data[5]
if ei_class != 2 or ei_data != 1:
    raise SystemExit(f"error: 仅支持 ELF64 little-endian (class={ei_class}, data={ei_data}): {p}")
(e_machine,) = struct.unpack_from("<H", data, 18)
if e_machine != 183:
    raise SystemExit(f"error: 架构不是 AArch64 (e_machine={e_machine}): {p}")
e_phoff, = struct.unpack_from("<Q", data, 32)
e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
if e_phnum == 0 or e_phentsize < 56:
    raise SystemExit(f"error: 非法 ELF Program Header (phnum={e_phnum}, entsize={e_phentsize})")

load_count = 0
for i in range(e_phnum):
    off = e_phoff + i * e_phentsize
    if off + 56 > len(data):
        raise SystemExit("error: ELF Program Header 超出文件边界")
    p_type, = struct.unpack_from("<I", data, off)
    if p_type == 1:  # PT_LOAD
        load_count += 1
        p_align, = struct.unpack_from("<Q", data, off + 48)
        if p_align not in (0x4000, 0x10000):
            raise SystemExit(
                f"error: PT_LOAD[{i}] 未满足 16 KB 页对齐要求 (p_align=0x{p_align:x}, 期望 0x4000 或 0x10000)"
            )
if load_count == 0:
    raise SystemExit("error: ELF 中未找到 PT_LOAD 段")
PY
}

if [[ -n "$LOCAL_SO_OVERRIDE" ]]; then
    if [[ ! -f "$LOCAL_SO_OVERRIDE" ]]; then
        echo "error: RC_LOCAL_ANDROID_SO 指定的文件不存在: $LOCAL_SO_OVERRIDE" >&2
        exit 1
    fi
    verify_so_elf_alignment "$LOCAL_SO_OVERRIDE"

    mkdir -p "$JNILIBS_ABI_DIR"
    TMP_SO="$(mktemp "$JNILIBS_ABI_DIR/.librabbitcontrol_android.so.XXXXXX")"
    cp "$LOCAL_SO_OVERRIDE" "$TMP_SO"
    chmod 644 "$TMP_SO"
    mv -f "$TMP_SO" "$DEST_SO"
    rm -f "$DEST_SIG"

    LOCAL_CORE_VERSION="${RC_LOCAL_CORE_VERSION:-${RC_CORE_VERSION:-${BUNDLED_CORE_TAG#v}-local}}"
    LOCAL_CORE_GIT_SHA="${RC_LOCAL_CORE_GIT_SHA:-${RC_CORE_GIT_SHA:-local}}"
    LOCAL_SHA="$(python3 - "$DEST_SO" "$DEST_MANIFEST" "$LOCAL_CORE_VERSION" "$LOCAL_CORE_GIT_SHA" "$EXPECTED_ABI_VERSION" "$ABI" <<'PY'
import datetime
import hashlib
import json
import pathlib
import sys

so_path = pathlib.Path(sys.argv[1])
manifest_path = pathlib.Path(sys.argv[2])
core_version = sys.argv[3].lstrip("vV")
core_git_sha = sys.argv[4]
abi_version = int(sys.argv[5])
abi = sys.argv[6]

data = so_path.read_bytes()
sha256_hex = hashlib.sha256(data).hexdigest()
size_bytes = len(data)
published_at = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

manifest = {
    "schemaVersion": 1,
    "coreVersion": core_version,
    "tagName": f"local-{core_version}",
    "coreGitSha": core_git_sha,
    "abiVersion": abi_version,
    "minAppVersion": "0.2.5",
    "publishedAt": published_at,
    "releaseNotes": "Local override via RC_LOCAL_ANDROID_SO",
    "abis": {
        abi: {
            "fileName": "librabbitcontrol_android.so",
            "sha256": sha256_hex,
            "sizeBytes": size_bytes,
        }
    },
}
manifest_path.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(sha256_hex)
PY
)"
    printf 'local:%s\n' "$LOCAL_SHA" > "$STAMP_FILE"
    echo "✓ 已从 RC_LOCAL_ANDROID_SO 覆盖就绪 (${LOCAL_CORE_VERSION}, sha256=${LOCAL_SHA:0:12}…)"
    exit 0
fi

if [[ ! -f "$PUBLIC_KEY_PEM" ]]; then
    echo "error: 缺少验签公钥文件: $PUBLIC_KEY_PEM" >&2
    exit 1
fi

if [[ "$CORE_TAG" == "latest" ]]; then
    BASE_URL="https://github.com/${CORE_REPO}/releases/latest/download"
else
    BASE_URL="https://github.com/${CORE_REPO}/releases/download/${CORE_TAG}"
fi

AUTH_ARGS=()
TOKEN="${GH_TOKEN:-${GITHUB_TOKEN:-}}"
if [[ -n "$TOKEN" ]]; then
    AUTH_ARGS=(-H "Authorization: Bearer ${TOKEN}")
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

MANIFEST_TMP="$TMP_DIR/core-manifest.json"
SIG_B64_TMP="$TMP_DIR/core-manifest.json.sig"
SIG_BIN_TMP="$TMP_DIR/core-manifest.sig.bin"

curl -fsSL --retry 3 ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} -o "$MANIFEST_TMP" "${BASE_URL}/core-manifest.json"
curl -fsSL --retry 3 ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} -o "$SIG_B64_TMP" "${BASE_URL}/core-manifest.json.sig"

python3 - "$SIG_B64_TMP" "$SIG_BIN_TMP" <<'PY'
import base64
import pathlib
import sys

sig_b64 = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8").strip()
if not sig_b64:
    raise SystemExit("error: core-manifest.json.sig 为空")
try:
    sig_bytes = base64.b64decode(sig_b64, validate=True)
except Exception as exc:
    raise SystemExit(f"error: core-manifest.json.sig Base64 解码失败: {exc}")
pathlib.Path(sys.argv[2]).write_bytes(sig_bytes)
PY

if ! openssl dgst -sha256 -verify "$PUBLIC_KEY_PEM" -signature "$SIG_BIN_TMP" "$MANIFEST_TMP" >/dev/null 2>&1; then
    echo "error: core-manifest.json ECDSA P-256 签名校验失败 (${BASE_URL})" >&2
    exit 1
fi

PARSED_INFO="$(python3 - "$MANIFEST_TMP" "$ABI" "$EXPECTED_ABI_VERSION" <<'PY'
import json
import pathlib
import re
import sys

manifest = json.loads(pathlib.Path(sys.argv[1]).read_text(encoding="utf-8"))
abi = sys.argv[2]
expected_abi_ver = int(sys.argv[3])

abi_ver = manifest.get("abiVersion")
if not isinstance(abi_ver, int) or abi_ver != expected_abi_ver:
    raise SystemExit(
        f"error: core-manifest.json abiVersion={abi_ver} 与期望值 {expected_abi_ver} 不一致"
    )

core_version = str(manifest.get("coreVersion") or "").strip()
core_git_sha = str(manifest.get("coreGitSha") or "").strip() or "unknown"
abis = manifest.get("abis") or {}
artifact = abis.get(abi)
if not isinstance(artifact, dict):
    raise SystemExit(f"error: core-manifest.json 缺少 ABI '{abi}' 产物信息")

file_name = str(artifact.get("fileName") or "").strip()
sha256_hex = str(artifact.get("sha256") or "").strip().lower()
size_bytes = artifact.get("sizeBytes")

if not file_name or "/" in file_name or "\\" in file_name:
    raise SystemExit(f"error: 非法产物文件名: {file_name!r}")
if not re.fullmatch(r"[0-9a-f]{64}", sha256_hex):
    raise SystemExit(f"error: 非法 sha256 字段: {sha256_hex!r}")
if not isinstance(size_bytes, int) or size_bytes <= 0:
    raise SystemExit(f"error: 非法 sizeBytes 字段: {size_bytes!r}")

print(f"{core_version}\t{core_git_sha}\t{file_name}\t{sha256_hex}\t{size_bytes}")
PY
)"

IFS=$'\t' read -r CORE_VERSION CORE_GIT_SHA SO_ASSET_NAME EXPECTED_SHA EXPECTED_SIZE <<< "$PARSED_INFO"

if [[ "$FORCE" -eq 0 && -f "$DEST_SO" && -f "$DEST_MANIFEST" && -f "$STAMP_FILE" ]]; then
    LOCAL_STAMP="$(tr -d '[:space:]' < "$STAMP_FILE" | tr '[:upper:]' '[:lower:]')"
    if [[ "$LOCAL_STAMP" == "$EXPECTED_SHA" ]]; then
        ACTUAL_LOCAL_SHA="$(python3 - "$DEST_SO" <<'PY'
import hashlib, pathlib, sys
print(hashlib.sha256(pathlib.Path(sys.argv[1]).read_bytes()).hexdigest())
PY
)"
        if [[ "$ACTUAL_LOCAL_SHA" == "$EXPECTED_SHA" ]]; then
            cp "$MANIFEST_TMP" "$DEST_MANIFEST"
            cp "$SIG_B64_TMP" "$DEST_SIG"
            echo "✓ Android 原生内核已是最新已验签版本 (v${CORE_VERSION}, sha=${CORE_GIT_SHA}, sha256=${EXPECTED_SHA:0:12}…)"
            exit 0
        fi
    fi
fi

SO_TMP="$TMP_DIR/$SO_ASSET_NAME"
echo "↓ 正在从 ${CORE_REPO} (${CORE_TAG} -> v${CORE_VERSION}) 下载 ${SO_ASSET_NAME}…"
curl -fsSL --retry 3 ${AUTH_ARGS[@]+"${AUTH_ARGS[@]}"} -o "$SO_TMP" "${BASE_URL}/${SO_ASSET_NAME}"

python3 - "$SO_TMP" "$EXPECTED_SHA" "$EXPECTED_SIZE" <<'PY'
import hashlib
import pathlib
import sys

p = pathlib.Path(sys.argv[1])
expected_sha = sys.argv[2]
expected_size = int(sys.argv[3])
data = p.read_bytes()

if len(data) != expected_size:
    raise SystemExit(f"error: .so 文件大小不匹配 (实际 {len(data)}, 期望 {expected_size})")
actual_sha = hashlib.sha256(data).hexdigest()
if actual_sha != expected_sha:
    raise SystemExit(f"error: .so SHA-256 校验失败 (实际 {actual_sha}, 期望 {expected_sha})")
PY

verify_so_elf_alignment "$SO_TMP"

mkdir -p "$JNILIBS_ABI_DIR"
STAGED_SO="$(mktemp "$JNILIBS_ABI_DIR/.librabbitcontrol_android.so.XXXXXX")"
cp "$SO_TMP" "$STAGED_SO"
chmod 644 "$STAGED_SO"
mv -f "$STAGED_SO" "$DEST_SO"

cp "$MANIFEST_TMP" "$DEST_MANIFEST"
cp "$SIG_B64_TMP" "$DEST_SIG"
printf '%s\n' "$EXPECTED_SHA" > "$STAMP_FILE"

echo "✓ 已就绪 vendor/jniLibs/${ABI}/librabbitcontrol_android.so (v${CORE_VERSION}, sha=${CORE_GIT_SHA}, abi=${EXPECTED_ABI_VERSION}, sha256=${EXPECTED_SHA:0:12}…)"
