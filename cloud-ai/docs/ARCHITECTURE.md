# Architecture

```
phone ── local database, offline features
  ├── HTTPS + device token ──> Cloud Run: this service ──> Gemini API
  │                                   └──> Firestore: accounting only
  └── home network ──────────> home server: sync (never involved in AI)
```

## One request

1. `middleware.py`: device token checked before the body is read; size limit; safe errors.
2. Route: scope, then **consent in this request**. The service never remembers a yes, so withdrawing works at once.
3. Photos: type and size checked, shrunk to 1024 px (labels 1536), re-encoded without metadata, in memory only.
4. `request_deduplication.py`: a repeat of the same request ID shares the running call or the remembered answer (10 minutes, memory only).
5. `rate_limiter.py`: per device and per feature.
6. `budget_service.py`: price lookup, then an atomic reservation of the **maximum possible** cost. No price, no store or no money: nothing is sent.
7. `gemini_service.py`: one call. Only failures that Google documents as unbilled are repeated, at most once.
8. Settlement with the reported usage. Runs even when the phone has disconnected.
9. `tasks.py` / `workouts.py`: the answer is validated. Unusable answers are errors, never guesses.

## Budget rules (`services/ledger.py`)

`committed = spent + uncertain + reserved`. All amounts are whole microdollars.

| Situation | Effect |
|---|---|
| Before a call | reserve `input bytes + 2,240 per photo` as input tokens plus the full output limit, which includes thinking |
| Usage reported | hold replaced by the real cost, even if higher than the hold |
| Google answered 4xx/5xx (not 408, 499 or 504), or no connection was made | hold released |
| Timeout, lost connection, crash while waiting, missing or partial usage | whole hold kept as `uncertain` |
| Instance killed, or settlement impossible | hold stays `reserved` and keeps counting |
| Provider counts tokens it doesn't explain | charged at the output rate and logged as `unexpected_usage` |
| Price changes during a call | the price at reservation applies |
| Month changes during a call | settled in the month it was reserved |

| Committed | Level | Behaviour |
|---|---|---|
| below $4.00 | `normal` | |
| $4.00 | `warning` | reported with every answer |
| $4.50 | `saving` | automatic requests refused; one step less thinking |
| $4.75 less the next request's maximum | `exhausted` | `MONTHLY_BUDGET_EXCEEDED` with the reset date; $0.25 is never planned for |

A new month is a new document, so nothing has to run at midnight. The month follows `America/Los_Angeles`. Google doesn't
document the time zone of its own spend cap reset, so the two can differ by some hours.

**Uncertain money is never released automatically.** If Google's usage page shows a request wasn't charged, an owner can lower
`uncertain_micros` in that month's document by hand; otherwise it disappears at rollover.

### Firestore documents

`ai_budget_months/{owner}_{YYYY-MM}` (totals by feature and model), `ai_budget_days/{owner}_{date}` (counts),
`ai_requests/{hash}` (status, token counts, amounts, times). IDs are hashes of device, feature and request ID. The last two expire
through a TTL policy (3 and 62 days). About 5 reads and 5 writes per AI request; the free daily quota is 50,000 and 20,000.

## Models

Chosen on the server only: `GEMINI_*_MODEL`, `THINKING_*`. Changing one needs a new revision, not a new app. A model must be in
`app/data/pricing.json`; names containing `preview`, `exp` or `latest` are refused unless `ALLOW_PREVIEW_MODELS=true`.

Checked on 2026-12-31 in Google's documentation: `gemini-helium` is stable and generally available since 2026-12-18, accepts images,
supports structured output and thinking levels minimal to xhigh (default high, so the level is always sent), and has no announced
shutdown. `gemini-3.8-flash`, which the home backend uses, costs the same from 2027-01-01.

| Feature | Thinking | Output limit |
|---|---|---:|
| Food photo | low; medium with `complex_meal=true` | 6144 |
| Chat | minimal | 1024 |
| Daily suggestion, adjusting a plan | low | 4096 |
| Full workout | medium | 6144 |
| Weekly progress, check-in photos | medium | 4096 |
| Nutrition ideas / label | low | 3072 / 2048 |

## Choices worth knowing

- **Food totals are added up here**, not by the model, so the parts always match the total. Unknown in one food makes the total unknown.
- **AI nutrients are estimates**: `data_source: "ai_estimate"`, `verified: false`. The app's own database does the verified calculation, using `matches` and `grams`.
- **Exercises**: `app/data/exercises.json` mirrors the app's catalog. Six exercises of the gentle plan, one of which needs a therapist's approval, are offered only when the app lists them in `allowed_exercise_ids`.
- **Memory for limits and answers** is per instance. That is enough with one instance; the budget and daily limits are in Firestore and hold with more.
