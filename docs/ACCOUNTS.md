# Accounts (optional)

Avoenix works fully without an account. Signing in is optional. It gives you a **profile that lives on this phone** and adds a **small sign-in record on the Avoenix server** so the owner can count and support users (see [ADMIN.md](ADMIN.md)).

## The idea

- The **local account** is the identity inside Avoenix. It gets a random UUID (v4) on the device when it is created. That UUID never changes. It is the install ID the server links to the Google account (see "The Avoenix server" below).
- **Google** is only a way to prove who is signing in. It never owns the profile. Display name and avatar belong to the local account.
- A provider identity can belong to only one local account on the phone, and accounts are **never merged automatically** (not by email, not by name).
- The last remaining sign-in method can never be unlinked. This rule is enforced in `AccountManager`, not just in the UI.
- Signing out ends the session and nothing else. There is no deletion of the local profile in the app (uninstall or clear storage); the **server record** can be removed with "Remove my record from Avoenix servers" on the Account screen.

## What lives where (please read)

- **On the phone:** the profile (UUID, name, avatar, linked sign-in IDs). Linking is recorded on this phone and does not carry to another phone.
- **On the Avoenix server, only if you sign in:** a small record, described in "The Avoenix server" below. Flows, files, recordings, notifications and app lists are never sent.

## What is stored

`files/account/account.json` in the app's private storage: the local UUID, display name, avatar reference, and for each linked provider its stable user id and the time it was linked.

Not stored on the phone: provider tokens, ID tokens, emails, profile photos. Because no token is kept, there is nothing for Android Keystore to protect and nothing that can expire; if a person revokes Avoenix in their Google account, Avoenix finds out the next time that provider is used and the sign-in simply fails.

The file is separate from the app's settings preferences, so **Backup & Restore never reads or writes it** and "Delete all app data" leaves it alone.

## How a sign-in is checked

- **Google** (Credential Manager, the current recommended API): the ID token is verified on the phone against Google's published signing keys (RS256), the issuer, the audience (your web client id), the expiry and a fresh random nonce. The token is then discarded. See `GoogleIdTokenVerifier`.

## Setting up credentials (developer)

Nothing secret is in the source. Put these in `local.properties` (git-ignored; see `local.properties.example`), or in environment variables or `gradle.properties`. A missing value just leaves that provider disabled in the app.

```
GOOGLE_WEB_CLIENT_ID=...apps.googleusercontent.com
```

### Google

1. Google Cloud Console: create a project, configure the OAuth consent screen.
2. Create an **OAuth client ID of type Android**: package `com.avoenix.app` plus the SHA-1 of your signing key (debug key for testing: `./gradlew signingReport`). Add the release key's SHA-1 too, and Play App Signing's if you use it.
3. Create an **OAuth client ID of type Web application**. Its client id is `GOOGLE_WEB_CLIENT_ID`. (Credential Manager needs this one; the Android client just has to exist for the same project.)
4. The phone needs Google Play services and at least one Google account.

### Official logos (required before release)

Google requires its official, unaltered logo on sign-in buttons. The official multicolour "G" is included as an Android vector drawable and must not be recoloured or restyled:

- `app/src/main/res/drawable/ic_google_logo.xml` — from Google's Sign in with Google branding guidelines (developers.google.com/identity/branding-guidelines).

Import the official SVG with Android Studio: *Right-click res/drawable, New, Vector Asset, Local file (SVG)*. Keep full colour and proportions. The app picks it up by name automatically; until it exists a neutral icon is shown.

## Code map

