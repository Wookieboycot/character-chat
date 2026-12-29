"""Checks that hold for every version. Fails when the code breaks a privacy or safety rule."""
import re
import subprocess
import sys
from pathlib import Path

root = Path(__file__).parent.parent
problems = []
source = root / "app/src/main"
for f in source.rglob("*.kt"):
    text = f.read_text(encoding="utf-8")
    if f.name != "Net.kt" and re.search(r"openConnection|\bSocket\(|WebView|okhttp|HttpClient|DownloadManager", text):
        problems.append(f"{f.name} connects to the internet without going through Net.kt")
    if re.search(r"\bLog\.[a-z]+\(|println\(|printStackTrace", text):
        problems.append(f"{f.name} writes to the phone's log, where chats could show up")
manifest = (source / "AndroidManifest.xml").read_text(encoding="utf-8")
allowed = {"INTERNET", "ACCESS_NETWORK_STATE", "POST_NOTIFICATIONS", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_DATA_SYNC",
           "FOREGROUND_SERVICE_SPECIAL_USE", "REQUEST_INSTALL_PACKAGES", "RECEIVE_BOOT_COMPLETED",
           "READ_CALENDAR", "ACTIVITY_RECOGNITION", "USE_BIOMETRIC", "RECORD_AUDIO", "PACKAGE_USAGE_STATS"}
for p in set(re.findall(r'uses-permission android:name="android\.permission\.(\w+)"', manifest)) - allowed:
    problems.append(f"The app asks for a new permission: {p}")
for rule in ('android:allowBackup="false"', 'android:usesCleartextTraffic="false"'):
    if rule not in manifest:
        problems.append(f"The manifest needs {rule}")
if manifest.count('android:exported="true"') != 1:
    problems.append("Only the first screen may be open to other apps")
for f in (root / ".github/workflows").glob("*.yml"):
    for use in re.findall(r"uses:\s*(\S+)", f.read_text(encoding="utf-8")):
        if not re.search(r"@[0-9a-f]{40}$", use):
            problems.append(f"{f.name}: {use} isn't fixed to an exact version")
bad = re.compile(r"\.(gguf|part|db|pfx|p12|jks|keystore|b64|apk|backup)$", re.I)
for name in subprocess.run(["git", "ls-files"], cwd=root, capture_output=True, text=True, check=True).stdout.splitlines():
    if bad.search(name) or Path(name).name == "CLAUDE.md":
        problems.append(f"{name} must not be in the repository")
print("\n".join(problems) or "Source checks passed")
sys.exit(bool(problems))
