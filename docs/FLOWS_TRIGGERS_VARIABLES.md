# Triggers, variables, history and shortcuts for flows

New in v0.0.3.

## 1. Triggers from the phone itself

Besides *Manual*, *App becomes active*, *Element appears* and *Text detected*, a flow can start when:

| Trigger | Fires when | How it is noticed |
|---|---|---|
| Charger connected / disconnected | power is plugged in or out | the system's power broadcasts |
| Wi-Fi connects / disconnects | the phone joins or loses a Wi-Fi network | a network callback for the Wi-Fi transport (one event per change) |
| Bluetooth connects / disconnects | any Bluetooth device links or drops | the system's ACL broadcasts, one event per four seconds (watches and earbuds often link together); needs the *Nearby devices* permission on Android 12+ |
| I arrive at / leave a place | the phone enters or leaves a circle on the map | location updates while a switched-on flow uses a place |

* These do **not** need the Accessibility Engine to be noticed (the flow's steps may). They are published as one event (`CoreEvent.SystemEvent`) and the Automation Engine decides, with
  the same checks as any trigger: engine on, flow switched on, run limits, one flow at a time.
* Nothing is read beyond "it connected" or "it disconnected": no network names, no device names, no addresses.
* **Places** are stored in the flow as `latitude,longitude,radius|name` (radius 100 m to 5 km). Arrival and leaving are worked out on the phone from fixes of the network and passive location
  providers; the first fix only sets the starting state, and a leave needs the phone to be 20% beyond the edge, so a jittery fix at the border does not fire twice. **Reliability in the background depends on
  Android's location rules:** grant *Allow all the time* in the app's permission settings, and see *Keep Avoenix running*. Nothing is sent anywhere.
* A system trigger is a normal trigger for Smart Analysis (the flow "starts by itself"), and nothing a flow does can produce one.

## 2. Variables

A variable has a name (a letter, then up to 23 letters, digits or `_`) and a text value (up to 500 characters). Up to 32 per run. They live **only in memory while one flow runs** and are gone when it ends:
never saved, never in a backup, never in the run history.

| Step | Target | What it does |
|---|---|---|
| Set variable | `name=value` | stores a value; `{other}` is replaced by another variable; one simple sum such as `{n}+1`, `{a}*2`, `10/4` is worked out |
| Read the text of an element | `name=label` | the element's text (or description) goes into the variable. Password fields are never read |
| Read the words on screen | `name` | text recognition of the screen picture goes into the variable (see section 3) |

`{name}` also works in the target of *Click*, *Scroll* and *Notify* and in the value of element conditions. An unknown `{name}` is left exactly as typed. Always available: `{time}` (HH:mm), `{date}` (yyyy-MM-dd), `{app}` (the flow's app).

**Conditions** (`If`): *Variable equals / contains / is greater than / is less than* with `name=expected`. Equality ignores case and compares as numbers when both sides are numbers; greater and less need numbers on both sides (otherwise false);
a variable that was never set is empty. These look at no screen content, so they work without the Accessibility Engine. Smart Analysis cannot know what a variable will hold at run time and does not guess.

Count with `n=0` then `n={n}+1` and *If n is greater than 4*. Logic: `core/FlowVars.kt` (pure, tested).

## 3. Reading the words on screen (text recognition)

For apps whose text is not available to accessibility (games, images, canvases). The accessibility service takes a screenshot (Android 11 or newer, `canTakeScreenshot`), hands it to the text recogniser
that is built into the app (Google ML Kit, Latin script, bundled model: **no download, no network**) and throws the picture away. Only the recognised words (up to 500 characters) go into the variable.
It works only while one of your **Supported Apps** is on screen, only when a flow asks, and the system limits how often a screenshot can be taken. A picture of a password field is a picture, so do not point this at one.

## 4. Version history

Before a flow's *content* is overwritten, the old content is kept: the newest ten versions per flow, 400,000 characters in all (oldest dropped first), stored encrypted with the flow data.
Switching a flow on or off, starring it or its dates are not a change of content. *Version history* is in the flow's menu; **Restore** brings back a version and keeps the one it replaced, so a restore can be undone.
Deleting a flow deletes its history. History is not part of a backup.

## 5. Starred flows, the widget and shortcuts

A star puts a flow first in the list, under the *Starred* filter, on the **Avoenix flows** home-screen widget (up to three, one tap each) and in the long-press menu of the Avoenix icon (up to four).
Both start the flow through `RunFlowActivity`, which checks the Automation Engine and the flow first, asks for the fingerprint / face / screen lock for a Protected flow (or when the entry-point guard is on)
and says in a short message when it cannot run the flow.

## 6. Run history

Every run records one line per step: what it was (`Click element: Send`), the result (done, skipped, failed) and the time it took. The newest 100 runs are kept, encrypted, across restarts.
Labels never contain variable values or text read from the screen. *Flow runs → Share* writes a text report through the same redaction as the crash report (emails, tokens, long opaque strings) and can replace flow names with `Flow 1`, `Flow 2`
and drop step targets.

## 7. Where it lives

`core/FlowVars.kt`, `core/Place.kt`, `core/FlowHistory.kt`, `core/RunLog.kt`, `core/ShakeDetector.kt` (pure, tested) · `automation/SystemTriggers.kt`, `OcrReader.kt`, `EmergencyGestures.kt`, `AutomationEngine.kt` ·
`widget/FlowShortcuts.kt` · editors in `ui/FlowSteps.kt` and `ui/FlowEditor.kt`.
