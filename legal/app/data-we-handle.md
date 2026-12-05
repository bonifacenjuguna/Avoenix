---
title: Data Avoenix handles
summary: A plain table of every kind of data, where it lives, how long, and whether it leaves your phone.
group: Privacy and data
order: 2
version: 1.2
updated: 2026-12-05
---
# Data Avoenix handles

Nothing in this table is sent to us except the sign-in record, and only if you sign in. Since v0.0.3 your stored flows, schedules, rules and histories are kept encrypted on the phone (see [Security](/security)). "Leaves phone" means it is sent anywhere by Avoenix.

| Data | Why | Where it lives | How long | Leaves phone |
|---|---|---|---|---|
| Screen observations (text, layout of selected apps) | Run flows, Inspector | Memory only | Up to the days you set (1 to 30), or until the app closes | No |
| Notification title and text (approved apps) | Match your rules | Read, matched, dropped | Not kept | No |
| Recent notifications list (optional, off by default) | Help you write rules | Memory only, last 15 | Until app closes | No |
| Notification rule history | Show what ran | Private storage | Until you clear it | No |
| Flows, schedules, notification rules | Your automation | Private storage | Until you delete them | No |
| Overlay and app settings | Your preferences | Private storage | Until you delete them | No |
| Screenshots | You asked for them | Pictures/Avoenix | Until you delete them | No (unless you share) |
| Screen recordings (microphone sound on by default, can be turned off) | You asked for them | Movies/Avoenix | Until you delete them | No (unless you share) |
| Local account: ID, name, avatar | Your profile | Private storage | Until you uninstall | Name only, if you sign in (see below) |
| Linked sign-in IDs (Google) | Show what is linked | Private storage | Until you unlink or uninstall | No |
| Sign-in tokens | Prove who you are once | Not stored | Discarded straight away | Sent to Google, and to our server once so it can check it with Google (not kept) |
| Sign-in record: Google ID, name, email, install ID, phone model, Android and app version, country, first and last seen | Count and support users | Avoenix server | Until you remove it in the app or ask us | Yes, only if you sign in |
| Backup files (.avx) | Move or keep your flows | Where you save them | Until you delete them | No (unless you share) |
| Run and activity history | Show what happened | Memory and private storage | See retention setting | No |
| Flow run history with each step's result (no text read from the screen) | Show what a run did | Private storage, encrypted | The newest 100 runs, until you clear it | No (unless you share it, with names hidden if you choose) |
| Flow version history | Take a change back | Private storage, encrypted | The newest 10 versions per flow, deleted with the flow | No |
| Variables of a running flow, and text read from the screen into them | Let a flow count, compare and decide | Memory only | Until the flow ends | No |
| A place you chose for a place trigger (latitude, longitude, size, name) | Start a flow when you arrive or leave | Inside the flow, in private storage | Until you change or delete the flow | No (unless you share the flow) |
| Your phone's position while a place trigger is switched on | Work out arriving and leaving | Memory only, each fix is compared and dropped | Not kept | No |
| Backup password, if you chose to remember it | One-touch backup and restore | Private storage, encrypted with a key that needs your fingerprint or face | Until you remove it, or Android removes the key when fingerprints change | No |
| Automatic-backup password and the folder you chose | Make automatic backups | Private storage, encrypted with a device-bound key | Until you remove them | No |
| Automatic backups | Keep a safe copy | The app's own storage, and optionally the folder you chose | The newest 3, 5 or 10, until you delete them (the app's copies go when you uninstall) | Only to the folder you picked, which may be a cloud drive's |
| Signers you chose to trust | Recognise a flow's sender | Private storage | Until you clear the app's data | No |
| Update check: the published version information and, if you download, the update file | Tell you a newer version exists and install it | Memory and the app's cache (deleted when the next check or download starts) | Only while needed | The request goes to GitHub (see Third-party services); nothing about you is sent beyond what any web request carries |

## What is never collected

Passwords, one-time codes read from password fields, contacts, advertising ID, phone number, analytics, crash reports. Avoenix never stores or sends your location: if you use a place trigger, the phone's position is compared on the phone with the place you chose and dropped. Your email address is sent to us only if you sign in with Google.

## What can be on your screen

Avoenix cannot control what other apps show. If you capture or observe your screen, other people's details may be in it. See [Screen capture and microphone](/screen-capture-and-audio).
