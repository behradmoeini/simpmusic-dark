#!/usr/bin/env bash
# Commits generated data to main: commit-data.sh "<message>" <folder> <path>...
#
# Each <path> (a file or a folder, relative to the repo) is replaced by the copy under <folder>.
# When main moved meanwhile the push is refused; the same files are then put on top of the new main
# and pushed again. Nothing is committed when they are what main has already.
set -euo pipefail

message="$1"; from="$2"; shift 2

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

for attempt in 1 2 3 4 5; do
  git fetch -q --depth=1 origin main
  git checkout -q --force --detach FETCH_HEAD
  for path in "$@"; do
    [ -e "$from/$path" ] || { echo "::error::$path was not generated"; exit 1; }
    rm -rf "$path"
    mkdir -p "$(dirname "$path")"
    cp -R "$from/$path" "$path"
    git add -A -- "$path"
  done
  if git diff --cached --quiet; then
    echo "No change"
    exit 0
  fi
  git commit -q -m "$message"
  if git push -q origin HEAD:main; then
    echo "Pushed: $message"
    exit 0
  fi
  echo "Push refused (attempt $attempt); trying again on the new main"
  sleep $((attempt * ${RETRY_SECONDS:-5}))
done
echo "::error::Could not push after 5 attempts"
exit 1
