"""Build the static page sample without a worker or third-party dependencies."""
import hashlib
import json
from pathlib import Path
import sys
import zipfile


def build(output):
    data = Path(__file__).with_name("page.json").read_bytes()
    manifest = {
        "schemaVersion": 1, "id": "org.example.listening", "name": "听歌手记",
        "version": "1.1.0", "minHostVersion": "0.7.1", "permissions": ["ui.page", "ui.menu", "ui.toolbar", "playback.events"],
        "points": [{"type": "ExtensionPage", "version": 1, "entry": "page.json"}],
        "files": [{"path": "page.json", "size": len(data), "sha256": hashlib.sha256(data).hexdigest()}],
    }
    output.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED) as archive:
        archive.writestr("manifest.json", json.dumps(manifest, ensure_ascii=False))
        archive.writestr("page.json", data)


if __name__ == "__main__":
    build(Path(sys.argv[1]) if len(sys.argv) > 1 else Path("build/listening-page.zip"))
