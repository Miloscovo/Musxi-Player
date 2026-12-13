"""Trusted local package manager. Package payloads are data until a runtime verifies them."""
import ctypes
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import struct
import sys
import uuid
import zipfile

MAX_ARCHIVE = 32 * 1024 * 1024
MAX_FILE = 16 * 1024 * 1024
MAX_TOTAL = 64 * 1024 * 1024
MAX_ENTRIES = 512
ID = re.compile(r"[a-z][a-z0-9-]{0,31}(?:\.[a-z][a-z0-9-]{0,31})+")
KEY = re.compile(r"[0-9a-f]{32}")
PART = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,63}")
RESERVED = re.compile(r"CON|PRN|AUX|NUL|COM[0-9]|LPT[0-9]", re.I)
VERSION = re.compile(r"(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})\.(0|[1-9]\d{0,8})(?:-([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?(?:\+([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?", re.ASCII)
LABEL = re.compile(r"[A-Za-z][A-Za-z0-9_.-]{0,79}")
PACKAGE_FIELDS = ("id", "name", "version", "permissions")
MUSIC_REQUIRED = {"search", "listCollections", "listTracks", "resolveAudio"}
MUSIC_OPTIONAL = {"auth", "favorites", "playlistWrite", "lyrics"}
DNS_LABEL = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")


class PackageError(Exception):
    pass


def require(condition, code="invalid_package"):
    if not condition:
        raise PackageError(code)


def verify_signature(raw, signature, public):
    require(len(signature) == 64 and re.fullmatch(r"[0-9a-fA-F]{128}", public), "invalid_signature")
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


def version_key(value):
    match = VERSION.fullmatch(value) if isinstance(value, str) and len(value) <= 64 else None
    require(match)
    suffix = match[4].split(".") if match[4] else []
    require(all(not part.isdigit() or part == "0" or part[0] != "0" for part in suffix))
    return (*map(int, match.groups()[:3]), not suffix,
            tuple((0, int(part)) if part.isdigit() else (1, part) for part in suffix))


def package_id(value):
    require(isinstance(value, str) and len(value) <= 95 and ID.fullmatch(value)
            and not value.startswith("musxi."), "invalid_extension_id")
    return value


def file_path(value):
    require(isinstance(value, str) and len(value) <= 120)
    parts = value.split("/")
    require(all(PART.fullmatch(part) and not part.endswith(".") and not RESERVED.fullmatch(part.split(".")[0])
                for part in parts))
    return value


def strict_json(raw):
    def object_pairs(pairs):
        result = {}
        for key, value in pairs:
            require(key not in result)
            result[key] = value
        return result
    return json.loads(raw.decode("utf-8"), object_pairs_hook=object_pairs,
                      parse_constant=lambda _: require(False))


