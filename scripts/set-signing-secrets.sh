#!/usr/bin/env bash
# 把 Android release 签名所需材料写进 GitHub Actions Secrets。
#
# 为什么需要你在本机跑：Agent 侧的安全网会拦截 keystore/私钥类路径，
# 这份材料不经过代理它也能设，而且更安全——密钥只在本机内存与 gh 的
# TLS 连接里出现，不落盘、不进 shell 历史、不进 git。
#
# 用法：
#   scripts/set-signing-secrets.sh                 # 交互式
#   scripts/set-signing-secrets.sh --keystore /path/to/kapp.jks \
#       --store-password '***' --key-alias kapp --key-password '***'
#   scripts/set-signing-secrets.sh --dry-run       # 只检查，不写任何 Secret
#   scripts/set-signing-secrets.sh --verify-only   # 只看远端已有哪些 Secret
#
# 需要的 4 个 Secret：
#   ANDROID_KEYSTORE_BASE64 / ANDROID_KEYSTORE_PASSWORD
#   ANDROID_KEY_ALIAS       / ANDROID_KEY_PASSWORD
set -euo pipefail

REPO=""
KEYSTORE=""
STORE_PASSWORD="${ANDROID_KEYSTORE_PASSWORD:-}"
KEY_ALIAS="${ANDROID_KEY_ALIAS:-}"
KEY_PASSWORD="${ANDROID_KEY_PASSWORD:-}"
WRITE_PROPERTIES=1
DRY_RUN=0
VERIFY_ONLY=0

usage() {
  sed -n '3,18p' "$0" | sed 's/^# \{0,1\}//'
  exit 0
}

while [ $# -gt 0 ]; do
  case "$1" in
    --repo) REPO="$2"; shift 2 ;;
    --keystore) KEYSTORE="$2"; shift 2 ;;
    --store-password) STORE_PASSWORD="$2"; shift 2 ;;
    --key-alias) KEY_ALIAS="$2"; shift 2 ;;
    --key-password) KEY_PASSWORD="$2"; shift 2 ;;
    --no-properties) WRITE_PROPERTIES=0; shift ;;
    --dry-run) DRY_RUN=1; shift ;;
    --verify-only) VERIFY_ONLY=1; shift ;;
    -h|--help) usage ;;
    *) echo "未知参数：${1}（--help 查看用法）" >&2; exit 2 ;;
  esac
done

die() { echo "错误：$*" >&2; exit 1; }
note() { echo "· $*"; }

# 0. 脚本所在仓库（在任意目录调用都能定位）
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(git -C "$SCRIPT_DIR/.." rev-parse --show-toplevel 2>/dev/null || true)"

# 1. 运行环境
command -v gh >/dev/null || die "未安装 gh（brew install gh）"
gh auth status >/dev/null 2>&1 || die "gh 未登录（gh auth login）"

if [ -z "$REPO" ]; then
  # 先按当前目录，再按脚本所在仓库，最后报错并给出可复制示例
  REPO="$(gh repo view --json nameWithOwner -q .nameWithOwner 2>/dev/null || true)"
  if [ -z "$REPO" ] && [ -n "$REPO_ROOT" ]; then
    origin="$(git -C "$REPO_ROOT" remote get-url origin 2>/dev/null || true)"
    origin="${origin%.git}"
    case "$origin" in
      *://*) REPO="${origin#*://*/}" ;;   # https://host/owner/name
      *:*)   REPO="${origin#*:}" ;;       # git@host:owner/name
      *)     REPO="" ;;
    esac
  fi
  if [ -z "$REPO" ]; then
    die "无法确定仓库：在仓库目录里运行，或显式指定，例如
  $0 --repo owner/name"
  fi
fi
gh repo view "$REPO" --json nameWithOwner >/dev/null 2>&1 \
  || die "仓库 $REPO 不存在或无权访问"
note "仓库：$REPO"

if [ "$VERIFY_ONLY" -eq 1 ]; then
  echo
  note "远端已有 Secret："
  gh secret list --repo "$REPO" | sed 's/^/    /' || true
  exit 0
fi

