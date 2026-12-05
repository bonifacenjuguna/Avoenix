---
title: Automation and control disclaimer
summary: Avoenix can tap and press things for you. This explains the risks and the safeguards.
group: Agreements
order: 3
version: 1.0
updated: 2026-11-30
---
# Automation and control disclaimer

Avoenix can act on your screen for you. That is useful and it has risks. Please read this before you build flows that run on their own.

## What can go wrong

- A flow can tap the wrong thing if an app changes its layout, a pop-up appears, or the phone is slow.
- A flow can run when you do not expect it, for example from a schedule or a matching notification.
- Another app may react badly to automation, show warnings, or limit your account.
- Android, your phone maker or battery settings may stop Avoenix in the background.
- Actions such as sending a message, buying something, deleting data or changing settings **cannot always be undone**.

## Safeguards Avoenix gives you

- Flows have guarded steps, branches, a timeout and run limits. Unattended triggers use shared safety checks.
- Notification rules have cooldowns, rate limits, a quiet window, a loop breaker and a rule that only one triggered flow runs at a time.
- **Emergency stop** is available from Home and from the overlay while a flow runs.
- Accessibility only works in apps you select, and password fields are never read.
- You can switch every engine off from the Permission Centre.

## What we ask of you

- Test a flow with **Test run** before letting it run unattended.
- Do not automate payments, messages to other people, or anything sensitive unless you accept that mistakes can happen.
- Keep the phone's emergency and security features out of your flows.

## No guarantee

We make no promise that a flow will do what you meant. You are responsible for the flows you create, import or restore. Flows from other people can do harmful things; read them before you run them. See [Terms of Use](/terms).
