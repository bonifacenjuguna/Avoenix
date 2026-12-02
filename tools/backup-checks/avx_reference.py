"""
Reference implementation of the .avx format (docs/BACKUP_FORMAT.md) used to
  * generate the fixtures that the Kotlin unit tests read, and
  * check the format rules (checksums, name safety, limits, versions, encryption) by actually running them.
It mirrors AvxCodec.kt / AvxCrypto.kt; it is NOT the app code. Standard library plus `cryptography` only.
"""
import hashlib, io, json, os, re, struct, zipfile
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

FORMAT_VERSION = 1
MAX_FILE = 32 * 1024 * 1024
MAX_ENTRY = 8 * 1024 * 1024
MAX_TOTAL = 32 * 1024 * 1024
MAX_ENTRIES = 2000
MAX_FLOWS = 1000
NAME = re.compile(r"^(manifest\.json|settings/settings\.json|workflows/[0-9]{3,5}\.json)$")
HEX64 = re.compile(r"^[0-9a-f]{64}$")


class BackupError(Exception):
    def __init__(self, code, msg=""):
        super().__init__(f"{code}: {msg}")
        self.code = code


def sha(b): return hashlib.sha256(b).hexdigest()


def build(flows, settings, now=1732780000000, kind="FULL", version=FORMAT_VERSION, extra_files=None, tamper=None):
    files = {}
    for i, f in enumerate(flows):
        files[f"workflows/{i + 1:03d}.json"] = f.encode()
    if settings:
        files["settings/settings.json"] = json.dumps({"version": 1, "values": settings}).encode()
    info = {n: {"size": len(d), "sha256": sha(d)} for n, d in files.items()}
    manifest = {"format": "avoenix-backup", "formatVersion": version, "app": {"name": "Avoenix", "version": "0.0.1"},
                "createdAt": now, "kind": kind, "categories": ["FLOWS"] if flows else [],
                "counts": {"workflows": len(flows), "settings": len(settings)}, "files": info}
    if tamper:
        tamper(manifest, files)
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", json.dumps(manifest, indent=2))
        for n, d in files.items():
            z.writestr(n, d)
        for n, d in (extra_files or {}).items():
            z.writestr(n, d)
    return out.getvalue()


def encrypt(plain, password, iterations=600_000):
    salt, nonce = os.urandom(16), os.urandom(12)
    header = b"AVXE" + bytes([1, 1]) + struct.pack(">I", iterations) + bytes([len(salt)]) + salt + bytes([len(nonce)]) + nonce
    key = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, iterations, 32)
    return header + AESGCM(key).encrypt(nonce, plain, header)


def decrypt(blob, password):
    if blob[:4] != b"AVXE":
        raise BackupError("NOT_A_BACKUP")
    ver, kdf = blob[4], blob[5]
    iters = struct.unpack(">I", blob[6:10])[0]
    if ver > 1:
        raise BackupError("UNSUPPORTED_VERSION")
    if ver < 1 or kdf != 1 or not (100_000 <= iters <= 5_000_000):
        raise BackupError("CORRUPTED", "header")
    sl = blob[10]
    salt = blob[11:11 + sl]
    nl = blob[11 + sl]
    nonce = blob[12 + sl:12 + sl + nl]
    hl = 12 + sl + nl
    key = hashlib.pbkdf2_hmac("sha256", password.encode(), salt, iters, 32)
    try:
        return AESGCM(key).decrypt(nonce, blob[hl:], blob[:hl])
    except Exception:
        raise BackupError("WRONG_PASSWORD")


def read(data):
    if len(data) > MAX_FILE:
        raise BackupError("TOO_LARGE")
    if data[:4] == b"AVXE":
        raise BackupError("NEEDS_PASSWORD")
    if data[:4] != b"PK\x03\x04":
        raise BackupError("NOT_A_BACKUP")
    entries, total = {}, 0
    try:
        z = zipfile.ZipFile(io.BytesIO(data))
        for info in z.infolist():
            if info.is_dir():
                continue
            n = info.filename
            if len(entries) >= MAX_ENTRIES:
                raise BackupError("UNSAFE", "too many")
            if ".." in n or "\\" in n or n.startswith("/") or not NAME.match(n):
                raise BackupError("UNSAFE", n)
            if n in entries:
                raise BackupError("UNSAFE", "duplicate")
            buf = b""
            with z.open(info) as f:
                while True:
                    chunk = f.read(16384)
                    if not chunk:
                        break
                    buf += chunk
                    total += len(chunk)
                    if len(buf) > MAX_ENTRY or total > MAX_TOTAL:
                        raise BackupError("TOO_LARGE")
            entries[n] = buf
    except BackupError:
        raise
    except Exception:
        raise BackupError("CORRUPTED", "unreadable zip")
    if "manifest.json" not in entries:
        raise BackupError("NOT_A_BACKUP", "no manifest")
    try:
        m = json.loads(entries["manifest.json"])
    except Exception:
        raise BackupError("NOT_A_BACKUP", "manifest")
    if m.get("format") != "avoenix-backup":
        raise BackupError("NOT_A_BACKUP")
    v = m.get("formatVersion", -1)
    if v < 1:
        raise BackupError("INVALID")
    if v > FORMAT_VERSION:
        raise BackupError("UNSUPPORTED_VERSION")
    files = m.get("files") or {}
    if len(files) > MAX_ENTRIES or sum(1 for k in files if k.startswith("workflows/")) > MAX_FLOWS:
        raise BackupError("UNSAFE", "too many")
    for n, i in files.items():
        if not NAME.match(n) or n == "manifest.json":
            raise BackupError("UNSAFE", n)
        if not HEX64.match(i.get("sha256", "")) or not (0 <= i.get("size", -1) <= MAX_ENTRY):
            raise BackupError("INVALID", "file list")
        d = entries.get(n)
        if d is None:
            raise BackupError("CORRUPTED", f"{n} missing")
        if len(d) != i["size"] or sha(d) != i["sha256"]:
            raise BackupError("CORRUPTED", f"{n} checksum")
    for n in entries:
        if n != "manifest.json" and n not in files:
            raise BackupError("CORRUPTED", f"unlisted {n}")
    flows = []
    for n in sorted(k for k in files if k.startswith("workflows/")):
        o = json.loads(entries[n])
        if not str(o.get("id", "")).strip() or not str(o.get("name", "")).strip() or "steps" not in o or "branches" not in o:
            raise BackupError("INVALID", n)
        flows.append(o)
    if len(flows) != m["counts"]["workflows"]:
        raise BackupError("CORRUPTED", "count")
    if len({f["id"] for f in flows}) != len(flows):
        raise BackupError("INVALID", "duplicate id")
    return m, flows, entries.get("settings/settings.json")


def flow(i, size_pad=0):
    return json.dumps({"id": f"flow-{i}", "name": f"Flow {i}", "desc": "x" * size_pad, "pkg": "com.android.calculator2", "trig": "MANUAL",
                       "trigV": "", "steps": [], "branches": [], "fallbackStop": True, "max": 1, "timeout": 60000,
                       "enabled": True, "schema": 2, "folder": "", "tags": ["demo"]})
