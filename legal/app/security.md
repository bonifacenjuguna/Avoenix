---
title: Security
summary: How Avoenix protects your data, and how to report a problem.
group: Privacy and data
order: 12
version: 1.0
updated: 2026-11-30
---
# Security

## What Avoenix does

- Keeps data on your phone, in private storage, with no developer server to breach.
- Stores no passwords and no sign-in tokens.
- Verifies Google sign-in on the phone (signature, issuer, audience, expiry, fresh nonce).
- Encrypts password-protected backups with AES-256-GCM and PBKDF2.
- Reads backups in memory and refuses unsafe file names, bad sizes and bad checksums.
- Limits automation with timeouts, rate limits, loop breakers and an emergency stop.
- Uses no regular-expression matching in notification rules, so a rule cannot freeze the notification service.

## What you can do

Use a screen lock, keep Android updated, install Avoenix only from sources you trust, use a password on shared backups, and review flows from other people.

## Reporting a vulnerability

Email {{email}} with "Security" in the subject. Please give us a reasonable time to fix a problem before making it public. Do not access other people's data or disrupt services while testing. We will acknowledge good-faith reports and credit you if you want.
