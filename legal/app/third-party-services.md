---
title: Third-party services
summary: Every outside company or component Avoenix touches, and what for.
group: Third parties
order: 1
version: 1.2
updated: 2026-12-05
---
# Third-party services

Avoenix has no advertising, analytics or crash-reporting services. These are the outside parties it can involve.

| Party | What for | When | Their terms |
|---|---|---|---|
| **Google** (Sign in with Google through Android Credential Manager, Google Play services) | Optional sign-in | Only when you sign in | Google Terms and Privacy Policy |
| **Android and your phone maker** | The operating system, permission prompts, backups you choose | Always | Their own |
| **Google Play** | Where you may get Avoenix | At install | Google Play Terms |
| **Vercel** | Hosts this website and the Avoenix sign-in service | When you visit the site, or sign in to the app | Vercel Privacy Policy |
| **Neon** | Stores the sign-in record (database) | Only if you sign in to the app | Neon Privacy Policy |
| **GitHub** | Hosts the Avoenix releases and the public version information that *Check for updates* reads | Only when you tap *Check for updates*, or download from the releases page | GitHub Terms and Privacy Statement |
| **Google ML Kit text recognition** | Reads the words on the screen for the *Read the words on screen* step. It is built into the app: **no download and no network**, and nothing is sent to Google | Only when a flow asks and a Supported App is on screen | Google ML Kit terms |
| **Android Keystore and BiometricPrompt** | Keep encryption keys that cannot be exported, and check your fingerprint, face or screen lock. Parts of Android; Avoenix never sees your biometrics | When you use the lock, Protected flows or encryption | Android and your phone maker |

## Details

- [Google Sign-In](/google-signin)
- [Open-source licenses](/licenses)

## Other apps you automate

When a flow works inside another app, that app's terms and privacy policy apply to what happens in it. Avoenix is not affiliated with those apps.

## Logos and names

Google, Android, Google Play and other names are trademarks of their owners. Their use here does not imply endorsement. See [Brand and trademarks](/brand-and-trademarks).
