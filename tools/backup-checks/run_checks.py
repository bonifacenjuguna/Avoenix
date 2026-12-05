import json, os, sys, time, io, zipfile, struct
sys.path.insert(0, os.path.dirname(__file__))
from avx_reference import *

FIX = os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "test", "resources", "fixtures")
os.makedirs(FIX, exist_ok=True)
results = []

def check(name, fn):
    try:
        fn(); results.append((name, True, ""))
    except AssertionError as e:
        results.append((name, False, f"assertion: {e}"))
    except Exception as e:
        results.append((name, False, f"{type(e).__name__}: {e}"))

def expect(code, fn):
    try:
        fn()
    except BackupError as e:
        assert e.code == code, f"expected {code}, got {e.code} ({e})"
        return
    raise AssertionError(f"expected {code}, but it was accepted")

SETTINGS = {"ov_handle": {"t": "i", "v": 48}, "ov_snap": {"t": "b", "v": True}, "apps": {"t": "ss", "v": ["com.android.calculator2"]},
            "appcap_com.android.calculator2": {"t": "ss", "v": ["OBSERVE"]}, "theme": {"t": "s", "v": "DARK"}}
PASSWORD = "correct horse battery"

plain = build([flow(1), flow(2), flow(3)], SETTINGS)
open(f"{FIX}/valid_plain.avx", "wb").write(plain)
open(f"{FIX}/valid_encrypted.avx", "wb").write(encrypt(plain, PASSWORD, 100_000))
open(f"{FIX}/flows_only.avx", "wb").write(build([flow(7)], {}, kind="FLOWS"))
open(f"{FIX}/tampered_checksum.avx", "wb").write(build([flow(1)], {}, tamper=lambda m, f: f.__setitem__("workflows/001.json", f["workflows/001.json"] + b" ")))
open(f"{FIX}/future_version.avx", "wb").write(build([flow(1)], {}, version=99))
open(f"{FIX}/traversal.avx", "wb").write(build([flow(1)], {}, extra_files={"../../evil.json": b"{}"}))
open(f"{FIX}/truncated.avx", "wb").write(plain[: len(plain) // 2])
open(f"{FIX}/not_a_backup.avx", "wb").write(b"hello, this is just text, not a backup at all")
dup = build([flow(1), flow(1)], {})
open(f"{FIX}/duplicate_ids.avx", "wb").write(dup)

def t_full():
    m, flows, s = read(plain)
    assert m["counts"]["workflows"] == 3 and len(flows) == 3 and s is not None
check("1. full backup builds and reads back (3 flows + settings)", t_full)

def t_single():
    m, flows, s = read(build([flow(5)], {}, kind="FLOWS"))
    assert len(flows) == 1 and flows[0]["id"] == "flow-5" and s is None and m["kind"] == "FLOWS"
check("2. individual flow export reads back", t_single)

def t_multi():
    m, flows, _ = read(build([flow(i) for i in range(1, 8)], {}))
    assert [f["id"] for f in flows] == [f"flow-{i}" for i in range(1, 8)]
check("3. multiple flow export keeps all flows in order", t_multi)

check("4. tampered file (checksum) is rejected", lambda: expect("CORRUPTED", lambda: read(open(f"{FIX}/tampered_checksum.avx", "rb").read())))
check("5. path traversal entry name is rejected", lambda: expect("UNSAFE", lambda: read(open(f"{FIX}/traversal.avx", "rb").read())))
check("6. unlisted extra file is rejected", lambda: expect("CORRUPTED", lambda: read(build([flow(1)], {}, extra_files={"workflows/999.json": b"{}"}))))
check("7. unsupported future version is rejected safely", lambda: expect("UNSUPPORTED_VERSION", lambda: read(open(f"{FIX}/future_version.avx", "rb").read())))
check("8. text file is not a backup", lambda: expect("NOT_A_BACKUP", lambda: read(open(f"{FIX}/not_a_backup.avx", "rb").read())))
check("9. truncated archive is rejected as damaged", lambda: expect("CORRUPTED", lambda: read(open(f"{FIX}/truncated.avx", "rb").read())))
check("10. duplicate flow ids are rejected", lambda: expect("INVALID", lambda: read(dup)))

def t_bomb():
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("manifest.json", b"\0" * (9 * 1024 * 1024))
    assert len(out.getvalue()) < 100_000, "bomb should be tiny when compressed"
    expect("TOO_LARGE", lambda: read(out.getvalue()))
check("11. zip bomb (9 MB of zeros in ~9 KB) is stopped by the size limit", t_bomb)

def t_roundtrip():
    enc = encrypt(plain, PASSWORD, 100_000)
    assert PASSWORD.encode() not in enc and b"flow-1" not in enc and b"manifest" not in enc
    assert decrypt(enc, PASSWORD) == plain
    read(decrypt(enc, PASSWORD))
check("12. encrypt/decrypt round trip; password and contents are not visible in the file", t_roundtrip)
check("13. wrong password is refused", lambda: expect("WRONG_PASSWORD", lambda: decrypt(encrypt(plain, PASSWORD, 100_000), "wrong password")))

def t_tamper_ct():
    enc = bytearray(encrypt(plain, PASSWORD, 100_000)); enc[-5] ^= 1
    expect("WRONG_PASSWORD", lambda: decrypt(bytes(enc), PASSWORD))
check("14. flipped ciphertext bit is detected", t_tamper_ct)

def t_tamper_hdr():
    enc = bytearray(encrypt(plain, PASSWORD, 100_000)); enc[30] ^= 1   # inside salt/nonce, bound as AAD / key input
    expect("WRONG_PASSWORD", lambda: decrypt(bytes(enc), PASSWORD))
check("15. altered header is detected", t_tamper_hdr)

def t_iter_dos():
    enc = bytearray(encrypt(plain, PASSWORD, 100_000)); enc[6:10] = struct.pack(">I", 2_000_000_000)
    expect("CORRUPTED", lambda: decrypt(bytes(enc), PASSWORD))
check("16. absurd iteration count in header is refused (no CPU-exhaustion)", t_iter_dos)

def t_large():
    import avx_reference as R
    big = build([R.flow(i).replace('"desc": ""', '"desc": "' + os.urandom(7500).hex() + '"') for i in range(1, 1001)], {})   # 1000 flows of ~15 KB, random so it does not compress
    t = time.time(); m, flows, _ = read(big); dt = time.time() - t
    assert len(flows) == 1000
    print(f"      large backup: {len(big)/1e6:.1f} MB file, {sum(len(f['desc']) for f in flows)/1e6:.1f} MB of incompressible flow text, read in {dt:.2f}s")
check("17. large backup (1000 flows, ~15 MB) reads", t_large)
check("18. more than 1000 flows is refused", lambda: expect("UNSAFE", lambda: read(build([flow(i) for i in range(1, 1002)], {}))))

ok = sum(1 for r in results if r[1])
for n, good, why in results:
    print(("PASS  " if good else "FAIL  ") + n + ("" if good else f"   <-- {why}"))
print(f"\n{ok}/{len(results)} passed")
sys.exit(0 if ok == len(results) else 1)
