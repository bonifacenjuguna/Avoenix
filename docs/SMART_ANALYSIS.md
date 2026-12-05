# Smart Analysis (AAI — Avoenix Automation Intelligence)

AAI reads your flows, schedules, notification rules, run history and a few system facts, and reports problems **before** they happen.
It is analysis only: it never runs, edits, enables or disables anything. The automation engine stays in charge; the person stays in control.
Nothing is sent anywhere.

## Where it lives

| Part | Path | Notes |
|---|---|---|
| Engine | `app/src/main/java/com/avoenix/app/aai/` | Pure Kotlin. No Android types, so it is unit-tested on the JVM. |
| Android glue | `aai/AaiAndroid.kt` (`AaiService`) | Builds an immutable `AaiSnapshot` from the app's stores, runs the engine off the main thread, publishes a `StateFlow<AaiReport?>`. |
| Screen | `ui/AnalysisScreen.kt` (`AaiNav`) | Tabs: Overview, Conflicts, Logic, Structure, Dependencies. Ignore / Show again, copy report, copy map. |
| Hooks | `AutomationScreens.kt` | "Analyse" in a flow's menu; a check before a flow is switched on (`AaiService.preflight`). |
| Tests | `app/src/test/java/com/avoenix/app/aai/` | 77 tests. |

Shared code touched: `schedule/FlowTraits.kt` (moved out of `AndroidSchedulePorts.kt` so the engine can use it), `core/Store.kt` (`aaiIgnored`),
`ui/MainActivity.kt` (`Dest.ANALYSIS`), `ui/DrawerContent.kt`, `ui/Search.kt`, `ui/MenuScreens.kt` (help topic).

## Variables, new triggers and new steps (v0.0.3)

Variable conditions (*equals / contains / greater / less*) depend on what a variable holds while a flow runs, which AAI cannot know, so it treats them as undecidable: it neither
flags them as contradictions nor assumes either path. The three variable steps change nothing shared and are ignored by the conflict checks. Triggers from the phone (charger, Wi-Fi, Bluetooth,
places) count as "starts by itself" but nothing a flow does can produce them, so they never create a start-each-other loop. Details: [`FLOWS_TRIGGERS_VARIABLES.md`](FLOWS_TRIGGERS_VARIABLES.md).

## How it works

```
Core.workflows, ScheduleRepo, NotifRepo, run history, Store ──► AaiService.snapshot() ──► AaiSnapshot (immutable)
                                                                                  │
                                      AaiEngine.analyze ─► Profiles (per-flow facts) ─► 4 analyzers ─► AaiReport
```

* **Profiles** — for each flow: ordered/reachable nodes, the *effects* of each action (what it reads or writes: foreground app, app UI, navigation,
  capture session), whether it needs the screen, fastest and slowest time through it, and the events it can produce (opening an app can start another flow).
  The effect catalog uses an exhaustive `when` over `ActionType`, so a new action will not compile until it is described.
* **Logic** — walks every path of a flow tracking what is known (an element exists, text equals…, app is active). A step that changes the screen forgets
  those facts. A branch is reported only if *every* path agrees, and never when the walk was cut short. Notification rules go through a small string-constraint
  solver (contradiction, implication, overlap) that reports only what it can prove.
* **Conflicts** — same-event flows (the engine runs only the first), schedule collisions (sampled over a horizon, using the real 5-minute recheck and
  missed-run tolerance), trigger chains and loops, rule ownership (priority order, cooldown, *also run lower rules*), quiet windows.
* **Dependencies** — a graph whose edges point in the direction of influence: schedule/rule → flow (**hard**), flow → flow (**soft**), app → flow, system → flow.
  Queries: `upstream`, `downstream`, `impactOf`, `flowsTriggering`, and `toMermaid()` for a diagram.
* **Structure** — timeouts vs the fastest/slowest path, steps with no app open, screenshots straight after a launch, flows that keep failing in the history.

