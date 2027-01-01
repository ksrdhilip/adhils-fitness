# API contract

HTTPS. `Authorization: Bearer <device token>` everywhere except `/health` and `/ready`. All data below is fictional.
Machine-readable: [openapi.json](openapi.json).

| Route | Scope | App's existing route |
|---|---|---|
| `GET /health` → `{"ok":true}` | none | `GET /health` |
| `GET /ready` → `{"ready":bool}` (503 when false) | none | |
| `GET /api/v1/ai/status` | ai | `POST /v1/status` |
| `POST /api/v1/food/estimate` (multipart) | ai | `POST /v1/food/analyze` |
| `POST /api/v1/ai/chat` | ai | `POST /v1/coach/chat` |
| `POST /api/v1/ai/generate-workout` | ai | `POST /v1/coach/workout` |
| `POST /api/v1/ai/adjust-workout` | ai | |
| `POST /api/v1/ai/nutrition-suggestion` | ai | `POST /v1/nutrition/suggest` |
| `POST /api/v1/ai/progress-analysis` | ai | |
| `GET /api/v1/ai/usage`, `GET /api/v1/ai/budget` | usage | |
| | ai | `POST /v1/label/read` (multipart) |
| | ai | `POST /v1/checkin/analyze` (multipart) |
| | ai | `POST /v1/barcode/lookup`: always `{"status":"unavailable"}` |

Both columns run the same code. The `/v1` routes answer `503` instead of `409 REQUEST_IN_PROGRESS`, and `detail:"photos_disabled"` when AI isn't configured, because the app's client expects that.

## Fields common to AI requests

- `consent_external_ai` — must be `true`. Missing or false: `403 CONSENT_REQUIRED`.
- `request_id` — `[A-Za-z0-9_-]{1,80}`. Required for photos, recommended elsewhere. Use the **same** ID to retry, a **new** one to ask something else.
- `user_initiated` — default `true`. Send `false` for anything the user didn't just ask for.

Unknown fields are ignored, including any attempt to choose a model. Every AI answer adds `request_id`, `model` and
`budget: {"level":"normal|warning|saving|exhausted","percent_used":37,"resets_at":"2027-02-01T00:00:00-08:00"}`.
`budget` is missing when settlement was delayed.

## Food

Form fields: `photo` (JPEG up to 50 megapixels, 25 when progressive; PNG up to 12; WebP up to 8; 10 MB), `request_id`, `consent_external_ai=true`, optional `hints` (JSON list, 10 names of 60 characters),
`complex_meal=true` for a thali or many dishes (thinks more, costs more), `user_initiated`.

```json
{"status":"estimated","v":2,"name":"Idli breakfast","portion":"1 plate","kcal":290,"kcal_low":220,"kcal_high":380,
 "protein_g":10.1,"carbs_g":56.0,"fat_g":2.6,"fiber_g":6.0,"sugar_g":null,"sodium_mg":null,
 "items":[{"name":"Idli","portion":"3 pieces","kcal":180,"kcal_low":150,"kcal_high":220,"quantity":3,"unit":"piece","grams":120,"grams_low":100,"grams_high":150,
   "preparation":"steamed","matches":["idli","idly"],"portion_uncertainty":"low","ingredient_uncertainty":"low",
   "protein_g":5.1,"carbs_g":38.0,"fat_g":0.6,"fiber_g":2.0,"sugar_g":null,"sodium_mg":null,"nutrients_dropped":false}, "..."],
 "data_source":"ai_estimate","verified":false,"request_id":"meal-0001","model":"gemini-helium","budget":{"level":"normal","percent_used":12,"resets_at":"..."}}
```

`nutrients_dropped` is true when the model's nutrients contradicted its calories or weight, so they were removed. Without an estimate the
answer is still `200`, as the app expects, and has no numbers:

| `status` | `code` |
|---|---|
| `no_food` | `NO_FOOD_DETECTED` |
| `unclear`, `no_estimate` | `NO_RELIABLE_ESTIMATE` |

These aren't remembered, so "Try again" with the same ID asks again (three attempts per ID).

## Chat

```json
{"consent_external_ai":true,"message":"Can I train legs today?","history":[{"role":"you","text":"I ran yesterday."}],"goal_archetype":"Athletic Lean","equipment":"Dumbbells"}
```
```json
{"reply":"Yes, if your legs feel fresh...","source":"gemini","request_id":"...","model":"gemini-helium"}
```
Message up to 4,000 characters. The last 6 history messages are used, 1,000 characters each.

## Workouts

```json
{"consent_external_ai":true,"archetype":"Athletic Lean","equipment":["Dumbbells","Bench"],"excluded":["rdl"],"restrictions":"no overhead work",
 "duration_minutes":40,"mode":"full","focus":"strength","experience":"beginner","fresh_muscles":["Back"],
 "recovery":{"sleep_hours":6.5,"readiness":"normal","sore_muscles":["Quads"]},"allowed_exercise_ids":["row","press"]}
```
All fields but consent are optional. `mode:"daily"` is lighter and cheaper. `focus`: strength, cardio, recovery, mobility.
An empty `allowed_exercise_ids` list means nothing is allowed (422); leave the field out to use the service's own catalog.
Free-text `restrictions` only guide the model. Put anything safety-critical in `excluded` or `allowed_exercise_ids`.
Without `equipment` only bodyweight exercises are used; nothing is assumed about any gym.

