---
title: Glossary
summary: Every technical word used in these documents, explained in one or two plain sentences.
group: Start here
order: 3
version: 1.0
updated: 2026-12-04
---
# Glossary

Words you will meet in Avoenix and in these documents. Each one links to where it matters most.

## Automation

- **Flow:** a set of steps you build on a canvas that Avoenix runs for you, such as open an app, wait, tap a button. See the [Automation disclaimer](/automation-disclaimer).
- **Test run:** run a flow once, while you watch, before you let it run on its own.
- **Emergency stop:** a control on Home and on the overlay that stops a running flow at once.
- **Scheduler:** runs a flow at a time you choose. See [Permissions explained](/permissions) for the alarm permissions it can use.
- **Notification rule:** a rule that starts a flow when a matching notification arrives from an approved app. See [Notification access](/notification-access).
- **Cooldown, quiet window and loop breaker:** safety limits on notification rules. A cooldown spaces runs out, a quiet window pauses after each run, and the loop breaker pauses a rule that fires 8 times in 10 minutes.
- **Supported Apps:** the list of apps you allow Avoenix to observe or react to. Apps not on it are left alone.

## Phone features

- **Accessibility service:** an Android feature that lets an app read what is on screen and tap for you. Avoenix uses it to automate your phone because you asked it to. See [Accessibility service disclosure](/accessibility-disclosure).
- **Observation:** what Avoenix sees on the screen of a Supported App, such as text and layout. It is kept in memory only and dropped after the days you set.
- **Overlay (Display over other apps):** the small floating control Avoenix draws above other apps. See [Overlay and foreground services](/overlay-disclosure).
- **Foreground service:** a task Android lets an app keep running while it shows a visible notification, for example during a recording.
- **Permission Centre:** the screen in Avoenix that lists each permission, its purpose and its status, with a way to grant or take it back.
- **Library:** where you see and manage the screenshots and recordings you made.

## Data and security

- **Local profile:** your optional profile (random ID, name, avatar) stored on your phone (and, if you sign in, a small record on our server). See [Account and sign-in data](/account-data).
- **Backup (.avx file):** one file holding your flows and, if you choose, your settings. See [Backup and restore data](/backup-data).
- **AES-256-GCM:** a strong, widely used way to encrypt a file and detect any change to it. Avoenix uses it for password-protected backups.
- **PBKDF2:** a method that turns your password into an encryption key slowly on purpose, so guessing is hard. Avoenix runs it 600,000 times.
- **ID token:** a signed proof from Google that a sign-in happened. Avoenix checks it on your phone and then discards it. See [Google Sign-In](/google-signin).
- **SHA-256 checksum:** a fingerprint of a file. If two copies have the same one, they are identical. See [Download and verify](/verify-download).
- **Signing certificate:** the identity the app was signed with. It lets you confirm an update or download came from the same maker.

## Not here?

Tell us which word was unclear at {{email}} and we will add it.
