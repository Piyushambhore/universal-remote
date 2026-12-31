#!/usr/bin/env python3
"""
Secure Microsoft Store MSIX verification and publishing helper.

Uses ONLY documented Microsoft Store Developer CLI (`msstore`) commands:
  - msstore reconfigure --tenantId ... --sellerId ... --clientId ... --clientSecret ...
  - msstore submission status <productId>
  - msstore publish <msixPath> --productId <productId> [--noCommit]

Never prints secrets. Fails closed on missing secrets, disabled opt-in,
invalid manifest/capabilities/licenses, version regression, missing initial
Store publication, or ongoing certification.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path
from typing import Callable

EXPECTED_NAME = "Piyush22.UniversalRemotePCCompanion"
EXPECTED_PUBLISHER = "CN=14A4B7CA-73E1-4D3B-845A-F525A2AD271D"
EXPECTED_PUBLISHER_DISPLAY = "Piyush22"
EXPECTED_ARCH = "x64"
EXPECTED_PRODUCT_ID = "9P23PZTNDNS8"
ALLOWED_CAPABILITIES = {"privateNetworkClientServer"}
ALLOWED_RESCAP = {"runFullTrust"}
REQUIRED_FILES = {
    "AppxManifest.xml",
    "UniversalRemote.exe",
    "LICENSE",
    "LICENSE-QRCoder.txt",
    "NOTICES.txt",
}
REQUIRED_SECRETS = (
    "PARTNER_CENTER_TENANT_ID",
    "PARTNER_CENTER_SELLER_ID",
    "PARTNER_CENTER_CLIENT_ID",
    "PARTNER_CENTER_CLIENT_SECRET",
)
ONGOING_STATUS_TERMS = (
    "commitstarted",
    "preprocessing",
    "certification",
    "release",
    "publishing",
    "pendingcommit",
    "inprogress",
)
SEMVER_RE = re.compile(r"^\d+\.\d+\.\d+$")


def parse_semver(version: str) -> tuple[int, int, int]:
    clean = version.strip().lstrip("v")
    if not SEMVER_RE.match(clean):
        raise ValueError(f"Expected strict X.Y.Z version, got: {version!r}")
    a, b, c = clean.split(".")
    return int(a), int(b), int(c)


def assert_newer_version(candidate: str, last_published: str) -> None:
    cand_t = parse_semver(candidate)
    prev_t = parse_semver(last_published)
    if cand_t <= prev_t:
        raise ValueError(
            f"Refusing non-increasing version {candidate} (must be > last published {last_published})."
        )


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def verify_msix(msix_path: Path, expected_version: str) -> dict:
    if not msix_path.is_file():
        raise ValueError(f"MSIX file not found: {msix_path}")
    parse_semver(expected_version)
    expected_msix_ver = f"{expected_version}.0"

    with zipfile.ZipFile(msix_path, "r") as zf:
        names = {n.replace("\\", "/") for n in zf.namelist()}
        missing = sorted(REQUIRED_FILES - names)
        if missing:
            raise ValueError(f"MSIX missing required files: {', '.join(missing)}")
        raw_manifest = zf.read("AppxManifest.xml")

    root = ET.fromstring(raw_manifest)
    ns = {
        "m": "http://schemas.microsoft.com/appx/manifest/foundation/windows10",
        "rescap": "http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities",
    }
    identity = root.find("m:Identity", ns)
    if identity is None:
        raise ValueError("Missing <Identity> element in AppxManifest.xml")
    if identity.attrib.get("Name") != EXPECTED_NAME:
        raise ValueError("Manifest Identity Name mismatch.")
    if identity.attrib.get("Publisher") != EXPECTED_PUBLISHER:
        raise ValueError("Manifest Identity Publisher mismatch.")
    if identity.attrib.get("Version") != expected_msix_ver:
        raise ValueError(
            f"Manifest Version mismatch: got {identity.attrib.get('Version')}, expected {expected_msix_ver}."
        )
    if identity.attrib.get("ProcessorArchitecture") != EXPECTED_ARCH:
        raise ValueError("Manifest ProcessorArchitecture must be x64.")

    pub_display = root.findtext("m:Properties/m:PublisherDisplayName", default="", namespaces=ns)
    if pub_display != EXPECTED_PUBLISHER_DISPLAY:
        raise ValueError("Manifest PublisherDisplayName mismatch.")

    caps_el = root.find("m:Capabilities", ns)
    if caps_el is None:
        raise ValueError("Missing <Capabilities> element in AppxManifest.xml")
    found_caps: set[str] = set()
    found_rescap: set[str] = set()
    for child in caps_el:
        tag = child.tag
        cname = child.attrib.get("Name", "")
        if tag == f"{{{ns['m']}}}Capability":
            found_caps.add(cname)
        elif tag == f"{{{ns['rescap']}}}Capability":
            found_rescap.add(cname)
        else:
            raise ValueError(f"Unexpected capability element: {tag}")

    if found_caps != ALLOWED_CAPABILITIES:
        raise ValueError(f"Unexpected capabilities: {sorted(found_caps)}")
    if found_rescap != ALLOWED_RESCAP:
        raise ValueError(f"Unexpected restricted capabilities: {sorted(found_rescap)}")

    digest = sha256_file(msix_path)
    return {
        "name": EXPECTED_NAME,
        "version": expected_msix_ver,
        "arch": EXPECTED_ARCH,
        "sha256": digest,
        "size": msix_path.stat().st_size,
    }


Runner = Callable[[list[str]], tuple[int, str]]


def default_runner(cmd: list[str]) -> tuple[int, str]:
    proc = subprocess.run(cmd, capture_output=True, text=True, check=False)
    return proc.returncode, (proc.stdout + "\n" + proc.stderr).strip()


def status_blocks_submission(status_output: str) -> str | None:
    lower = status_output.lower()
    if "no submission" in lower or "not yet published" in lower or "draft only" in lower or "never published" in lower:
        return "Waiting for first successful Store publication before automating updates."
    for term in ONGOING_STATUS_TERMS:
        if term in lower:
            return f"Previous Store submission/certification appears ongoing ({term}). Failing closed."
    # Fail closed unless we explicitly see a published/ready state.
    if not any(ok in lower for ok in ("published", "completed", "approved")):
        return "Could not confirm prior Store submission is Published; failing closed."
    return None


def run_workflow(
    mode: str,
    msix_path: Path,
    version: str,
    last_published: str,
    product_id: str,
    env: dict[str, str],
    commit_submission: bool,
    runner: Runner = default_runner,
) -> dict:
    if product_id != EXPECTED_PRODUCT_ID:
        raise ValueError(f"Unexpected Store product ID: {product_id}")

    info = verify_msix(msix_path, version)
    if mode == "verify":
        return {"mode": "verify", "status": "ok", "artifact": info}

    assert_newer_version(version, last_published)

    if mode == "dry-run":
        return {
            "mode": "dry-run",
            "status": "ok",
            "artifact": info,
            "product_id": product_id,
            "would_commit": commit_submission,
            "commands": [
                "msstore reconfigure --tenantId <REDACTED> --sellerId <REDACTED> --clientId <REDACTED> --clientSecret <REDACTED>",
                f"msstore submission status {product_id}",
                f"msstore publish {msix_path.name} --productId {product_id}"
                + ("" if commit_submission else " --noCommit"),
            ],
        }

    # Publish mode: fail closed on opt-in or missing secrets.
    if env.get("MSSTORE_PUBLISH_ENABLED", "").lower() != "true":
        raise PermissionError("MSSTORE_PUBLISH_ENABLED is not set to 'true'. Refusing live publish.")
    missing_secrets = [k for k in REQUIRED_SECRETS if not env.get(k, "").strip()]
    if missing_secrets:
        raise PermissionError(f"Missing required secrets: {', '.join(missing_secrets)}")

    rc, _ = runner([
        "msstore", "reconfigure",
        "--tenantId", env["PARTNER_CENTER_TENANT_ID"],
        "--sellerId", env["PARTNER_CENTER_SELLER_ID"],
        "--clientId", env["PARTNER_CENTER_CLIENT_ID"],
        "--clientSecret", env["PARTNER_CENTER_CLIENT_SECRET"],
    ])
    if rc != 0:
        raise RuntimeError("msstore reconfigure failed (details suppressed to protect credentials).")

    rc, status_out = runner(["msstore", "submission", "status", product_id])
    if rc != 0:
        raise RuntimeError("msstore submission status failed; failing closed before publish.")
    blocker = status_blocks_submission(status_out)
    if blocker:
        raise RuntimeError(blocker)

    pub_cmd = ["msstore", "publish", str(msix_path), "--productId", product_id]
    if not commit_submission:
        pub_cmd.append("--noCommit")
    rc, pub_out = runner(pub_cmd)
    if rc != 0:
        raise RuntimeError("msstore publish failed (check Partner Center submission state).")

    return {
        "mode": "publish",
        "status": "submitted" if commit_submission else "draft_uploaded",
        "artifact": info,
        "product_id": product_id,
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Verify or publish Universal Remote MSIX via msstore CLI.")
    parser.add_argument("--mode", choices=["verify", "dry-run", "publish"], required=True)
    parser.add_argument("--msix", required=True, type=Path)
    parser.add_argument("--version", required=True)
    parser.add_argument("--last-published", default=os.environ.get("MSSTORE_LAST_PUBLISHED_VERSION", "0.7.1"))
    parser.add_argument("--product-id", default=EXPECTED_PRODUCT_ID)
    parser.add_argument("--no-commit", action="store_true")
    args = parser.parse_args(argv)

    commit = not args.no_commit and os.environ.get("MSSTORE_COMMIT_SUBMISSION", "false").lower() == "true"
    try:
        result = run_workflow(
            mode=args.mode,
            msix_path=args.msix,
            version=args.version,
            last_published=args.last_published,
            product_id=args.product_id,
            env=dict(os.environ),
            commit_submission=commit,
        )
        print(json.dumps(result, indent=2))
        return 0
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
