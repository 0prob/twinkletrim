# TwinkleTrim backend design

Status: built in `backend/` (catalog, façade reading and property records behind App Check, with rate limits and a result cache; see `backend/README.md`). Not yet deployed. The sections below are the design it follows; `/v1/property/resolve` is not built.

## Recommendation

Keep the current direct-to-provider path available for local development. Before public release, put every paid provider call behind a small HTTPS backend. The Android app must not contain Anthropic or RentCast credentials, and production builds must not contain provider credentials in `BuildConfig`.

Use Cloud Run as the initial backend target because it fits the app's request/response workload and can provide a Google Cloud workload identity for Anthropic WIF. Keep provider access behind interfaces so the backend host can change without changing the app's domain model.

## Development now

- For a developer's own device, use a personal Claude API key in the in-app Settings screen. Keep it in a dedicated development workspace and give it a short expiry. Do not share a build that contains the key.
- Use separate development Google and RentCast credentials if those paid sources are being tested. Keep `local.properties` local and do not put real values in source control.
- Prefer the in-app key fields for manual device testing. `Settings` currently stores these values in ordinary Android `SharedPreferences`; treat that as development-only secret storage.
- `app/build.gradle.kts` now copies `local.properties` values into `BuildConfig` for debug only; release fields default to empty strings. Keep this split and verify release artifacts contain no provider secrets before store submission.
- Share test builds only with keys removed. A key placed in `local.properties`, `BuildConfig`, or app preferences can be recovered from an APK or device.

## Production request flow

```text
Android app
  ├─ local geometry, catalog, rendering, and free fallback sources
  └─ authenticated HTTPS API
       ├─ property lookup / geocoding / roof data / imagery
       ├─ façade analysis → Claude API (Anthropic WIF)
       └─ rate limits, validation, caching, provider usage accounting
```

Suggested first backend endpoints:

- `POST /v1/property/resolve`: accepts an address, returns normalized coordinates and the property profile. The backend calls paid geocoding, Solar, and RentCast providers as enabled; the app can retain its current Census/Nominatim/OSM fallback path.
- `POST /v1/facade/analyze`: accepts a bounded JPEG and the minimum property context needed for analysis, then returns the existing `FacadeAnalysis` JSON shape. Keep the current schema/model mapping in the backend so the Android renderer does not need to know provider details.
- Avoid a general-purpose proxy endpoint. Accept only the app's defined request shapes, validate inputs, cap image size and analysis frequency, and return normalized errors without forwarding provider responses verbatim.

If Google REST web-service calls move to Cloud Run, use separate keys restricted to the exact APIs and a fixed backend egress IP restriction where the selected endpoints support it. Do not reuse a mobile-restricted key on the server. If any Google calls stay on Android, use a separate Android-restricted key, send the Android package and signing-certificate headers where supported, restrict it to the needed APIs, and verify each endpoint rejects requests with incorrect app identity before release. Google's guidance notes that legacy services may not support Android restrictions for direct REST calls.

Keep the no-key fallbacks for Census, Nominatim/OSM, and Esri where their terms and usage limits allow. The app should still produce a useful model if a paid provider is unavailable.

## Production identity and secrets

- Deploy a dedicated Cloud Run service with a dedicated runtime service account and least-privilege Google IAM roles.
- Configure Anthropic Workload Identity Federation in the Claude Console for that production workload. Bind the Google Cloud issuer to a Claude service account and a narrowly matched federation rule. Use the Claude WIF SDK credentials on the backend; never give a phone a Google identity token or Claude federated token.
- Keep RentCast credentials and any Google server-side API keys in a managed secret store, exposed to only the backend service identity. Rotate and audit them independently.
- Give development, staging, and production separate Claude workspaces/service identities and separate provider credentials. Set usage limits and alerts in each provider account.
- Require client integrity and abuse controls before the public API can incur provider costs. A suitable starting point is Firebase App Check with Play Integrity plus a short-lived Firebase Auth identity (anonymous accounts are possible for guest use), backend validation, per-identity quotas, request throttling, and payload limits. App Check alone is not user authentication or a complete abuse defense.

## Privacy and operations

Property addresses, coordinates, and user photos can identify a home. Send only fields needed for the requested feature; do not log raw addresses, image bytes, API keys, or full provider responses. Document the data flow and retention in the app's privacy disclosures. Make photo analysis explicit in the UI and handle deletion/retention deliberately.

Log request IDs, latency, provider/model, status category, token or request counts, and cost estimates without image/address contents. Add timeouts, bounded retries, per-provider circuit breakers, and graceful fallback to the existing local pipeline.

## Migration order

1. Keep local development keys usable, and verify all release variants omit them.
2. Define and version the backend request/response schemas using the existing `HouseProfile` and `FacadeAnalysis` models.
3. Add the Cloud Run API and authentication/abuse controls; test with development provider accounts.
4. Move Claude analysis behind the backend and configure Claude WIF for the deployed workload.
5. Move RentCast and selected Google web-service calls behind the backend; retain safe free fallbacks.
6. Remove production provider-key entry from app Settings, verify a release artifact contains no provider secrets, and exercise provider outages, quota exhaustion, and unauthorized requests before store submission.

## Decision still needed before creating WIF

Create the Claude federation resources only after the production workload has a real identity provider and the Cloud Run service account is known. Anthropic's wizard needs issuer, token claims/match conditions, service account, workspace, and rule details. Do not guess those values or register a temporary developer laptop as the production workload.
