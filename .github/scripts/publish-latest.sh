#!/usr/bin/env bash
# Replaces the "latest" pre-release with the build in a folder: publish-latest.sh <folder>
#
# Phones update from this release, so it must never be missing or half full, also when this script is
# stopped at any point. The new release is therefore filled as a draft, which takes the minutes; only
# then do the two change places, which takes two short requests: the old one becomes a draft, the new
# one goes public. A failure there makes the old one public again, and a run that was killed in between
# is repaired by the next one. The git tag moves last: phones do not read it, and GitHub may refuse a
# tag on a commit whose workflow files differ from main's, so nothing before that depends on it.
#
# What installed apps rely on, and must stay as it is:
#   - builds from before listen-update.json read the release's target_commitish (the full commit), and
#     take the first .apk whose name contains their ABI;
#   - later builds read listen-update.json, whose "build" only ever grows.
#
# Needs GH_TOKEN (contents: write), GITHUB_REPOSITORY, GITHUB_SHA and GITHUB_RUN_NUMBER. The folder
# holds simpmusic-dark-{arm64-v8a,armeabi-v7a,universal}-<short sha>.apk and simpmusic-mcp.zip.
set -euo pipefail

out="$1"
repo="$GITHUB_REPOSITORY"
sha="$GITHUB_SHA"
build="$GITHUB_RUN_NUMBER"
short="${sha:0:7}"
live="latest"
next="listen-next"
title="Latest build"

# Nothing on stdout when there is none: gh prints the error's body there.
release_id() {
  local id
  id="$(gh api "repos/$repo/releases/tags/$1" -q .id 2> /dev/null)" || return 1
  echo "$id"
}

# retry <command...>: the swap must not fail for one dropped request.
retry() {
  local attempt
  for attempt in 1 2 3 4 5; do
    "$@" > /dev/null && return 0
    sleep $((attempt * ${RETRY_SECONDS:-3}))
  done
  return 1
}

publish() { gh api -X PATCH "repos/$repo/releases/$1" -f tag_name="$live" -F draft=false -F prerelease=true "${@:2}"; }
hide() { gh api -X PATCH "repos/$repo/releases/$1" -F draft=true; }

# What installed apps from before listen-update.json compare. Asked again when the answer is not there yet.
built_from_sha() { [ "$(gh api "repos/$repo/releases/tags/$live" -q .target_commitish)" = "$sha" ]; }

# Drafts of earlier "latest" releases: what a run that was stopped half-way leaves behind.
old_drafts() {
  gh api "repos/$repo/releases?per_page=50" \
    -q ".[] | select(.draft and .tag_name != \"$next\" and ((.name // \"\") | startswith(\"$title (\"))) | .id"
}

# ---- What an interrupted run left behind ----------------------------------------------------

if ! release_id "$live" > /dev/null; then
  left="$(old_drafts | head -n 1)"
  if [ -n "$left" ]; then
    echo "The last publish was interrupted; putting its previous release back first"
    retry publish "$left"
  fi
fi
gh release delete "$next" --yes > /dev/null 2>&1 || true

# ---- Never an older build over a newer one --------------------------------------------------

previous="$(gh release download "$live" -p listen-update.json -O - 2> /dev/null || true)"
published="$(jq -r '.build // 0' <<< "$previous" 2> /dev/null || true)"
if [ "${published:-0}" -gt "$build" ]; then
  echo "::notice title=Publish::Build $published is out already; build $build is not published over it"
  exit 0
fi

# ---- The files ------------------------------------------------------------------------------

minimum="$(tr -cd '0-9' < .github/minimum-build || true)"
minimum="${minimum:-0}"
if [ "$minimum" -gt "$build" ]; then
  echo "::error::.github/minimum-build ($minimum) is higher than this build ($build)"
  exit 1
fi

