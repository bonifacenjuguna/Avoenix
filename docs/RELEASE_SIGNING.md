# Release signing

Avoenix release APKs and Android App Bundles (AABs) are signed with the project's release keystore. The signing credentials are supplied locally at build time; they are not part of the application source or Git history.

## SavahVault integration

By default, Avoenix reads its signing properties from the SavahVault data directory:

`SavahVault/Applications/Avoenix/Signing/signing.properties`

The vault root defaults to `<user-home>/SavahVault`. To use a different vault location, set the `SAVAHVAULT_HOME` environment variable to the vault root directory before running Gradle.

The properties file contains these four entries:

- `AVOENIX_STORE_FILE` — path to the release keystore.
- `AVOENIX_STORE_PASSWORD` — keystore password.
- `AVOENIX_KEY_ALIAS` — signing-key alias.
- `AVOENIX_KEY_PASSWORD` — signing-key password.

The signing configuration also supports the same four Gradle project properties as a compatibility fallback when a value is not supplied by the vault properties file. Do not put credential values in tracked build scripts, documentation, examples, issue reports, or commit messages.

## Local setup

1. Keep the release keystore and `signing.properties` in your local SavahVault data directory.
2. Confirm the `AVOENIX_STORE_FILE` value points to the actual keystore file. An absolute path is recommended.
3. Ensure the vault directory is available to the Windows or Unix account running Gradle.
4. Do not commit the keystore, `signing.properties`, or any file containing real signing credentials.

For a non-default vault location, set the environment variable before building.

PowerShell:

```powershell
$env:SAVAHVAULT_HOME = "D:\\DeveloperData\\SavahVault"
.\\gradlew.bat assembleRelease
```

Bash:

```bash
export SAVAHVAULT_HOME="$HOME/DeveloperData/SavahVault"
./gradlew assembleRelease
```

## Build outputs

Run these tasks from the project root:

| Task | Output |
|---|---|
| `assembleDebug` | `app/build/outputs/apk/debug/app-debug.apk` |
| `assembleRelease` | `app/build/outputs/apk/release/app-release.apk` |
| `bundleRelease` | `app/build/outputs/bundle/release/app-release.aab` |

The release APK and AAB use the configured release signing identity. Debug builds use Android's debug signing configuration.

## Verify the signature

Verify an APK:

```bash
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Verify an AAB:

```bash
jarsigner -verify -verbose -certs app/build/outputs/bundle/release/app-release.aab
keytool -printcert -jarfile app/build/outputs/bundle/release/app-release.aab
```

Compare the SHA-256 certificate fingerprint with the trusted fingerprint recorded by the project maintainer. A successful signature check alone does not prove that the expected release key was used.

## Important

- Never regenerate or replace the release keystore for an existing application identity. Android updates must be signed with the same signing identity, subject to the app's Play App Signing configuration.
- Keep at least one secure backup of the keystore and its credentials.
- If signing configuration is missing or incomplete, stop and correct the local configuration. Do not publish an unsigned or incorrectly signed release.
- Signing credentials are different from Google OAuth client identifiers. OAuth setup is documented in [Accounts](ACCOUNTS.md).
