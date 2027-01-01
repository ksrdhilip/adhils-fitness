# Mobile integration

## Signing in

One random token per phone, entered once in Settings together with the service address, and stored in Keychain or Android Keystore. It isn't
built into the app, isn't shared between phones, expires, and can be withdrawn alone. The home server isn't involved. Send it only to the
HTTPS address it was entered for. On `401`, ask for a new one; don't retry.

## Two independent connections

Keep separate states and never let one wait for the other.

| AI service | Home server | The user can |
|---|---|---|
| available | offline | use AI anywhere; changes wait to sync |
| offline | available | sync; photos wait; use the offline coach |
| offline | offline | log everything locally |
| limit reached | any | log everything; AI returns on `resets_at` |

`GET /api/v1/ai/status` is cheap and never calls Gemini, but it does read Firestore: ask when an AI screen opens, not on a timer. An answer without
`"service":"adhils-ai"` is a Wi-Fi sign-in page.

## Retries

- Same `request_id` for the same request, also after a lost connection or an app restart. The answer is remembered for 10 minutes; afterwards the photo is analysed again, at most three times per ID.
- Follow `Retry-After`. Otherwise back off from 30 s to 15 min. Retry automatically only when `retryable` is true, and `INVALID_AI_RESPONSE` only once.
- Timeouts: photos 90 s, everything else 40 s.
- Queue photos while offline. Don't queue chat messages: an answer hours later isn't useful.

## Offline and without AI

Never blocked by this service: water, manual food, saved meals, barcode and database lookups, nutrition arithmetic, workouts, history, sync. A photo stays with
its entry and adds nothing to totals until there is an estimate. Don't show a canned sentence as if AI had answered.

## Consent

Ask separately for photos and for coaching, saying that content goes to **Google Gemini** through the user's own cloud service. Send
`consent_external_ai: true` only while the permission is on. After withdrawal, drop queued requests. A new service address needs new consent.

## Showing budget and usage

- Settings: "AI this month: about $1.86 of $5.00" from `used_usd` and `budget_usd`, and `resets_at` as a local date. Say **about**; Google's invoice decides.
- `warning`: a quiet note. `saving`: "Only requests you make yourself are answered." `exhausted`: "AI is back on 1 February. Everything else keeps working."
- The budget is shared by all phones and profiles. Don't show it per person.
- Show AI nutrients as estimates with their range, never as database values.
