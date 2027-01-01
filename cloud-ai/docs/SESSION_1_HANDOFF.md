# Handoff to the primary session

Branch `feature/cloud-ai-backend`, directory `cloud-ai/`. Nothing outside it was changed. App files are named as they were in your working directory on
2026-12-31; that work was uncommitted, so check again.

**Short version:** your `CloudAi` client already speaks this service's `/v1` routes. **One change is required** (consent in text requests); the rest is optional.

## 1. What is implemented

Food photos, label reading, chat, workouts, adjusting a plan, nutrition ideas, weekly progress, check-in photos, status, usage and budget; device tokens;
a durable $5 budget; mocked tests. It replaces the planned `ai_service/` from `docs/ai-and-nutrition-contracts.md`, so please don't build a second one.

## 2–3. Endpoints and schemas

[API_CONTRACT.md](API_CONTRACT.md) with examples; [openapi.json](openapi.json) for exact types.

## 4. Authentication

`Authorization: Bearer <token>`, one per phone. Your `BackendTransport.aiToken(origin)` and `saveAiToken` fit as they are.

## 5. Configuration in the app

Service address (`AiSettings.serviceUrl`) and access code. Both exist. Nothing else: no model, key, limit or price belongs in the app.

## 6. Connection states

`AiStatus` and the sync state are already separate; keep it that way. See [MOBILE_INTEGRATION.md](MOBILE_INTEGRATION.md).

## 7. Food photos

`CloudAi.food` works unchanged and `BackendApi.parseFood` reads the answer (`v: 2`). Use the entry's ID as `request_id`, as now. Optional: send `complex_meal=true` for a
"mixed plate" choice; show meal-level nutrients; read `code`. Keep calculating verified values in the app from `matches` and `grams`.

## 8. Coaching

`CloudAi.chat` works after the consent change. Optional: send a `request_id` per message, so a lost connection isn't paid for twice.

## 9. Workouts

`CloudAi.workout` works after the consent change. Recommended: send `restrictions`, `duration_minutes` and `recovery`, and `allowed_exercise_ids` with the IDs that pass
`PlanPolicy.allows`. That keeps the service right when your catalog grows. An empty list means nothing is allowed. `plan` can be empty for cardio or recovery; then show `activities`.

## 10. Budget and usage

New screen part, using `GET /api/v1/ai/budget`. Texts and thresholds are in MOBILE_INTEGRATION.md. `BackendTransport` only has `post`, so this needs a `get`.
Until then `budget` in `POST /v1/status` and in every answer has the level, percentage and reset date.

## 11. Errors and retries

Your mapping by HTTP status works. `429` covers both a short limit and the monthly budget: read `error.code` and `error.resets_at` to say "back on 1 February" instead of
"for now", and stop the automatic photo retries until then.

## 12. Offline

Nothing here changes offline behaviour. Local features must not call this service.

## 13. Consent

Required in **every** AI request, also for text. The app already asks (`coachAllowedAt`, `foodAnalysisAllowedAt`) but sends the field only with photos.

## 14. Changes in the app

| File | Change | Needed |
|---|---|---|
| `shared/.../AiGateway.kt` | in `CloudAi.chat`, `workout` and `ideas` add `put("consent_external_ai", true)`. The view model must keep checking `coachAllowedAt` first | **yes** |
| `shared/.../AiGateway.kt` | `AiProblem`: a kind for the monthly budget with the reset date | recommended |
| `shared/.../AiGateway.kt` | send `restrictions`, `duration_minutes`, `recovery`, `allowed_exercise_ids`; `request_id` for chat | recommended |
| `shared/.../BackendApi.kt`, `PlatformServices.*.kt` | `get` in `BackendTransport` | for the budget screen |
| `shared/.../CoachSettingsScreens.kt` | budget display; consent text naming Google Gemini | recommended |
| `AiIndependenceTest.kt` | expect the consent field in text requests | with the first row |
| `docs/ai-and-nutrition-contracts.md` | point section 1 to `cloud-ai/docs/API_CONTRACT.md` | recommended |

Until the first row is done, text requests get `403 CONSENT_REQUIRED`. `COMPAT_TEXT_CONSENT_IMPLIED=true` accepts them on `/v1` in the meantime (an explicit `false` is still refused). It is off by default because it weakens a requirement.

## 15. Compatibility

- Barcode lookup always answers `unavailable`: it needs USDA data, not AI, and its key and quota belong with the nutrition work. Decide where it should live.
- `user_id` isn't needed and is ignored.
- Check-in photos: `/v1/checkin/analyze` matches your client. `/api/v1/ai/progress-analysis` is new and takes weekly numbers only.
- `app/data/exercises.json` was generated from your `Catalog.kt`, `Equipment.kt` and `BeginnerGym.kt` (74 exercises). Update it when IDs change, or send `allowed_exercise_ids`.
- The home backend's AI routes are untouched, and `HomeAi` keeps working.

## 16. After deployment

The owner enters the Cloud Run address and each phone's access code in Settings, then gives consent again. Test on mobile data with the home server off.

## 17. Limits and open decisions

- Never run against real Gemini, Firestore or Cloud Run. The container image hasn't been built. Food accuracy, including South Indian dishes, is unknown: collect 20 to 30 photos with weighed portions and compare.
- Google's terms on private use, age and medical advice ([SECURITY.md](SECURITY.md#googles-side)): the owner decides.
- Tokens can be copied off a phone; hardware-bound keys would need app work.
- `avoid` in nutrition ideas filters names, not hidden ingredients. Injuries in `restrictions` are enforced only by the prompt; send `excluded` or `allowed_exercise_ids` too.
- Answers are remembered for 10 minutes in one instance. A later retry may pay again, at most three times per ID.
