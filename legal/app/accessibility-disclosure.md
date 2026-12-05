---
title: Accessibility service disclosure
summary: The prominent disclosure for Avoenix's use of Android's Accessibility API.
group: Privacy and data
order: 4
version: 1.1
updated: 2026-12-05
---
# Accessibility service disclosure

Avoenix uses Android's **Accessibility API**. It is not used for accessibility aids. It is used to automate your phone because **you** asked it to.

## What it does

- **Reads** text and layout on screen in the apps you select, so a flow can find a button or check a condition and so you can inspect a screen.
- **Acts** by tapping and scrolling for you when a flow you built runs.
- **Watches** window changes to know when an app is open.
- **Reads the picture of the screen** (Android 11 and newer), only when a flow you built has a *Read the words on screen* step, only while one of your selected apps is on screen. The picture is turned into text on the phone by a recogniser built into Avoenix, with no network, and thrown away at once. The text goes into a variable that exists only until the flow ends.
- **Sees the two volume keys**, only while a flow is running and only if you left that switch on, so pressing both stops the flow. Key presses are never stored or sent, and all other keys pass straight through.

## What it does not do

- It does not read password fields as text. A picture of a password field is a picture, so do not point *Read the words on screen* at one.
- It does not work in apps you have not selected.
- It does not send what it sees anywhere. Observations stay in memory on your phone and are dropped after the number of days you choose (1 to 30), or when the app closes.
- It does not use what it sees for ads, profiling or sale.
- It does not change settings, install apps or grant permissions on its own.

## You are in control

- The service is off until you turn it on in Android settings. Android shows its own warning first.
- You choose which apps it may work in, in Supported Apps.
- Emergency stop stops a running flow at once.
- You can turn the service off at any time in Android settings or the Permission Centre.

## Why this needs your trust

Accessibility is a powerful permission. Only enable it if you understand and accept this disclosure. If you do not accept it, do not turn it on; the rest of Avoenix (for example overlay screenshots) still works without it. See [Permissions explained](/permissions) and [Privacy Policy](/privacy).
