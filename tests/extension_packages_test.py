import hashlib
import http.client
import io
import json
from pathlib import Path
import ssl
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from urllib.error import HTTPError, URLError
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "services"))
from extension_packages import PackageError, Store
from webwallgl_package import PACKAGE_ID, command, download_release


class ExtensionPackagesTest(unittest.TestCase):
    def test_wallpaper_check_only_reads_version_pointer(self):
        for latest, expected in (("1.10.0", True), ("1.9.0", False), ("1.8.9", False)):
            with self.subTest(latest=latest), patch("webwallgl_package.Store") as store, patch("urllib.request.build_opener") as opener:
                store.return_value.active = {PACKAGE_ID: {"active": {"version": "1.9.0"}}}
                opener.return_value.open.return_value = io.BytesIO(f"dynamic-wallpaper-v{latest}".encode())
                self.assertIs(command(None, "1.0.0", {"operation": "check", "public": ""}), expected)
                opener.return_value.open.assert_called_once()
                self.assertTrue(opener.return_value.open.call_args.args[0].endswith("/latest-stable.txt"))
                self.assertEqual(opener.return_value.open.call_args.kwargs["timeout"], 10)

    def test_wallpaper_check_maps_request_errors(self):
        errors = (
            (URLError("unreachable"), "wallpaper_network_unavailable"),
            (TimeoutError(), "wallpaper_network_unavailable"),
            (ConnectionError(), "wallpaper_network_unavailable"),
            (ssl.SSLError(), "wallpaper_network_unavailable"),
            (http.client.IncompleteRead(b"partial"), "wallpaper_network_unavailable"),
            (HTTPError("https://example.test", 503, "Unavailable", {}, None), "wallpaper_network_unavailable"),
            (HTTPError("https://example.test", 404, "Missing", {}, None), "wallpaper_release_unavailable"),
        )
        for error, expected in errors:
            with self.subTest(error=error), patch("webwallgl_package.Store") as store, patch("urllib.request.build_opener") as opener:
                store.return_value.active = {PACKAGE_ID: {"active": {"version": "1.9.0"}}}
                opener.return_value.open.side_effect = error
                with self.assertRaises(PackageError) as result:
                    command(None, "1.0.0", {"operation": "check", "public": ""})
                self.assertEqual(str(result.exception), expected)
                opener.return_value.open.assert_called_once()

    def test_wallpaper_download_restarts_after_truncated_response(self):
        truncated, complete = io.BytesIO(b"partial"), io.BytesIO(b"fixture ZIP")
        for response in (truncated, complete):
            response.headers = {"Content-Length": "11"}
        opener = Mock()
        opener.open.side_effect = [io.BytesIO(b"dynamic-wallpaper-v1.0.0\n"), truncated, complete]
        with tempfile.TemporaryDirectory() as temp, patch("urllib.request.build_opener", return_value=opener):
            archive = Path(temp) / "webwallgl.zip"
            self.assertEqual(download_release(archive), "1.0.0")
            self.assertEqual(archive.read_bytes(), b"fixture ZIP")
        self.assertEqual(opener.open.call_count, 3)
        self.assertEqual([call.kwargs["timeout"] for call in opener.open.call_args_list], [10, 15, 15])
        self.assertTrue(opener.open.call_args.args[0].endswith("/releases/download/dynamic-wallpaper-v1.0.0/webwallgl.zip"))

    def test_reject_other_plugin_tag(self):
        with patch("urllib.request.build_opener") as build:
            build.return_value.open.return_value = io.BytesIO(b"other-v1.0.0")
            with self.assertRaisesRegex(PackageError, "wallpaper_release_unavailable"):
                download_release(Path("unused"))
            build.return_value.open.assert_called_once()

    def archive(self, root, version="1.0.0", extra=None, digest=None):
        file = root / "extension.zip"
        payload = b"fixture"
        with zipfile.ZipFile(file, "w") as archive:
            archive.writestr("manifest.json", json.dumps({
                "schemaVersion": 1, "id": "org.example.fixture", "name": "Fixture", "version": version,
                "minHostVersion": "0.5.0", "permissions": [], "points": [],
                "files": [{"path": "data.txt", "size": len(payload),
                           "sha256": digest or hashlib.sha256(payload).hexdigest()}],
            }))
            archive.writestr("data.txt", payload)
            if extra:
                archive.writestr(extra, payload)
        return file

    def test_install_restart_upgrade_rollback_and_remove(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            store = Store(root / "packages", "0.7.1")
            for version in ("1.0.0", "2.0.0"):
                preview = store.prepare(self.archive(root, version))
                store.install(preview["ticket"])
            store = Store(root / "packages", "0.7.1")
            self.assertEqual(store.snapshot()[0]["package"]["version"], "2.0.0")
            store.change("rollback", "org.example.fixture")
            self.assertEqual(store.snapshot()[0]["package"]["version"], "1.0.0")
            data = store.root / "data" / "org.example.fixture"
            data.mkdir(parents=True)
            store.change("remove", "org.example.fixture")
            self.assertTrue(data.exists())
            store.install(store.prepare(self.archive(root))["ticket"])
            store.change("remove", "org.example.fixture", False)
            self.assertFalse(data.exists())
            self.assertEqual(Store(store.root, "0.7.1").snapshot(), [])

    def test_invalid_paths_and_digest_do_not_replace_installed_version(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            store = Store(root / "packages", "0.7.1")
            store.install(store.prepare(self.archive(root))["ticket"])
            for name in ("../escape", "DATA.TXT", "data.txt/child", "CON.txt", "data.txt:stream", "unlisted.txt"):
                with self.subTest(name=name), self.assertRaises(PackageError):
                    store.prepare(self.archive(root, "2.0.0", extra=name))
            with self.assertRaisesRegex(PackageError, "digest_mismatch"):
                store.prepare(self.archive(root, "2.0.0", digest="0" * 64))
            self.assertEqual(Store(store.root, "0.7.1").snapshot()[0]["package"]["version"], "1.0.0")


if __name__ == "__main__":
    unittest.main()
