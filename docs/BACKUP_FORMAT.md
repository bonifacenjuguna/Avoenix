# Avoenix backup format (.avx), version 1

A backup is one file with the extension `.avx`. It is either a plain **package** (a ZIP) or a password-protected
**envelope** around that package. Everything is local; nothing is uploaded.

## 1. The package (ZIP)

```
manifest.json
settings/settings.json        (only when settings are included)
workflows/001.json            (one file per flow, numbered, only when flows are included)
workflows/002.json
signature.json                (only a shared flow file, v0.0.3 and newer; see section 1a)
```

Only these names are valid (`manifest.json`, `settings/settings.json`, `workflows/NNN.json` with 3 to 5 digits, and `signature.json`).
Any other name, any `..`, backslash or leading `/` makes the package invalid. Packages are read **in memory**;
nothing is ever extracted to disk.

### manifest.json

```json
{
  "format": "avoenix-backup",
  "formatVersion": 1,
  "app": { "name": "Avoenix", "version": "0.0.2" },
  "createdAt": 1732780000000,
  "createdAtIso": "2026-11-28T08:26:40Z",
  "kind": "FULL",                       // or "FLOWS"
  "categories": ["FLOWS", "OVERLAY", "APPS", "CAPTURE", "PREFERENCES"],
  "counts": { "workflows": 3, "settings": 24 },
  "files": {
    "workflows/001.json": { "size": 1234, "sha256": "<64 lowercase hex>" },
    "settings/settings.json": { "size": 812, "sha256": "<64 lowercase hex>" }
  }
}
```

* `formatVersion` greater than the reader's version is refused with "made by a newer version".
* Unknown extra fields are ignored, so newer writers can add fields without breaking readers (forward compatibility).
* Every file listed must exist with the exact size and SHA-256; a file that is present but not listed is refused.

### signature.json (optional, added in v0.0.3)

Written when a single flow is shared from its menu (*Share...*). It is **not** listed in the manifest, because it signs the manifest.

```json
{
  "alg": "ECDSA-P256-SHA256",
  "pub": "<Base64, the signer's public key in X.509 form>",
  "sig": "<Base64, the signature over the exact bytes of manifest.json>",
  "signer": "3F:A2:...",                // the first 10 bytes of SHA-256(pub), hex, colon-separated
  "name": "Ann"                          // optional, up to 60 characters, chosen by the sender
}
```

* The manifest lists the SHA-256 of every flow, so changing any flow after signing fails the checksum, and moving the signature onto another file fails the signature check.
* The key is made inside the sender's Android Keystore and never leaves it. The file carries only the public key.
* A signature proves the file was not changed after signing and comes from the holder of that key. It does **not** prove who that person is: the app shows the fingerprint,
  remembers keys the person chose to trust and calls any other key a **new signer**.
* A file with a missing or foreign `alg` is read as unsigned. A signature that does not verify is shown as "does not match" and is never trusted.
* Older versions (v0.0.2 and earlier) refuse a file with a `signature.json` entry as having an unknown file name. Unsigned files are unchanged.

### workflows/NNN.json

The flow exactly as Avoenix stores it (`Workflow.toJson()`): `id`, `name`, `steps`, `branches`, `graph`, `tags`, `folder`, and from v0.0.3 the optional `grd` (Protected) and `fav` (starred). Older readers ignore those two.
A restore requires `id`, `name`, `steps`, `branches`, and that the running app can load it.

### settings/settings.json

```json
{ "version": 1, "values": { "ov_handle": { "t": "i", "v": 48 }, "apps": { "t": "ss", "v": ["com.example.app"] } } }
```

Types: `b` boolean, `i` int, `f` float, `s` string, `ss` string set. Only keys on the allowlist in
`SettingsSchema.kt` are accepted, each with a fixed type and range; unknown keys (from a newer version) are ignored
and reported, out-of-range values are dropped and reported.

| Category | Keys |
|---|---|
| Overlay | `ov_theme ov_handle ov_handle_a ov_panel_a ov_radius ov_icon ov_panel_w ov_panel_h ov_snap ov_orb_lock ov_default_mode ov_fx ov_fy ov_collapse_after ov_outside ov_tools2 ov_status ov_status_a` |
| Capture settings | `rec_audio rec_fps rec_bitrate rec_scale` |
| Preferences | `theme cats retention flow_editor_view lib_sort lib_asc lib_grid` |
| Supported apps | `apps`, `appcap_<package>` |

## 2. The protected envelope

```
"AVXE" | version(1) | kdf(1) | iterations(4, big endian) | saltLen(1) | salt | nonceLen(1) | nonce | ciphertext+tag
```

* kdf `1` = PBKDF2-HMAC-SHA256, 600,000 iterations (accepted range 100,000 to 5,000,000), 16-byte random salt, 256-bit key.
* Cipher: AES-256-GCM, 12-byte random nonce, 128-bit tag.
* All header bytes (everything before the ciphertext) are bound as GCM associated data.
* The plaintext is the ZIP package above. A file starting with `AVXE` is an envelope; one starting with `PK` is a package.

## 3. Limits

| Limit | Value |
|---|---|
| Whole file | 32 MB |
| One entry unpacked | 8 MB |
| All entries unpacked | 32 MB |
| Entries | 2000 (flows: 1000) |

## 4. What integrity means

SHA-256 checksums detect **damage** (truncation, bit rot, bad transfers). They do not stop someone who edits both a
file and the manifest. A **password-protected** backup is authenticated by AES-GCM, so any change is detected.
Use a password for anything you send to other people.

## 5. Never included

Screenshots and recordings, collected observations, run and activity history, flow version history, crash logs, the saved backup password, signing keys, the encryption key, engine switches
(Android permissions cannot travel between devices), search history, one-time hints, anything secret (the app stores none).

## 5a. Backups and encryption on the device

From v0.0.3 the phone keeps flows, schedules, notification rules and history encrypted in its own storage. A backup is always built from the readable
form, so it is the same file as before and restores on any version; protecting it with a password (section 2) is what encrypts the file itself.
Automatic backups use the same format, are named `avoenix-auto-YYYY-MM-DD-HHmm.avx`, and see [SECURITY_AND_LOCK.md](SECURITY_AND_LOCK.md) and [SHARING_BACKUPS_UPDATES.md](SHARING_BACKUPS_UPDATES.md).

## 6. Compatibility rules for future versions

* Add fields freely; readers ignore what they do not know.
* A change that old readers cannot understand must raise `formatVersion`.
* New settings keys are added to the allowlist; older readers ignore them and say so.
