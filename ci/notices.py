"""Collect license and notice texts from the restored runtime and dependencies."""
import json
from pathlib import Path
import sys

assets = json.loads(Path("Host/obj/project.assets.json").read_text(encoding="utf-8-sig"))
cache = Path(next(iter(assets["packageFolders"])))
libraries = [lib["path"] for lib in assets["libraries"].values()]
for item in assets["project"]["frameworks"]["net10.0"].get("downloadDependencies", []):
    if item["name"].lower().startswith(("microsoft.netcore.app.runtime.", "microsoft.aspnetcore.app.runtime.")):
        libraries.append(item["name"].lower() + "/" + item["version"].lstrip("[").split(",")[0])
texts = [Path("LICENSE").read_text(), Path("LICENSE-QRCoder.txt").read_text(encoding="utf-8-sig")]
texts.append("""Avalonia UI (MIT) — Copyright 2013-2026 The AvaloniaUI Project
MicroCom.Runtime (MIT) — Copyright 2021 Nikita Tsukanov
Tmds.DBus.Protocol (MIT) — Copyright Tom Deseyn
""" + Path("LICENSE").read_text().split("Ambhore")[1])
for lib in libraries:
    directory = cache / lib
    for file in directory.iterdir():
        if file.name.lower() in {"license", "license.txt", "third-party-notices.txt"}:
            texts.append(lib + " / " + file.name + "\n" + file.read_text(encoding="utf-8-sig", errors="replace"))
result = "\n\n".join(texts)
for name in ["skiasharp/", "harfbuzzsharp/", "microsoft.netcore.app.runtime.", "microsoft.aspnetcore.app.runtime."]:
    if name not in result.lower():
        raise ValueError("Missing licenses for " + name)
Path(sys.argv[1], "NOTICES.txt").write_text(result, encoding="utf-8")
