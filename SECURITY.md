# Security policy

## Reporting a vulnerability

Please email **njugunaboniface211@gmail.com** with the subject **Security**. Include the app version (Settings → About),
your phone model and Android version, and the steps to reproduce. Do not include passwords, one-time codes or private screenshots.

The website's admin dashboard and its API (`legal/api`) are in scope too; see [`docs/ADMIN.md`](docs/ADMIN.md).

Please do not open a public issue for a security problem. You will get a reply as soon as possible, and credit if you want it.

## Supported versions

| Version | Supported |
|---|---|
| Latest release (see the [README](README.md#-releases)) | ✅ |
| Older releases | ❌ please update |

## What Avoenix keeps

Flows and settings stay on the device, and from v0.0.3 the stored flows, schedules, rules and history are encrypted with a key in the Android Keystore. You can lock the app with your fingerprint, face or screen lock and mark single flows Protected
(see [`docs/SECURITY_AND_LOCK.md`](docs/SECURITY_AND_LOCK.md)). Google ID tokens are verified on the device and never stored or logged. If you sign in, a small sign-in record is kept on the Avoenix server (see [Account and sign-in data](legal/app/account-data.md)). Backups are
optionally encrypted with a password that cannot be recovered. Details: [Security](legal/app/security.md) and [Privacy](legal/app/privacy.md).
