import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile

probe, app, worker = map(Path, sys.argv[1:])
with tempfile.TemporaryDirectory(prefix="Musxi.MusicSourceTest.") as temporary:
    root = Path(temporary)
    profile = root / "profile"
    profile.mkdir()
    archive = root / "synthetic.zip"
    image = worker.read_bytes()
    manifest = {
        "schemaVersion": 1, "id": "org.example.synthetic", "name": "Synthetic audio", "version": "1.0.0",
        "minHostVersion": "0.0.0", "permissions": [],
        "points": [{
            "type": "MusicSourceProvider", "version": 1, "entry": "provider.exe", "runtime": "win32-x64",
            "capabilities": ["search", "listCollections", "listTracks", "resolveAudio", "auth"],
            "network": {
                "audioHosts": ["audio.example.test"], "apiHosts": ["catalog.example.test", "public.example.test"],
                "operations": {
                    "catalog.read": {"host": "catalog.example.test", "path": "/catalog", "responseFields": ["items"],
                                     "authenticated": True},
                    "catalog.denied": {"host": "catalog.example.test", "path": "/denied", "responseFields": ["items"]},
                },
            },
        }],
        "files": [{"path": "provider.exe", "size": len(image), "sha256": hashlib.sha256(image).hexdigest()}],
    }
    with zipfile.ZipFile(archive, "w", zipfile.ZIP_DEFLATED) as package:
        package.writestr("manifest.json", json.dumps(manifest))
        package.writestr("provider.exe", image)
    subprocess.run([str(probe), str(profile), str(app), str(archive)], check=True, timeout=45)
