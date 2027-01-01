# Deployment

**Nothing here has been run.** Every step below needs the owner's decision: it uses a Google account, enables billing and creates resources.
The scripts only print their commands; `--execute` runs them after you type the project ID.

## Once

1. Install the Google Cloud CLI and sign in. Create or pick a project **used only for this**, and enable billing on it.
2. `cp deployment/config.env.example deployment/config.env` and fill it in. `us-central1` has the lowest prices and the documented free tier. The Firestore location can't be changed later.
3. Preview, then run, the setup:
   ```bash
   deployment/setup.sh
   ```
   ```bash
   deployment/setup.sh --execute
   ```
   It enables APIs, and creates the registry with its cleanup policy, a service account that can only use Firestore data and two secrets, the default Firestore database, expiry rules, and the empty secrets.
4. Add the secret values yourself. Create a Gemini API key in Google AI Studio **for this project**, on the **paid tier** ([why](SECURITY.md#googles-side)), and restrict it to the Gemini API.
   ```bash
   gcloud secrets versions add ai-gemini-api-key --data-file=-
   ```
   Paste the key without a line break at the end and press Ctrl-D twice. Then create a token per phone:
   ```bash
   .venv/bin/python -m tools.new_device_token my-android 2027-12-31
   ```
   Put the printed entries into a `devices.json` like `{"devices":[ ... ]}` (ignored by git), upload it and delete the file:
   ```bash
   gcloud secrets versions add ai-device-tokens --data-file=devices.json
   ```
5. **Second safety net at Google.** In AI Studio, open the project's Spend page and set **Monthly spend cap** to $5. The feature is marked experimental and Google says enforcement can lag by about 10 minutes, so it backs up this service's own limit and doesn't replace it. If the account is prepaid, keep auto-reload off.
6. **Billing alert.** Cloud Billing → Budgets & alerts → create a budget for this project, for example $6 with alerts at 50, 90 and 100 %. Alerts send email; they don't stop anything.

## Deploy

```bash
PAID_TIER_CONFIRMED=true deployment/deploy.sh
```
```bash
PAID_TIER_CONFIRMED=true deployment/deploy.sh --execute
```

Set `PAID_TIER_CONFIRMED=true` only after checking the tier in AI Studio. Then check, in this order:

1. `GET /health` → `{"ok":true}`; `GET /ready` → `{"ready":true}`.
2. `POST /v1/status` without a token → 401; with one → `"gemini":true`.
3. One chat request, then `GET /api/v1/ai/usage`: compare the tokens with AI Studio.
4. One food photo without people or private details.

For production, pin the base image: replace `python:3.12-slim` in the Dockerfile with its current `@sha256:` digest.

| Setting | Value | Reason |
|---|---|---|
| Billing | request-based | nothing is paid while idle |
| Instances | 0 to 1 | scales to zero; one is plenty and caps the damage of a flood |
| CPU, memory | 1 vCPU, 512 MiB | measured on macOS: 55 MB idle, about 95 MB with the Google libraries, at most 280 MB while decoding the largest accepted photo. Measure again on Cloud Run |
| Concurrency | 4 | requests never queue behind each other; one photo is decoded at a time |
| Timeout | 90 s | the service plans for 80 s in all: reservation, call and settlement |

## Roll back

```bash
deployment/rollback.sh
```
```bash
deployment/rollback.sh adhils-ai-<tag> --execute
```
Spending is in Firestore, so an older revision keeps the same budget. The next deployment sends traffic to the newest revision again.
**Stop AI at once:** disable the Gemini key in AI Studio, or upload `{"devices":[]}` as a new version of `ai-device-tokens` (effective within about a minute).

## Routine work

- **Withdraw a phone:** remove its entry or set `"disabled":true`, upload a new secret version. No deployment.
- **Rotate a token:** add a second entry with the same `id`, change the phone, remove the old entry.
- **Rotate the Gemini key:** add a secret version, deploy (environment secrets are read at start), then delete the old key.
- **Prices:** check [Google's prices](https://ai.google.dev/gemini-api/docs/pricing) before each deployment and monthly. For a change add a row with its `from` date to `app/data/pricing.json` and raise `version`.
- **Images:** the cleanup policy keeps the last 3 and deletes others after 14 days. Keep at least one old revision for rollback. Artifact Registry storage has a small free allowance.
- **Dependencies:** `requirements.txt` holds direct versions, `requirements.lock` everything. Update in a new venv, run the tests, freeze again.

## Monitoring

Logs are JSON with a fixed set of fields and no content. Useful filters in Logs Explorer:

| `jsonPayload.event` | Meaning |
|---|---|
| `request_settled` | cost and tokens of one request |
| `budget_store_unavailable`, `settlement_failed` | Firestore trouble; money stays held |
| `unexpected_usage` | Google charged more than planned: check prices and usage at once |
| `price_unknown` | a model without a price is configured |
| `answer_invalid`, `provider_failed` | quality or availability of Gemini |

A log-based alert on `unexpected_usage` and `settlement_failed` is worth having.

| Problem | Look at |
|---|---|
| `/ready` is false | paid tier flag, API key, price of every configured model, device list, Firestore permission |
| every AI request is `AI_UNAVAILABLE` | `PAID_TIER_CONFIRMED`; `provider_failed` with its `provider_status` |
| `BUDGET_SERVICE_UNAVAILABLE` | database exists in Native mode; role `datastore.user`; `GOOGLE_CLOUD_PROJECT` |
| revision doesn't start | startup log; an invalid setting is named without its value |
| 401 for a phone | expiry date, `disabled`, token copied completely |
| slow first answer | cold start; expected with zero minimum instances |
