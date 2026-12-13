"""Phase 4 isolated v2 catalog experiment. Never opens the application profile."""
import argparse
from contextlib import closing, contextmanager
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import tempfile
from time import perf_counter


def encode(value):
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"), allow_nan=False)


def fixture(size):
    return dict(version=2, idHighWater=size,
                folders=[dict(id="local-folder:1", name="Fixture", path="fixture")],
                tracks=[dict(id=f"local:{i}", name=f"{i}.flac", path=f"fixture/{i}.flac",
                             artist="Artist", album="Album", duration=180000,
                             folders=["local-folder:1"], cover="", count=0, editable=False)
                        for i in range(1, size + 1)])


def save(path, value):
    temporary = path.with_suffix(".tmp")
    with temporary.open("wb") as stream:
        stream.write(encode(value).encode())
        stream.flush()
        os.fsync(stream.fileno())
    temporary.replace(path)


@contextmanager
def connect(path):
    with closing(sqlite3.connect(path)) as db:
        db.execute("PRAGMA foreign_keys=ON")
        db.execute("PRAGMA synchronous=FULL")
        yield db


def populate(db, data):
    if data["version"] != 2 or db.execute("PRAGMA user_version").fetchone()[0] != 0:
        raise ValueError("unsupported catalog")
    # The ordered JSON payload is canonical. Membership is a derived paging index.
    with db:
        db.execute("BEGIN IMMEDIATE")
        db.execute("CREATE TABLE metadata(payload TEXT NOT NULL)")
        db.execute("CREATE TABLE folder(id TEXT PRIMARY KEY NOT NULL)")
        db.execute("CREATE TABLE track(pos INTEGER PRIMARY KEY, id TEXT UNIQUE NOT NULL, payload TEXT NOT NULL)")
        db.execute("""CREATE TABLE member(folder TEXT REFERENCES folder(id), pos INTEGER REFERENCES track(pos),
                    PRIMARY KEY(folder,pos)) WITHOUT ROWID""")
        db.execute("INSERT INTO metadata VALUES(?)", (encode({k: v for k, v in data.items() if k != "tracks"}),))
        db.executemany("INSERT INTO folder VALUES(?)", ((f["id"],) for f in data["folders"]))
        db.executemany("INSERT INTO track VALUES(?,?,?)",
                       ((i, row["id"], encode(row)) for i, row in enumerate(data["tracks"])))
        db.executemany("INSERT INTO member VALUES(?,?)",
                       ((folder, i) for i, row in enumerate(data["tracks"]) for folder in dict.fromkeys(row["folders"])))
        db.execute("PRAGMA user_version=1")


def restore(db):
    if db.execute("PRAGMA user_version").fetchone()[0] != 1:
        raise ValueError("unsupported database")
    data = json.loads(db.execute("SELECT payload FROM metadata").fetchone()[0])
    data["tracks"] = [json.loads(payload) for payload, in db.execute("SELECT payload FROM track ORDER BY pos")]
    return data


def verify(db, expected):
    if db.execute("PRAGMA integrity_check").fetchall() != [("ok",)] or db.execute("PRAGMA foreign_key_check").fetchall():
        raise ValueError("broken database")
    if restore(db) != expected:
        raise ValueError("lossy export")
    ids = [(i, r["id"]) for i, r in enumerate(expected["tracks"])]
    if db.execute("SELECT pos,id FROM track ORDER BY pos").fetchall() != ids:
        raise ValueError("invalid ID index")
    members = {(f, i) for i, row in enumerate(expected["tracks"]) for f in row["folders"]}
    if set(db.execute("SELECT folder,pos FROM member")) != members:
        raise ValueError("invalid membership index")


def migrate(root):
    source = root / "catalog.json"
    backup = root / "backup.json"
    target = root / "catalog.sqlite"
    if target.exists():
        raise FileExistsError(target)
    data = json.loads(source.read_bytes())
    if data["version"] != 2:
        raise ValueError("unsupported catalog")
    if not backup.exists():
        with backup.open("xb") as stream:
            stream.write(source.read_bytes())
    if backup.read_bytes() != source.read_bytes():
        raise ValueError("backup mismatch")
    stage = root / "stage.sqlite"
    stage.unlink(missing_ok=True)
    with connect(stage) as db:
        populate(db, data)
        verify(db, data)
    stage.replace(target)


def export(root, expected, reader):
    with connect(root / "catalog.sqlite") as db:
        verify(db, expected)
        save(root / "export.json", restore(db))
    if json.loads((root / "export.json").read_bytes()) != expected:
        raise ValueError("export mismatch")
    subprocess.run([reader, "--verify-catalog"], cwd=root, check=True, timeout=60)


