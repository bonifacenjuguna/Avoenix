# Changelog

All notable changes to Avoenix are listed here, newest first. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and versions follow [Semantic Versioning](https://semver.org/).
Changes to the terms and policies are tracked separately in [`legal/web/changelog.md`](legal/web/changelog.md).

To publish a release: add an entry here, bump `versionName` / `versionCode` in `app/build.gradle.kts`, build and sign the APK,
then run `node tools/release/release.mjs add <apk>` (see [`releases/README.md`](releases/README.md)).

## [Unreleased]

Nothing yet.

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

[Unreleased]: ../../compare/v0.0.1...HEAD
[0.0.1]: ../../releases/tag/v0.0.1