def music_source(manifest):
    # Draft points without an explicit runtime remain management-only.
    points = [point for point in manifest["points"] if point["type"] == "MusicSourceProvider"
              and point["version"] == 1 and "runtime" in point]
    if not points:
        return None
    require(len(points) == 1, "invalid_music_source")
    point = points[0]
    require(point["runtime"] == "win32-x64" and point["entry"].lower().endswith(".exe"), "invalid_music_source")
    capabilities = point.get("capabilities")
    require(isinstance(capabilities, list) and all(isinstance(value, str) for value in capabilities),
            "invalid_music_source")
    names = set(capabilities)
    require(len(names) == len(capabilities) and MUSIC_REQUIRED <= names <= MUSIC_REQUIRED | MUSIC_OPTIONAL,
            "invalid_music_source")
    network = point.get("network", {})
    require(isinstance(network, dict) and network.keys() <= {"apiHosts", "audioHosts", "operations"}, "invalid_music_source")
    hosts = {}
    for kind in ("apiHosts", "audioHosts"):
        allowed = network.get(kind, [])
        require(isinstance(allowed, list) and len(allowed) <= 16 and all(
            isinstance(host, str) and len(host) <= 253 and "." in host
            and any(ch.isalpha() for ch in host.rsplit(".", 1)[1])
            and all(DNS_LABEL.fullmatch(label) for label in host.split(".")) for host in allowed),
            "invalid_music_source")
        require(len(set(allowed)) == len(allowed), "invalid_music_source")
        hosts[kind] = allowed
    operations = network.get("operations", {})
    require(isinstance(operations, dict) and len(operations) <= 16, "invalid_music_source")
    for name, operation in operations.items():
        require(LABEL.fullmatch(name) and isinstance(operation, dict) and operation.keys() <= {
            "host", "path", "queryKeys", "bodyKeys", "responseFields", "authenticated"},
            "invalid_music_source")
        require(operation.get("host") in hosts["apiHosts"], "invalid_music_source")
        path = operation.get("path")
        require(isinstance(path, str) and len(path) <= 1024 and path.startswith("/")
                and not path.startswith("//") and all(33 <= ord(ch) <= 126 and ch not in "?#\\" for ch in path),
                "invalid_music_source")
        for field in ("queryKeys", "bodyKeys", "responseFields"):
            keys = operation.get(field, [])
            require(isinstance(keys, list) and len(keys) <= 24 and all(
                isinstance(key, str) and LABEL.fullmatch(key) for key in keys), "invalid_music_source")
            require(len(set(keys)) == len(keys), "invalid_music_source")
        require(not operation.get("bodyKeys") or names & {"favorites", "playlistWrite"}, "invalid_music_source")
        require(type(operation.get("authenticated", False)) is bool
                and (not operation.get("authenticated") or "auth" in names), "invalid_music_source")
    auth_hosts = {operation["host"] for operation in operations.values() if operation.get("authenticated")}
    require(len(auth_hosts) == int("auth" in names), "invalid_music_source")
    if auth_hosts:
        hosts["authHost"] = next(iter(auth_hosts))
    return {"capabilities": capabilities, "operations": operations, **hosts}


def manifest_data(raw, host_version):
    data = strict_json(raw)
    require(isinstance(data, dict) and type(data.get("schemaVersion")) is int and data["schemaVersion"] == 1)
    package_id(data.get("id"))
    version_key(data.get("version"))
    require(version_key(data.get("minHostVersion")) <= version_key(host_version), "requires_newer_host")
    name = data.get("name")
    require(isinstance(name, str) and 0 < len(name.strip()) <= 100 and all(c.isprintable() for c in name))
    permissions = data.get("permissions")
    require(isinstance(permissions, list) and len(permissions) <= 24
            and all(isinstance(p, str) and LABEL.fullmatch(p) for p in permissions)
            and len(set(permissions)) == len(permissions))
    files = data.get("files")
    require(isinstance(files, list) and 0 < len(files) < MAX_ENTRIES)
    declared = {}
    for item in files:
        require(isinstance(item, dict))
        path = file_path(item.get("path"))
        require(path.lower() not in {"manifest.json", "manifest.sig"}
                and path.lower() not in declared and type(item.get("size")) is int
                and 0 <= item["size"] <= MAX_FILE and isinstance(item.get("sha256"), str)
                and re.fullmatch(r"[0-9a-f]{64}", item["sha256"]))
        declared[path.lower()] = item
    points = data.get("points")
    require(isinstance(points, list) and len(points) <= 16)
    for point in points:
        require(isinstance(point, dict) and isinstance(point.get("type"), str) and LABEL.fullmatch(point["type"])
                and type(point.get("version")) is int and 0 < point["version"] <= 65535)
        entry = file_path(point.get("entry"))
        require(entry.lower() in declared and declared[entry.lower()]["path"] == entry)
    require(sum(item["size"] for item in files) <= MAX_TOTAL, "package_too_large")
    music_source(data)
    return data, declared


