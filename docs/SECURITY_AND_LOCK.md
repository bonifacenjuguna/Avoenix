# App lock, protected flows and encryption on the device

New in v0.0.3. Everything here runs on the phone. Avoenix never sees a fingerprint or face (the system does the check and says yes or no),
and nothing here is sent anywhere.

## 1. The Avoenix lock

Settings → *Security and lock* → *Lock Avoenix*. Turning it on (or off) first asks for a check, so you know it works.

* The check is the Android system prompt: **fingerprint or face** (a "strong" biometric), with your **screen lock** (PIN, pattern or password) as a back-up.
  On Android 9 and 10 the platform only allows a "weak" biometric in that mix, so that is what is used there.
* The lock screen is opaque and swallows every touch. The app underneath stays where it was, so you come back to the same screen.
* **When it locks:** immediately, or after 30 seconds, 1, 5 or 15 minutes in the background (default 30 seconds). The time away is measured with the phone's monotonic clock, so
  changing the date cannot extend it, and a restart always locks. "Immediately" also locks when you leave to pick a file.
* **Wrong tries:** after five failed checks in a row, unlocking pauses for 30 seconds, then 1, 2, 4 ... minutes up to 15. A success resets the count. The pause survives closing the app.
* **If the phone has no screen lock any more** nothing can be checked, so the lock switches itself off with a message instead of locking you out.
* The lock covers the **app only**. Schedules, notification rules, triggers and running flows are not stopped by it.
* **Hide Avoenix in Recents and block screenshots** sets Android's secure-window flag. This also means Avoenix's own screenshot tool shows a blank picture while the Avoenix app itself is on screen.

## 2. Ask again before sensitive actions

A second check is asked for, if you left that switch on, before: restoring or importing a backup, making or sharing a backup, sharing a flow, turning on the Accessibility Engine,
opening the Library, and signing out or removing your record. A successful check covers a second action for 30 seconds. These only apply while the Avoenix lock is on.

## 3. Guarded entry points

The overlay (screenshot, record, run a flow), the Quick Settings tiles, the home-screen widget and app shortcuts can start things from outside the app. With *Guard the overlay, tiles, widgets and
shortcuts* on, they first ask for the check, unless you unlocked Avoenix within the lock time (so "Immediately" asks every time). On a locked phone the tiles ask for the phone to be unlocked first.
Services cannot show the system prompt, so they open a small see-through screen (`AuthGateActivity`) that shows it, runs the waiting action once on success and closes.

## 4. Protected flows

In a flow's menu, *Protect with fingerprint or lock*. A protected flow asks for the check to be **opened**, **run by hand** (list, overlay, widget, shortcut), **switched on** and **deleted**. Removing the protection asks too.
This works even when the Avoenix lock is off, as long as the phone has a screen lock.
A protected flow that you have switched on still starts by itself from its schedule, notification rule or trigger: nobody is there to ask, and you authorised it when you switched it on.

## 5. Encryption on this device

| What | How |
|---|---|
| Kept encrypted | flows, schedules and their run records, notification rules and their records, flow version history, flow run history |
| Cipher | AES-256-GCM, a fresh 12-byte nonce for every value, the setting's name bound in as associated data (so a value copied to another setting does not open) |
| Key | A random 256-bit data key, stored only *wrapped* by an Android Keystore key that cannot be exported (hardware-backed where the phone has it) |
| Format | `enc1:` + Base64(nonce + ciphertext + tag) |
| Needs a fingerprint? | **No.** Schedules and notification rules have to work while the phone is locked and Avoenix is closed. |

What it protects against: someone copying the app's files (a rooted file manager, a phone taken apart, a forensic image) without the phone's Keystore. What it does **not** protect against:
someone who can use the phone with Avoenix unlocked (that is the Avoenix lock's job), or malware running as Avoenix.

* On by default; turn off in *Security and lock → Encryption on this device*. Data is re-written in the chosen form straight away, and reading copes with both.
* Existing v0.0.2 data is encrypted the first time v0.0.3 starts.
* If the Keystore cannot be used on a phone, Avoenix keeps working with readable private storage and says so in Settings.
* If Android loses the key (for example after a restore to another phone), data encrypted with it cannot be read; the app starts empty. This is why backups matter.

## 6. The biometric-gated key (saved backup password)

When you protect a backup with a password you can choose *Remember it with my fingerprint or face*. The password is encrypted with an AES key in the Keystore that
requires a strong biometric for **every** use (`setUserAuthenticationRequired`, per-use, bound to a `CryptoObject`) and is invalidated when fingerprints are added or removed
(`setInvalidatedByBiometricEnrollment`). Only the ciphertext is kept; the password is wiped from memory after use. It is never part of a backup.

The password for **automatic** backups is different: it has to be usable in the background, so it is sealed with the device-bound key of section 5 (no fingerprint) and never stored readable.

## 7. Emergency stop

While a flow runs, a firm shake (three jolts above 2.7 g within 1.2 seconds) or both volume keys pressed together stop it. The motion sensor is only listened to while a flow runs,
readings are compared with a threshold and dropped, and key presses are never stored. The volume-key version needs the Accessibility Engine and consumes only the press that completes the pair.

## 8. Where it lives

| File | Role |
|---|---|
| `security/LockPolicy.kt` | The rules (pure, tested): when to lock, wait times, grace windows |
| `security/VaultCodec.kt`, `Vault.kt` | The value format (pure, tested) and the Keystore key |
| `security/Biometrics.kt` | The system prompt and the biometric-gated key |
| `security/AppLock.kt`, `AuthGate.kt`, `LockScreen.kt` | State, checks, the see-through gate and the lock screen |
| `ui/SecurityScreen.kt` | The settings page |
| `automation/EmergencyGestures.kt`, `core/ShakeDetector.kt` | Shake and volume chord |
