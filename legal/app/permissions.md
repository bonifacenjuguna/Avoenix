---
title: Permissions explained
summary: Every Android permission Avoenix asks for, why, and what happens if you say no.
group: Privacy and data
order: 3
version: 1.2
updated: 2026-12-05
---
# Permissions explained

Avoenix asks for a permission only when you turn on the feature that needs it. You can withdraw any permission later in Android settings, or from the Permission Centre.

| Permission | What it lets Avoenix do | Needed for | If you say no |
|---|---|---|---|
| Display over other apps (`SYSTEM_ALERT_WINDOW`) | Show the floating control above other apps | Overlay | No floating control |
| Accessibility service | Read the screen of apps you select, tap and scroll | Observation, Inspector, flows that tap | No observing or tapping |
| Notification access | Read notifications from apps you approve | Notification rules | Rules cannot trigger |
| Screen capture (Android's one-time prompt) | Capture the screen | Screenshots, recordings | No capture |
| Microphone (`RECORD_AUDIO`) | Add your voice or sound to recordings | Recording with audio | Recordings are silent |
| Notifications (`POST_NOTIFICATIONS`) | Show Avoenix's own notices, such as a running recording | Status and alerts | No Avoenix notices |
| Photos and videos (`READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`) | Show your own captures in Library | Library | Library cannot list files |
| Storage (older Android only) | Save and read captures on Android 9 and below | Capture and Library | Same as above |
| Exact alarms (`SCHEDULE_EXACT_ALARM`) | Run a schedule at the exact minute | Scheduler (optional) | Schedules run at Android's approximate time |
| Run at start-up (`RECEIVE_BOOT_COMPLETED`) | Plan schedules again after a restart | Scheduler | Schedules are re-planned when you next open Avoenix |
| Foreground services | Keep the overlay and recordings running with a visible notice | Overlay, Capture | These features cannot stay running |
| Internet (`INTERNET`) | Sign in with Google, send the small sign-in record to Avoenix, and check for updates when you tap *Check for updates* | Optional account, optional update check | Sign-in and the update check are unavailable |
| Fingerprint or face (`USE_BIOMETRIC`) | Show Android's own prompt for the Avoenix lock, Protected flows and the saved backup password. Avoenix never sees your fingerprint or face, only Android's yes or no | App lock and Protected flows | Use your screen lock, or leave the lock off |
| Vibration (`VIBRATE`) | Small haptic vibrations (a switch, a finished flow, a capture). One switch in Appearance turns them off | Haptic feedback | Nothing vibrates |
| Network state (`ACCESS_NETWORK_STATE`) | Notice that Wi-Fi connected or disconnected (nothing else about the connection) | The Wi-Fi trigger | The Wi-Fi trigger does not fire |
| Nearby devices (`BLUETOOTH_CONNECT`, Android 12 and newer) | Notice that a Bluetooth device connected or disconnected. Avoenix does not read device names or addresses | The Bluetooth trigger | The Bluetooth trigger does not fire |
| Location (`ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`) | Compare your phone's position with a place you chose, on the phone, to start a flow when you arrive or leave. Asked for only when you set such a trigger. Your position is never stored or sent | The place triggers | The place triggers do not fire |
| Install apps (`REQUEST_INSTALL_PACKAGES`) | Hand an update you downloaded and Avoenix verified to Android's installer. Android asks you to confirm | Check for updates | You can still install updates yourself from the website or GitHub |

## The sensitive ones in plain words

- **Accessibility** can in principle read anything on screen. Avoenix limits itself to the apps you select, never reads password fields, and keeps what it sees in memory only. Since v0.0.3 it can also read the picture of the screen (only on request, only in your Supported Apps) and see the two volume keys (only while a flow runs). See [Accessibility disclosure](/accessibility-disclosure).
- **Notification access** can in principle see every notification. Avoenix reads title and text only for apps you approve. See [Notification access](/notification-access).
- **Display over other apps** lets Avoenix draw above other apps. See [Overlay](/overlay-disclosure).
- **Screen capture and microphone** can record sensitive content. See [Screen capture and microphone](/screen-capture-and-audio).

## Your control

Permission Centre shows each permission with its purpose and status, and a way to grant or take it back.
