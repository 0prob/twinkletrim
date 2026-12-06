# Security Policy

## Reporting a vulnerability

Please **do not open a public issue** for security problems. Use GitHub's
[private vulnerability reporting](../../security/advisories/new) on this repository instead.
You should get an acknowledgement within 5 business days.

## Scope notes

- The app ships with **no provider credentials**. Release builds compile every API-key
  `BuildConfig` field to an empty string; only debug builds read `local.properties`.
- Keys a user enters in ⚙ Settings stay on that device. Treat any key you place in a
  debug build as recoverable from the APK.
- `local.properties`, `keystore.properties`, signing keys and `google-services.json`
  are gitignored and must never be committed.
