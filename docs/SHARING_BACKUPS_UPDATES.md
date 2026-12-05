# Sharing flows, automatic backups and updates

New in v0.0.3.

## 1. Sharing one flow

A flow's menu → *Share...*. Avoenix builds a normal `.avx` file (see [BACKUP_FORMAT.md](BACKUP_FORMAT.md)) with **that flow only**: no settings, no history, nothing from your phone, then signs it
with a key made inside your Android Keystore the first time you share. You may add a name to sign as; leave it empty to stay anonymous. Sharing can ask for the fingerprint / screen lock again (*Sharing a flow*).

### Opening a shared flow

*Backup & Restore → Import flows* shows, before anything changes:

* **Who it came from** - *Not signed* (anyone could have made it), *The signature does not match* (changed after signing; do not import unless you know why), *Signed by someone you trust*, or
  *Signed, first time seen* with the signer's fingerprint and a switch to trust that signer next time. A signature is not an identity: check the fingerprint with the person through another channel.
* **Safety review** - the flow is read, never run, and described in plain words, most serious first: that it starts by itself (imported flows arrive switched off); the apps it works in; how many things it taps;
  taps on words like *Pay*, *Send*, *Confirm*, *Delete*, *Install* (a warning); screenshots; reading the screen into variables; a place trigger; very long runs; a Protected flag. It cannot prove a flow is safe.
  A full-backup restore shows the review only when something stands out.

Rules: `core/FlowSafety.kt` and `backup/FlowSignature.kt` (pure, tested).

## 2. Automatic backups

Settings → *Automatic backups*. Daily, weekly or every 30 days; the newest 3, 5 or 10 are kept. WorkManager wakes up every six hours and makes a backup when one is due; each is the full set, built by the same code as a manual backup and
**read back and compared** before it counts. Files are `avoenix-auto-YYYY-MM-DD-HHmm.avx`.

* Kept in the app's own storage (`files/auto/`), which Android removes if Avoenix is uninstalled.
* **A copy outside the app** is optional: pick any folder (including one a cloud-drive app offers). Avoenix keeps the permission Android gives for that folder, writes the copy, reads it back and prunes old copies named `avoenix-auto-*` in it. It never touches other files.
  A copy outside the app is only made when it is **password-protected**.
* The password is stored sealed with the device-bound key (see [SECURITY_AND_LOCK.md](SECURITY_AND_LOCK.md) section 6) so it works while the phone is locked. If the Keystore cannot be used, the password is not saved.
* The result of the last run (or the reason it failed) is shown in the settings page and logged. There are no retries: a failing backup is shown, not hammered.
* To restore, use *Backup & Restore → Restore a backup* and pick the file.

## 3. Checking for updates

Settings → *Check for updates*. **Only when you tap**; there is no background polling, and nothing is sent except two ordinary HTTPS requests to this project's GitHub page.

1. `releases/latest.json` is fetched (up to 64 KB) and parsed strictly: package `com.avoenix.app`, a version like `1.2.3`, a 64-character SHA-256 and a link that starts with
   `https://github.com/bonifacenjuguna/Avoenix/releases/download/` and ends in `.apk`. Anything else is ignored.
2. If the version is newer than the installed one, **Download and verify** downloads the APK into the app's cache (at most 200 MB) while computing its SHA-256.
3. The download is thrown away unless: the SHA-256 equals the published one, the size matches, the file is the Avoenix package at the listed version, and it is signed with the **same certificate as the installed app**
   (and the certificate named in `latest.json`, when it names one).
4. Only then is **Install** offered, which hands the file to the system installer; Android asks you to confirm, as for any install. The first time, Android also asks you to allow Avoenix to install apps
   (`REQUEST_INSTALL_PACKAGES`). Your flows and settings are kept.

The same file can always be downloaded and checked by hand: see the README's *Verify your download* section and [`../releases/README.md`](../releases/README.md).
Rules: `update/UpdateRules.kt` (pure, tested) and `update/UpdateChecker.kt`.
