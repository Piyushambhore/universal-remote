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
target="$work/Lucky"
dotnet publish Host -r "$rid" -c Release --self-contained -o "$target"
swiftc -swift-version 5 -O -emit-library mac/LuckyMac.swift -o "$target/libLuckyMac.dylib"
cp SETUP.md LICENSE LICENSE-QRCoder.txt RELEASE.md "$target/"
mkdir "$target/NOTICES"
python3 - "$target/NOTICES" "$rid" <<'PY'
import json, pathlib, shutil, sys
data = json.load(open("Host/obj/project.assets.json"))
root = pathlib.Path(next(iter(data["packageFolders"])))
libs = list(data["libraries"].values())
for runtime in data["project"]["frameworks"]["net10.0"].get("downloadDependencies", []):
    version = runtime["version"].lstrip("[").split(",")[0]
    libs.append({"path": runtime["name"].lower()+"/"+version})
for lib in libs:
    path = root / lib["path"]
    if path.parent.name in {"microsoft.netcore.app.runtime."+sys.argv[2],
                            "microsoft.aspnetcore.app.runtime."+sys.argv[2],
                            "system.drawing.common", "microsoft.win32.systemevents"}:
        for file in path.iterdir():
            if file.name.lower() in {"license.txt","third-party-notices.txt"}:
                shutil.copy(file, pathlib.Path(sys.argv[1]) / (path.parent.name+"-"+file.name))
PY
"$target/Lucky" --check-adapter
"$target/Lucky" --self-test
archive="dist/Lucky-Remote-Universal-0.1.0-$rid.tar.gz"
tar -C "$work" -czf "$archive" Lucky
mkdir "$work/extracted"
tar -C "$work/extracted" -xzf "$archive"
"$work/extracted/Lucky/Lucky" --check-adapter
"$work/extracted/Lucky/Lucky" --self-test
(cd dist && shasum -a 256 "$(basename "$archive")" | tee SHA256MAC.txt)
