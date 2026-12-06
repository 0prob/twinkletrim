# TwinkleTrim Privacy Policy

> DRAFT. Fill in every `[…]`, have it reviewed (see `docs/LICENSE_AUDIT.md` §9), host it at a public URL, set `PRIVACY_POLICY_URL` in `local.properties`, and enter the same URL in Play Console. Keep it in sync with the Data safety form (`docs/LICENSE_AUDIT.md` §5.1).

Effective: [DATE] · Developer: [LEGAL NAME] · Contact: [EMAIL]

TwinkleTrim ("the app") shows a home decorated with holiday lights and a shopping list for that look. The app has no accounts, and we run no server that stores your data.

## What the app handles and where it goes

| Data | When | Sent to | Why |
|---|---|---|---|
| The address you type, or a map point you tap | Each search | Address and map services: US Census Geocoder, OpenStreetMap Nominatim and Overpass servers, Overture Maps files (Amazon Web Services), Esri imagery, and Google Maps Platform if a Google key is set | To find the building and its footprint and imagery |
| Precise location (only when you tap 📍) | Once per tap | The same address and map services, to turn the location into an address | To find the home you're at |
| Street photos of the searched building | Each search | Downloaded from Mapillary or KartaView (or Google Street View if a key is set) | To show and measure the front of the home |
| Photos: street photos, and any photo you add | When AI photo reading is on and you've accepted the notice | Google Gemini or Anthropic Claude, whichever key is set | To find windows, doors and colors. **Google's free Gemini tier may use submitted photos to improve Google's products and may have them reviewed by people.** |
| Property details (address only) | If a RentCast key is set | RentCast | Stories, style and year built |
| App usage events (screens and taps such as "shopping list opened" or "store tapped", look names, estimated amounts), an app-instance ID, coarse region, and the campaign that led to the install | When Usage stats is on (⚙). It starts off in the EEA, UK and Switzerland | Google Analytics for Firebase | To understand which features help people. **We never send your address, location or photos to analytics.** No advertising ID is collected. |
| The install campaign label (e.g. "reddit_social_xmas") | When you tap a store link | The store or its affiliate network, inside the link | To credit referrals |

**Store links.** Shopping-list links open the retailer's site or app in your browser. Some links earn TwinkleTrim a commission. As an Amazon Associate I earn from qualifying purchases. The retailer's own privacy policy applies once you leave the app.

**API keys (optional).** If you add a key in ⚙, it is stored only on this phone. When you return from a provider's key page, the app reads the clipboard once to fill the key in, and Android shows a notice when it does.

## On your phone

The app stores recent addresses, houses you picked by hand, story counts you set, keys, and settings on this phone. These are removed when you clear the app's storage or uninstall it. Turning Usage stats off stops analytics and resets the analytics ID.

## Third-party policies

Google (Maps Platform, Gemini, Analytics): policies.google.com/privacy · Anthropic: anthropic.com/legal/privacy · Esri: esri.com/en-us/privacy · OpenStreetMap Foundation: osmfoundation.org/wiki/Privacy_Policy · Mapillary (Meta): mapillary.com/privacy · KartaView (Grab): kartaview.org/privacy · RentCast: rentcast.io/privacy · US Census Bureau: census.gov/about/policies/privacy.html · Amazon: amazon.com/privacy

## Children

TwinkleTrim is not directed at children under 13. While the free Gemini option is available, the app's audience is set to 18+ [confirm in Play Console].

## Security and retention

All network traffic uses HTTPS. We keep no copies of addresses, locations or photos. Each provider keeps data according to its own policy.

## Your choices

- Turn off AI photo reading or Usage stats in ⚙.
- Location is optional; you can type an address instead.
- To delete local data: Android Settings → Apps → TwinkleTrim → Storage → Clear storage.

## Changes

We'll update this page and its effective date when practices change. Contact: [EMAIL]