def unpack(source, destination, host_version):
    with source.open("rb") as archive:
        require(os.fstat(archive.fileno()).st_size <= MAX_ARCHIVE, "package_too_large")
        with zipfile.ZipFile(archive) as package:
            entries = package.infolist()
            require(0 < len(entries) <= MAX_ENTRIES)
            paths = {}
            spellings = {}
            for info in entries:
                require(info.orig_filename == info.filename and not info.is_dir()
                        and not info.flag_bits & 1 and info.compress_type in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED)
                        and stat.S_IFMT(info.external_attr >> 16) in (0, stat.S_IFREG)
                        and not info.external_attr & 0x410 and info.file_size <= MAX_FILE)
                name = file_path(info.filename)
                require(name.lower() not in paths)
                paths[name.lower()] = info
                parts = name.split("/")
                for index in range(1, len(parts) + 1):
                    prefix = "/".join(parts[:index])
                    require(spellings.setdefault(prefix.lower(), prefix) == prefix)
            require(all("/".join(name.split("/")[:i]) not in paths
                        for name in paths for i in range(1, len(name.split("/")))))
            manifest = paths.get("manifest.json")
            require(manifest is not None and manifest.filename == "manifest.json" and manifest.file_size <= 64 * 1024)
            raw = package.read(manifest)
            data, declared = manifest_data(raw, host_version)
            signature = paths.get("manifest.sig")
            if signature:
                require(signature.filename == "manifest.sig")
            require(set(paths) - {"manifest.json", "manifest.sig"} == set(declared))
            for folded, item in declared.items():
                info = paths[folded]
                require(info.filename == item["path"] and info.file_size == item["size"])
                target = destination / item["path"]
                target.parent.mkdir(parents=True, exist_ok=True)
                digest = hashlib.sha256()
                size = 0
                with package.open(info) as stream, target.open("xb") as output:
                    while block := stream.read(64 * 1024):
                        size += len(block)
                        require(size <= item["size"])
                        digest.update(block)
                        output.write(block)
                require(size == item["size"] and digest.hexdigest() == item["sha256"], "digest_mismatch")
            (destination / "manifest.json").write_bytes(raw)
            if signature and signature.file_size == 64:
                (destination / "manifest.sig").write_bytes(package.read(signature))
            return data, hashlib.sha256(raw).hexdigest()


def no_reparse(path):
    try:
        attrs = path.lstat().st_file_attributes if os.name == "nt" else 0
    except FileNotFoundError:
        return path
    require(not attrs & stat.FILE_ATTRIBUTE_REPARSE_POINT and not path.is_symlink(), "storage_conflict")
    return path


def atomic_json(path, value):
    temp = path.with_name(uuid.uuid4().hex + ".tmp")
    try:
        with temp.open("x", encoding="utf-8") as out:
            json.dump(value, out, ensure_ascii=False, separators=(",", ":"))
            out.flush()
            os.fsync(out.fileno())
        os.replace(temp, path)
    finally:
        temp.unlink(missing_ok=True)


def read_signature_input(path, limit):
    with no_reparse(path).open("rb") as stream:
        info = os.fstat(stream.fileno())
        require(stat.S_ISREG(info.st_mode) and info.st_size <= limit)
        data = stream.read(limit + 1)
    require(len(data) <= limit)
    return data


