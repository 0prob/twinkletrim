# TwinkleTrim backend

A small Node service for Cloud Run that keeps the paid provider keys off the phone.

| Endpoint | Auth | What it does |
|---|---|---|
| `GET /v1/catalog` | none | The decor catalog (`catalog/decor_catalog.json` in the image, copied from the app's asset). The app installs it when its `version` is newer. |
| `POST /v1/facade/analyze` | App Check (single-use token) | `{image: base64 JPEG, context}` → `{reader, analysis}`. Gemini first when `GEMINI_API_KEY` is set, then Claude (`claude-opus-5-5`, structured JSON output, server-side refusal fallback). |
| `POST /v1/property/record` | App Check (single-use token) | `{address}` → `{record}` from RentCast, trimmed to the fields the app uses. |

## Result cache

Every paid answer is stored: a property record by normalized address (90 days; "no record" 30 days), a façade reading by its exact photo plus property context (365 days). A repeat lookup, or anyone opening a shared design link, gets the stored answer without a RentCast or model call. Cache hits still count toward the per-device limit but not toward the `*_TOTAL_PER_HOUR` budget, which only meters real paid calls. Simultaneous requests for the same key share one paid call. `/healthz` reports hits and misses.

## Configuration

| Env var | |
|---|---|
| `ANTHROPIC_API_KEY` (Secret Manager) or the `ANTHROPIC_FEDERATION_RULE_ID` / `ANTHROPIC_ORGANIZATION_ID` / `ANTHROPIC_IDENTITY_TOKEN_FILE` set for Workload Identity Federation | Claude |
| `GEMINI_API_KEY`, optional `GEMINI_MODEL` (default `gemini-flash-latest`) | Gemini (use a paid-tier key so photos aren't used for training) |
| `RENTCAST_API_KEY` | Property records |
| `FACADE_PER_HOUR` (20), `RECORD_PER_HOUR` (30) | Per app+client-address limits, per instance (the address is Cloud Run's right-most `X-Forwarded-For` entry) |
| `FACADE_TOTAL_PER_HOUR` (600), `RECORD_TOTAL_PER_HOUR` (300) | Calls per instance per hour, all callers together: multiplied by Cloud Run max-instances, this caps the model and RentCast bills (RentCast's free plan is 50 lookups a month, so set this to match your plan) |
| `CACHE_STORE=firestore` | Keep paid results in Firestore (collection `cache`) so they outlive instances and are shared by all of them. Without it, each instance has an in-memory cache only. Add a TTL policy so old entries delete themselves: `gcloud firestore fields ttls update expiresAt --collection-group=cache --enable-ttl` |
| `CACHE_MEMORY_ENTRIES` (5000) | In-memory entries per instance |
| `APP_CHECK=off` | Local development only |

## Run and deploy

```bash
npm ci && npm test && npm run build
npm run dev   # App Check off, catalog read from the app asset, port 8080
```

Build from the repo root so the catalog is in context:

```bash
docker build -f backend/Dockerfile -t twinkletrim-backend .
```

Deploying (Cloud Run, Secret Manager, App Check enforcement) is a manual step; see `docs/BACKEND_DESIGN.md`.