def exercise(root, reader):
    source = root / "catalog.json"
    data = fixture(3)
    data["idHighWater"] = 47
    data["folders"].append(dict(id="local-folder:4", name="中文 空格", path="fixture/中文 空格"))
    data["tracks"][0]["folders"].append("local-folder:4")
    data["tracks"][0]["extra"] = {"artist": "测试"}
    data["tracks"].reverse()
    save(source, dict(data, version=3))
    try:
        migrate(root)
        raise AssertionError("future version accepted")
    except ValueError:
        assert not (root / "catalog.sqlite").exists()
    save(source, data)
    original = source.read_bytes()
    for invalid in (dict(data, tracks=data["tracks"] * 2), dict(data, folders=[])):
        with connect(root / "invalid.sqlite") as db:
            try:
                populate(db, invalid)
                raise AssertionError("invalid reference or duplicate ID accepted")
            except sqlite3.IntegrityError:
                assert not db.execute("SELECT name FROM sqlite_master").fetchall()
    with connect(root / "stage.sqlite") as db:
        db.execute("PRAGMA max_page_count=2")
        try:
            populate(db, data)
            raise AssertionError("storage limit not exercised")
        except sqlite3.OperationalError as error:
            assert error.sqlite_errorcode == sqlite3.SQLITE_FULL
    assert not (root / "catalog.sqlite").exists() and source.read_bytes() == original
    migrate(root)
    try:
        migrate(root)
        raise AssertionError("overwrote active database")
    except FileExistsError:
        pass
    target = root / "catalog.sqlite"
    # Verify the frozen source backup with the previous-format reader too.
    (root / "export.json").write_bytes((root / "backup.json").read_bytes())
    subprocess.run([reader, "--verify-catalog"], cwd=root, check=True, timeout=60)
    # Closing an uncommitted writer simulates interruption before commit.
    with connect(target) as db:
        db.execute("DELETE FROM member")
    with connect(target) as db:
        verify(db, data)
        data["tracks"][0]["artist"] = "更新"
        with db:
            db.execute("UPDATE track SET payload=? WHERE pos=0", (encode(data["tracks"][0]),))
    export(root, data, reader)
    assert original == source.read_bytes() == (root / "backup.json").read_bytes()
    previous = (root / "export.json").read_bytes()
    with connect(target) as db:
        db.execute("PRAGMA user_version=2")
    for failure in (ValueError, sqlite3.DatabaseError):
        try:
            export(root, data, reader)
            raise AssertionError("invalid database exported")
        except failure:
            assert (root / "export.json").read_bytes() == previous
        target.write_bytes(b"corrupt")


def measure(action, repeats=3):
    samples = []
    for i in range(repeats + 1):
        start = perf_counter()
        action()
        if i:
            samples.append((perf_counter() - start) * 1000)
    return samples


def benchmark(root, size, reader):
    data = fixture(size)
    source = root / "catalog.json"
    target = root / "catalog.sqlite"
    result = {"tracks": size}
    result["jsonWriteMs"] = measure(lambda: save(source, data))
    result["jsonBytes"] = source.stat().st_size
    result["jsonLoadMs"] = measure(lambda: json.loads(source.read_bytes()))

    def change_json():
        data["tracks"][-1]["duration"] += 1
        save(source, data)

    duration = data["tracks"][-1]["duration"]
    result["jsonEditMs"] = measure(change_json, 5)
    data["tracks"][-1]["duration"] = duration

    def write():
        target.unlink(missing_ok=True)
        with connect(target) as db:
            populate(db, data)

    result["sqliteImportMs"] = measure(write)
    result["sqliteBytes"] = target.stat().st_size
    with connect(target) as db:
        result["sqliteLoadMs"] = measure(lambda: restore(db))
        last = data["tracks"][-1]

        def lookup():
            row = db.execute("SELECT payload FROM track WHERE id=?", (last["id"],)).fetchone()
            assert json.loads(row[0]) == last

        def page():
            rows = db.execute("""SELECT payload FROM member JOIN track USING(pos)
                               WHERE folder=? AND pos>=? ORDER BY pos LIMIT 50""", ("local-folder:1", size - 50))
            assert [json.loads(row[0]) for row in rows] == data["tracks"][-50:]

        def change():
            last["duration"] += 1
            with db:
                db.execute("UPDATE track SET payload=? WHERE id=?", (encode(last), last["id"]))

        result["sqliteLookupMs"] = measure(lookup, 20)
        result["sqlitePageMs"] = measure(page, 20)
        result["sqliteEditMs"] = measure(change, 5)
    export(root, data, reader)
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--reader", type=Path, default=Path("build/cef-msvc/Release/library-interface.exe"))
    parser.add_argument("--benchmark", action="store_true")
    args = parser.parse_args()
    if not __debug__:
        raise RuntimeError("Run with assertions enabled")
    reader = args.reader.resolve(strict=True)
    with tempfile.TemporaryDirectory(prefix="musxi-storage-") as temp:
        exercise(Path(temp), reader)
    results = []
    if args.benchmark:
        for count in (10000, 50000, 100000):
            with tempfile.TemporaryDirectory(prefix="musxi-storage-") as temp:
                results.append(benchmark(Path(temp), count, reader))
    print(json.dumps(dict(sqlite=sqlite3.sqlite_version, migration="passed", results=results), indent=2))
