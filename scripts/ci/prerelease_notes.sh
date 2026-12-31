#!/usr/bin/env bash
# 从 Git 提交记录生成简练的预发布（alpha/beta）更新说明（stdout）。
#
# 用法：prerelease_notes.sh [base-commit]
#   base-commit 是上一次发布的 sourceCommit；为空、不存在或不是 HEAD 的祖先时，
#   回退为最近 12 个非 merge 提交。
#
# 规则（保持“简练”）：
#   - 只看非 merge 提交的标题行；
#   - 过滤 docs/ci/test/build/chore/style/lint 类型与 scope=ci 的提交；
#   - 去掉 conventional commit 前缀（feat(scope): …）与末尾 PR 编号；
#   - 去重，最多 8 条，每条最多 80 字符，总长不超过 1200 字符；
#   - 没有可用提交时输出为空（不发 releaseNotes）。
set -euo pipefail

base="${1:-}"
limit="${PRERELEASE_NOTES_LIMIT:-8}"
line_chars="${PRERELEASE_NOTES_LINE_CHARS:-80}"
max_chars="${PRERELEASE_NOTES_MAX_CHARS:-1200}"

if [ -n "$base" ] && git cat-file -e "${base}^{commit}" 2>/dev/null \
  && git merge-base --is-ancestor "$base" HEAD 2>/dev/null; then
  commits="$(git log --no-merges --pretty=format:'%s' "${base}..HEAD")"
else
  commits="$(git log --no-merges --pretty=format:'%s' -n 12 HEAD)"
fi

# 过滤非用户向提交（类型或 scope 为内部类）。
filtered="$(printf '%s\n' "$commits" \
  | grep -vE '^(docs|ci|test|build|chore|style|lint)(\([^)]*\))?!?:' \
  | grep -vE '^[a-z]+\(ci\)!?:' || true)"

# 去掉 conventional commit 前缀和末尾的 PR 编号，去空行并去重。
filtered="$(printf '%s\n' "$filtered" \
  | sed -E 's/^(feat|fix|perf|refactor|revert)(\([^)]*\))?!?:[[:space:]]*//' \
  | sed -E 's/[[:space:]]*\(#[0-9]+\)[[:space:]]*$//' \
  | sed -E 's/^[[:space:]]+//; s/[[:space:]]+$//' \
  | awk 'length($0) > 0 && !seen[$0]++')"

if [ -z "$filtered" ]; then
  exit 0
fi

total="$(printf '%s\n' "$filtered" | grep -c . || true)"
count=0
chars=0
out=""
while IFS= read -r line; do
  [ -n "$line" ] || continue
  if [ "${#line}" -gt "$line_chars" ]; then
    line="${line:0:$((line_chars - 1))}…"
  fi
  entry="- ${line}"
  if [ $((chars + ${#entry} + 1)) -gt "$max_chars" ]; then
    break
  fi
  out+="${out:+$'\n'}${entry}"
  chars=$((chars + ${#entry} + 1))
  count=$((count + 1))
  [ "$count" -ge "$limit" ] && break
done <<< "$filtered"

if [ -z "$out" ]; then
  exit 0
fi
printf '%s\n' "$out"
if [ "$total" -gt "$count" ]; then
  printf -- '- 以及其他 %d 项更新\n' "$((total - count))"
fi
