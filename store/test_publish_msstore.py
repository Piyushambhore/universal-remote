#!/usr/bin/env python3
"""Unit & mock-transport tests for store/publish-msstore.py (zero live API calls)."""
from __future__ import annotations

import importlib.util
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

MODULE_PATH = Path(__file__).with_name("publish-msstore.py")
SPEC = importlib.util.spec_from_file_location("publish_msstore", MODULE_PATH)
assert SPEC and SPEC.loader
mod = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(mod)


def make_mock_msix(
    dest: Path,
    name: str = mod.EXPECTED_NAME,
    publisher: str = mod.EXPECTED_PUBLISHER,
    pub_display: str = mod.EXPECTED_PUBLISHER_DISPLAY,
    version: str = "0.7.2.0",
    arch: str = "x64",
    extra_cap: str = "",
) -> Path:
    manifest = f"""<?xml version="1.0" encoding="utf-8"?>
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10"
         xmlns:rescap="http://schemas.microsoft.com/appx/manifest/foundation/windows10/restrictedcapabilities">
  <Identity Name="{name}" Publisher="{publisher}" Version="{version}" ProcessorArchitecture="{arch}" />
  <Properties><PublisherDisplayName>{pub_display}</PublisherDisplayName></Properties>
  <Capabilities>
    <Capability Name="privateNetworkClientServer" />
    {extra_cap}
    <rescap:Capability Name="runFullTrust" />
  </Capabilities>
</Package>"""
    with zipfile.ZipFile(dest, "w") as zf:
        zf.writestr("AppxManifest.xml", manifest)
        for fn in ("UniversalRemote.exe", "LICENSE", "LICENSE-QRCoder.txt", "NOTICES.txt"):
            zf.writestr(fn, b"fixture")
    return dest


class PublishMsstoreTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.msix = make_mock_msix(self.dir / "app.msix", version="0.7.2.0")
        self.valid_env = {
            "MSSTORE_PUBLISH_ENABLED": "true",
            "PARTNER_CENTER_TENANT_ID": "tenant-fixture",
            "PARTNER_CENTER_SELLER_ID": "seller-fixture",
            "PARTNER_CENTER_CLIENT_ID": "client-fixture",
            "PARTNER_CENTER_CLIENT_SECRET": "super-secret-value-never-log",
        }

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_verify_valid_msix(self) -> None:
        res = mod.verify_msix(self.msix, "0.7.2")
        self.assertEqual(res["version"], "0.7.2.0")
        self.assertEqual(len(res["sha256"]), 64)

    def test_rejects_wrong_identity_and_extra_capability(self) -> None:
        bad_name = make_mock_msix(self.dir / "bad_name.msix", name="Other.App")
        with self.assertRaises(ValueError):
            mod.verify_msix(bad_name, "0.7.2")

        bad_pub = make_mock_msix(self.dir / "bad_pub.msix", publisher="CN=WRONG")
        with self.assertRaises(ValueError):
            mod.verify_msix(bad_pub, "0.7.2")

        bad_cap = make_mock_msix(
            self.dir / "bad_cap.msix",
            extra_cap='<Capability Name="internetClientServer" />',
        )
        with self.assertRaises(ValueError):
            mod.verify_msix(bad_cap, "0.7.2")

        with self.assertRaises(ValueError):
            mod.verify_msix(self.msix, "0.7.3")

    def test_rejects_old_or_equal_version(self) -> None:
        for old in ("0.7.1", "0.7.0", "0.5.0", "0.1.0"):
            with self.assertRaises(ValueError):
                mod.run_workflow("dry-run", self.msix, old, "0.7.1", mod.EXPECTED_PRODUCT_ID, {}, False)

    def test_dry_run_makes_zero_cli_calls_and_redacts(self) -> None:
        calls: list[list[str]] = []
        res = mod.run_workflow(
            "dry-run", self.msix, "0.7.2", "0.7.1", mod.EXPECTED_PRODUCT_ID, self.valid_env, False,
            runner=lambda cmd: (calls.append(cmd) or (0, "")),
        )
        self.assertEqual(calls, [])
        self.assertNotIn("super-secret-value-never-log", str(res))

    def test_publish_fails_closed_when_opt_in_disabled_or_secret_missing(self) -> None:
        calls: list[list[str]] = []
        with self.assertRaises(PermissionError):
            mod.run_workflow(
                "publish", self.msix, "0.7.2", "0.7.1", mod.EXPECTED_PRODUCT_ID, {}, False,
                runner=lambda cmd: (calls.append(cmd) or (0, "")),
            )
        missing = dict(self.valid_env)
        del missing["PARTNER_CENTER_CLIENT_SECRET"]
        with self.assertRaises(PermissionError):
            mod.run_workflow(
                "publish", self.msix, "0.7.2", "0.7.1", mod.EXPECTED_PRODUCT_ID, missing, False,
                runner=lambda cmd: (calls.append(cmd) or (0, "")),
            )
        self.assertEqual(calls, [])

    def test_publish_fails_closed_on_ongoing_cert_or_unpublished(self) -> None:
        for status_text in ("In Certification", "PreProcessing", "Never published", "Unknown state"):
            calls: list[list[str]] = []
            def mock_run(cmd: list[str], out: str = status_text) -> tuple[int, str]:
                calls.append(cmd)
                return (0, out) if cmd[:3] == ["msstore", "submission", "status"] else (0, "ok")
            with self.assertRaises(RuntimeError):
                mod.run_workflow(
                    "publish", self.msix, "0.7.2", "0.7.1", mod.EXPECTED_PRODUCT_ID, self.valid_env, True,
                    runner=mock_run,
                )
            self.assertFalse(any(c[:2] == ["msstore", "publish"] for c in calls))

    def test_publish_succeeds_with_mock_published_state(self) -> None:
        calls: list[list[str]] = []
        def mock_run(cmd: list[str]) -> tuple[int, str]:
            calls.append(cmd)
            if cmd[:3] == ["msstore", "submission", "status"]:
                return 0, "Status: Published (0.7.1.0)"
            return 0, "ok"
        res = mod.run_workflow(
            "publish", self.msix, "0.7.2", "0.7.1", mod.EXPECTED_PRODUCT_ID, self.valid_env, False,
            runner=mock_run,
        )
        self.assertEqual(res["status"], "draft_uploaded")
        self.assertEqual([c[1] for c in calls], ["reconfigure", "submission", "publish"])
        self.assertIn("--noCommit", calls[2])


if __name__ == "__main__":
    unittest.main()
