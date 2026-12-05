---
title: Legal changelog
summary: Every change to Avoenix's terms and policies, newest first.
group: Support
order: 4
version: 1.4
updated: 2026-12-05
---
# Legal changelog

Each entry says what changed and when. Minor wording fixes are not listed.

## 2026-12-05, lock, encryption, update check and new triggers (version 1.4)

**This adds features that handle data on your phone. Nothing new is sent to us.** The only new internet use is an optional request to GitHub when you tap *Check for updates*.

- **New:** an app lock and Protected flows (your fingerprint, face or screen lock, checked by Android, never by Avoenix); your stored flows, schedules, rules and histories are encrypted on the phone with a key in the Android Keystore.
- **New:** flow triggers for the charger, Wi-Fi, Bluetooth and places. A place trigger uses location permission, only when you set one; the position is compared on the phone and never stored or sent. Bluetooth and Wi-Fi triggers read only "connected" or "disconnected".
- **New:** a step that reads the words on the screen with text recognition built into the app (no network), only in your Supported Apps and only when a flow asks. The accessibility service can now take that screenshot and see the volume keys (to stop a running flow).
- **New:** automatic backups (optionally copied to a folder you pick, only when password-protected), a backup password you can remember behind your fingerprint, and signed single-flow sharing with a safety review. Run history and flow version history are now kept on the phone, encrypted.
- **New:** *Check for updates* asks GitHub for two public files only when you tap it, and checks the download's SHA-256, package, version and signing certificate on your phone before offering to install it.
- **New permissions:** fingerprint or face (`USE_BIOMETRIC`), vibration, network state, nearby devices, location, and install apps (to hand a verified update to Android). Each is used only for the feature named in Permissions explained.
- **Also:** a new logo.
- Updated documents: Permissions explained, Data Avoenix handles, Privacy Policy, Security, Backup and restore data, Third-party services, Accessibility service disclosure, Retention and deletion, Privacy at a glance, Privacy and permissions FAQ, Download and verify.

## 2026-12-04, download page always shows the current file (version 1.3)

**No change to the terms or to how Avoenix handles your data.** The Download and verify page now shows the current version, file name and SHA-256 checksum, filled in automatically from the published file, and it uses the correct file name (it previously left out the "v").

## 2026-12-04, sign-in record on our server (version 1.1)

**This changes how Avoenix handles your data if you sign in with Google.** If you never sign in, nothing changes and nothing is sent.

- **New:** after you sign in, Avoenix sends a small record to our server: your Google account ID, name and email (and whether it is verified), your display name, a random install ID, your phone's make and model, Android and Avoenix versions, the approximate country of your connection, and sign-in counts and times. While you stay signed in, a small update is sent at most every 6 hours. Your flows, files, recordings, notifications and screen are never sent.
- **Why:** to count users and see which versions and phones are in use, to give support, and to keep the service safe. Only the Avoenix operator sees it, behind a password.
- **Your control:** **Remove my record from Avoenix servers** on the Account screen deletes it immediately, or email us.
- **Service providers:** the website and sign-in service run on Vercel and the record is stored in Neon (added to Third-party services).
- **Also:** recording sound is now on by default (Android still asks for microphone permission, and you can turn it off); a private admin area uses one sign-in cookie for the operator only.
- Updated documents: Privacy Policy, Account and sign-in data, Google Sign-In, Data Avoenix handles, Third-party services, Permissions explained, Screen capture and microphone, Security, Children and age, Your privacy rights, Data deletion, Cookies and website, Privacy at a glance, FAQ.

## 2026-12-01, website redesign

A new look and easier navigation. **No change to the terms or to how Avoenix handles your data.**

- New pages: About Avoenix, Privacy at a glance, Glossary, Download and verify.
- New: search across every document, a full list of documents on one page, light and dark appearance, and a printable layout.
- Expanded: the FAQ now has five groups of questions, and the contact page says what to include for each kind of message.
- Added a standard security contact file at `/.well-known/security.txt`.

## 2026-11-30, version 1.0

First publication of all documents:

- Terms of Use, Acceptable Use Policy, Automation disclaimer, Your content
- Privacy Policy, Data Avoenix handles, Permissions explained
- Accessibility, Notification access, Screen capture and microphone, Overlay disclosures
- Account, Backup, Retention and deletion, Children and age, Security, Your privacy rights
- Third-party services, Google Sign-In, Brand and trademarks, Open-source licenses
- Website: Data deletion, Contact, FAQ, Cookies, Website terms, Copyright and takedown