Every finding has a severity (Info < Low < Medium < High), a confidence (Possible < Likely < Certain), a stable `key` (for Ignore), evidence, when it can
happen, affected actions, and suggestions. Findings seen in the real history are marked *observed* and rank higher. Each analyzer runs in its own `try/catch`
so one bug cannot hide the others; the report says so in `notes`.

## Rule catalogue

| Code | Meaning |
|---|---|
| AAI-CF-101 / 102 | Two flows start from the same event / compete for similar triggers |
| AAI-CF-201 | Schedule collision (one run missed or delayed) |
| AAI-CF-301–305 | Trigger chain blocked, self-start, timing-dependent chain, circular flows, rule feedback |
| AAI-CF-401–405 | Rule shadowed, duplicate, same flow via "also run lower", sequential UI flows, priority tie |
| AAI-LG-101 / 104 | Branch can never run or check repeats / both branches do the same |
| AAI-LG-201 / 202 | Notification rule can never match / empty condition |
| AAI-LG-301 | Schedule no longer passes the editor's checks |
| AAI-ST-001 / 002 | Problems the editor already treats as blocking / soft |
| AAI-ST-101–103 | Short trigger word, no run limit, canvas vs flow trigger mismatch |
| AAI-ST-110–113 | Timeout versus the time the flow needs |
| AAI-ST-201–204, 210, 220 | Screenshot/scroll or check right after launch, repeated click, double wait, flow does nothing, very large flow |
| AAI-ST-301, 310 | No app anchor; screenshot flow started by schedule/rule |
| AAI-ST-401, 402, 501 | Rule matches everything, rule skipped while locked, failures in the history |
| AAI-DP-001–006 | Missing flow, app not supported, app not openable, app not approved for notifications |
| AAI-DP-010–013 | Automation engine, accessibility, notification engine, overlay permission needed but off (grouped, with affected automations) |
| AAI-DP-020–022 | Flow off but still run by a schedule/rule; paused schedule/rule |
| AAI-DP-030 | Soft dependency: one flow prepares the screen for another |

## Adding a rule

1. Pick the analyzer (`AaiLogic`, `AaiStructure`, `AaiConflicts`, `AaiDependencies`) and add a finding with `ctx.finding(code, …)`. Use the next free code.
2. Prefer *not* reporting over guessing. If you cannot prove it, lower the confidence or leave it out.
3. Add a positive and a negative test in `app/src/test/java/com/avoenix/app/aai/`.
4. Add the code to the table above.

Adding an `ActionType`: describe it in `Catalog.effectsOf` (required to compile), and `Catalog.changesScreen`, `Catalog.producedEvents`, `Catalog.stepTiming` if relevant.

## Known limits

* AAI cannot see what is on the screen, so screen-dependent findings are Likely/Possible, never Certain.
* Avoenix has no variables, so "shared variable" conflicts are modelled as shared *resources* (`ResourceKind`); add a kind there if variables arrive.
* Schedule collisions are sampled over 14 days (`AaiOptions.scheduleHorizonDays`).
* Flows with too many paths are skipped for path checks, with a note in the report.
* Messages are English. Moving them to string resources is a localisation task.

## Manual smoke test (2 minutes)

1. Create two flows with trigger "Text detected" and the same word: the Conflicts tab shows "Two flows start from the same event".
2. Create a notification rule with TITLE equals "A" AND TITLE equals "B": the Logic tab shows "can never match".
3. Turn that rule's flow on or off: the Analysis page refreshes by itself.
4. Switch on a flow that clashes with another: a "Check before turning on" dialog appears and "Turn on anyway" still works.

Rule codes (AAI-CF-, LG-, ST-, DP- plus a number) are stable identifiers: never renumber, only add. If someone changes how flows, schedules or rules run
(engine rules, the 30 s quiet window, the breaker of 8 fires in 10 minutes, the 5-minute schedule recheck), update the matching constants in
`aai/AaiConflicts.kt` and this document. A new `ActionType` breaks the build in `aai/AaiProfile.kt` on purpose: add one line for its effects and a test.

## Privacy

Runs on the device, reads data the app already stores, keeps only the ignored finding keys (`Store.aaiIgnored`; not part of backups), and never
reads notification text (it uses rules and trigger history only).
