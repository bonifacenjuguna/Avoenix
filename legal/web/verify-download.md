---
title: Download and verify
summary: How to install Avoenix safely and check that your file is genuine and unchanged.
group: Start here
order: 4
version: 1.2
updated: 2026-12-05
---
# Download and verify

Avoenix needs powerful permissions, so it is worth five minutes to be sure the file you install is the real one.

**Already have Avoenix v0.0.3 or newer?** Settings, then *Check for updates*, does the checks below for you on the phone, only when you tap it: the download must come from the Avoenix releases page, match the published SHA-256, be the Avoenix package at the listed version and be signed with the same certificate as the app you have. If any check fails the file is deleted and nothing is installed. Your flows and settings are kept when you update.

## Before you start

- Avoenix needs **Android 8.0 or newer**.
- Download it only from the official release page of the project, never from a link someone sent you.
- If Android asks, allow **Install unknown apps** for your browser or file manager. You can switch that off again after installing.

## 1. Check the file fingerprint (SHA-256)

Every release lists a SHA-256 checksum next to its download, and it is generated automatically from the exact file that was published. Work out the checksum of the file you downloaded and compare the two.

The current release is **{{latestVersion}}** (`{{latestApk}}`, {{latestSize}}). Its SHA-256 is:

```
{{latestSha256}}
```

```
sha256sum {{latestApk}}          # Linux
shasum -a 256 {{latestApk}}      # macOS
Get-FileHash .\{{latestApk}}     # Windows PowerShell
```

If you downloaded an older version, use the checksum listed next to that version on the project's release page. If the values are not exactly the same, do not install it.

## 2. Check the signing certificate

If you have the Android SDK tools, run:

```
apksigner verify --print-certs {{latestApk}}
```

The SHA-1 fingerprint of the signing certificate should be:

```
{{signingSha1}}
```

> [!WARNING]
> If either check does not match, do not install the file. Delete it and write to {{email}} with the subject "Security" so we can look into it. See [Security](/security).

## 3. Install and set up

1. Open the file and install it.
2. Open Avoenix. The Permission Centre explains each permission **before** it asks. See [Permissions explained](/permissions).
3. Turn on only the features you want. Everything else stays off.

## Keeping it up to date

Install new versions from the same official place and repeat the checks. Every change is listed in the project's changelog, and any change to these documents is in the [Legal changelog](/changelog).
