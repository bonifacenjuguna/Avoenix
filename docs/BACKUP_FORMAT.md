# Avoenix backup format (.avx), version 1

A backup is one file with the extension `.avx`. It is either a plain **package** (a ZIP) or a password-protected
**envelope** around that package. Everything is local; nothing is uploaded.

## 1. The package (ZIP)

```
manifest.json
settings/settings.json        (only when settings are included)
workflows/001.json            (one file per flow, numbered, only when flows are included)
workflows/002.json
```

Only these names are valid (`manifest.json`, `settings/settings.json`, `workflows/NNN.json` with 3 to 5 digits).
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

### workflows/NNN.json

The flow exactly as Avoenix stores it (`Workflow.toJson()`): `id`, `name`, `steps`, `branches`, `graph`, `tags`, `folder`, ...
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

Screenshots and recordings, collected observations, run and activity history, crash logs, engine switches
(Android permissions cannot travel between devices), search history, one-time hints, anything secret (the app stores none).

## 6. Compatibility rules for future versions

* Add fields freely; readers ignore what they do not know.
* A change that old readers cannot understand must raise `formatVersion`.
* New settings keys are added to the allowlist; older readers ignore them and say so.
