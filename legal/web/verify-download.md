---
title: Download and verify
summary: How to install Avoenix safely and check that your file is genuine and unchanged.
group: Start here
order: 4
version: 1.0
updated: 2026-12-01
---
# Download and verify

Avoenix needs powerful permissions, so it is worth five minutes to be sure the file you install is the real one.

## Before you start

- Avoenix needs **Android 8.0 or newer**.
- Download it only from the official release page of the project, never from a link someone sent you.
- If Android asks, allow **Install unknown apps** for your browser or file manager. You can switch that off again after installing.

## 1. Check the file fingerprint (SHA-256)

Every release lists a SHA-256 checksum next to its download. Work out the checksum of the file you downloaded and compare the two.

```
sha256sum Avoenix_0.0.1.apk          # Linux
shasum -a 256 Avoenix_0.0.1.apk      # macOS
Get-FileHash .\Avoenix_0.0.1.apk     # Windows PowerShell
```

Replace the name with the file you downloaded. If the values are not exactly the same, do not install it.

## 2. Check the signing certificate

If you have the Android SDK tools, run:

```
apksigner verify --print-certs Avoenix_0.0.1.apk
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
