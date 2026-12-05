---
title: Backup and restore data
summary: What a backup file contains, how it is protected, and what it never includes.
group: Privacy and data
order: 9
version: 1.0
updated: 2026-11-30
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

## Restoring

Avoenix checks every file in a backup against its size and checksum, refuses unsafe file names, reads the package in memory, and never extracts it to disk. A backup from a newer version than yours is refused. Flows from someone else can do harmful things; read them first. See [Automation disclaimer](/automation-disclaimer).
