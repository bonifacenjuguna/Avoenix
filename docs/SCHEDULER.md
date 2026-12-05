# Automation Scheduler: architecture

## One rule
A scheduled flow runs through the existing `AutomationEngine.run()`. The scheduler never executes a step itself.
The only change to the engine is an optional completion callback (`onFinished: (RunOutcome) -> Unit`), so the scheduler
learns how a run ended. Existing callers are unaffected.

## Layers
| Layer | Files | Android? | Tested how |
|---|---|---|---|
| Models + JSON | `ScheduleModels.kt` | no | unit tests |
| Next-run calculator | `ScheduleCalculator.kt` | no | unit tests + 324 golden vectors |
| Validation | `ScheduleValidator.kt` | no | unit tests |
| Decision logic | `ScheduleRunner.kt` (behind `SchedulePorts`) | no | unit tests with a virtual clock |
| Real-world side | `AndroidSchedulePorts.kt`, `Scheduler.kt`, `ScheduleRepo.kt`, `ScheduleNotifier.kt`, `ScheduleReceivers.kt` | yes | manual (see below) |
| UI | `ui/SchedulerScreen.kt` | yes | manual |

## How a run happens
1. `Scheduler.plan()` enqueues one WorkManager job per schedule under the unique name `avx-schedule-<id>` (REPLACE).
   A schedule therefore can never have two pending jobs. If the schedule asked for exact timing **and** Android allows it,
   an exact alarm is also set; when it rings it only starts the same job immediately.
2. `ScheduleWorker` calls `ScheduleRunner.handle(id, kind, occurrence, attempt)`:
   - not active, or the occurrence was already handled: skip (duplicate prevention; a per-schedule lock covers concurrent calls)
   - flow deleted: pause the schedule and notify
   - later than the grace time: record **missed**, plan the next run
   - conditions unmet (charging, battery, network, screen on and unlocked for UI flows): **wait**, check again in 5 minutes
   - preflight (engine's own `validate`, plus: overlay permission for opening apps, an active capture session for screenshots)
   - run through the engine; busy engine: wait; failure: retry up to `maxRetries` after `retryDelay`; final failure counts towards
     "pause after N failed runs in a row"
   - every attempt writes a history entry; the next run is always planned, or the schedule is completed (one-time).
3. `Scheduler.replanAll()` runs at app start, after boot, on clock or time-zone change and after an update. It re-plans every
   schedule without running anything: overdue ones are planned for immediately (the job then decides run-late vs missed),
   others have their next time recomputed (this is what corrects time-zone and clock changes).

## Time rules
Times are wall-clock in the schedule's zone (or the phone's zone when unpinned). A time in a spring-forward gap runs shifted
forward by the gap; a time in a fall-back overlap runs the first time. "Every N minutes/hours" counts elapsed time; "every N days"
and weekly count wall-clock days. Start and end dates are inclusive.

## What Android does not allow, and what we do about it
- Android will not let an app unlock the phone, so flows that tap, scroll, open apps or screenshot wait until the phone is on
  and unlocked (up to "Run late up to"), then are recorded as missed.
- Opening an app from the background needs "Display over other apps" on Android 10+. Checked in preflight.
- Screen capture consent is asked each session; a scheduled screenshot needs a session already active. Checked in preflight.
- Background work is never exact: Doze can delay approximate schedules. The UI says so. Exact alarms need the
  "Alarms & reminders" access on Android 12+, explained before it is requested.
- "Only when idle" is enforced by Android (a WorkManager constraint) and cannot be re-checked while running; it can delay a
  run a lot, and is refused for flows that need the screen.

## Permissions added
`RECEIVE_BOOT_COMPLETED` (normal), `SCHEDULE_EXACT_ALARM` (optional; only used for schedules marked exact). WorkManager adds
`WAKE_LOCK` and `RECEIVE_BOOT_COMPLETED` itself. No foreground service is used.

## Persistence
`schedules` and `schedule_runs` keys in the app's SharedPreferences (JSON, same store as flows). History is capped at 300 entries.
Schedules are **not yet** part of `.avx` backups (that needs a format version bump).
