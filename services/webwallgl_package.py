"""Official WebWallGL release installation and startup verification."""
import ctypes
import hashlib
import http.client
from pathlib import Path
import re
import struct
import shutil
import ssl
import tempfile
import urllib.parse
import urllib.error
import urllib.request

from extension_packages import MAX_ARCHIVE, PackageError, Store, atomic_json, manifest_data, no_reparse, require, version_key


PACKAGE_ID = "com.github.miloscovo.webwallgl"
REPOSITORY = "Miloscovo/Musxi-Player-plugins"
ASSETS = {"player.html", "renderer.js", "renderer.css"}
RETRYABLE_HTTP_STATUS = (408, 429, 500, 502, 503, 504)
NETWORK_ERRORS = (urllib.error.URLError, TimeoutError, ConnectionError, ssl.SSLError, http.client.HTTPException)


def verify_signature(raw, signature, public):
    require(len(public) == 128 and len(signature) == 64, "invalid_signature")
    bcrypt = ctypes.WinDLL("bcrypt")
    provider, key = ctypes.c_void_p(), ctypes.c_void_p()
    blob = struct.pack("<II", 0x31534345, 32) + bytes.fromhex(public)
    digest = hashlib.sha256(raw).digest()
    require(bcrypt.BCryptOpenAlgorithmProvider(ctypes.byref(provider), "ECDSA_P256", None, 0) == 0, "invalid_signature")
    try:
        require(bcrypt.BCryptImportKeyPair(provider, None, "ECCPUBLICBLOB", ctypes.byref(key),
                                          blob, len(blob), 0) == 0, "invalid_signature")
        try:
            require(bcrypt.BCryptVerifySignature(key, None, digest, len(digest),
                                                 signature, len(signature), 0) == 0, "invalid_signature")
        finally:
            bcrypt.BCryptDestroyKey(key)
    finally:
        bcrypt.BCryptCloseAlgorithmProvider(provider, 0)


def checked_package(path, version, public):
    manifest = no_reparse(path / "manifest.json")
    signature = no_reparse(path / "manifest.sig")
    require(manifest.stat().st_size <= 65536 and signature.stat().st_size == 64, "invalid_signature")
    raw = manifest.read_bytes()
    verify_signature(raw, signature.read_bytes(), public)
    data, files = manifest_data(raw, version)
    require(data["id"] == PACKAGE_ID and data["permissions"] == ["wallpaper.directory.read"]
            and data["points"] == [{"type": "Wallpaper", "version": 1, "entry": "player.html"}]
            and ASSETS <= set(files), "invalid_wallpaper_package")
    hashes = {}
    for name in ASSETS:
        item = files[name]
        file = no_reparse(path / name)
        require(item["path"] == name and file.stat().st_size == item["size"], "digest_mismatch")
        digest = hashlib.sha256(file.read_bytes()).hexdigest()
        require(digest == item["sha256"], "digest_mismatch")
        hashes[name] = digest
    return {"path": str(path), "version": data["version"], "hashes": hashes}


class ReleaseRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        url = urllib.parse.urlsplit(newurl)
        direct = url.netloc == "github.com" and url.path.startswith(f"/{REPOSITORY}/releases/download/")
        asset = url.netloc == "release-assets.githubusercontent.com"
        require(url.scheme == "https" and (direct or asset), "invalid_release_redirect")
        return super().redirect_request(req, fp, code, msg, headers, newurl)


def release_tag(opener):
    pointer = f"https://raw.githubusercontent.com/{REPOSITORY}/main/plugins/dynamic-wallpaper/latest-stable.txt"
    with opener.open(pointer, timeout=10) as response:
        raw = response.read(65)
    require(len(raw) <= 64 and re.fullmatch(
        rb"dynamic-wallpaper-v(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\.(0|[1-9][0-9]{0,8})\r?\n?", raw
    ), "wallpaper_release_unavailable")
    return raw.decode("ascii").strip()


def download_release(archive):
    opener = urllib.request.build_opener(ReleaseRedirect())
    tag = None
    for attempt in range(2):
        try:
            if tag is None:
                tag = release_tag(opener)
            url = f"https://github.com/{REPOSITORY}/releases/download/{tag}/webwallgl.zip"
            with opener.open(url, timeout=15) as incoming, archive.open("wb") as output:
                size = 0
                declared = incoming.headers.get("Content-Length")
                while block := incoming.read(65536):
                    size += len(block)
                    require(size <= MAX_ARCHIVE, "package_too_large")
                    output.write(block)
                if declared is not None and size != int(declared):
                    raise http.client.IncompleteRead(b"")
            return tag.removeprefix("dynamic-wallpaper-v")
        except urllib.error.HTTPError as error:
            if error.code not in RETRYABLE_HTTP_STATUS:
                raise PackageError("wallpaper_release_unavailable") from error
        except NETWORK_ERRORS:
            pass
        if attempt == 1:
            raise PackageError("wallpaper_network_unavailable")


def command(root, version, request):
    action, public = request["operation"], request["public"]
    store = Store(root, version)
    record = store.active.get(PACKAGE_ID)

    if action == "check":
        if not record:
            return False
        try:
            tag = release_tag(urllib.request.build_opener(ReleaseRedirect()))
        except urllib.error.HTTPError as error:
            reason = "wallpaper_network_unavailable" if error.code in RETRYABLE_HTTP_STATUS else "wallpaper_release_unavailable"
            raise PackageError(reason) from error
        except NETWORK_ERRORS as error:
            raise PackageError("wallpaper_network_unavailable") from error
        latest = tag.removeprefix("dynamic-wallpaper-v")
        return version_key(latest) > version_key(record["active"]["version"])

    def restore(result):
        store.active[PACKAGE_ID] = {"active": record["previous"]}
        atomic_json(store.registry, store.active)
        store.collect_versions()
        return result | {"rolledBack": True}

    if action == "remove":
        if record:
            store.change("remove", PACKAGE_ID)
        return None
    if action == "select":
        if not record:
            return None
        for slot in ("active", "previous"):
            item = record.get(slot)
            if item is None:
                continue
            try:
                result = checked_package(store.location(store.versions, item["key"]), version, public)
            except (PackageError, OSError, ValueError):
                continue
            if slot == "previous":
                return restore(result)
            return result | {"rolledBack": False}
        raise PackageError("invalid_wallpaper_package")
    if action == "rollback":
        require(record and record.get("previous"), "package_not_found")
        result = checked_package(store.location(store.versions, record["previous"]["key"]), version, public)
        return restore(result)
    require(action == "download" and len(public) == 128, "wallpaper_signing_unavailable")
    with tempfile.TemporaryDirectory() as temporary:
        archive = Path(temporary) / "webwallgl.zip"
        release_version = download_release(archive)
        preview = store.prepare(archive)
        staged = store.location(store.stage, preview["ticket"])
        try:
            checked = checked_package(no_reparse(staged / "payload"), version, public)
            require(checked["version"] == release_version, "invalid_wallpaper_package")
            if record and version_key(checked["version"]) <= version_key(record["active"]["version"]):
                require(version_key(checked["version"]) == version_key(record["active"]["version"]), "older_wallpaper_package")
                try:
                    checked_package(store.location(store.versions, record["active"]["key"]), version, public)
                except (OSError, PackageError, ValueError):
                    store.install(preview["ticket"], repair=True)
                    return {"version": checked["version"], "updated": True}
                return {"version": record["active"]["version"], "updated": False}
            store.install(preview["ticket"])
            return {"version": checked["version"], "updated": True}
        finally:
            if staged.exists():
                shutil.rmtree(staged)