| Piece | File |
|---|---|
| Rules (sign in, link, unlink, sign out, name) | `account/AccountManager.kt` |
| Models and errors | `account/AccountModels.kt` |
| Persistence (swappable) | `account/AccountStore.kt` |
| What screens call | `account/Accounts.kt` |
| Google | `account/GoogleAuth.kt`, `GoogleIdTokenVerifier.kt` |
| Server record (register, ping, delete) | `account/ServerSync.kt` |
| Screens | `ui/AccountScreen.kt`, Settings hub in `ui/ActivitySettingsScreens.kt` |
| Mascot (Avo) | `branding/avoenix-mascot.png` (master, transparent), `res/drawable-nodpi/ic_avatar_avo.png` (profile avatar crop), `res/drawable-nodpi/avo_mascot.png` (full body, used in Overlay Studio) |

## The Avoenix server

Right after a successful Google sign-in, `account/ServerSync.kt` sends the Google ID token (once), the display name, the UUID of this install, the phone make and model, the Android version and the app version and build to `https://avoenix.vercel.app/api/app/register`.
The server asks Google to confirm the token (and checks its audience), then stores the record in Neon Postgres. The token itself is never stored. The server returns a private key that the app keeps in its own preferences; only a SHA-256 hash of it is stored server-side.

While signed in, the app sends a small ping (at most every 6 hours, from `Accounts.onAppOpen`) with that key, the app version and the display name, which feeds "last seen" and "active users". If the server no longer knows the install, pings stop.
Registration and pings run in the background and never block or fail a sign-in. **Remove my record from Avoenix servers** (Account screen) calls `/api/app/delete` with the same key, and the owner can also delete users in the dashboard.

What the server stores, how to set it up and how it is protected is in [ADMIN.md](ADMIN.md). The wording for people is in `legal/app/account-data.md` and `legal/app/privacy.md`.

## Profile picture (local photo)

The pencil in the top-right corner of the profile card changes the picture only (the name is edited under Profile). It opens a sheet with "Choose from gallery" (Android's photo picker, no storage permission) and, once a photo is set, "Remove photo". The chosen image is centre-cropped to a 512 px square JPEG and stored as `files/account/avatar-<userId>.jpg`; the account holds the reference `file:avatar-<userId>.jpg`. Nothing is uploaded. Order of display: own photo, then the provider's picture, then Avo.


## Session lifecycle and diagnostics

- **What a session is.** `active` in `account/account.json` names the signed-in local profile. No token is ever stored, so there is nothing to expire or refresh: Google ID tokens are verified once at sign-in and discarded. Staying signed in is a purely local fact; signing in again always asks Google afresh.
- **Startup validation.** `AccountManager` checks stored data before showing anyone as signed in: the active profile must exist and keep at least one valid sign-in method; duplicate user ids, blank provider ids, an identity claimed by two profiles and blank names are cleaned. A session that fails is ended (`SessionRestore.Rejected`) but profiles are never deleted, so signing in again reopens the same profile.
- **Backup.** `allowBackup="false"` and the file lives outside the backed-up preferences, so Android Auto Backup cannot restore account data into a fresh install.
- **Logs (Settings, share log).** Every attempt gets a short flow id: `Auth flow started`, `Credential request completed`, `Auth cancelled after Nms`, `Token validation: accepted/rejected (reason)`, `Session restored/rejected`, `Session cleared`, `State transition`. Tokens, emails and ids are never logged (and `LogRedactor` runs on every line).
- **"Cancelled" is ambiguous.** Google answers `TYPE_USER_CANCELED / activity is cancelled by the user` both for a real back-press and for some setup problems, so timing cannot separate them (field logs showed 2-3 s cancels on a misconfigured install). One cancel is respected silently; a second within 3 minutes is shown to the person. Every attempt logs a `package=... signingSha1=... webClientProject=...` line: compare that SHA-1 with the Android OAuth client in Google Cloud Console (same project number as the web client, package `com.avoenix.app`).
- **Release vs debug.** They are signed with different keys, so Android refuses to install one over the other (uninstall first). The Google Cloud Android OAuth client needs the SHA-1 of every key you install with: debug, release, and Play App Signing if used. A missing SHA-1 is the first thing to check when only one build type fails.
