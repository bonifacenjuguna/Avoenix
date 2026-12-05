# Changelog

All notable changes to Avoenix are listed here, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/).
Changes to the terms and policies are tracked separately in [`legal/web/changelog.md`](legal/web/changelog.md).

To publish a release: add an entry here, bump `versionName` / `versionCode` in `app/build.gradle.kts`, build and sign the APK,
then publish a GitHub release with the APK attached. The README, checksums and website update themselves
(see [`releases/README.md`](releases/README.md)).

## [Unreleased]

### Added
- **Automatic release pages** — publishing a GitHub release with the APK attached now updates the README, `releases/SHA256SUMS`,
  `releases/latest.json` and the website's *Download and verify* page by itself. The SHA-256 is calculated from the real uploaded file; the
  package, version, SDK levels and permissions are read from inside it; the signing certificate is checked against the Avoenix release key,
  and a wrong or unsigned file is refused before anything is written. The release notes get a *Verify this download* block and an `.sha256` file.
- **README app info** — version, size, Android requirement, package, version code, signing certificate and the full list of permissions the
  published APK declares, plus download-count badges and copy-paste commands that download and verify in one step.
- **Release audit** — a weekly check that the README matches what GitHub actually serves.

### Fixed
- The *Download and verify* page named the file `Avoenix_0.0.2.apk` (the real name has a `v`) and went stale with every release.

## [0.0.2] - 2026-12-04

Smart Analysis, an admin dashboard for the website, a new logo and mascot, and fixes for recording sound and permission detection.

### Added
- **Smart Analysis (AAI)** — a read-only analysis page (menu → Smart Analysis) that checks your flows, schedules and notification rules.
  **Conflicts**: flows waiting for the same event, schedules that collide, flows that start each other or loop, notification rules that
  shadow or duplicate one another. **Logic**: contradicting checks and branches that can never run, notification rules whose words can never
  all match. **Structure**: timeouts shorter than the flow needs, steps with no app open, screenshots right after launching an app, failures
  in your history. **Dependencies**: what starts what, missing flows or apps, engines that are off, and what would stop if a flow were removed.
  Each finding shows its severity, how sure AAI is, the evidence and what you can do, and findings can be ignored. Switching a flow on now runs a
  quick check first (you can always turn it on anyway), and every flow has an **Analyse** action. Nothing is changed or sent anywhere.
  See [`docs/SMART_ANALYSIS.md`](docs/SMART_ANALYSIS.md).
- **Admin dashboard** — a private page on the website (`/admin`, not linked anywhere) shows user numbers: totals, new and active users, sign-ups per
  day, countries, app and Android versions, devices, and a searchable user list with IDs, delete and CSV export. It is protected by a username and
  password, a signed `HttpOnly` cookie, login rate limiting and a strict content-security policy. Data is stored in Neon Postgres.
  See [`docs/ADMIN.md`](docs/ADMIN.md).
- **Remove my record from Avoenix servers** — a button on the Account screen that deletes your server record. The sign-in screen now says plainly
  what is counted before you sign in.

### Changed
- **Signing in now adds a small record on the Avoenix server** (Google ID, name, email, install ID, phone model, Android and app version,
  country, sign-in count, first and last seen) so the owner can count and support users. Flows, files, recordings, notifications and app lists are
  never sent. Nothing is sent if you do not sign in. The privacy documents, FAQ, data table and website now say this; see
  [`legal/web/changelog.md`](legal/web/changelog.md).
- **New logo** — a sharper, fully vector Avoenix logo across the app (menu, overlay handle, notification icons), the website (header, favicon,
  app icons) and the README. All logo files are generated from one source with `tools/branding/make_logo_assets.py`.
