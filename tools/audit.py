"""Offline release checks. Report locations and rule names, never matched secrets."""
from pathlib import Path
import hashlib
import re
import subprocess
import sys
import zipfile

RULES = {
    "home": rb"(?i)(?:[A-Z]:[\\/]+Users[\\/]|/(?:home|Users)/[a-z][\w.-]+/|/data/user/\d+/\w+/files/)",
    "credentials": rb"(?i)(?:-----BEGIN (?:RSA |OPENSSH |EC )?PRIVATE KEY-----|github_pat_[\w]{35,}|gh[pousr]_[\w]{30,}|AKIA[A-Z0-9]{16}|AIza[\w-]{35}|(?:password|api[_-]?key|token)\s*[:=]\s*['" + b'"' + rb"][\w/+=-]{9,})",
    "device": rb"(?i)(?<![a-z0-9])(?:RMX\d{4}|[0-9]{15}|[0-9a-f]{2}(?::[0-9a-f]{2}){5})(?![a-z0-9])",
    "private network": rb"(?<![\d.])(?:10|192\.168|172\.(?:1[6-9]|2\d|3[01]))(?:\.\d{1,3}){2,3}(?![\d.])",
    "private contact": rb"(?:tg://user\?id=\d+|https?://t\.me/[A-Za-z0-9_]+)",
}
FORBIDDEN = re.compile(r"(?i)(?:^|/)(?:private|\.gradle|\.idea|build|dumps?|secrets?)(?:/|$)|(?:\.apk|\.idsig|\.zip|\.aab|\.jks|\.keystore|\.log|\.pem|\.ogg|\.dex|\.hprof|local\.properties|community\.properties)$")
WRAPPER = "cb0da6751c2b753a16ac168bb354870ebb1e162e9083f116729cec9c781156b8"
errors = []


def check(place, data, binary=False):
    for name, rx in RULES.items():
        if binary and name in ("device", "private network"):
            continue
        if re.search(rx, data):
            errors.append((place, name))


def git(*args):
    return subprocess.check_output(["git", *args])


def history():
    refs = git("rev-list", "--all", "--objects").splitlines()
    names = {line.split(b" ", 1)[0]: line.partition(b" ")[2].decode(errors="replace") for line in refs}
    proc = subprocess.Popen(["git", "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    for oid, name in names.items():
        proc.stdin.write(oid+b"\n")
        proc.stdin.flush()
        _, kind, length = proc.stdout.readline().split()
        data = proc.stdout.read(int(length))
        assert proc.stdout.read(1) == b"\n"
        if kind in (b"commit", b"tag", b"blob"):
            check(oid[:9].decode()+" "+name, data, b"\x00" in data)
        if kind == b"blob" and FORBIDDEN.search(name):
            errors.append((name, "forbidden history file"))
    proc.stdin.close()
    assert proc.wait() == 0
    print(len(names), "reachable Git objects checked")
    for path in git("ls-files", "-z").decode().split("\0"):
        if not path:
            continue
        if FORBIDDEN.search(path):
            errors.append((path, "forbidden path"))
        if Path(path).is_file():
            data = Path(path).read_bytes()
            check(path, data, b"\x00" in data)
    if hashlib.sha256(Path("gradle/wrapper/gradle-wrapper.jar").read_bytes()).hexdigest() != WRAPPER:
        errors.append(("Gradle wrapper", "unexpected checksum"))


def apk(path):
    approved = {name: digest for digest, name in (line.split("  ", 1) for line in
                Path("tools/pixel-release.sha256").read_text().splitlines())}
    with zipfile.ZipFile(path) as archive:
        bundled = {n for n in archive.namelist() if n.lower().endswith(".ogg")}
        if bundled and (len(approved) != 93 or bundled != set(approved)):
            errors.append((path, "unexpected audio inventory"))
        if len(set(archive.namelist())) != len(archive.namelist()):
            errors.append((path, "duplicate APK entry"))
        for name in archive.namelist():
            if name in approved:
                if hashlib.sha256(archive.read(name)).hexdigest() != approved[name]:
                    errors.append((name, "unapproved audio digest"))
            elif name.startswith("assets/") and (FORBIDDEN.search(name) or name.endswith(("testers.jpg", ".ogg"))):
                errors.append((name, "private asset"))
            data = archive.read(name)
            check(name, data, True)
            if name.endswith(".dex") and re.search(rb"(?i)(?:/Users/|[A-Z]:\\Users\\|RMX\d{4})", data):
                errors.append((name, "local build data"))


if __name__ == "__main__":
    history()
    for arg in sys.argv[1:]:
        apk(arg)
    for place, rule in errors:
        print(rule, place)
    sys.exit(bool(errors))
