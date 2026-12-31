#!/usr/bin/env bash
# 把一次 DiPlay 发布上传到 CNB 公开仓库的 Release 附件。
#
# 用法：
#   publish_cnb_release.sh <apk-path> <tag> <version-name> [release-notes-file]
#
# 必填环境变量：
#   CNB_RELEASE_REPO     目标 Release 仓库 slug，默认 sziit-coding/mgulu/diplay-releases
#   CNB_RELEASE_TOKEN    对目标仓库具备 repo-release:rw 权限的 CNB 访问令牌
#                        （未设置时回退使用流水线内置 CNB_TOKEN）
#
# 可选环境变量：
#   CNB_API_ENDPOINT               CNB OpenAPI 地址，默认 https://api.cnb.cool
#   CNB_WEB_ENDPOINT               CNB Web 地址，默认 https://cnb.cool
#   CNB_RELEASE_TARGET_COMMITISH   新建 Release 标签指向的分支，默认 main
#   CNB_PRERELEASE                 true/false，默认 false（alpha/beta 为 true）
#   CNB_MAKE_LATEST                true/false，默认 false（仅 stable 为 true）
#   CNB_ASSET_NAME                 附件名，默认 diplay-camry-a-<tag 去掉 v>.apk
#   CNB_CHECKSUMS_FILE             随 APK 上传的 SHA256SUMS.txt 路径（可空）
#   CNB_CHECKSUMS_ASSET_NAME       校验附件名，默认 SHA256SUMS.txt
#   CNB_MANIFEST_FILE              随 APK 上传的 snapshot manifest 路径（可空）
#   CNB_MANIFEST_ASSET_NAME        manifest 附件名，默认 <tag 去掉 v>.json
#   CNB_UPLOAD_ATTEMPTS            附件上传尝试次数（含首次），默认 3
#   CNB_UPLOAD_MAX_TIME            单次上传 PUT 超时秒数，默认 1800
#
# 输出（stdout，KEY=VALUE 行，可直接 source）：
#   RELEASE_REPO / RELEASE_ID / RELEASE_TAG / ASSET_NAME / DOWNLOAD_URL
#   CHECKSUMS_ASSET_NAME / CHECKSUMS_URL / FILE_SIZE / SHA256
#
# 幂等与一致性：
#   - 同名附件已存在且 SHA-256 一致：跳过上传，直接复用；
#   - 同名附件已存在但 SHA-256 不一致：直接失败，避免下载地址内容与 manifest 不一致；
#   - 不支持覆盖已发布的不同内容（需要重新发布请提升版本号）。

set -euo pipefail

apk_path="${1:?用法: $0 <apk-path> <tag> <version-name> [release-notes-file]}"
tag="${2:?用法: $0 <apk-path> <tag> <version-name> [release-notes-file]}"
version_name="${3:?用法: $0 <apk-path> <tag> <version-name> [release-notes-file]}"
notes_file="${4:-}"

: "${CNB_RELEASE_REPO:=sziit-coding/mgulu/diplay-releases}"
token="${CNB_RELEASE_TOKEN:-${CNB_TOKEN:-}}"
if [ -z "$token" ]; then
  echo "缺少 CNB_RELEASE_TOKEN（流水线内也可退回使用 CNB_TOKEN）" >&2
  exit 1
fi

api="${CNB_API_ENDPOINT:-https://api.cnb.cool}"
api="${api%/}"
web="${CNB_WEB_ENDPOINT:-https://cnb.cool}"
web="${web%/}"
target_commitish="${CNB_RELEASE_TARGET_COMMITISH:-main}"
prerelease="${CNB_PRERELEASE:-false}"
make_latest="${CNB_MAKE_LATEST:-false}"

tag_version="${tag#v}"
asset_name="${CNB_ASSET_NAME:-diplay-camry-a-${tag_version}.apk}"
checksums_file="${CNB_CHECKSUMS_FILE:-}"
checksums_asset_name="${CNB_CHECKSUMS_ASSET_NAME:-SHA256SUMS.txt}"
manifest_file="${CNB_MANIFEST_FILE:-}"
manifest_asset_name="${CNB_MANIFEST_ASSET_NAME:-${tag_version}.json}"

if [ ! -f "$apk_path" ]; then
  echo "APK 不存在: $apk_path" >&2
  exit 1
fi
if [ -n "$checksums_file" ] && [ ! -f "$checksums_file" ]; then
  echo "校验文件不存在: $checksums_file" >&2
  exit 1
