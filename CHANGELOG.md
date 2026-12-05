# Changelog

All notable changes to Avoenix are listed here, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/).
Changes to the terms and policies are tracked separately in [`legal/web/changelog.md`](legal/web/changelog.md).

To publish a release: add an entry here, bump `versionName` / `versionCode` in `app/build.gradle.kts`, build and sign the APK,
then publish a GitHub release with the APK attached. The README, checksums and website update themselves
(see [`releases/README.md`](releases/README.md)).

## [Unreleased]

## [0.0.3] - 2026-12-05

A lock for the app, encrypted storage, much more capable flows, safer sharing and backups, haptics and a new logo.

### Added
- **Avoenix lock** — Settings → *Security and lock*. Opens the app only after your fingerprint, face or screen lock (the system prompt,
  so Avoenix never sees your biometrics). Choose when it locks again (immediately, 30 seconds, 1, 5 or 15 minutes), hide Avoenix in the
  Recents list and block screenshots of it, and after five wrong tries in a row unlocking pauses for a growing time (30 seconds up to 15 minutes).
  The lock covers the app only: schedules, notification rules and triggers keep running while it is locked.
- **Ask again before sensitive actions** — restoring or importing a backup, making or sharing a backup, sharing a flow, turning on the
  Accessibility Engine, opening the Library, and signing out or removing your record each ask again, and you choose which ones.
- **Guarded entry points** — the floating overlay, Quick Settings tiles, home-screen widget and app shortcuts ask first before they start a capture or a flow.
- **Protected flows** — mark a flow *Protected* and editing it, running it by hand, switching it on and deleting it ask for your fingerprint or screen lock
  (this works even if the Avoenix lock is off). Flows that start by themselves keep running once you have switched them on.
- **Encryption on this device** — flows, schedules, notification rules and run history are stored encrypted with a key that lives in the Android Keystore.
  Existing data is encrypted the first time v0.0.3 starts. Backups are unchanged and stay readable by Avoenix.
- **Backup password with your fingerprint** — save the backup password behind a fingerprint or face check, then restore or back up with one touch.
  The key is dropped by Android if fingerprints are added or removed.
- **Automatic backups** — daily, weekly or every 30 days, keeping the newest 3, 5 or 10, checked by reading each backup back. Optionally copy each one
  to a folder you choose (including a cloud-drive folder); a copy outside the app is only made when it is password-protected.
- **Share a flow, signed** — a flow's menu has *Share…*. The `.avx` file holds that flow only and is signed with a key that never leaves your phone.
  Importing shows who signed it (and whether the signature still matches), lets you trust a signer, and shows a plain-words **safety review** of what the flow does.
- **More triggers** — start a flow when the charger is connected or disconnected, Wi-Fi connects or disconnects, a Bluetooth device connects or disconnects,
  or you arrive at or leave a place. Nothing is read from the connection beyond "it connected"; a place is compared with your location on the phone.
- **Variables and conditions** — *Set variable* (with `{name}` in text and simple sums such as `{n}+1`), *Read an element's text* and *Read the words on screen*
  (text recognition on the phone) into a variable, and four new conditions: equals, contains, greater than, less than. `{time}`, `{date}` and `{app}` are always available.
- **Version history** — every flow keeps its last ten versions; restore one from the flow's menu (a restore can be undone, too).
- **Starred flows** — star a flow to list it first, filter by *Starred*, show it on the new **home-screen widget** (up to three) and in the Avoenix icon's long-press menu (up to four).
- **Emergency stop** — shake the phone firmly, or press both volume keys, to stop a running flow at once. Each can be switched off.
- **Run history with every step** — the *Flow runs* tab is now kept (encrypted) across restarts; tap a run to see each step, its result and how long it took, and share
  the history as text with the flow names hidden or shown. Nothing read from the screen is ever stored.
- **Haptic feedback** — a small vibration for switches, finished and failed flows, captures, recordings, unlocks and the emergency stop. One switch in
  *Appearance* turns all of it off, with a light, medium or strong setting.
- **First-run tour** and a **battery helper** (*Keep Avoenix running*) that shows whether Android is restricting Avoenix and takes you to the right setting.
- **Check for updates** — only when you tap it. The download must come from this project's GitHub releases, match the SHA-256 in `releases/latest.json`, be the
  Avoenix package at the listed version and be signed with the same certificate as your installed app before the installer is offered.
- **Release pipeline** — publishing a GitHub release with the APK attached now updates the README, `releases/SHA256SUMS`, `releases/latest.json` and the
  website's *Download and verify* page by itself. The SHA-256 is calculated from the real uploaded file; the package, version, SDK levels and permissions
  are read from inside it; the signing certificate is checked against the Avoenix release key, and a wrong or unsigned file is refused before anything is written.
  The release notes get a *Verify this download* block and an `.sha256` file. The README shows the published APK's details, and a weekly audit checks that it matches what GitHub serves.

### Changed
- **New logo** — a new mark and colours (yellow to red) everywhere: launcher and themed icons, splash screen, notification icon, About screen, widget, website
  header and icons, README banner and the files in `branding/`. The website icons sit on a dark tile so they stand out on light and dark browser tabs.
  The old logo files were removed. See [`branding/README.md`](branding/README.md).
- Smart Analysis understands the new triggers, actions and conditions. It cannot predict what a variable will hold, so it does not guess.
- The accessibility service can now read the screen picture (for *Read the words on screen*) and see the volume keys (for the emergency stop).
  Both only act in the apps you selected / while a flow is running.
- The permission list grew; see [`legal/app/permissions.md`](legal/app/permissions.md). Every new permission is requested only when you use the feature that needs it, except the
  ones Android grants automatically (vibration, network state, biometrics).

### Security
- Stored flows, schedules, rules and history are encrypted at rest (above). The backup password and the automatic-backup password are never stored readable.
- Updates are verified four ways before installation (above) and never happen in the background.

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
