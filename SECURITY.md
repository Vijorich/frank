# Security policy

## Reporting a vulnerability

Use GitHub's **private vulnerability reporting** on this repository
(Report a vulnerability in the Security tab). Please do not open a public
issue for anything security-sensitive. Include reproduction steps and, where
relevant, the affected version from Settings → About.

## Scope

- The Android app (`:app`), its background components and the backup/restore
  pipeline, including the encrypted backup format and the Keystore-backed
  credential vault.
- The CI workflows and the release/signing pipeline in this repository.

Out of scope: vulnerabilities in the LLM providers you connect Frank to, in
Open Food Facts, or in Android itself.

## Data-handling context for reports

Frank is local-first: all data stays in the app's private Room database and
DataStore files on the device. The only network calls are (1) the LLM
endpoints the user configures, (2) Open Food Facts barcode/product lookups,
and (3) Android speech recognition when voice input is used. Provider API
keys are encrypted at rest with an Android-Keystore key. Manual backup
archives are AES-encrypted with a user-chosen password. Crash reporters and
analytics do not exist, so a report cannot be correlated with a user.

## Supported versions

| Version | Supported |
|---|---|
| latest release tag | yes |
| anything older | update first, then re-report if it still reproduces |
