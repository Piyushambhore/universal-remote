#!/usr/bin/env bash
set -euo pipefail
repo=Piyushambhore/universal-remote
tag=v0.9.5
[[ "$GITHUB_REPOSITORY" == "$repo" ]]
[[ "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" == "$GITHUB_SHA" ]]
prefix=Universal-Remote-0.9.5
assets=(
  "$prefix-win-x64.zip"
  "$prefix-win-x64.msi"
  "$prefix-osx-arm64.tar.gz"
  "$prefix-osx-arm64.dmg"
  "$prefix-android-test.apk"
)
check() {
  sha256sum "${assets[@]}" > expected
  diff -u SHA256SUMS.txt expected
  sha256sum -c SHA256SUMS.txt
}
verify() {
  local temp
  temp=$(mktemp -d)
  (
    cd "$temp"
    gh api "repos/$repo/releases/tags/$tag" > metadata.json
    jq -e '.tag_name == "v0.9.5" and (.prerelease | not) and (.draft | not) and (.assets | length == 6)' metadata.json
    for file in "${assets[@]}" SHA256SUMS.txt; do
      digest=$(jq -er --arg file "$file" '.assets[] | select(.name == $file) | .digest' metadata.json)
      curl --proto '=https' --proto-redir '=https' -fsSL --retry 3 \
        "https://github.com/$repo/releases/download/$tag/$file" -o "$file"
      [[ "sha256:$(sha256sum "$file" | cut -d' ' -f1)" == "$digest" ]]
    done
    check
  )
}
if gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
  verify
  exit 0
fi
cd release
cat SHA256WIN.txt SHA256MAC.txt SHA256ANDROID.txt | sed 's/\r$//' > SHA256SUMS.txt
check
if ! gh release create "$tag" "${assets[@]}" SHA256SUMS.txt --repo "$repo" \
  --verify-tag --latest --title "Universal Remote v0.9.5 • Keep-awake opt-in, scroll, keyboard & pause fixes" --notes-file ../RELEASE.md; then
  echo "Checking whether a concurrent publication completed."
fi
verify
