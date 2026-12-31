#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
case "$(uname -m)" in
  arm64) rid=osx-arm64 ;;
  x86_64) rid=osx-x64 ;;
  *) exit 2 ;;
esac
mkdir -p dist
work=$(mktemp -d "$PWD/dist/mac.XXXXXX")
app="Universal Remote.app"
folder="$work/image/$app"
target="$folder/Contents/MacOS"
mkdir -p "$target" "$folder/Contents/Resources"
dotnet publish Host -r "$rid" -c Release --self-contained -o "$target"
swiftc -swift-version 5 -O -emit-library mac/UniversalRemoteMac.swift -o "$target/libUniversalRemoteMac.dylib"
cp mac/Info.plist "$folder/Contents/"
plutil -lint "$folder/Contents/Info.plist"
mkdir "$work/remote.iconset"
for n in 16 32 128 256 512; do
  sips -z "$n" "$n" Host/web/512.png --out "$work/remote.iconset/icon_${n}x${n}.png" >/dev/null
  sips -z "$((n*2))" "$((n*2))" Host/web/512.png --out "$work/remote.iconset/icon_${n}x${n}@2x.png" >/dev/null
done
iconutil --convert icns "$work/remote.iconset" --output "$folder/Contents/Resources/remote.icns"
cp SETUP.md LICENSE LICENSE-QRCoder.txt RELEASE.md "$folder/Contents/Resources/"
python3 ci/notices.py "$folder/Contents/Resources"
# Local integrity only. This is not a Developer ID signature.
codesign --force --deep --sign - "$folder"
codesign --verify --deep "$folder"
check_app() {
  "$1/Contents/MacOS/UniversalRemote" --check-adapter
  "$1/Contents/MacOS/UniversalRemote" --self-test
}
check_app "$folder"
base="Universal-Remote-0.7.8-$rid"
tar -C "$work/image" -czf "dist/$base.tar.gz" "$app"
mkdir "$work/extracted"
tar -C "$work/extracted" -xzf "dist/$base.tar.gz"
check_app "$work/extracted/$app"
ln -s /Applications "$work/image/Applications"
hdiutil create -quiet -ov -volname "Universal Remote" -srcfolder "$work/image" -format UDZO "dist/$base.dmg"
hdiutil verify "dist/$base.dmg"
mkdir "$work/mount"
hdiutil attach -readonly -nobrowse -mountpoint "$work/mount" "dist/$base.dmg"
trap 'hdiutil detach "$work/mount"' EXIT
check_app "$work/mount/$app"
ditto "$work/mount/$app" "$work/installed/$app"
check_app "$work/installed/$app"
(cd dist && shasum -a 256 "$base.tar.gz" "$base.dmg" | tee SHA256MAC.txt)
