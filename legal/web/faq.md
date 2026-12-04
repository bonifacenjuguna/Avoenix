---
title: Privacy and permissions FAQ
summary: Short answers to the questions people ask most, in five groups. Tap a question to open it.
group: Support
order: 3
version: 1.1
updated: 2026-12-04
layout: faq
---
# Privacy and permissions FAQ

## Your data

### Does Avoenix send my data to you?

Not your flows, files, recordings or screen. If you sign in with Google, a small record (name, email, install ID, phone model, versions, country) is sent to our server so we can count and support users. If you never sign in, nothing is sent. See the [Privacy Policy](/privacy).

### Is there any tracking, advertising or analytics?

No advertising, no analytics SDK and no crash reporter that uploads data. The only thing we count is the optional Google sign-in record. Every outside party it can involve is listed in [Third-party services](/third-party-services).

### What can leave my phone?

Only four things, and each one is your choice: the Google sign-in and its small server record if you sign in, files you share through Android's share sheet, and backups you save somewhere you pick. See [Data Avoenix handles](/data-we-handle).

### What survives uninstall?

Your screenshots and recordings in `Pictures/Avoenix` and `Movies/Avoenix`. Everything else is removed. See [Retention and deletion](/data-retention).

### How do I delete everything?

Open Avoenix, then the menu, then About, and use the delete options. Then uninstall, and delete your captures if you want them gone too. The steps are in [Data deletion](/data-deletion).

## Permissions

### Why does it need the Accessibility service?

To read the screen of apps you select and to tap and scroll for you. It never reads password fields. See [Accessibility service disclosure](/accessibility-disclosure).

### Why does Android show a scary warning when I turn it on?

Because Accessibility is a powerful permission, and Android warns about every app that asks for it. Avoenix explains it first and only works in apps you select. Do not turn it on if you do not accept the disclosure; the rest of Avoenix, such as overlay screenshots, still works.

### Can Avoenix read all my notifications?

Only apps you approve are read, only to match your rules, and the text is dropped. See [Notification access](/notification-access).

### Does it record me secretly?

No. Android shows its own capture prompt and Avoenix shows a notice while recording. Microphone sound is on by default (Android asks for permission first) and you can turn it off in Capture Studio. See [Screen capture and microphone](/screen-capture-and-audio).

### Why does it draw over other apps?

To show its small floating control with tools like Screenshot, Record and Observe. It draws only Avoenix's own controls and does not read other apps by itself. See [Overlay and foreground services](/overlay-disclosure).

### What happens if I say no to a permission?

Only the feature that needs it stops working. The table in [Permissions explained](/permissions) lists what happens for each one.

## Safety

### Can Avoenix get my account banned in another app?

Possibly. Some apps forbid automation. That risk is yours, so check the other app's rules first. See the [Automation disclaimer](/automation-disclaimer).

### What if a flow does something I did not mean?

Use **Emergency stop** from Home or from the overlay while a flow runs. To avoid surprises, use **Test run** before a flow runs on its own, and avoid automating payments or messages to other people.

### Are flows from other people safe?

Not automatically. A flow or backup from someone else can do harmful things, so read it before you run it. See [Backup and restore data](/backup-data).

### Can a notification rule get stuck in a loop?

Avoenix guards against it. A loop breaker pauses a rule after 8 fires in 10 minutes and tells you, and there is a global limit of 10 starts a minute. See [Notification access](/notification-access).

### How do I report a security problem?

Email {{email}} with "Security" in the subject. See [Security](/security).

## Accounts and backups

### Can I use it without an account?

Yes. Every feature works without one.

### Is the sign-in safe?

Avoenix keeps no tokens, email or photo. It checks Google's signed result on your phone and then discards it. See [Google Sign-In](/google-signin).

### Does my profile follow me to a new phone?

No. Your optional profile lives only on the phone where you made it, and Backup and Restore never reads or writes it. See [Account and sign-in data](/account-data).

### What is in a backup?

Your flows, and optionally your settings. Never screenshots, recordings, observations, history, your account or anything secret. See [Backup and restore data](/backup-data).

### I forgot my backup password. Can you recover it?

No. We never have it, so we cannot recover the backup. Use a password manager for backup passwords.

## About Avoenix

### Who makes Avoenix?

{{owner}}, in {{country}}. See [About Avoenix](/about).

### Who can use it?

You must be at least 13 (16 where your country sets a higher age) and old enough to agree to the terms. See [Children and age](/children).

### Which Android versions work?

Android 8.0 or newer.

### How do I know my download is genuine?

Compare its checksum and signing certificate with the published values. See [Download and verify](/verify-download).

### Where are the open-source licences?

In [Open-source licenses](/licenses), and also inside the app.

### I could not find my answer.

Write to us. See [Contact and support](/contact) for what to include.