fi
if [ -n "$manifest_file" ] && [ ! -f "$manifest_file" ]; then
  echo "manifest 不存在: $manifest_file" >&2
  exit 1
fi

sha256_of() {
  if command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  elif command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  else
    echo "缺少 sha256 计算工具（sha256sum / shasum）" >&2
    return 1
  fi
}

file_size_of() {
  wc -c < "$1" | tr -d ' '
}

sha256="$(sha256_of "$apk_path" | tr 'A-F' 'a-f')"
file_size="$(file_size_of "$apk_path")"

notes=""
if [ -n "$notes_file" ] && [ -f "$notes_file" ]; then
  notes="$(cat "$notes_file")"
fi
if [ -z "$notes" ]; then
  notes="${version_name}"
fi

work_dir="$(mktemp -d)"
chmod 700 "$work_dir"
trap 'rm -rf "$work_dir"' EXIT

# 令牌写入私有临时文件，避免出现在命令行参数与构建日志中。
header_file="$work_dir/auth.header"
( umask 077; printf 'Authorization: Bearer %s\n' "$token" > "$header_file" )

api_call() {
  # $1=方法 $2=URL $3=JSON 请求体（可空） $4=响应输出文件；stdout 输出 HTTP 状态码
  local method="$1" url="$2" body="${3:-}" out="$4"
  local -a args=(-sS --max-time 120 -X "$method" -H @"$header_file" -H 'Accept: application/vnd.cnb.api+json' -o "$out" -w '%{http_code}')
  if [ -n "$body" ]; then
    args+=(-H 'Content-Type: application/json' --data-binary "$body")
  fi
  curl "${args[@]}" "$url"
}

fail_with_body() {
  local message="$1" body_file="$2"
  echo "$message" >&2
  if [ -s "$body_file" ]; then
    echo "响应内容: $(head -c 2000 "$body_file")" >&2
  fi
  exit 1
}

release_url="$api/$CNB_RELEASE_REPO/-/releases"
tag_url="$release_url/tags/$tag"

status="$(api_call GET "$tag_url" "" "$work_dir/release.json")" \
  || fail_with_body "请求 CNB OpenAPI 失败: GET $tag_url" "$work_dir/release.json"

if [ "$status" = "200" ]; then
  echo "已存在 Release: $tag" >&2
elif [ "$status" = "404" ]; then
  echo "创建 Release: ${tag}（目标提交: ${target_commitish}）" >&2
  create_body="$(jq -n \
    --arg tag "$tag" \
    --arg name "DiPlay凯美瑞A导航适配版 ${tag_version}" \
    --arg body "$notes" \
    --arg target "$target_commitish" \
    --arg prerelease "$prerelease" \
    --arg make_latest "$make_latest" \
    '{tag_name: $tag, name: $name, body: $body, draft: false,
      prerelease: ($prerelease == "true"), make_latest: $make_latest,
      target_commitish: $target}')"
  status="$(api_call POST "$release_url" "$create_body" "$work_dir/release.json")" \
    || fail_with_body "创建 Release 请求失败: POST $release_url" "$work_dir/release.json"
  case "$status" in
    200|201) ;;
    *) fail_with_body "创建 Release 失败（HTTP ${status}）" "$work_dir/release.json" ;;
  esac
else
  fail_with_body "查询 Release 失败（HTTP ${status}）" "$work_dir/release.json"
fi

release_id="$(jq -r '.id // empty' "$work_dir/release.json")"
if [ -z "$release_id" ]; then
  fail_with_body "Release 响应缺少 id" "$work_dir/release.json"
fi

build_download_url() {
  local name="$1"
  printf '%s/%s/-/releases/download/%s/%s' "$web" "$CNB_RELEASE_REPO" "$tag" "$name"
}

