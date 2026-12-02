# Notification Rules: architecture

## One rule
A matching notification starts a flow through the existing `AutomationEngine.run()`. Nothing here executes a step itself.
The same two helpers the Scheduler uses (`FlowReadiness.check` and `FlowReadiness.execute`) are shared, so unattended runs
get identical checks and identical timeouts whichever feature starts them.

## Layers
| Layer | Files | Android? | Tested how |
|---|---|---|---|
| Models + JSON | `NotifModels.kt` | no | unit tests |
| Matching | `NotifMatcher.kt` | no | unit tests + 4,048 golden vectors |
| Validation | `NotifRuleValidator.kt` | no | unit tests |
| Safety + dispatch | `NotifDispatcher.kt` (behind `NotifPorts`) | no | unit tests with a virtual clock |
| Real-world side | `AvoenixNotificationListener.kt`, `AndroidNotifPorts.kt`, `NotifRepo.kt`, `NotifRuntime.kt` | yes | manual |
| UI | `ui/NotifRulesScreen.kt` (Rules and History tabs of the Notifications page) | yes | manual |

## How a notification is handled
1. `AvoenixNotificationListener.onNotificationPosted` runs only if the Notification Engine is on and the app is approved
   (Supported Apps, capability "Notifications"). For any other app the title and text are never read.
2. `NotifDispatcher.onPosted`: ignore Avoenix's own notifications and group summaries; ongoing ones only if the rule asks.
3. Rules whose app filter and conditions match are ordered by priority. A repeat of the same notification within 2 minutes is ignored.
4. Per rule, in one atomic step that also reserves the single "triggered flow running" slot: cooldown, hourly limit, global rate
   limit (10 starts per minute), quiet window (30 s after a flow ends, for that rule and for any rule using the same flow),
   loop breaker (8 fires in 10 minutes pauses the rule and tells the user), one triggered flow at a time. Refusals are recorded
   once per rule per minute with a count of what was left out.
5. The flow must exist; if it needs the screen and the phone is locked the rule skips (recording why) or waits up to 5/15/60
   minutes for the unlock (`ACTION_USER_PRESENT`, registered only while the listener is connected); then the shared preflight runs.
6. The flow runs through the Automation Engine and the result is recorded. Only after a successful run, only for a rule where the
   user switched "Dismiss" on, and only for notifications Android marks clearable, is `cancelNotification` asked for.
7. By default the highest-priority matching rule handles the notification; a rule can let lower ones run too.

## Matching
Fields: title, text, or either. Operators: contains, is exactly, starts with, ends with, pattern (`*` any run, `?` one character).
Several terms per condition (any or all); several conditions per rule (AND or OR); optional case sensitivity.
A missing, blank or redacted field never matches. Text is capped at 2,000 characters and terms at 200 before matching.

**There is deliberately no regular-expression option.** On Android `java.util.regex` is backed by a native engine that copies its input, so a
pattern that backtracks badly cannot be interrupted from Kotlin and could freeze the notification service. The pattern operator
does at most (text length x pattern length) steps.

## Privacy
- Notification text is read to match and then dropped. The history stores the rule, app, flow, result and a reason, never text.
- Logs never contain notification content.
- An optional "recent notifications" list (off by default) keeps the last 15 from approved apps in memory only, to help write rules.
  It is wiped when the Notification Engine is switched off or the process ends.
- Turning the Notification Engine off stops processing at once (`requestUnbind`) and clears every in-memory structure.
- Nothing is uploaded. Notification rules never use the network (the app's only internet use is the optional account sign-in).
- Rules are not part of `.avx` backups yet. When they are added they will be opt-in, because the words in a rule can be personal.
- The "Notifications" capability is part of the Supported Apps backup data (an allowlisted value).

## What Android does not allow, and what we do about it
- Notification access can only be granted by the user in Android settings. Avoenix opens that screen and explains why; on Android 13+
  sideloaded installs may first need "Allow restricted settings" in App info, which the screen explains.
- Android 15+ can redact sensitive notification content for listeners. A rule never matches text it cannot see.
- Some phone makers stop listeners. Avoenix asks Android to rebind (`requestRebind`) when access is granted but it is not connected,
  at app start and when the listener drops.
- A flow that taps or opens apps cannot run on a locked phone. Android does not let an app unlock it.
- `cancelNotification` is a request: Android does not confirm it, and not-clearable notifications are never touched.

## Permissions
No new `uses-permission`. The service is protected by `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE` (only the system can bind it),
and the user grants Notification access in Android settings.

## Persistence
`notif_rules` and `notif_records` (JSON, capped at 200 history entries) in the app's SharedPreferences; `lastFiredAt` is stored per rule
so cooldowns survive restarts. Rate-limit windows and duplicate memory are in memory and start empty after a restart.
