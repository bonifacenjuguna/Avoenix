---
title: Privacy Policy
summary: What Avoenix handles, where it stays, and what the few exceptions are.
group: Privacy and data
order: 1
version: 1.2
updated: 2026-12-05
---
# Privacy Policy

**The short version:** Avoenix keeps your flows, files, recordings and settings on your phone. If you choose to sign in with Google, we also keep a small record of that sign-in on our server so we can count and support users. We do not sell it, share it for advertising or use it for ads.

This policy is from {{owner}} ("we"). It covers the Avoenix Android app and this website ({{site}}).

## 1. What Avoenix handles on your phone

Avoenix needs to see and act on your screen to do its job. Depending on the features you turn on, it handles:

- **Screen content** of the apps you select (text, buttons, layout), through Android's Accessibility service. Kept in memory only, for a number of days you choose (1 to 30), then dropped. Password fields are never read.
- **Notifications** from apps you approve: title and text are read to match your rules, then dropped. History keeps only the rule, app, flow, result and a reason.
- **Screenshots and recordings** you make, saved on your phone. Recordings include sound from the microphone by default (Android asks for permission first); you can turn sound off in Capture Studio.
- **Flows, schedules, rules and settings** you create, stored privately on your phone.
- **Your local profile** if you create one: a random ID, a display name, an avatar, and the ID of any linked Google sign-in.
- **Basic diagnostics** shown inside the app (for example, run results). They stay on your phone.

A full table is in [Data Avoenix handles](/data-we-handle).

## 2. What we receive

We do not receive any of the data in section 1 (screen content, notifications, screenshots, recordings, flows or settings). Avoenix has no analytics, no advertising SDK and no crash reporter that uploads data.

We receive data **only if you sign in with Google**. Then Avoenix sends our server a small record:

- Your Google account ID, name and email address, and whether Google has verified the email.
- The display name on your Avoenix profile and the random ID of this install.
- Your phone's make and model, its Android version and the Avoenix version.
- The approximate country of your connection (taken from the request, not from your location).
- How many times you signed in, and when you first and last used Avoenix.

The Google sign-in token is used once to prove who you are, checked with Google, and not stored. We use the record to count users, see which versions and phones are in use, give support and keep the service safe. It is visible only to the Avoenix operator, on a private admin page protected by a password.

## 3. When the internet is used

Only because of optional sign-in, and the optional update check:

- **Google:** your phone asks Google to sign you in. Avoenix checks Google's signature on the result on your phone.
- **Avoenix server:** right after you sign in, the record in section 2 is sent to us. While you stay signed in, Avoenix sends a small "still here" update (at most every 6 hours) with your app version and display name.

- **GitHub (update check):** only when you tap *Check for updates*. Avoenix asks GitHub for two public files from the Avoenix project and, if you choose, downloads the new version. GitHub sees an ordinary web request (your IP address and a generic user agent), as with any website. Avoenix checks the file's SHA-256 and signing certificate on your phone before offering to install it, and never checks or installs by itself.

If you do not sign in and do not check for updates, Avoenix sends nothing anywhere.

**On your phone only:** the fingerprint, face and screen-lock check is done by Android, never by Avoenix. Reading text on the screen (text recognition) happens inside the app with no network. A place trigger compares your phone's position with a place you chose, on the phone, and drops the position at once. Flows, schedules and rules are stored encrypted.

Google handles your data under its own policies. See [Google Sign-In](/google-signin) and [Third-party services](/third-party-services).

## 4. Sharing

We do not sell your personal data and we do not share it for advertising. The sign-in record is stored for us by our infrastructure providers (see [Third-party services](/third-party-services)), who may only process it to run the service. We may disclose it if the law requires. You can share your own screenshots, recordings and backups with other apps using Android's share sheet; what happens then is up to you and the app you share with.

## 5. How long data stays

See [Retention and deletion](/data-retention). In short: your sign-in record stays on our server until you remove it (Account, then Remove my record from Avoenix servers) or ask us to; observations are short-lived and in memory; your flows and settings stay until you delete them or uninstall; screenshots and recordings stay until you delete them.

## 6. Security

Data stays in Avoenix's private storage or in files you choose. Backups can be password-protected with AES-256. Android's own protections apply. See [Security](/security).

## 7. Your choices and rights

You can turn off any engine, revoke any permission, delete all app data, sign out, remove your record from our server, and delete your files at any time. Depending on where you live you may have further legal rights. See [Your privacy rights](/your-rights) and [Data deletion](/data-deletion).

## 8. Children

Avoenix is not directed at children under 13. See [Children and age](/children).

## 9. This website

The website serves static pages. We do not use tracking cookies or analytics on it. A private admin area, for the operator only, uses one sign-in cookie. Our hosting provider (Vercel) may process technical logs such as IP address and request time to deliver and protect the site. See [Cookies and website](/cookies).

## 10. Changes

If this policy changes, the version and date change and the app will tell you about important changes. The latest version is at {{site}}/privacy.

## 11. Contact

{{owner}} · {{email}}

Effective {{effective}}.