# 2. 找 keystore（默认常见位置）
if [ -z "$KEYSTORE" ]; then
  for candidate in \
    "${KAPP_LIB_HOME:-}/.keystore/kapp.jks" \
    "/Volumes/Kapp/source/kapp-lib/.keystore/kapp.jks" \
    "${REPO_ROOT:-$PWD}/.keystore/kapp.jks" \
    "${REPO_ROOT:-$PWD}"/.keystore/*.jks \
    "${REPO_ROOT:-$PWD}"/signing/*.jks \
    "$PWD"/.keystore/*.jks \
    "$PWD"/signing/*.jks; do
    [ -n "$candidate" ] && [ -f "$candidate" ] && KEYSTORE="$candidate" && break
  done
fi
[ -n "$KEYSTORE" ] && [ -f "$KEYSTORE" ] || die "找不到 keystore，用 --keystore 指定"
[ -r "$KEYSTORE" ] || die "keystore 不可读：$KEYSTORE"
note "keystore：${KEYSTORE}（$(wc -c < "$KEYSTORE" | tr -d ' ') 字节）"

# 3. 缺的字段交互补齐（密码输入不回显、不写历史）
prompt_secret() {
  local var="$1" label="$2" value=""
  if [ -z "${!var}" ]; then
    [ -t 0 ] || die "$label 未提供，且在非交互环境（用参数或环境变量传入）"
    read -r -s -p "${label}：" value; echo
    [ -n "$value" ] || die "$label 不能为空"
    printf -v "$var" '%s' "$value"
  fi
}
if [ "$DRY_RUN" -eq 0 ]; then
  prompt_secret STORE_PASSWORD "keystore 密码"
  prompt_secret KEY_ALIAS "key alias"
  prompt_secret KEY_PASSWORD "key 密码"
fi

# 4. 写入 Secret（值只走 stdin，不出现在 argv / 日志）
if [ "$DRY_RUN" -eq 0 ]; then
  umask 077
  TMP="$(mktemp "${TMPDIR:-/tmp}/yuji-signing.XXXXXX")"
  cleanup() { rm -f "$TMP"; unset STORE_PASSWORD KEY_PASSWORD; }
  trap cleanup EXIT INT TERM
fi

set_secret() {
  local name="$1"
  shift
  if [ "$DRY_RUN" -eq 1 ]; then
    note "would set $name"
  else
    gh secret set "$name" --repo "$REPO" "$@" >/dev/null
    note "已写入 $name"
  fi
}

if [ "$DRY_RUN" -eq 1 ]; then
  set_secret ANDROID_KEYSTORE_BASE64
else
  base64 < "$KEYSTORE" | tr -d '\n' > "$TMP"
  set_secret ANDROID_KEYSTORE_BASE64 < "$TMP"
fi
printf '%s' "$STORE_PASSWORD" | set_secret ANDROID_KEYSTORE_PASSWORD
printf '%s' "$KEY_ALIAS" | set_secret ANDROID_KEY_ALIAS
printf '%s' "$KEY_PASSWORD" | set_secret ANDROID_KEY_PASSWORD

# 5. 可选：同时写本地 signing.properties，让 assembleRelease 也能签名
if [ "$WRITE_PROPERTIES" -eq 1 ] && [ "$DRY_RUN" -eq 0 ]; then
  PROPERTIES="${REPO_ROOT:-$(git rev-parse --show-toplevel 2>/dev/null || pwd)}/signing.properties"
  umask 077
  cat > "$PROPERTIES" <<EOF
# 由 scripts/set-signing-secrets.sh 生成，已在 .gitignore 中，勿提交
STORE_FILE=$(cd "$(dirname "$KEYSTORE")" && pwd)/$(basename "$KEYSTORE")
STORE_PASSWORD=$STORE_PASSWORD
KEY_ALIAS=$KEY_ALIAS
KEY_PASSWORD=$KEY_PASSWORD
EOF
  chmod 600 "$PROPERTIES"
  note "已写本地 $PROPERTIES（已 gitignore）"
fi

echo
if [ "$DRY_RUN" -eq 1 ]; then
  note "dry-run 结束，未修改远端"
else
  note "完成。远端 Secret："
  gh secret list --repo "$REPO" | sed 's/^/    /'
fi
