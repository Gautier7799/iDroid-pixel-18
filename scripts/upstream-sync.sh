#!/bin/bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Lists what tiann/iDroid changed since the recorded sync point and sorts each
# commit by what this fork may take: guest/gpu/app code ports directly, kernel
# and app/jni changes need a decision, everything else is docs or tooling.
#
# Usage: scripts/upstream-sync.sh [--mark]
#   --mark  record the current upstream tip as the sync point
set -u
cd "$(dirname "$0")/.."
base_file=.github/upstream-sync-base
remote=${UPSTREAM_REMOTE:-upstream}
depth=${UPSTREAM_DEPTH:-200}

git fetch --depth="$depth" "$remote" main >/dev/null 2>&1 || {
  echo "cannot fetch $remote/main" >&2
  exit 1
}
tip=$(git rev-parse "$remote/main")
if [ "${1:-}" = "--mark" ]; then
  mkdir -p "$(dirname "$base_file")"
  echo "$tip" > "$base_file"
  echo "sync point: $tip"
  exit 0
fi
base=$(cat "$base_file" 2>/dev/null || true)
if [ -z "$base" ] || ! git cat-file -e "$base" 2>/dev/null; then
  echo "no usable sync point in $base_file; run: scripts/upstream-sync.sh --mark" >&2
  exit 2
fi
echo "sync point: $base"
echo "upstream tip: $tip"
echo
git log --reverse --format='%h %s' "$base..$remote/main" | while read -r sha subject; do
  files=$(git show --name-only --format="" "$sha")
  case "$files" in
    *kernel/*|*app/jni/*) kind="DECIDE (kernel/jni)" ;;
    *guest/*) kind="PORT (guest)" ;;
    *gpu/patches/*) kind="PORT (gpu patches)" ;;
    *app/src/*|*app/res/*) kind="ADAPT (app package)" ;;
    *) kind="SKIP (docs/tooling)" ;;
  esac
  printf '%-22s %s %s\n' "$kind" "$sha" "$subject"
done