# 已存在附件的 SHA-256：优先使用 API 返回的 hash_value，缺失时回读公开下载地址计算。
existing_asset_hash() {
  local asset_json="$1" url="$2" fallback_name="$3"
  local hash algo
  hash="$(printf '%s' "$asset_json" | jq -r '.hash_value // empty' | tr 'A-F' 'a-f')"
  algo="$(printf '%s' "$asset_json" | jq -r '.hash_algo // empty' | tr 'A-F' 'a-f')"
  if [ -n "$hash" ] && [ "$algo" = "sha256" ]; then
    printf '%s' "$hash"
    return 0
  fi
  if [ -z "$algo" ] && [ -n "$hash" ]; then
    # 只有哈希没有算法时按 sha256 处理（CNB 当前只返回 sha256）。
    printf '%s' "$hash"
    return 0
  fi
  local read_url
  read_url="$(printf '%s' "$asset_json" | jq -r '.browser_download_url // empty')"
  [ -n "$read_url" ] || read_url="$(build_download_url "$fallback_name")"
  if curl -fsSL --max-time 300 -o "$work_dir/existing-$(printf '%s' "$fallback_name" | tr -c 'A-Za-z0-9._-' '_')" "$read_url"; then
    sha256_of "$work_dir/existing-$(printf '%s' "$fallback_name" | tr -c 'A-Za-z0-9._-' '_')" | tr 'A-F' 'a-f'
    return 0
  fi
  return 1
}

# upload_asset <local-path> <asset-name> <sha256>
upload_asset() {
  local path="$1" name="$2" expected_sha="$3"
  local size_local existing existing_hash existing_size
  size_local="$(file_size_of "$path")"

  existing="$(jq -c --arg name "$name" '[.assets[]? | select(.name == $name)][0] // empty' "$work_dir/release.json")"
  if [ -n "$existing" ]; then
    existing_hash="$(existing_asset_hash "$existing" "$(build_download_url "$name")" "$name" || true)"
    existing_size="$(printf '%s' "$existing" | jq -r '.size // 0')"
    if [ -n "$existing_hash" ] && [ "$existing_hash" = "$expected_sha" ]; then
      echo "附件已存在且 SHA-256 一致，跳过上传: $name" >&2
      return 0
    fi
    echo "错误：Release [$tag] 已存在附件 ${name}，但内容与本次构建不一致。" >&2
    echo "  已上传大小: ${existing_size:-未知}，SHA-256: ${existing_hash:-未知}" >&2
    echo "  本次构建大小: ${size_local}，SHA-256: $expected_sha" >&2
    echo "为避免下载文件与 manifest 登记的 SHA-256 不一致，流水线已中止。" >&2
    echo "处理方式：确认旧包未被使用时，在 CNB 删除该 Release 后重新发布，或提升版本号。" >&2
    exit 1
  fi

  local upload_form upload_url verify_url status attempt attempts put_timeout
  attempts="${CNB_UPLOAD_ATTEMPTS:-3}"
  put_timeout="${CNB_UPLOAD_MAX_TIME:-1800}"
  upload_form="$(jq -n --arg name "$name" --argjson size "$size_local" \
    '{asset_name: $name, overwrite: true, size: $size, ttl: 0}')"

  attempt=1
  while true; do
    status="$(api_call POST "$release_url/$release_id/asset-upload-url" "$upload_form" "$work_dir/upload-url.json")" \
      || fail_with_body "获取附件上传地址失败: ${name}" "$work_dir/upload-url.json"
    case "$status" in
      200|201) ;;
      *) fail_with_body "获取附件上传地址失败（HTTP ${status}）: ${name}" "$work_dir/upload-url.json" ;;
    esac

    upload_url="$(jq -r '.upload_url // empty' "$work_dir/upload-url.json")"
    verify_url="$(jq -r '.verify_url // empty' "$work_dir/upload-url.json")"
    if [ -z "$upload_url" ] || [ -z "$verify_url" ]; then
      fail_with_body "上传地址响应缺少 upload_url / verify_url: ${name}" "$work_dir/upload-url.json"
    fi

    echo "上传附件: ${name}（${size_local} 字节，第 ${attempt}/${attempts} 次尝试）" >&2
    # 预签名上传地址不能携带 Authorization 头。
    if status="$(curl -sS --max-time "$put_timeout" -X PUT \
      -H 'Content-Type: application/octet-stream' \
      -H 'Expect:' \
      --data-binary @"$path" \
      -o "$work_dir/put.out" -w '%{http_code}' "$upload_url")" && [ "$status" = "200" ]; then
      if status="$(curl -sS --max-time 120 -X POST \
        -H @"$header_file" -H 'Accept: application/vnd.cnb.api+json' \
        -o "$work_dir/confirm.out" -w '%{http_code}' "$verify_url")" && [ "$status" = "200" ]; then
        echo "附件上传完成: ${name}" >&2
        return 0
      fi
      echo "警告：确认附件上传失败（HTTP ${status:-无响应}）: ${name}" >&2
    else
      echo "警告：上传附件请求失败（HTTP ${status:-无响应}）: ${name}" >&2
    fi

    if [ "$attempt" -ge "$attempts" ]; then
      fail_with_body "上传附件失败（已尝试 ${attempts} 次）: ${name}" "$work_dir/put.out"
    fi
    attempt=$((attempt + 1))
    echo "等待 5 秒后重试附件上传: ${name}" >&2
    sleep 5
  done
}