class Store:
    def __init__(self, root, version, trusted_publishers=(), music_publishers=()):
        self.root = no_reparse(root)
        self.version = version
        self.trusted_publishers = trusted_publishers
        self.music_publishers = music_publishers
        self.stage = no_reparse(root / "staging")
        self.versions = no_reparse(root / "versions")
        self.registry = no_reparse(root / "registry.json")
        self.active = self.read(self.registry) if self.registry.exists() else {}
        require(isinstance(self.active, dict) and len(self.active) <= 128, "storage_conflict")
        for id_, record in self.active.items():
            package_id(id_)
            require(isinstance(record, dict) and isinstance(record.get("active"), dict), "storage_conflict")
            for item in (record["active"], record.get("previous")):
                if item is not None:
                    require(isinstance(item, dict) and item.get("id") == id_, "storage_conflict")
                    self.location(self.versions, item.get("key"))

    def read(self, path):
        path = no_reparse(path)
        require(path.stat().st_size <= 1024 * 1024, "storage_conflict")
        return strict_json(path.read_bytes())

    def location(self, parent, key):
        require(isinstance(key, str) and KEY.fullmatch(key), "package_not_found")
        return no_reparse(parent / key)

    def clean(self, parent, keep=()):
        if parent.exists():
            for path in parent.iterdir():
                if KEY.fullmatch(path.name) and path.name not in keep:
                    shutil.rmtree(no_reparse(path))

    def summary(self, item, directory, publishers=None):
        summary = {key: item[key] for key in PACKAGE_FIELDS}
        unverified = summary | {"source": "unverified"}
        publishers = self.trusted_publishers if publishers is None else publishers
        if not publishers:
            return unverified
        try:
            directory = no_reparse(directory)
            signature = read_signature_input(directory / "manifest.sig", 64)
            require(len(signature) == 64)
            raw = read_signature_input(directory / "manifest.json", 64 * 1024)
            require(hashlib.sha256(raw).hexdigest() == item.get("digest"))
            manifest = strict_json(raw)
            require(isinstance(manifest, dict) and all(manifest.get(key) == value for key, value in summary.items()))
        except (OSError, ValueError, PackageError):
            return unverified
        for publisher in publishers:
            try:
                verify_signature(raw, signature, publisher["publicKey"])
            except (OSError, ValueError, PackageError):
                continue
            return summary | {"source": "verified", "publisher": publisher["name"]}
        return unverified

    def page(self, item, directory):
        # Only the active installation can supply static data. Never expose its path.
        if "ui.page" not in item["permissions"]:
            return None
        try:
            raw = read_signature_input(no_reparse(directory) / "manifest.json", 64 * 1024)
            require(hashlib.sha256(raw).hexdigest() == item["digest"])
            manifest, declared = manifest_data(raw, self.version)
            require(all(manifest[key] == item[key] for key in PACKAGE_FIELDS))
            points = [point for point in manifest["points"] if point["type"] == "ExtensionPage"]
            require(len(points) == 1 and points[0]["version"] == 1)
            entry = points[0]["entry"]
            require(entry.endswith(".json"))
            file = declared[entry.lower()]
            path = directory
            for part in entry.split("/"):
                path = no_reparse(path / part)
            payload = read_signature_input(path, 4096)
            require(len(payload) == file["size"] and hashlib.sha256(payload).hexdigest() == file["sha256"])
            page = strict_json(payload)
            require(isinstance(page, dict) and set(page) == {"version", "required", "optional", "rows"})
            require(type(page["version"]) is int and page["version"] == 1)
            for key in ("required", "optional"):
                caps = page[key]
                require(isinstance(caps, list) and len(caps) <= 8 and all(
                    isinstance(cap, str) and LABEL.fullmatch(cap) for cap in caps))
            rows = page["rows"]
            require(isinstance(rows, list) and 0 < len(rows) <= 24)
            for row in rows:
                require(isinstance(row, dict) and set(row) == {"title", "detail"})
                for key, limit in (("title", 64), ("detail", 160)):
                    text = row[key]
                    require(isinstance(text, str) and text.strip() and len(text) <= limit and text.isprintable())
            return page
        except (OSError, ValueError, TypeError, KeyError, RecursionError, PackageError):
            return None

    def snapshot(self):
        rows = []
        for _, record in sorted(self.active.items()):
            item = record["active"]
            directory = self.versions / item["key"]
            row = {"package": self.summary(item, directory),
                   "previous": (record.get("previous") or {}).get("version")}
            page = self.page(item, directory)
            if page is not None:
                activation = record.get("activation", item["key"])
                if isinstance(activation, str) and KEY.fullmatch(activation):
                    # Separate from music source approval. Rollback rotates activation.
                    identity = ["page-v1", activation, item["digest"], row["package"].get("publisher")]
                    row["pageIdentity"] = hashlib.sha256(json.dumps(identity).encode()).hexdigest()
                    row["page"] = page
            rows.append(row)
        return rows

    def music_sources(self):
        result = []
        for _, record in sorted(self.active.items()):
            item = record["active"]
            try:
                directory = self.location(self.versions, item["key"])
                raw = read_signature_input(directory / "manifest.json", 64 * 1024)
                require(hashlib.sha256(raw).hexdigest() == item.get("digest"))
                manifest, _ = manifest_data(raw, self.version)
                require(all(manifest[key] == item[key] for key in PACKAGE_FIELDS))
                source = music_source(manifest)
                if source is None:
                    continue
                activation = record.get("activation", item["key"])
                require(isinstance(activation, str) and KEY.fullmatch(activation))
                signature_path = no_reparse(directory / "manifest.sig")
                signature = read_signature_input(signature_path, 64) if signature_path.exists() else b""
                summary = self.summary(item, directory, self.music_publishers)
                identity = bytes.fromhex(activation + item["digest"]) + signature
                identity += summary.get("publisher", "").encode("utf-8")
                del source["operations"]
                result.append(summary | source | {"approval": hashlib.sha256(identity).hexdigest()})
            except (OSError, ValueError, TypeError, KeyError, PackageError):
                continue
        return result

    def music_source_runtime(self, id_, approval):
        id_ = package_id(id_)
        descriptor = next((source for source in self.music_sources() if source["id"] == id_), None)
        require(descriptor is not None and descriptor["approval"] == approval, "music_source_changed")
        item = self.active[id_]["active"]
        directory = self.location(self.versions, item["key"])
        raw = read_signature_input(directory / "manifest.json", 64 * 1024)
        require(hashlib.sha256(raw).hexdigest() == item["digest"], "digest_mismatch")
        manifest, declared = manifest_data(raw, self.version)
        point = next(p for p in manifest["points"] if p["type"] == "MusicSourceProvider"
                     and p["version"] == 1 and "runtime" in p)
        for record in declared.values():
            path = directory
            for part in record["path"].split("/"):
                path = no_reparse(path / part)
            with path.open("rb") as payload:
                require(os.fstat(payload.fileno()).st_size == record["size"], "digest_mismatch")
                digest = hashlib.sha256()
                remaining = record["size"]
                while remaining:
                    block = payload.read(min(64 * 1024, remaining))
                    require(bool(block), "digest_mismatch")
                    digest.update(block)
                    remaining -= len(block)
                require(not payload.read(1) and digest.hexdigest() == record["sha256"], "digest_mismatch")
        entry = point["entry"]
        return descriptor | {"key": item["key"], "entry": entry, "sha256": declared[entry.lower()]["sha256"],
                             "size": declared[entry.lower()]["size"], **music_source(manifest)}

    def prepare(self, source):
        self.stage.mkdir(parents=True, exist_ok=True)
        self.clean(self.stage)
        ticket = uuid.uuid4().hex
        path = self.location(self.stage, ticket)
        path.mkdir()
        try:
            data, digest = unpack(no_reparse(source), path / "payload", self.version)
            item = {key: data[key] for key in PACKAGE_FIELDS}
            item.update(key=ticket, digest=digest)
            old = self.active.get(item["id"], {}).get("active")
            if old and old["version"] == item["version"]:
                require(old["digest"] == digest, "version_conflict")
            atomic_json(path / "record.json", item)
            return {"ticket": ticket, "package": self.summary(item, path / "payload"),
                    "current": old["version"] if old else None,
                    "downgrade": bool(old and version_key(item["version"]) < version_key(old["version"])),
                    "addedPermissions": sorted(set(item["permissions"]) - set(old["permissions"] if old else []))}
        except Exception:
            shutil.rmtree(path, ignore_errors=True)
            raise

    def collect_versions(self):
        referenced = {record[slot]["key"] for record in self.active.values()
                      for slot in ("active", "previous") if slot in record}
        self.clean(self.versions, referenced)

    def install(self, ticket, repair=False):
        stage = self.location(self.stage, ticket)
        item = self.read(stage / "record.json")
        id_ = package_id(item["id"])
        require(item["key"] == ticket, "storage_conflict")
        old = self.active.get(id_, {}).get("active")
        if old and old["version"] == item["version"]:
            require(old["digest"] == item["digest"], "version_conflict")
            if not repair and self.summary(item, stage / "payload")["source"] == "verified":
                repair = self.summary(old, self.versions / old["key"])["source"] != "verified"
            if not repair:
                shutil.rmtree(stage)
                return
        require(old or len(self.active) < 128, "package_limit")
        self.versions.mkdir(exist_ok=True)
        os.rename(no_reparse(stage / "payload"), self.location(self.versions, ticket))
        previous = self.active.get(id_, {}).get("previous") if repair else old
        self.active[id_] = {"active": item}
        if previous:
            self.active[id_]["previous"] = previous
        atomic_json(self.registry, self.active)
        self.clean(self.stage)
        self.collect_versions()

    def change(self, operation, id_, keep_data=True):
        record = self.active.get(package_id(id_))
        require(record is not None, "package_not_found")
        if operation == "rollback":
            require("previous" in record, "package_not_found")
            record["active"], record["previous"] = record["previous"], record["active"]
            require(self.location(self.versions, record["active"]["key"]).is_dir(), "package_not_found")
            record["activation"] = uuid.uuid4().hex
        else:
            del self.active[id_]
        atomic_json(self.registry, self.active)
        if operation == "remove" and not keep_data:
            path = no_reparse(no_reparse(self.root / "data") / id_)
            if path.exists():
                shutil.rmtree(path)
        self.collect_versions()


