"""Makes the small file that tells the app about a new version. Usage: update_file.py <app.apk> <update.json>"""
import hashlib
import json
import re
import sys
from pathlib import Path

root = Path(__file__).parent.parent
apk = Path(sys.argv[1]).read_bytes()
name = (root / "version.txt").read_text().strip()
major, minor, patch = map(int, name.split("."))
part = re.search(rf"^## {re.escape(name)}\n(.+?)(?=^## |\Z)", (root / "CHANGES.md").read_text(encoding="utf-8"), re.M | re.S)
notes = re.findall(r"^- (.+)$", part[1], re.M) if part else []
if not notes:
    sys.exit(f"CHANGES.md has no notes for {name}")
Path(sys.argv[2]).write_text(json.dumps({
    "versionCode": major * 10000 + minor * 100 + patch, "versionName": name, "sha256": hashlib.sha256(apk).hexdigest(),
    "size": len(apk), "notes": notes}, indent=2) + "\n", encoding="utf-8")