# 先上传 APK，再上传校验文件与 manifest（如有）；顺序保证下载页先看到 APK。
upload_asset "$apk_path" "$asset_name" "$sha256"

checksums_sha=""
if [ -n "$checksums_file" ]; then
  checksums_sha="$(sha256_of "$checksums_file" | tr 'A-F' 'a-f')"
  upload_asset "$checksums_file" "$checksums_asset_name" "$checksums_sha"
fi

if [ -n "$manifest_file" ]; then
  manifest_sha="$(sha256_of "$manifest_file" | tr 'A-F' 'a-f')"
  upload_asset "$manifest_file" "$manifest_asset_name" "$manifest_sha"
fi

# 回读 Release，确认附件登记一致并取公开下载地址。
download_url=""
checksums_url=""
status="$(api_call GET "$tag_url" "" "$work_dir/release-final.json" || true)"
if [ "$status" = "200" ]; then
  download_url="$(jq -r --arg name "$asset_name" \
    '[.assets[]? | select(.name == $name) | .browser_download_url // empty][0] // empty' \
    "$work_dir/release-final.json")"
  final_hash="$(jq -r --arg name "$asset_name" \
    '[.assets[]? | select(.name == $name) | .hash_value // empty][0] // empty' \
    "$work_dir/release-final.json" | tr 'A-F' 'a-f')"
  if [ -n "$final_hash" ] && [ "$final_hash" != "$sha256" ]; then
    echo "错误：CNB 附件登记哈希 ${final_hash} 与本地 ${sha256} 不一致。" >&2
    exit 1
  fi
  if [ -n "$checksums_file" ]; then
    checksums_url="$(jq -r --arg name "$checksums_asset_name" \
      '[.assets[]? | select(.name == $name) | .browser_download_url // empty][0] // empty' \
      "$work_dir/release-final.json")"
  fi
fi
if [ -z "$download_url" ]; then
  download_url="$(build_download_url "$asset_name")"
fi
if [ -n "$checksums_file" ] && [ -z "$checksums_url" ]; then
  checksums_url="$(build_download_url "$checksums_asset_name")"
fi

# 匿名回读一次公开下载地址（-L 跟随 CNB 302 到 asset.cnb.cool），确认内容长度一致。
head_headers="$work_dir/head.txt"
http_code="$(curl -sSIL --max-time 60 -o "$head_headers" -w '%{http_code}' "$download_url" || true)"
if [ "$http_code" = "200" ]; then
  remote_length="$(sed -n 's/^[Cc]ontent-[Ll]ength: *//p' "$head_headers" | tr -d '\r' | tail -n 1)"
  if [ -n "$remote_length" ] && [ "$remote_length" != "$file_size" ]; then
    echo "错误：CNB 公开下载长度 ${remote_length} 与本地 ${file_size} 不一致: $download_url" >&2
    exit 1
  fi
else
  echo "警告：公开下载地址 HEAD 返回 HTTP ${http_code}（继续，manifest 与 API 哈希已校验）: ${download_url}" >&2
fi

# 将值包成单引号，保证 env 文件可被 POSIX sh（dash）source。
single_quote() {
  printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"
}

printf 'RELEASE_REPO=%s\n' "$(single_quote "$CNB_RELEASE_REPO")"
printf 'RELEASE_ID=%s\n' "$(single_quote "$release_id")"
printf 'RELEASE_TAG=%s\n' "$(single_quote "$tag")"
printf 'ASSET_NAME=%s\n' "$(single_quote "$asset_name")"
printf 'DOWNLOAD_URL=%s\n' "$(single_quote "$download_url")"
printf 'CHECKSUMS_ASSET_NAME=%s\n' "$(single_quote "$checksums_asset_name")"
printf 'CHECKSUMS_URL=%s\n' "$(single_quote "$checksums_url")"
printf 'FILE_SIZE=%s\n' "$(single_quote "$file_size")"
printf 'SHA256=%s\n' "$(single_quote "$sha256")"
