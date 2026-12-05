---
title: Permissions explained
summary: Every Android permission Avoenix asks for, why, and what happens if you say no.
group: Privacy and data
order: 3
version: 1.1
updated: 2026-12-04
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
| Internet (`INTERNET`) | Sign in with Google, and send the small sign-in record to Avoenix | Optional account | Sign-in is unavailable |

## The sensitive ones in plain words

- **Accessibility** can in principle read anything on screen. Avoenix limits itself to the apps you select, never reads password fields, and keeps what it sees in memory only. See [Accessibility disclosure](/accessibility-disclosure).
- **Notification access** can in principle see every notification. Avoenix reads title and text only for apps you approve. See [Notification access](/notification-access).
- **Display over other apps** lets Avoenix draw above other apps. See [Overlay](/overlay-disclosure).
- **Screen capture and microphone** can record sensitive content. See [Screen capture and microphone](/screen-capture-and-audio).

## Your control

Permission Centre shows each permission with its purpose and status, and a way to grant or take it back.
