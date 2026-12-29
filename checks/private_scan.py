"""Looks for personal details and secrets before anything is uploaded or published.

  python checks/private_scan.py              the files and the whole history
  python checks/private_scan.py app.apk      a finished app, before it is published

The words to look for are in private/words.txt, one on each line. That file stays on this computer and is never uploaded.
Matches are shown by their place and line number in the list, so the words themselves don't end up in a log.
"""
import getpass
import re
import subprocess
import sys
import zipfile
from pathlib import Path

root = Path(__file__).parent.parent
listed = root / "private/words.txt"
if not listed.exists():
    sys.exit("Make private/words.txt first, with your name, email, workplace, city and PC username, one on each line")
words = [w.strip() for w in listed.read_text(encoding="utf-8").splitlines() if len(w.strip()) > 2 and not w.startswith("#")]
if not words:
    sys.exit("private/words.txt is empty")
user = getpass.getuser()
if len(user) > 3 and user.lower() not in ("root", "user", "admin", "administrator"):
    words.append(user)
rules = [(f"line {i + 1} of your list", re.compile(rb"(?<![a-z0-9])" + re.escape(w.lower().encode()) + rb"(?![a-z0-9])", re.I)) for i, w in enumerate(words)]
# Windows and Android also store text with two bytes for each letter.
rules += [(f"line {i + 1} of your list", re.compile(re.escape(w.encode("utf-16-le")), re.I)) for i, w in enumerate(words)]
rules += [
    ("a private key", re.compile(rb"-----BEGIN [A-Z ]*PRIVATE KEY-----")),
    ("an access token", re.compile(rb"\b(gh[pousr]_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|hf_[A-Za-z0-9]{30,}|sk-[A-Za-z0-9_-]{30,}|AKIA[0-9A-Z]{16})\b")),
    ("a folder path from a PC", re.compile(rb"[A-Za-z]:\\+Users\\+[A-Za-z0-9]|/home/(?!runner)[a-z][a-z0-9_-]+/|/Users/[A-Za-z0-9]")),
]
found = []


def look(place, data):
    for what, rule in rules:
        if rule.search(data):
            found.append(f"{place}: {what}")


def git(*a):
    return subprocess.run(["git", *a], cwd=root, capture_output=True, check=True).stdout


if len(sys.argv) > 1:
    look("the raw file", Path(sys.argv[1]).read_bytes())
    with zipfile.ZipFile(sys.argv[1]) as z:
        for n in z.namelist():
            look(n, z.read(n))
else:
    for n in git("ls-files", "--cached", "--others", "--exclude-standard", "-z").decode().split("\0"):
        f = root / n
        if n and f.is_file() and n != "checks/private_scan.py":
            look(n, n.encode() + b"\n" + f.read_bytes())
    if subprocess.run(["git", "rev-parse", "-q", "--verify", "HEAD"], cwd=root, capture_output=True).returncode == 0:
        for c in git("log", "--all", "--format=%H").decode().split():
            head = git("show", "-s", "--format=%an <%ae> %cn <%ce> %aI %cI%n%B", c)
            look(f"commit {c[:8]}", head)
            if not re.search(rb"^Wookieboycot <\d+\+Wookieboycot@users\.noreply\.github\.com> (Wookieboycot|GitHub) <[^>]*noreply[^>]*> \S+(Z|\+00:00) \S+(Z|\+00:00)", head):
                found.append(f"commit {c[:8]}: a name, email or time zone that isn't the private one")
            look(f"changes in {c[:8]}", git("show", "--format=", c, "--", ".", ":!checks/private_scan.py"))
print("\n".join(sorted(set(found))) or "Nothing personal was found")
sys.exit(bool(found))
