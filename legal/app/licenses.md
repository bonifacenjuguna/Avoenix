---
title: Open-source licenses
summary: The open-source and third-party components inside Avoenix, with their licences.
group: Open-source licenses
order: 1
version: 1.0
updated: 2026-11-30
---
# Open-source licenses

Avoenix is built on the work of others. Thank you. These are the components it directly includes, with their licences. Their own transitive dependencies carry their own licences, mostly Apache 2.0.

## Included in the app

| Component | Version | Licence |
|---|---|---|
| Jetpack Compose (BOM) including UI, Material 3 and Material Icons Extended | 2024.09.00 | Apache 2.0 |
| AndroidX Core KTX | 1.13.1 | Apache 2.0 |
| AndroidX Activity Compose | 1.9.2 | Apache 2.0 |
| AndroidX Lifecycle (runtime compose, viewmodel compose) | 2.8.6 | Apache 2.0 |
| AndroidX WorkManager | 2.9.1 | Apache 2.0 |
| AndroidX Credentials and credentials-play-services-auth | 1.3.0 | Apache 2.0 |
| Google Identity `googleid` | 1.1.1 | Apache 2.0 |
| kotlinx.coroutines (Android) | 1.8.1 | Apache 2.0 |
| Kotlin standard library | with the Kotlin compiler | Apache 2.0 |
| Google Play services (through the Credentials library) | provided by Google Play | Google's own terms (not open source) |

Read the full text of the [Apache License 2.0](/license-apache-2-0).

## Used only to build and test, not in the app

| Component | Licence |
|---|---|
| JUnit 4.13.2 | Eclipse Public License 1.0 |
| org.json 20240303 | Public domain |

## Avoenix's own work

The Avoenix source code, logo, the mascot Avo and the app's text and design are not open source unless the repository says so. See [Brand and trademarks](/brand-and-trademarks).

## Updating this list

Add or remove a component here whenever you change `app/build.gradle.kts`. For a full list including transitive dependencies, a Gradle licence-report plugin can generate one.
