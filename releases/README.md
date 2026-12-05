# Releases

`releases.json` is the single source of truth for every published APK. Everything else is **generated from it** and from
the APK you upload, so nothing can drift and nothing is typed by hand:

| Generated | Where it shows up |
|---|---|
| README badges, "Latest" card, releases table, app info, permissions list and verify commands | `README.md` (between the `<!-- ...:start -->` / `<!-- ...:end -->` markers) |
| Checksums of every release | `releases/SHA256SUMS` |
| Machine-readable manifest (version, URL, size, SHA-256, signing key) | `releases/latest.json`, usable for a future in-app "check for updates" |
| Version, file name and SHA-256 on the website's *Download and verify* page | `legal/release.json` |
| Verify block in the GitHub release notes and an `<apk>.sha256` file next to the APK | the GitHub release itself |

## Publish a new version

1. Add a `## [x.y.z]` entry to `CHANGELOG.md` (move items out of *Unreleased*). Its first paragraph becomes the README's "Latest" text.
2. Raise `versionName` and `versionCode` in `app/build.gradle.kts`.
3. Build and sign: `./gradlew assembleRelease`, then rename the APK to `Avoenix_vx.y.z.apk`.
4. Commit and push, then on GitHub **create a release with tag `vx.y.z` and attach that one APK**. Publish it.

That is all. The **Release data** workflow (`.github/workflows/release.yml`) then:

1. downloads the APK exactly as GitHub serves it and computes its SHA-256 (cross-checked against GitHub's own digest);
2. reads the package, version, SDK levels and permissions **from inside the APK** (`aapt2`) and its signing certificate (`apksigner`);
3. **refuses** the file, and changes nothing, if it is a different package, if `versionName` differs from the tag, if the signature is invalid, or if it is not signed with the Avoenix release key (`signingSha1` in `releases.json`, pinned together with the SHA-256 on first sight);
4. updates the files in the table above and commits them to the default branch;
5. runs `check` and `verify`, which confirm GitHub serves exactly what the README now says.

If a step fails, the run turns red and tells you why; fix it and use **Actions → Release data → Run workflow** with the tag.
**Important:** GitHub runs a release's workflow from the commit the tag points to. A release whose tag was created *before* this workflow was on the branch will not trigger it; use **Run workflow** with that tag once.
A version that has no published APK never appears in the README at all, so the page only ever shows (and links to) files that exist.

**Before the APK exists.** `check` accepts a version in `app/build.gradle.kts` that is newer than the newest recorded release as a *pending* release, as long as `CHANGELOG.md` has a `## [x.y.z]` entry for it and its `versionCode` is higher than the published one. A newer version nobody documented, an older version, or a published version whose `versionCode` disagrees is still refused.

**Notes.** Your own text in the release description is kept; the workflow only adds or replaces its *Verify this download* block.
Pre-releases are not recorded. If the default branch is protected, allow `github-actions[bot]` to push to it.
Releases created with the default `GITHUB_TOKEN` (for example by another workflow) do not trigger workflows; publish from the GitHub
site or with your own `gh` login, or run the workflow manually.

### Safety net

`.github/workflows/release-audit.yml` runs every Monday and compares the README with what GitHub really serves (names, sizes, SHA-256, and
any published APK that was never recorded). A red run emails the repo owner. You can run the same locally: `node tools/release/release.mjs verify` (needs the `gh` CLI).

### Without GitHub Actions (fallback)

```bash
node tools/release/release.mjs add path/to/Avoenix_vx.y.z.apk --summary "What this release is about"
node tools/release/release.mjs check      # should print ok
```

This hashes the file but cannot read permissions or the signing key (no Android SDK tools). Commit, tag and attach the same file.

### Commands

`ingest` (what the workflow runs), `add`, `sync` (regenerate everything from `releases.json`), `notes`, `check`, `verify`.
Tests: `node --test tools/release/release.test.mjs`.

## Check on a device before you publish

Unit tests cannot cover these, so run through them on a real phone with the release build:

- **Launcher icon** looks right (white tile, coloured yellow-to-red logo) and the themed icon (a single-colour silhouette) still works on Android 13+. Check the favicon on a light and a dark browser tab.
- **Recording with sound**: start a recording, put the app in the background, speak, stop, play it back. Also try with the microphone permission denied (it should say it is recording without sound).
- **Splash screen**: cold-start the app in Light, Dark and AMOLED Black (Android 13+ shows the chosen theme on the *next* launch after you change it) and with the device in dark mode; the logo should sit centred with no flash of another colour.
- **Permissions**: grant each permission in Android settings, come back, and check the row turns green without restarting the app.
- **Supported Apps**: icons and package names show and the list scrolls smoothly.
- **Smart Analysis**: the smoke test in `docs/SMART_ANALYSIS.md`.
- **App lock** (v0.0.3): turn it on, leave the app for longer than the lock time and come back; check five wrong tries start a wait, that *Hide in Recents* blanks the app switcher, that a Protected flow asks before running from the list and from the overlay, and that a Quick Settings tile asks on a locked phone. Turn off screen lock in Android and confirm Avoenix switches its lock off instead of locking you out.
- **Encryption** (v0.0.3): update from v0.0.2 with flows and schedules saved, open the app and check they are all still there; make a backup and restore it on a clean install.
- **Triggers and variables** (v0.0.3): plug and unplug the charger, toggle Wi-Fi and Bluetooth, walk out of and into a place (with *Allow all the time*), count with `n={n}+1`, and read some text on screen with and without an accessibility-friendly app (Android 11+).
- **Emergency stop** (v0.0.3): start a long flow and stop it with a shake, then with both volume keys.
- **Share and import** (v0.0.3): share a flow, import it on another phone, check the signer fingerprint and the safety review; edit the file and check the import says it was changed.
- **Automatic backups** (v0.0.3): set a folder and a password, tap *Back up now*, check the file in the folder opens through *Restore a backup*.
- **Update check** (v0.0.3): with a newer release published, run *Check for updates*, download, and install over the old version; the app must keep its flows. Try with the phone offline.
- **Widget and shortcuts** (v0.0.3): star two flows, add the widget, long-press the icon, run each.
- **Haptics** (v0.0.3): everything should be silent with the switch off.
- **Sign-in and admin**: sign in, then confirm the user appears in `/admin`; use "Remove my record from Avoenix servers" and confirm it disappears.
- Website: `cd legal && node site/build.mjs --strict`, and `npm run selftest` (needs `DATABASE_URL`) if the admin backend changed.

## Verify a download

```bash
sha256sum -c SHA256SUMS --ignore-missing     # Linux
shasum -a 256 -c SHA256SUMS --ignore-missing # macOS
```

Windows (PowerShell): `Get-FileHash .\Avoenix_vx.y.z.apk -Algorithm SHA256`, then compare with the value in `SHA256SUMS`.