files='[]'
for abi in arm64-v8a armeabi-v7a universal; do
  name="simpmusic-dark-$abi-$short.apk"
  [ -s "$out/$name" ] || { echo "::error::$name is missing"; exit 1; }
  files="$(jq -c --arg abi "$abi" --arg name "$name" --argjson size "$(wc -c < "$out/$name")" \
    --arg sha256 "$(sha256sum "$out/$name" | cut -d ' ' -f 1)" \
    '. + [{abi: $abi, name: $name, size: $size, sha256: $sha256}]' <<< "$files")"
  # Fixed-name copies: one link that always serves the newest build,
  # https://github.com/<owner>/<repo>/releases/download/latest/simpmusic-dark-arm64-v8a.apk
  cp "$out/$name" "$out/simpmusic-dark-$abi.apk"
done
[ -s "$out/simpmusic-mcp.zip" ] || { echo "::error::simpmusic-mcp.zip is missing"; exit 1; }
# What changed, for the people who use the app: the "- " lines of .github/whats-new.md, kept with those
# of the builds before, so someone who skipped a few updates sees them all. Every
# update says something: with nothing in the file it is "Small bug fixes".
lines="$(sed -n 's/^-  *//p' .github/whats-new.md | jq -R . | jq -cs 'map(select(. != ""))')"
before="$(jq -c '.notes // []' <<< "$previous" 2> /dev/null || true)"
notes="$(jq -cn --argjson build "$build" --argjson lines "$lines" --argjson before "${before:-[]}" \
  '[{build: $build, lines: (if ($lines | length) == 0 then ["Small bug fixes"] else $lines end)}]
   + ($before | map(select(.build != $build))) | .[:20]')"

jq -n --arg commit "$sha" --argjson build "$build" --argjson minimum "$minimum" --argjson files "$files" --argjson notes "$notes" \
  '{commit: $commit, build: $build, minimumBuild: $minimum, files: $files, notes: $notes}' > "$out/listen-update.json"
cat "$out/listen-update.json"
ls -la "$out"

# ---- The new release, out of sight ------------------------------------------------------------

gh release create "$next" "$out"/*.apk "$out/simpmusic-mcp.zip" "$out/listen-update.json" \
  --draft \
  --prerelease \
  --target "$sha" \
  --title "$title ($short)" \
  --notes "$(sed -n '/^- /p' .github/whats-new.md)

Debug APK built from $sha. Most phones want the arm64-v8a file; the universal one runs on any device. simpmusic-mcp.zip is the MCP server that plays music from a chat client (see mcpServer/README.md). listen-update.json is what the app reads to update itself."
expected="$(find "$out" -maxdepth 1 \( -name '*.apk' -o -name simpmusic-mcp.zip -o -name listen-update.json \) | wc -l | tr -d ' ')"
next_id="$(gh release view "$next" --json databaseId,assets -q "if (.assets | length) == $expected then .databaseId else empty end")"
[ -n "$next_id" ] || { echo "::error::The new release is not complete"; exit 1; }

# ---- The two change places ---------------------------------------------------------------------

old_id="$(release_id "$live" || true)"
[ -z "$old_id" ] || retry hide "$old_id"
if ! retry publish "$next_id" -f target_commitish="$sha" \
  || ! retry built_from_sha; then
  echo "::error::The new release could not be published; putting the old one back"
  if [ -n "$old_id" ]; then
    hide "$next_id" > /dev/null || true
    retry publish "$old_id"
  fi
  exit 1
fi

# ---- Tidying up: nothing below can take the release away ----------------------------------------

gh api -X PATCH "repos/$repo/git/refs/tags/$live" -f sha="$sha" -F force=true > /dev/null \
  || echo "::warning::The $live tag still points at an older commit; the release itself is right"
for draft in $(old_drafts); do
  gh api -X DELETE "repos/$repo/releases/$draft" > /dev/null || echo "::warning::An old draft release ($draft) is still there"
done
echo "Published build $build ($short)"
