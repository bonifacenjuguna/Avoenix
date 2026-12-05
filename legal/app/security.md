---
title: Security
summary: How Avoenix protects your data, and how to report a problem.
group: Privacy and data
order: 12
version: 1.2
updated: 2026-12-05
---
# Security

## What Avoenix does

- Keeps your flows, files and settings on your phone, in private storage. The only server record is the small sign-in record, behind a password-protected admin page.
- Stores no passwords and no sign-in tokens.
- Verifies Google sign-in on the phone (signature, issuer, audience, expiry, fresh nonce).
- Encrypts password-protected backups with AES-256-GCM and PBKDF2.
- Keeps your flows, schedules, notification rules and histories encrypted with AES-256-GCM, with a key held in the Android Keystore that cannot be exported.
- Offers a lock for the app (your fingerprint, face or screen lock, checked by Android), asks again before sensitive actions, can guard the overlay, tiles, widget and shortcuts, and lets you mark single flows Protected.
- Signs a flow you share with a key that never leaves your phone, and shows the sender's key and a plain-words safety review before you import a flow.
- Checks an update's SHA-256, package, version and signing certificate on the phone before offering to install it, and only checks for updates when you ask.
- Stops a running flow when you shake the phone or press both volume keys.
- Reads backups in memory and refuses unsafe file names, bad sizes and bad checksums.
- Limits automation with timeouts, rate limits, loop breakers and an emergency stop.
- Uses no regular-expression matching in notification rules, so a rule cannot freeze the notification service.

## What this does not protect against

The encryption protects stored data if someone copies the app's files. It does not need your fingerprint, so schedules and rules keep working while the phone is locked, and it does not stop someone who can use your unlocked phone: that is what the Avoenix lock is for. A signature shows a shared flow was not changed and comes from the same key as before; it does not show who the sender is. Details: the Avoenix repository's `docs/SECURITY_AND_LOCK.md`.

## What you can do

Use a screen lock, keep Android updated, install Avoenix only from sources you trust, use a password on shared backups, and review flows from other people.

## Reporting a vulnerability

Email {{email}} with "Security" in the subject. Please give us a reasonable time to fix a problem before making it public. Do not access other people's data or disrupt services while testing. We will acknowledge good-faith reports and credit you if you want.
