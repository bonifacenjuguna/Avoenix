# Google Play submission notes

Policies change. Check each item against the current Play Console help before you submit.

## URLs to enter

| Field | Value |
|---|---|
| Privacy policy | {{site}}/privacy |
| Account or data deletion URL | {{site}}/data-deletion |
| Support / contact | {{site}}/contact and {{email}} |

## Data safety form (answers that match what the app does)

- Does the app collect or share user data? Data stays on the device and is not sent to you. Sign-in data is handled by Google. Read Play's definitions of "collect" and "share" before answering, and answer for the final build.
- Data encrypted in transit: yes where applicable (sign-in uses HTTPS). No data is sent to you.
- Can users request deletion: yes, in-app and by uninstalling. See /data-deletion.
- No ads, no analytics, no advertising ID.

## Accessibility API declaration

Play requires a declaration for any app using the Accessibility API. Suggested text:

> Avoenix is a user-controlled automation tool. With the user's explicit consent, it uses the Accessibility API to read the screen of apps the user has selected and to perform taps and scrolls the user has defined in their own flows. It does not read password fields, does not send screen content anywhere, and keeps observations in memory only. The user can turn it off at any time. See https://avoenix.vercel.app/accessibility-disclosure.

**Risk to settle early:** Play restricts the Accessibility API to apps whose core purpose fits its policy, and is strict about apps that automate other apps. Read the current "Use of the AccessibilityService API" policy and decide whether Play is the right channel. A direct APK download from your site is the fallback.

## Prominent in-app disclosure

Play wants a disclosure shown in the app before the user is sent to enable Accessibility. The permission sheet and the Permission Centre already explain it. Show {{site}}/accessibility-disclosure's text (it is bundled offline as "Accessibility service disclosure") in a screen with an explicit "I agree" button before the Android settings screen opens. This is not built yet.

## Other declarations to expect

- Foreground service types: `mediaProjection` (screen capture) and `specialUse` (the overlay). Special use needs a written explanation: "User-enabled floating control overlay".
- Exact alarms (`SCHEDULE_EXACT_ALARM`): used by the optional scheduler for user-set times.
- Photos and videos permission: the app only needs to list its own captures. If you can read them without `READ_MEDIA_*`, drop those permissions, because they draw review questions.
- Display over other apps: core to the overlay; explain it in the listing.

## Content rating and target audience

Not for children. Target audience 18 and over is the simplest answer for a tool like this; the app's age rule in /children is 13.
