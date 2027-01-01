# Security and privacy

## Authentication

- **Per-device bearer tokens** with 256 random bits. The server holds only SHA-256 hashes in Secret Manager. Each has a name, expiry date, scopes (`ai`, `usage`) and can be withdrawn within about a minute without a deployment.
- Nothing is embedded in the app and nothing is shared between phones. The home server isn't needed.
- The address must be publicly reachable, because phones can't use Google IAM. Everything except `/health` and `/ready` requires a token, checked before the body is read. A damaged device list locks everyone out rather than letting anyone in.
- **Remaining risk:** a stolen token works until it expires or is withdrawn; the limits and the budget bound the damage. Binding requests to a key in Secure Enclave or Android Keystore, or Firebase App Check, would close this and needs work in the app.
- **Floods:** requests without a token never reach Gemini, but do use Cloud Run time. One instance at most limits that. Google Cloud Armor would need a paid load balancer.

## What goes where

| Data | This service | Google Gemini |
|---|---|---|
| Food photo | memory during the request; re-encoded without location or other metadata | the cleaned photo |
| Message, last 6 history messages, goal, equipment | memory during the request | yes |
| Answers | memory for up to 10 minutes, for retries | |
| Names, email, user ID, body data | no field accepts them; unknown fields are ignored. Free text can contain anything | only if typed by the user |
| Token counts, cost, hashed request ID, model, times | Firestore, 62 days; monthly totals stay | |

Logs come from a fixed list of fields. Text from libraries and exceptions is reduced to its type, because it can quote a request. Google's own Cloud Run
request log contains IP address, path, status and size, never a body, and no route takes personal data in its URL.

Consent is required in every AI request and never stored. The service can't check that the user really agreed; the app is responsible for that.

## Google's side

Our retention is not Google's. Checked on 2026-12-31 ([terms](https://ai.google.dev/gemini-api/terms)):

- **Unpaid tier:** Google uses content to improve its products, people may read it, and personal information must not be sent. The service therefore refuses all AI requests until `GEMINI_PAID_TIER_CONFIRMED=true`. It can't verify the tier itself.
- **Paid tier:** content isn't used to improve products, but prompts and answers are logged "for a limited period of time" to detect abuse. No number of days is given. We can't delete that copy.
- Search grounding would store prompts for 30 days. It is never enabled.
- **To decide by the owner:** the terms say the API is for professional or business purposes, "not for consumer use", that users must be at least 18, and that it may not be used for medical advice. Whether a private fitness app fits is a judgement this project can't make. Family members under 18 must not use the AI features.

## Other controls

- Request size, image type and pixel limits. Every AI answer is validated; exercise IDs come from an allow list.
- User text is marked as data for the model, and no tools are enabled, so an injected instruction can at worst spoil one answer.
- Coaching forbids diagnosis and extreme diets. Messages mentioning, for example, chest pain or fainting get a fixed notice to seek help. This is a safety net, not a medical feature.
- Container runs as an unprivileged user. The service account can read two secrets and use Firestore data, nothing else.
- API documentation is off in production.
