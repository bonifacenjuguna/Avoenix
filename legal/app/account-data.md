---
title: Account and sign-in data
summary: Your optional profile lives on your phone; signing in also adds a small record on our server. What each holds and how to remove it.
group: Privacy and data
order: 8
version: 1.1
updated: 2026-12-04
---
# Account and sign-in data

Avoenix works fully without an account. If you sign in, you get a **profile that lives on your phone**, and a **small record is kept on the Avoenix server** so we can count and support users. If you never sign in, nothing is sent.

## What is stored

In Avoenix's private storage: a random ID made on your phone, your display name, your avatar choice, and for each linked sign-in its stable provider user ID and when you linked it.

## What is kept on our server

Only after you sign in: your Google account ID, name and email (and whether it is verified), your display name, the random ID of this install, your phone's make and model, Android and Avoenix versions, the approximate country of your connection, how many times you signed in, and first and last seen times. A private key is also stored (as a one-way hash) so only your install can send updates. Only the Avoenix operator can see it, on a password-protected admin page.

## What is not stored

Provider tokens and ID tokens (used once, then discarded), your profile photo, and anything from your screen, notifications, flows, files or recordings.

## Google

It only proves who is signing in. It does not own your profile. Linking is recorded on this phone. If you sign in on another phone with the same Google account, our server recognises it as the same person, but your profile and flows do not move across. See [Google Sign-In](/google-signin).

## Backups

The account file is kept separate from settings. **Backup and Restore never reads or writes it**, and **Delete all app data** leaves it alone.

## Removing your account data

- **Remove my record from Avoenix servers** (Account screen) deletes your server record. Signing in again adds a new one.
- **Sign out** ends the session and keeps the local profile and the server record.
- **Uninstall Avoenix**, or clear Avoenix's storage in Android settings, removes the profile and everything else in private storage.
- To have your server record deleted without the app, email {{email}} from your Google account's address.
- Revoke Avoenix inside your Google account if you want to remove that connection on their side.

Avoenix does not back up its private storage to the cloud (Android auto-backup is turned off for the app).