def write_reply(reply):
    sys.stdout.buffer.write(json.dumps(reply, ensure_ascii=False).encode("utf-8") + b"\n")
    sys.stdout.buffer.flush()


def main():
    request = strict_json(sys.stdin.buffer.readline(32768))
    if "officialWallpaper" in request:
        sys.path.insert(0, str(Path(__file__).resolve().parent))
        sys.modules["extension_packages"] = sys.modules[__name__]
        from webwallgl_package import command
        emit_progress = None
        if request["operation"] == "download" and request.get("reportProgress") is True:
            def emit_progress(progress):
                write_reply({"progress": progress})
        return command(Path(sys.argv[1]), sys.argv[2], request, emit_progress)
    store = Store(Path(sys.argv[1]), sys.argv[2], request.get("trustedPublishers", []), request.get("musicPublishers", []))
    operation = request["operation"]
    if operation == "prepare":
        return store.prepare(Path(request["source"]))
    if operation == "musicSources":
        return store.music_sources()
    if operation == "musicSourceRuntime":
        return store.music_source_runtime(request["id"], request["approval"])
    if operation == "cleanup":
        store.clean(store.stage)
        store.collect_versions()
    elif operation == "cancel":
        shutil.rmtree(store.location(store.stage, request["ticket"]), ignore_errors=True)
    elif operation == "install":
        store.install(request["ticket"])
    elif operation in ("rollback", "remove"):
        store.change(operation, request["id"], request.get("keepData", True))
    else:
        require(operation == "list", "invalid_operation")
    packages = store.snapshot()
    if request.get("includeMusicSources") is True:
        return {"packages": packages, "musicSources": store.music_sources()}
    return packages


if __name__ == "__main__":
    try:
        reply = {"ok": True, "result": main()}
    except PackageError as error:
        reply = {"ok": False, "error": str(error)}
    except (OSError, ValueError, TypeError, KeyError, RuntimeError, zipfile.BadZipFile):
        reply = {"ok": False, "error": "package_or_storage_error"}
    write_reply(reply)
