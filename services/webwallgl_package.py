"""Official WebWallGL release installation and startup verification."""
import hashlib
import http.client
from pathlib import Path
import re
import shutil
import ssl
import tempfile
from time import monotonic
import urllib.parse
import urllib.error
import urllib.request
import zipfile

from extension_packages import (MAX_ARCHIVE, PackageError, Store, atomic_json, manifest_data, no_reparse,
                                require, verify_signature, version_key)


PACKAGE_ID = "com.github.miloscovo.webwallgl"
REPOSITORY = "Miloscovo/Musxi-Player-plugins"
ASSETS = {"player.html", "renderer.js", "renderer.css"}
RETRYABLE_HTTP_STATUS = (408, 429, 500, 502, 503, 504)
NETWORK_ERRORS = (urllib.error.URLError, TimeoutError, ConnectionError, ssl.SSLError, http.client.HTTPException)


def checked_package(path, version, public):
    manifest = no_reparse(path / "manifest.json")
    signature = no_reparse(path / "manifest.sig")
    require(manifest.stat().st_size <= 65536 and signature.is_file() and signature.stat().st_size == 64,
            "invalid_signature")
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


def download_release(archive, progress=lambda *_: None):
    opener = urllib.request.build_opener(ReleaseRedirect())
    tag = None
    for attempt in range(2):
        try:
            if tag is None:
                progress("checking")
                tag = release_tag(opener)
            url = f"https://github.com/{REPOSITORY}/releases/download/{tag}/webwallgl.zip"
            progress("downloading", 0)
            with opener.open(url, timeout=15) as incoming, archive.open("wb") as output:
                size = 0
                length = incoming.headers.get("Content-Length")
                declared = int(length) if length is not None else None
                require(declared is None or declared <= MAX_ARCHIVE, "package_too_large")
                total = declared if declared is not None and declared > 0 else None
                if total is not None:
                    progress("downloading", 0, total)
                reported, last_report = 0, monotonic()
                while block := incoming.read(65536):
                    size += len(block)
                    require(size <= MAX_ARCHIVE, "package_too_large")
                    if declared is not None and size > declared:
                        raise http.client.IncompleteRead(b"")
                    output.write(block)
                    now = monotonic()
                    if size - reported >= 256 * 1024 or now - last_report >= .25:
                        progress("downloading", size, total)
                        reported, last_report = size, now
                if size != reported:
                    progress("downloading", size, total)
                if declared is not None and size != declared:
                    raise http.client.IncompleteRead(b"")
            return tag.removeprefix("dynamic-wallpaper-v")
        except urllib.error.HTTPError as error:
            if error.code not in RETRYABLE_HTTP_STATUS:
                raise PackageError("wallpaper_release_unavailable") from error
        except NETWORK_ERRORS:
            pass
        if attempt == 1:
            raise PackageError("wallpaper_network_unavailable")


def command(root, version, request, emit_progress=None):
    action, public = request["operation"], request["public"]
    store = Store(root, version)
    record = store.active.get(PACKAGE_ID)

    def progress(phase, received=0, total=None):
        if emit_progress is not None:
            emit_progress({"phase": phase, "receivedBytes": received, "totalBytes": total})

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
    def install(archive, release_version=None):
        progress("verifying")
        preview = store.prepare(archive)
        staged = store.location(store.stage, preview["ticket"])
        try:
            checked = checked_package(no_reparse(staged / "payload"), version, public)
            require(release_version is None or checked["version"] == release_version, "invalid_wallpaper_package")
            if record and version_key(checked["version"]) <= version_key(record["active"]["version"]):
                require(version_key(checked["version"]) == version_key(record["active"]["version"]), "older_wallpaper_package")
                try:
                    checked_package(store.location(store.versions, record["active"]["key"]), version, public)
                except (OSError, PackageError, ValueError):
                    progress("installing")
                    store.install(preview["ticket"], repair=True)
                    return {"version": checked["version"], "updated": True}
                return {"version": record["active"]["version"], "updated": False}
            progress("installing")
            store.install(preview["ticket"])
            return {"version": checked["version"], "updated": True}
        finally:
            if staged.exists():
                shutil.rmtree(staged)

    require(action in ("download", "import") and len(public) == 128, "wallpaper_signing_unavailable")
    if action == "import":
        try:
            return install(Path(request["source"]))
        except zipfile.BadZipFile as error:
            raise PackageError("invalid_wallpaper_package") from error
    with tempfile.TemporaryDirectory() as temporary:
        archive = Path(temporary) / "webwallgl.zip"
        return install(archive, download_release(archive, progress))
