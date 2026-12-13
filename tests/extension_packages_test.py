from contextlib import contextmanager
import ctypes
import hashlib
import http.client
import io
import json
import os
from pathlib import Path
import runpy
import ssl
import sys
import tempfile
import unittest
from unittest.mock import Mock, patch
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, build_opener
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "services"))
from extension_packages import PackageError, Store, atomic_json
from webwallgl_package import PACKAGE_ID, ReleaseRedirect, command, download_release

ROOT = Path(__file__).resolve().parents[1]
SIGNED_FIXTURE = ROOT / "tests" / "fixtures" / "dynamic-wallpaper-v1.0.0.zip"
HOST_KEY = (ROOT / "src" / "cef" / "webwallgl-release-public-key.txt").read_text().strip()
# The P-256 generator is a valid public point distinct from the fixture signer.
OTHER_KEY = ("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296"
             "4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5")

@contextmanager
def official_fixture_signer():
    bcrypt = ctypes.WinDLL("bcrypt")
    provider, key = ctypes.c_void_p(), ctypes.c_void_p()
    if bcrypt.BCryptOpenAlgorithmProvider(ctypes.byref(provider), "ECDSA_P256", None, 0):
        raise RuntimeError("Cannot open fixture signer")
    try:
        if (bcrypt.BCryptGenerateKeyPair(provider, ctypes.byref(key), 256, 0)
                or bcrypt.BCryptFinalizeKeyPair(key, 0)):
            raise RuntimeError("Cannot generate fixture key")
        size = ctypes.c_ulong()
        point = ctypes.create_string_buffer(72)
        if bcrypt.BCryptExportKey(key, None, "ECCPUBLICBLOB", point, len(point), ctypes.byref(size), 0) or size.value != len(point):
            raise RuntimeError("Cannot export fixture public key")

        def sign(raw):
            digest = hashlib.sha256(raw).digest()
            signature = ctypes.create_string_buffer(64)
            if (bcrypt.BCryptSignHash(key, None, digest, len(digest), signature, len(signature), ctypes.byref(size), 0)
                    or size.value != len(signature)):
                raise RuntimeError("Cannot sign fixture")
            return signature.raw

        yield point.raw[8:].hex(), sign
    finally:
        if key:
            bcrypt.BCryptDestroyKey(key)
        bcrypt.BCryptCloseAlgorithmProvider(provider, 0)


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
        progress = []
        with tempfile.TemporaryDirectory() as temp, patch("urllib.request.build_opener", return_value=opener):
            archive = Path(temp) / "webwallgl.zip"
            self.assertEqual(download_release(archive, lambda *frame: progress.append(frame)), "1.0.0")
            self.assertEqual(archive.read_bytes(), b"fixture ZIP")
        self.assertEqual(opener.open.call_count, 3)
        self.assertEqual([call.kwargs["timeout"] for call in opener.open.call_args_list], [10, 15, 15])
        self.assertTrue(opener.open.call_args.args[0].endswith("/releases/download/dynamic-wallpaper-v1.0.0/webwallgl.zip"))
        last_bytes = progress.index(("downloading", len(b"partial"), 11))
        self.assertEqual(progress[last_bytes + 1], ("downloading", 0))
        self.assertEqual(progress[-1], ("downloading", 11, 11))

    def test_wallpaper_release_uses_default_proxy_handler(self):
        with patch.dict(os.environ, {"HTTPS_PROXY": "http://environment.invalid:3128"}, clear=True):
            handlers = build_opener(ReleaseRedirect()).handlers
            self.assertEqual(next(handler for handler in handlers if isinstance(handler, ProxyHandler)).proxies["https"],
                             "http://environment.invalid:3128")
        if sys.platform == "win32":
            with (patch.dict(os.environ, {}, clear=True),
                  patch("urllib.request.getproxies_registry", return_value={"https": "http://registry.invalid:3128"}) as registry):
                handlers = build_opener(ReleaseRedirect()).handlers
                self.assertEqual(next(handler for handler in handlers if isinstance(handler, ProxyHandler)).proxies["https"],
                                 "http://registry.invalid:3128")
                registry.assert_called_once()

    @unittest.skipUnless(sys.platform == "win32", "official verification uses Windows CNG")
    def test_offline_wallpaper_import_upgrade_repair_and_reject_downgrade(self):
        with (tempfile.TemporaryDirectory() as temp, official_fixture_signer() as (public, sign),
              zipfile.ZipFile(SIGNED_FIXTURE) as fixture,
              patch("urllib.request.build_opener", side_effect=AssertionError("Offline import must not use the network"))):
            profile = Path(temp)
            root = profile / "wallpaper"
            self.assertEqual(command(profile / "official", "0.7.1",
                                     {"operation": "import", "public": HOST_KEY, "source": str(SIGNED_FIXTURE)}),
                             {"version": "1.0.0", "updated": True})
            invalid = profile / "invalid.zip"
            invalid.write_bytes(b"not a ZIP archive")
            with self.assertRaisesRegex(PackageError, "^invalid_wallpaper_package$"):
                command(root, "0.7.1", {"operation": "import", "public": public, "source": str(invalid)})

            def archive(version, signed=True, tamper=False, bad_signature=False):
                path = profile / "wallpaper.zip"
                manifest = json.loads(fixture.read("manifest.json"))
                manifest["version"] = version
                raw = json.dumps(manifest).encode()
                with zipfile.ZipFile(path, "w") as output:
                    for name in fixture.namelist():
                        if name not in ("manifest.json", "manifest.sig"):
                            payload = fixture.read(name)
                            if tamper and name == "renderer.js":
                                payload = bytes([payload[0] ^ 1]) + payload[1:]
                            output.writestr(name, payload)
                    output.writestr("manifest.json", raw)
                    if signed:
                        output.writestr("manifest.sig", b"x" * 64 if bad_signature else sign(raw))
                return str(path)

            def install(version, **kwargs):
                return command(root, "0.7.1", {"operation": "import", "public": public, "source": archive(version, **kwargs)})

            with self.assertRaisesRegex(PackageError, "^invalid_signature$"):
                install("1.0.0", signed=False)
            with self.assertRaisesRegex(PackageError, "^invalid_signature$"):
                install("1.0.0", bad_signature=True)
            with self.assertRaisesRegex(PackageError, "^digest_mismatch$"):
                install("1.0.0", tamper=True)
            self.assertEqual(install("1.0.0"), {"version": "1.0.0", "updated": True})
            self.assertEqual(install("2.0.0"), {"version": "2.0.0", "updated": True})
            self.assertEqual(install("2.0.0"), {"version": "2.0.0", "updated": False})
            with self.assertRaisesRegex(PackageError, "^older_wallpaper_package$"):
                install("1.0.0")
            store = Store(root, "0.7.1")
            previous = store.active[PACKAGE_ID]["previous"]
            active = store.active[PACKAGE_ID]["active"]
            (store.versions / active["key"] / "renderer.js").write_bytes(b"broken")
            self.assertEqual(install("2.0.0"), {"version": "2.0.0", "updated": True})
            self.assertEqual(Store(root, "0.7.1").active[PACKAGE_ID]["previous"], previous)
            self.assertEqual(command(root, "0.7.1", {"operation": "rollback", "public": public})["version"], "1.0.0")

    @unittest.skipUnless(sys.platform == "win32", "official verification uses Windows CNG")
    def test_wallpaper_download_lines_and_final_response(self):
        packed = SIGNED_FIXTURE.read_bytes()
        for enabled, declared in ((True, True), (True, False), (False, True)):
            with self.subTest(enabled=enabled, declared=declared), tempfile.TemporaryDirectory() as temp:
                request = {"officialWallpaper": True, "operation": "download", "public": HOST_KEY, "reportProgress": enabled}
                incoming = io.BytesIO(packed)
                incoming.headers = {"Content-Length": str(len(packed))} if declared else {}
                opener = Mock()
                opener.open.side_effect = [io.BytesIO(b"dynamic-wallpaper-v1.0.0\n"), incoming]
                output = io.BytesIO()
                script = str(ROOT / "services" / "extension_packages.py")
                with (patch("urllib.request.build_opener", return_value=opener),
                      patch("sys.argv", [script, temp, "0.7.1"]),
                      patch("sys.stdin", Mock(buffer=io.BytesIO(json.dumps(request).encode() + b"\n"))),
                      patch("sys.stdout", Mock(buffer=output)), patch.dict(sys.modules)):
                    runpy.run_path(script, run_name="__main__")
                messages = [json.loads(line) for line in output.getvalue().splitlines()]
                self.assertEqual(messages[-1], {"ok": True, "result": {"version": "1.0.0", "updated": True}})
                progress = [line["progress"] for line in messages[:-1]]
                if enabled:
                    self.assertEqual(list(dict.fromkeys(row["phase"] for row in progress)),
                                     ["checking", "downloading", "verifying", "installing"])
                    rows = [row for row in progress if row["phase"] == "downloading"]
                    self.assertEqual(rows[-1], {"phase": "downloading", "receivedBytes": len(packed),
                                                "totalBytes": len(packed) if declared else None})
                    self.assertEqual([row["receivedBytes"] for row in rows],
                                     sorted(row["receivedBytes"] for row in rows))
                else:
                    self.assertEqual(progress, [])

    def test_reject_other_plugin_tag(self):
        with patch("urllib.request.build_opener") as build:
            build.return_value.open.return_value = io.BytesIO(b"other-v1.0.0")
            with self.assertRaisesRegex(PackageError, "wallpaper_release_unavailable"):
                download_release(Path("unused"))
            build.return_value.open.assert_called_once()

    def archive(self, root, version="1.0.0", extra=None, digest=None, point=None, payload=b"fixture", permissions=None):
        file = root / "extension.zip"
        entry = point["entry"] if point else "data.txt"
        with zipfile.ZipFile(file, "w") as archive:
            archive.writestr("manifest.json", json.dumps({
                "schemaVersion": 1, "id": "org.example.fixture", "name": "Fixture", "version": version,
                "minHostVersion": "0.5.0", "permissions": permissions or [], "points": [point] if point else [],
                "files": [{"path": entry, "size": len(payload),
                           "sha256": digest or hashlib.sha256(payload).hexdigest()}],
            }))
            archive.writestr(entry, payload)
            if extra:
                archive.writestr(extra, payload)
        return file

    def test_static_page_sample_lifecycle(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            sample = ROOT / "examples" / "extension-page"
            archive = root / "sample.zip"
            runpy.run_path(str(sample / "build.py"))["build"](archive)
            store = Store(root / "packages", "0.7.1")
            preview = store.prepare(archive)
            self.assertEqual(preview["addedPermissions"], ["playback.events", "ui.menu", "ui.page", "ui.toolbar"])
            self.assertNotIn("page", preview)
            store.install(preview["ticket"])
            store = Store(store.root, "0.7.1")
            self.assertEqual(store.snapshot()[0]["page"], json.loads((sample / "page.json").read_bytes()))
            self.assertEqual(store.music_sources(), [])
            item = store.active["org.example.listening"]["active"]
            (store.versions / item["key"] / "page.json").write_bytes(b"{}")
            self.assertNotIn("page", store.snapshot()[0])
            store.change("remove", item["id"])
            self.assertEqual(store.snapshot(), [])

    def test_page_permission_limits_and_rollback(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            store = Store(root / "packages", "0.7.1")
            data = (ROOT / "examples" / "extension-page" / "page.json").read_bytes()
            def install(version, payload, permission=True, protocol=1):
                path = self.archive(root, version, payload=payload, permissions=["ui.page"] if permission else [],
                                    point={"type": "ExtensionPage", "version": protocol, "entry": "ui/page.json"})
                store.install(store.prepare(path)["ticket"])
                return store.snapshot()[0]
            self.assertNotIn("page", install("1.0.0", data, False))
            first = install("1.1.0", data)["pageIdentity"]
            self.assertRegex(first, r"^[a-f0-9]{64}$")
            self.assertEqual(Store(store.root, "0.7.1").snapshot()[0]["pageIdentity"], first)
            self.assertNotIn("page", install("1.2.0", data, protocol=2))
            store.change("rollback", "org.example.fixture")
            self.assertNotEqual(first, store.snapshot()[0]["pageIdentity"])
            for index, bad in enumerate([data + b" " * 4096, b"not json", b"[" * 3000,
                                         data.replace(b'"version"', b'"version":1,"version"'),
                                         data.replace(b'"title"', b'"action":"open","title"')]):
                self.assertNotIn("page", install(f"2.0.{index}", bad))

    def test_music_source_registration_identity_changes_after_rollback_and_reinstall(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            store = Store(root / "packages", "0.7.1")
            point = {"type": "MusicSourceProvider", "version": 1, "entry": "provider.exe", "runtime": "win32-x64",
                     "capabilities": ["search", "listCollections", "listTracks", "resolveAudio"],
                     "network": {"apiHosts": ["api.example.test"], "audioHosts": ["audio.example.test"]}}
            preview = store.prepare(self.archive(root, point=point))
            self.assertEqual(store.music_sources(), [])
            store.install(preview["ticket"])
            first, = store.music_sources()
            self.assertEqual(first["apiHosts"], ["api.example.test"])
            self.assertEqual(first["source"], "unverified")
            self.assertEqual(Store(store.root, "0.7.1").music_sources(), [first])
            runtime = store.music_source_runtime(first["id"], first["approval"])
            self.assertEqual(runtime["entry"], "provider.exe")
            self.assertEqual(runtime["sha256"], hashlib.sha256(b"fixture").hexdigest())
            path = store.versions / runtime["key"] / runtime["entry"]
            path.write_bytes(b"changed")
            with self.assertRaisesRegex(PackageError, "digest_mismatch"):
                store.music_source_runtime(first["id"], first["approval"])
            path.write_bytes(b"fixture")
            store.install(store.prepare(self.archive(root, "2.0.0", point=point))["ticket"])
            self.assertNotEqual(store.music_sources()[0]["approval"], first["approval"])
            store.change("rollback", first["id"])
            restored, = store.music_sources()
            self.assertEqual(restored["version"], first["version"])
            self.assertNotEqual(restored["approval"], first["approval"])
            with self.assertRaisesRegex(PackageError, "music_source_changed"):
                store.music_source_runtime(first["id"], first["approval"])
            store.change("remove", first["id"])
            self.assertEqual(store.music_sources(), [])
            store.install(store.prepare(self.archive(root, point=point))["ticket"])
            self.assertNotEqual(store.music_sources()[0]["approval"], first["approval"])
            installed = store.versions / store.active[first["id"]]["active"]["key"]
            (installed / "manifest.json").write_text("{}", encoding="utf-8")
            self.assertEqual(store.music_sources(), [])

            for invalid in ({"network": {"apiHosts": ["*.example.test"]}}, {"capabilities": ["search"]},
                            {"runtime": "exe"}):
                with self.subTest(invalid=invalid), self.assertRaisesRegex(PackageError, "invalid_music_source"):
                    store.prepare(self.archive(root, point=point | invalid))

    @unittest.skipUnless(os.name == "nt", "uses Windows CNG")
    def test_music_source_publisher_is_independent_of_package_trust(self):
        with tempfile.TemporaryDirectory() as temp, official_fixture_signer() as (public_key, sign):
            root = Path(temp)
            point = {"type": "MusicSourceProvider", "version": 1, "entry": "provider.exe", "runtime": "win32-x64",
                     "capabilities": ["search", "listCollections", "listTracks", "resolveAudio"]}
            archive = self.archive(root, point=point)
            with zipfile.ZipFile(archive, "a") as package:
                package.writestr("manifest.sig", sign(package.read("manifest.json")))
            trusted = [{"publicKey": public_key, "name": "Fixture signer"}]
            store = Store(root / "packages", "0.7.1", trusted)
            store.install(store.prepare(archive)["ticket"])
            self.assertEqual(store.snapshot()[0]["package"]["source"], "verified")
            unverified, = store.music_sources()
            self.assertEqual(unverified["source"], "unverified")
            verified, = Store(store.root, "0.7.1", music_publishers=trusted).music_sources()
            self.assertEqual(verified["source"], "verified")
            self.assertEqual(verified["publisher"], "Fixture signer")
            self.assertNotEqual(unverified["approval"], verified["approval"])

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
            store.change("remove", "org.example.fixture", keep_data=True)
            self.assertTrue(data.exists())
            store.install(store.prepare(self.archive(root))["ticket"])
            store.change("remove", "org.example.fixture", keep_data=False)
            self.assertFalse(data.exists())
            self.assertEqual(Store(store.root, "0.7.1").snapshot(), [])

    @unittest.skipUnless(sys.platform == "win32", "signature verification uses Windows CNG")
    def test_trusted_signature_and_current_trust_at_restart(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            trusted = [{"name": "Miloscovo", "publicKey": HOST_KEY}]
            store = Store(root, "0.7.1", trusted)
            preview = store.prepare(SIGNED_FIXTURE)
            self.assertEqual(preview["package"]["source"], "verified")
            self.assertEqual(preview["package"]["publisher"], "Miloscovo")
            store.install(preview["ticket"])
            restarted = Store(root, "0.7.1", trusted)
            self.assertEqual(restarted.snapshot(), [{"package": preview["package"], "previous": None}])

            revoked = Store(root, "0.7.1").snapshot()[0]["package"]
            self.assertEqual(revoked["source"], "unverified")
            self.assertNotIn("publisher", revoked)
            record = restarted.active[PACKAGE_ID]["active"]
            self.assertNotIn("publisher", record)
            self.assertNotIn("source", record)
            record["name"] = "Modified registry name"
            atomic_json(restarted.registry, restarted.active)
            self.assertEqual(Store(root, "0.7.1", trusted).snapshot()[0]["package"]["source"], "unverified")
            record["name"] = preview["package"]["name"]
            atomic_json(restarted.registry, restarted.active)
            signature = restarted.versions / record["key"] / "manifest.sig"
            signature.write_bytes(b"invalid!".ljust(64, b" "))
            self.assertEqual(Store(root, "0.7.1", trusted).snapshot()[0]["package"]["source"], "unverified")

    @unittest.skipUnless(sys.platform == "win32", "signature verification uses Windows CNG")
    def test_untrusted_signatures_are_still_installable(self):
        with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(SIGNED_FIXTURE) as fixture:
            root = Path(temp)
            raw_signature = fixture.read("manifest.sig")
            cases = (
                ("missing", None, HOST_KEY),
                ("empty", b"", HOST_KEY),
                ("wrong length", bytes(4097), HOST_KEY),
                ("tampered", bytes([raw_signature[0] ^ 1]) + raw_signature[1:], HOST_KEY),
                ("unknown signer", raw_signature, OTHER_KEY),
            )
            for index, (label, signature, key) in enumerate(cases):
                with self.subTest(label=label):
                    trusted = [{"name": "Trusted publisher", "publicKey": key}]
                    store = Store(root / str(index), "0.7.1", trusted)
                    archive = root / "local.zip"
                    with zipfile.ZipFile(archive, "w") as output:
                        for item in fixture.namelist():
                            if item != "manifest.sig":
                                output.writestr(item, fixture.read(item))
                        if signature is not None:
                            output.writestr("manifest.sig", signature)
                    preview = store.prepare(archive)
                    self.assertEqual(preview["package"]["source"], "unverified")
                    self.assertNotIn("publisher", preview["package"])
                    store.install(preview["ticket"])
                    self.assertEqual(Store(store.root, "0.7.1", trusted).snapshot()[0]["package"], preview["package"])

    @unittest.skipUnless(sys.platform == "win32", "signature verification uses Windows CNG")
    def test_identical_reimport_can_add_a_trusted_signature(self):
        with tempfile.TemporaryDirectory() as temp, zipfile.ZipFile(SIGNED_FIXTURE) as fixture:
            root = Path(temp)
            unsigned = root / "unsigned.zip"
            with zipfile.ZipFile(unsigned, "w") as output:
                for name in fixture.namelist():
                    if name != "manifest.sig":
                        output.writestr(name, fixture.read(name))
            store = Store(root / "packages", "0.7.1", [{"name": "Miloscovo", "publicKey": HOST_KEY}])
            for source, expected in ((unsigned, "unverified"), (SIGNED_FIXTURE, "verified"), (unsigned, "verified")):
                store.install(store.prepare(source)["ticket"])
                row, = store.snapshot()
                self.assertEqual(row["package"]["source"], expected)
                self.assertIsNone(row["previous"])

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