```json
{"title":"Back and core","archetype_focus":"Pulling strength","explanation":"...","plan":[{"exerciseId":"row","targetSets":3,"targetReps":"8-12","targetSeconds":null,"restSeconds":60,"coachingCue":"Pull to the hip"}],
 "activities":[{"name":"walk","minutes":10,"intensity":"easy"}],"estimated_minutes":22,"source":"gemini"}
```
`plan` can be empty when `focus` is cardio or recovery; then `activities` isn't. Names: walk, easy_jog, stretching, rest, and, only when listed in
`equipment` ("Treadmill", "Elliptical", "Stationary bike", "Rowing machine", "Stair climber", "Pool"): treadmill, elliptical, stationary_bike, rowing_machine, stair_climber, swim.

`adjust-workout` takes the same fields plus `plan` (current items) and `change` (what the user wants, 500 characters), and adds `added` and `removed`.

## Nutrition ideas

```json
{"consent_external_ai":true,"remaining":{"kcal":600,"protein_g":35,"carbs_g":null,"fat_g":null,"fiber_g":10},"foods":["Curd rice","Dal"],"avoid":"peanuts"}
```
```json
{"status":"ok","suggestions":[{"title":"Dal and curd rice","why":"Adds protein.","items":[{"name":"dal","grams":200}]}],"avoid_checked":["peanut"],"source":"gemini"}
```
No nutrient values: the app calculates them. `avoid` is checked against dish names, with word groups for common allergens and Indian names;
`avoid_checked` lists what was compared. It can't see hidden ingredients, so **don't present it as allergy protection**.

## Progress

```json
{"consent_external_ai":true,"archetype":"Athletic Lean","week":{"workouts_completed":3,"workouts_planned":4,"average_sleep_hours":6.8},"previous_week":{"workouts_completed":2}}
```
Weekly totals only: `workouts_completed, workouts_planned, active_minutes, total_sets, volume_change_percent, weight_change_kg, average_sleep_hours, average_kcal, average_protein_g, average_water_ml, average_steps, days_logged`.

```json
{"status":"ok","summary":"You trained three times...","wins":["One more session than last week"],"focus":["Sleep"],"next_steps":["Plan the fourth session"],"source":"gemini"}
```

## Budget and usage

```json
{"period":"2027-01","level":"normal","percent_used":37,"resets_at":"2027-02-01T00:00:00-08:00","currency":"USD","budget_usd":"5.000000","safety_reserve_usd":"0.250000",
 "spending_limit_usd":"4.750000","used_usd":"1.862000","spent_usd":"1.850000","uncertain_usd":"0.012000","reserved_usd":"0.000000","remaining_usd":"2.888000",
 "warning_at_usd":"4.000000","cost_saving_at_usd":"4.500000","enforced":true,"is_estimate":true}
```
Amounts are strings so they stay exact. `usage` has `requests`, `cost_usd`, and per feature and model `requests, input_tokens, output_tokens` (thinking included), `thought_tokens, cost_usd`.

## Errors

```json
{"error":{"code":"MONTHLY_BUDGET_EXCEEDED","message":"The monthly AI budget is used up.","retryable":false,"request_id":"<trace ID, also in X-Request-Id>",
  "retry_after_seconds":1036800,"resets_at":"2027-02-01T00:00:00-08:00","budget":{"level":"exhausted","percent_used":95,"resets_at":"..."}},"detail":"MONTHLY_BUDGET_EXCEEDED"}
```
Messages are fixed text and never repeat what was sent. `Retry-After` is set whenever `retry_after_seconds` is.

| Code | HTTP | Retry | What the app should do |
|---|---:|---|---|
| `AUTHENTICATION_REQUIRED` | 401 | no | ask for a new access code |
| `ACCESS_DENIED` | 403 | no | hide the feature for this device |
| `CONSENT_REQUIRED` | 403 | no | show the consent question; send nothing until yes |
| `INVALID_REQUEST` | 422 | no | don't resend; `fields` names the problem |
| `INVALID_IMAGE` | 415 | no | offer another photo or manual entry |
| `REQUEST_TOO_LARGE` | 413 | no | shrink the photo |
| `REQUEST_IN_PROGRESS` | 409 | yes | same ID after `Retry-After` |
| `REQUEST_ID_REUSED` | 409 | no | use a new ID |
| `ATTEMPTS_EXHAUSTED` | 409 | no | offer manual entry; a new ID starts over |
| `RATE_LIMIT_EXCEEDED` | 429 | yes | wait for `Retry-After`; `limit` is `minute` or `daily` |
| `COST_SAVING_MODE` | 429 | no | keep automatic requests off until `resets_at` |
| `MONTHLY_BUDGET_EXCEEDED` | 429 | no | show the reset date; use offline features |
| `INVALID_AI_RESPONSE` | 502 | once | then manual entry; the attempt was paid for |
| `AI_UNAVAILABLE` | 503 | yes | back off; use offline features |
| `BUDGET_SERVICE_UNAVAILABLE` | 503 | yes | as above; nothing was sent to Google |
| `PROVIDER_TIMEOUT` | 504 | yes | retry later with the same ID; this attempt may have been paid for |
| `NOT_FOUND` | 404 | no | the service needs an update |
