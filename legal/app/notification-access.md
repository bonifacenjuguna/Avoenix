---
title: Notification access disclosure
summary: How Avoenix uses notification access, and what it does not keep.
group: Privacy and data
order: 6
version: 1.0
updated: 2026-11-30
---
# Notification access disclosure

Notification rules let a matching notification start a flow, for example "when a delivery app says it has arrived, do this".

## What Avoenix reads

Only if the Notification engine is on **and** the app is approved in Supported Apps, Avoenix reads that notification's **title and text** to see whether a rule matches. For all other apps the title and text are never read.

## What it keeps

Nothing from the notification. The text is matched and dropped. History keeps the rule, the app, the flow, the result and a short reason, never the words. Logs never contain notification content.

An optional **recent notifications** list helps you write rules. It is off by default, holds the last 15 from approved apps, and lives in memory only.

## What it can do

If you switch on **Dismiss** for a rule, then after a successful run Avoenix asks Android to clear that notification, but only notifications Android marks as clearable.

## Limits that protect you

Cooldowns, hourly limits, a global limit of 10 starts a minute, a quiet window after each run, a loop breaker that pauses a rule after 8 fires in 10 minutes, and one triggered flow at a time.

## Your control

Turn the Notification engine off in the Permission Centre, remove an app from Supported Apps, or withdraw notification access in Android settings at any time. See [Permissions explained](/permissions).
