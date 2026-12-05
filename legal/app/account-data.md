---
title: Account and sign-in data
summary: Your optional profile lives on this phone only. What it holds and how to remove it.
group: Privacy and data
order: 8
version: 1.0
updated: 2026-11-30
---
# Account and sign-in data

Avoenix works fully without an account. If you create one, it is a **profile that lives on your phone**. There is no Avoenix server and nothing is registered anywhere.

## What is stored

In Avoenix's private storage: a random ID made on your phone, your display name, your avatar choice, and for each linked sign-in its stable provider user ID and when you linked it.

## What is not stored

Provider tokens, ID tokens, your email address, your profile photo. Avoenix uses them once during sign-in and discards them.

## Google

It only proves who is signing in. It does not own your profile. Linking is recorded on this phone only; it is not verified by a server and does not carry to another phone. See [Google Sign-In](/google-signin).

## Backups

The account file is kept separate from settings. **Backup and Restore never reads or writes it**, and **Delete all app data** leaves it alone.

## Removing your account data

- **Sign out** ends the session and keeps the local profile.
- **Uninstall Avoenix**, or clear Avoenix's storage in Android settings, removes the profile and everything else in private storage.
- Revoke Avoenix inside your Google account if you want to remove that connection on their side.

Avoenix does not back up its private storage to the cloud (Android auto-backup is turned off for the app).
