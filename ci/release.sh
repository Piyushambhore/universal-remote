#!/usr/bin/env bash
# Never replace a published tag or assets. A retry verifies the public copies.
set -euo pipefail
repo=Piyushambhore/universal-remote
tag=v0.1.0
commit=f4ebaf2f1e0427776f81a411a05f2b39b22a3bd4
files=(Lucky-Remote-Universal-0.1.0-win-x64.zip Lucky-Remote-Universal-0.1.0-osx-arm64.tar.gz)
mode=${1:?verify or publish}
[[ "$mode" == verify || "$mode" == publish ]]
[[ "$GITHUB_REPOSITORY" == "$repo" ]]
[[ "$(gh api "repos/$repo/git/ref/tags/$tag" --jq .object.sha)" == "$commit" ]]

verify_files() {
  sha256sum "${files[@]}" > expected
  diff -u SHA256SUMS.txt expected
  sha256sum -c SHA256SUMS.txt
}

verify_public() {
  local temp
  temp=$(mktemp -d)
  (
    cd "$temp"
    gh api "repos/$repo/releases/tags/$tag" > metadata.json
    jq -e '.tag_name == "v0.1.0" and .prerelease and (.draft | not) and (.assets | length == 3)' metadata.json
    for file in "${files[@]}" SHA256SUMS.txt; do
      digest=$(jq -er --arg file "$file" '.assets[] | select(.name == $file) | .digest' metadata.json)
      curl --proto '=https' --proto-redir '=https' -fsSL --retry 3 \
        "https://github.com/$repo/releases/download/$tag/$file" -o "$file"
      [[ "sha256:$(sha256sum "$file" | cut -d' ' -f1)" == "$digest" ]]
    done
    verify_files
  )
  echo "Verified public $tag. No overwrite."
}

if gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
  verify_public
  exit 0
fi
[[ "$mode" == publish ]] || { echo "Release is missing or unavailable"; exit 1; }
cd release
cat SHA256MAC.txt >> SHA256SUMS.txt
sed -i 's/\r$//' SHA256SUMS.txt
verify_files
# If another job won a race or the API timed out, only accept a complete release.
if ! gh release create "$tag" "${files[@]}" SHA256SUMS.txt \
    --repo "$repo" --verify-tag --prerelease \
    --title "Lucky Remote Universal v0.1.0 • Early preview" --notes-file ../source/RELEASE.md; then
  echo "Creation did not complete here. Checking the published state."
fi
verify_public
