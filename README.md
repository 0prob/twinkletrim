<div align="center">

<img src="branding/twinkletrim_loading.gif" alt="TwinkleTrim" width="220" />

# TwinkleTrim

**Deck the Walls.** Type an address and see that home in 3D, fully decorated for the holidays, with a priced shopping list.

[![Security](https://github.com/0prob/twinkletrim/actions/workflows/security.yml/badge.svg)](https://github.com/0prob/twinkletrim/actions/workflows/security.yml)
![Platform](https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?logo=jetpackcompose&logoColor=white)
![Status](https://img.shields.io/badge/status-pre--release-orange)

</div>

---

## Overview

TwinkleTrim is an Android app that turns one input, an address, into a decorated 3D house:

1. **Locate:** geocodes the address, or takes a map tap, a shared Google Maps pin or a `geo:` link.
2. **Measure:** pulls the real building footprint, height, roof shape and records from open and commercial map data.
3. **Model:** extrudes a rotatable 3D model (masses, wings, roof, porch, garage) from those measurements.
4. **Decorate:** ranks 12 curated looks for that house, places bulbs, icicles and wreaths on its eaves, rakes and windows, and prices the bill of materials.

The first decorated house shows in about 2 seconds and refines in place as each data source answers. There are no loading screens and nothing to configure.

> **Nothing is invented.** A real house shows only what a data source reports: measured footprint, roof data, and a garage, porch or style confirmed by records or a photo. No guessed shrubs, chimneys or dormers. The built-in demo house is the only landscaped one.

## Features

| | |
|---|---|
| **3D house model** | Drag to orbit, pinch to zoom, double-tap to reset. Night, dusk and day lighting. |
| **Smart looks** | 12 complete looks, from *Classic Warm Glow* to *Smart RGB Light Show*, ranked for the house's style and size. The best one is pre-selected. |
| **Shopping list** | Per-line quantities from the measured eaves, rakes and windows, with planning prices and links to Amazon, Home Depot, Lowe's, Walmart, Google Shopping and bulk suppliers. |
| **Photo mode** | Maps the decor onto a real street-level photo of the house, or onto your own photo. |
| **Large buildings** | Apartments, offices, shops and civic buildings are extruded to their mapped floor count, with roofline and entrance decor. |
| **Map picking** | Satellite map of the block to fix a wrong pick. The choice is remembered per address. |
| **Season reminders** | The last house you looked at reopens on launch, and one notification says when the next season (Fourth of July, Halloween, Christmas) opens for it. Local only: no account. |
| **Works with no keys** | The free and open sources alone (Census, OSM, Overture, KartaView, Esri) produce a real-footprint model. |
| **One-tap key setup** | ⚙ shows each provider's status, opens its key page, reads the copied key from the clipboard and tests it with a free call. |

## Architecture

```
address ─▶ geocode ─▶ footprint + roof + records ─▶ street-view + satellite ─▶ AI façade map
                                  │                                                  │
                                  ▼                                                  ▼
                        HouseProfile (width, depth, stories, roof, pitch, style, colors)
                                  │
              ┌───────────────────┼──────────────────────┐
              ▼                   ▼                      ▼
      House3D (extruded     Measured (ft of eaves,   LookEngine (rank looks,
      masses, roofs, porch)  rakes, windows)          bill of materials, $)
              │
              ▼
   Scene3D + DecorRenderer: per-frame projection of 3D anchors → bulbs, icicles, wreaths…
```

### Project layout

```
app/src/main/java/com/twinkletrim/app/
├── data/      Providers (geocoding, OSM/Overture, imagery, Gemini/Claude façade analysis),
│              catalog, settings, analytics, affiliate links
├── domain/    PropertyPipeline (progressive source fusion), Surfaces, LookEngine
├── render/    House3D, LargeBuilding, Scene3D, DecorRenderer
└── ui/        Compose screens, sheets, map picker, key setup, credits
app/src/main/assets/decor_catalog.json   38 decor items + 12 looks (versioned, hot-swappable)
docs/                                    Backend design, privacy policy draft
```

### Data sources

Every source is optional. Each one adds accuracy.

| Need | Source (in fallback order) | Key |
|---|---|---|
| Geocoding | Google Geocoding → US Census Geocoder → Nominatim | Google optional |
| Building footprint | Nominatim reverse polygon + OpenStreetMap Overpass → Overture Maps | none |
| Height, floors, roof shape, materials | Overture Maps buildings (PMTiles over HTTP range reads); OSM tags take precedence. Only measured heights set the story count. | none |
| Roof pitch, hip vs. gable | Google Solar API `buildingInsights` | Google |
| Stories, architecture, garage, year | RentCast `/v1/properties` | RentCast |
| Street-facing photo | Google Street View → Mapillary → KartaView, aimed at the footprint | Google / Mapillary (free) / none |
| Satellite | Google Static Maps → Esri World Imagery | Google optional |
| Façade geometry, style, colors | Gemini (newest Flash model the key can run) → Claude, same prompt and JSON schema | Gemini (free) / Anthropic |

## Getting started

### Prerequisites

- JDK 21
- Android SDK with platform **37.1** (`compileSdk 37`, `minSdk 26`, `targetSdk 36`)
- A device or emulator on Android 8.0+

### Build and run

```bash
git clone https://github.com/0prob/twinkletrim.git
cd twinkletrim
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

> `gradle.properties` pins `org.gradle.java.home` to a Debian JDK path. On other systems, remove that line or point it at your own JDK 21.

### Tests

```bash
./gradlew testDebugUnitTest
```

Unit tests cover geocoding helpers, polygon geometry, shared-link parsing, attribution, affiliate links, season dates and the house/look engine, including a generated-house check that a real house never gets features no source reported (`NoInventedFeaturesTest`).

## Configuration

### API keys (optional)

**Debug builds** take keys in the app (⚙ → **Get key**); the best free setup is **Gemini + Mapillary**. **Release builds take no keys from people**: photo reading (Gemini, then Claude) and RentCast property records run on the backend in [`backend/`](backend/), which holds the keys. Debug builds fall back to the backend when no key is entered.

For local development you can also put keys in `local.properties`, which is gitignored:

```properties
GOOGLE_MAPS_API_KEY=...   # enable Geocoding, Street View Static, Maps Static, Solar
ANTHROPIC_API_KEY=...
RENTCAST_API_KEY=...
MAPILLARY_TOKEN=...       # free: mapillary.com/dashboard/developers
GEMINI_API_KEY=...        # free: aistudio.google.com/api-keys
```

These values are compiled into **debug builds only**. Release builds always get empty strings. Only the Claude SDK path needs the debug build: it is a `debugImplementation` dependency, which is what lets release builds shrink with R8 (~2.6 MB).

### Backend, catalog and share links

| Key in `local.properties` | Purpose |
|---|---|
| `BACKEND_URL` | TwinkleTrim backend, e.g. `https://api.example.com`. Serves `/v1/catalog` (a newer catalog installs on launch), `/v1/facade/analyze` and `/v1/property/record` |
| `SHARE_HOST` | Host for design links `https://<host>/h?ll=…&a=…&look=…&hol=…`; also registered as a verified app link. Host `/.well-known/assetlinks.json` there |
| `MAPILLARY_CLIENT_TOKEN` | Mapillary client token shipped in release builds (client tokens are meant to be public) |

The backend needs Firebase App Check: add `app/google-services.json`, register the app for Play Integrity, and in debug register the token the debug provider logs. See [`backend/README.md`](backend/README.md).

### Holidays

The catalog defines each holiday (`holidays`: date window, sky effect, ground) and tags every look with one. The app opens on the season in progress or the next one to start; the holiday button in the top bar switches. Add a season by adding a `holidays` entry and looks with that `holiday` id, then bump `version`.

### Monetization (optional)

| Key in `local.properties` | Purpose |
|---|---|
| `AMAZON_ASSOCIATE_TAG` | Amazon Associates tracking ID added to Amazon links |
| `AFFILIATE_TEMPLATES` | Impact/CJ-style link wrappers per retailer, using `{url}` and `{sub}` placeholders |
| `PRIVACY_POLICY_URL` | Hosted privacy policy shown in the app |

The affiliate disclosure appears in the store picker only when a shown link earns a commission.

### Analytics (optional)

Firebase / Google Analytics 4 turns on only when `app/google-services.json` is present (gitignored). The funnel events are `house_built` → `view_item_list` → `select_item` / `retailer_click`, plus `look_selected`, `share` and `photo_mapped`. The first-touch campaign comes from the Play Install Referrer.

## Privacy and security

- **No accounts.** Free data providers are called directly. Paid providers (AI photo reading, RentCast) go through the TwinkleTrim backend, which checks Firebase App Check and rate-limits per device; see [`docs/BACKEND_DESIGN.md`](docs/BACKEND_DESIGN.md).
- **Design links carry the house's address and coordinates**, because opening one rebuilds that house; they're only created when the person taps Share.
- **Analytics never carry addresses, coordinates, photos or keys.** No advertising ID: the `AD_ID` and AdServices permissions are removed. Google Ads consent signals are always denied.
- **Consent-aware:** the Usage stats switch starts **off** in the EEA, UK and Switzerland. Turning it off resets the analytics ID.
- **No secrets in the repo or in release builds.** Keys, signing configs and Firebase config are gitignored, and CI runs a gitleaks secret scan on every push.
- Draft privacy policy: [`docs/PRIVACY_POLICY.md`](docs/PRIVACY_POLICY.md). To report a vulnerability, see [`SECURITY.md`](SECURITY.md).

## Release

Create `keystore.properties` at the repo root (gitignored) with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`, then run:

```bash
./gradlew bundleRelease
```

Without a keystore the bundle is left unsigned, never debug-signed. Enroll in Play App Signing and upload `app/build/outputs/bundle/release/app-release.aab`.

## Status

TwinkleTrim is **pre-release**. Before a public Play Store launch it still needs the backend deployed (with App Check enforced), final provider licensing and attribution, and a hosted privacy policy.

## License

Copyright © 2026 TwinkleTrim. All rights reserved. No license is granted to use, copy, modify or distribute this code without written permission. Third-party open-source notices are bundled in the app (⚙ → Credits).