- **Splash screen** — opening the app now shows the Avoenix logo centred on the app's own background (light for Light, dark grey for Dark, pure black for AMOLED Black) instead of the launcher icon. On Android 13 and newer it follows the theme you chose in the app (from the next launch after you change it); on older versions it follows the device's dark mode.
- **Launcher icon** — white background with the black logo, and the same on the Google Play icon. The themed (monochrome) icon is unchanged.
- **Admin page no longer shows setup details** to visitors (they only see the sign-in). Missing settings are written to the Vercel log instead. All website images now carry a version in their address, so a changed picture (such as the mascot) is never hidden by a browser's old cache.
- **Website icon** — the site now serves a proper `favicon.ico` made from the official logo (it had none, so browsers and search engines could show a stale icon), and icon links update automatically whenever the logo changes.
- **New Avo** — a friendlier mascot in the app (profile avatar, Account screen, Overlay Studio), the website and the social preview image.
- **Supported Apps** now shows each app's real icon and its package name.
- **Record sound** is on by default (Android still asks for microphone permission first, and you can turn it off in Capture Studio).

### Fixed
- **Screen recordings had no sound** — the recorder now declares microphone use to Android correctly (Android 11+ gives silence otherwise).
  If Android refuses the microphone, the recording continues without sound and says so.
- **Permissions showed as missing when already granted** — accessibility detection now compares real service names (some phones store the short
  form), overlay and notification access have fallback checks, and every screen rechecks the moment you return from Android settings.

### Known issues
- Recordings capture the **microphone**, so sound playing from the phone is only picked up if it is loud enough. Recording phone-internal audio
  directly is planned.
- Smart Analysis cannot see the screen, so screen-dependent findings are "Likely" or "Possible", never "Certain".
- On some phones Google can report a sign-in as "cancelled" after an uninstall and reinstall (see 0.0.1 notes).

## [0.0.1] - 2026-12-01

First public release.

### Added
- **Overlay** — a floating handle, compact strip and expanded window with Screenshot, Record and Observe. Press and hold to move, snap to any edge, resize, flick to minimise. Customisable in Overlay Studio with a live preview. Quick actions unfurl along the ring one after another with a smooth sweep, and an optional **Turn off overlay** tool (Lock overlay is off by default) can be switched on in the tool list.
- **Accessibility engine** — observation, UI inspector, tap and scroll, only in the apps you select. Password fields are never read.
- **Automation** — triggers, guarded steps, branches, stop-by-default fallback, timeouts, run limits and an emergency stop. Flows are built on a visual canvas (drag nodes, connect, tidy, validate, test run).
- **Scheduler** — run flows at set times with conditions (charging, battery, network, screen), retries, missed-run handling and optional exact alarms.
- **Notification rules** — start a flow when a matching notification arrives, with cooldowns, rate limits, quiet windows and a loop breaker.
- **Capture** — screenshots and screen recordings saved to `Pictures/Avoenix` and `Movies/Avoenix`, with a Library to browse, search, share, rename and delete them.
- **Backup & restore** — encrypted or plain `.avx` backups of flows and settings, validated before anything is restored.
- **Account (optional, local)** — Google sign-in, an editable name, profile picture and sign-out. The profile lives only on the phone.
- **Permission and Privacy Centre**, **Activity** history, **Supported Apps**, search across pages and settings.
- **Themes** — AMOLED Black, Dark and Light, with a swipe transition. Home shortcuts are uniform tiles in every theme (soft gradient, hairline edge, tinted icon tile, gentle press). The setup tile shows permission progress in its ring, red to green, and leaves when done.
- **Terms and policies** bundled offline and published as a website.
- **On-device log** with automatic redaction, shareable from Settings for bug reports.
- **Avoenix Source-Available License** (`LICENSE`) and a copyright notice in the README.
- **Developer and support details** (name and email) in About and across the legal documents.

### Security and reliability
- Stored account data is validated at startup: a session is only restored if its profile exists and still has a valid sign-in method. A rejected session ends the session but never deletes the profile.
- Google ID tokens are verified on the device (signature, issuer, audience, expiry, nonce) and are never stored or logged.
- Sign-in diagnostics: every attempt is logged with a flow id, timings and the reason for any failure. Repeated "cancelled" answers from Google are surfaced instead of ignored.
- Auto Backup is disabled, so account data can never be restored into a fresh install.

### Known issues
- On some phones Google can report a sign-in as "cancelled" after an uninstall and reinstall. If it happens, update Google Play services, restart the phone and try again; share the log from Settings if it persists.

[Unreleased]: ../../compare/v0.0.2...HEAD
[0.0.2]: ../../compare/v0.0.1...v0.0.2
[0.0.1]: ../../releases/tag/v0.0.1
