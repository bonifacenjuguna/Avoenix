---
title: Backup and restore data
summary: What a backup file contains, how it is protected, and what it never includes.
group: Privacy and data
order: 9
version: 1.1
updated: 2026-12-05
---
# Backup and restore data

A backup is one file with the extension `.avx`, made on your phone and saved where you choose. Nothing is uploaded.

## What it can contain

Your flows, and optionally your settings: overlay, capture settings, preferences and Supported Apps.

## What it never contains

Screenshots and recordings, collected observations, run and activity history, crash logs, engine switches, search history, one-time hints, your account, and anything secret. Avoenix stores no passwords or tokens.

## Protection

- **Without a password** the file is a plain package. Anyone who gets the file can read your flows.
- **With a password** it is encrypted with AES-256-GCM, with the key made by PBKDF2-HMAC-SHA256 (600,000 iterations) and a random salt. Any change to the file is detected.
- **Use a password for anything you send to someone else.** If you forget it, we cannot recover the backup.

## Automatic backups and sharing one flow

- **Automatic backups** (optional, off by default) make the same kind of file on a schedule you choose and keep the newest few in the app's own storage. If you pick a folder, which may be one a cloud-drive app offers, a copy is also saved there, and only when it is protected with a password. Avoenix writes only files named `avoenix-auto-...` and never touches your other files.
- **The password** for automatic backups is kept on the phone, encrypted with a key held in the Android Keystore. If you choose to remember a backup password with your fingerprint or face, it is kept encrypted with a key that only opens after that check.
- **Sharing one flow** makes a file with that flow only and signs it with a key that stays on your phone. If you add a name to sign as, the name is in the file. The file shows whoever opens it a key fingerprint, not your identity.
- Flow version history, the saved passwords, signing keys and encryption keys are never part of a backup.

## Restoring

Avoenix checks every file in a backup against its size and checksum, refuses unsafe file names, reads the package in memory, and never extracts it to disk. A backup from a newer version than yours is refused. Flows from someone else can do harmful things; read them first. See [Automation disclaimer](/automation-disclaimer).
