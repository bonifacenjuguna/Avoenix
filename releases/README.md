# Releases

`releases.json` is the single source of truth for every published APK. The table in the main README and the
`SHA256SUMS` file here are generated from it by `tools/release/release.mjs`, so they cannot drift.

## Publish a new version

1. Add a `## [x.y.z]` entry to `CHANGELOG.md` (move items out of *Unreleased*).
2. Raise `versionName` and `versionCode` in `app/build.gradle.kts`.
3. Build and sign: `./gradlew assembleRelease`, then rename the APK to `Avoenix_x.y.z.apk`.
4. Record it (hashes the file, updates this folder and the README table):

   ```bash
   node tools/release/release.mjs add path/to/Avoenix_x.y.z.apk --summary "What this release is about"
   ```

5. `node tools/release/release.mjs check` should print `ok`.
6. Commit, tag `vx.y.z`, create the GitHub release and attach the APK with exactly that file name.
   The README download links point at `releases/download/vx.y.z/Avoenix_x.y.z.apk`, so nothing else needs editing.

Other commands: `sync` (regenerate from `releases.json`) and `check` (consistency test, also useful in CI).

## Check on a device before you publish

Unit tests cannot cover these, so run through them on a real phone with the release build:

- **Launcher icon** looks right (white tile, black logo) and the themed icon still works on Android 13+.
- **Recording with sound**: start a recording, put the app in the background, speak, stop, play it back. Also try with the microphone permission denied (it should say it is recording without sound).
- **Splash screen**: cold-start the app in Light, Dark and AMOLED Black (Android 13+ shows the chosen theme on the *next* launch after you change it) and with the device in dark mode; the logo should sit centred with no flash of another colour.
- **Permissions**: grant each permission in Android settings, come back, and check the row turns green without restarting the app.
- **Supported Apps**: icons and package names show and the list scrolls smoothly.
- **Smart Analysis**: the smoke test in `docs/SMART_ANALYSIS.md`.
- **Sign-in and admin**: sign in, then confirm the user appears in `/admin`; use "Remove my record from Avoenix servers" and confirm it disappears.
- Website: `cd legal && node site/build.mjs --strict`, and `npm run selftest` (needs `DATABASE_URL`) if the admin backend changed.

## Verify a download

```bash
sha256sum -c SHA256SUMS --ignore-missing     # Linux
shasum -a 256 -c SHA256SUMS --ignore-missing # macOS
```

Windows (PowerShell): `Get-FileHash .\Avoenix_x.y.z.apk -Algorithm SHA256`, then compare with the value in `SHA256SUMS`.
