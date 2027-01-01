# Contracts between the app, the AI service and the nutrition data

The phone holds the only authoritative copy of the diary and does every nutrition calculation. The AI service recognises
food and estimates amounts; it stores no photos and no user records. The personal server only synchronises.

## 1. AI service (provisional, as the app expects it)

> The service itself is built separately in `cloud-ai/`. This section is what the app's client (`AiGateway.kt`, class `CloudAi`)
> sends and accepts today, tested only against a mock. When the service's own contract arrives, change `CloudAi` and `AiJson`; nothing
> else in the app knows the routes.

HTTPS only. Every route except `GET /health` needs `Authorization: Bearer <access token>`. Access tokens are issued per
device, stored on the server only as SHA-256 hashes, and have nothing to do with the home server's key.

All app calls are `POST`. JSON unless stated.

| Route | Request | Reply |
|---|---|---|
| `GET /health` | no auth | `{"ok":true}` and nothing else |
| `/v1/status` | `{}` | `{"service":"adhils-ai","version":1,"gemini":bool,"photos":bool,"remaining_today":int}` |
| `/v1/food/analyze` | multipart: `request_id`, `consent_external_ai=true`, `photo`, optional `hints` (JSON list of at most 10 dish names, 60 characters each) | food answer below |
| `/v1/label/read` | multipart: `request_id`, `consent_external_ai=true`, `photo` | label answer below |
| `/v1/coach/chat` | `{"message","history":[{"role","text"}],"goal_archetype","equipment"}` | `{"reply","source":"gemini"\|"unavailable"}` |
| `/v1/coach/workout` | `{"archetype","fresh_muscles":[],"equipment":[],"excluded":[]}` | same plan JSON as the home backend |
| `/v1/nutrition/suggest` | `{"remaining":{"kcal","protein_g","carbs_g","fat_g","fiber_g"},"foods":[names, max 20],"avoid":text}`; null or absent = no target | `{"status":"ok"\|"unavailable","suggestions":[{"title","why","items":[{"name","grams"}]}]}` (max 3; no nutrient numbers) |
| `/v1/barcode/lookup` | `{"gtin":"8 to 14 digits"}` | barcode answer below |
| `/v1/checkin/analyze` | multipart: `request_id`, `consent_external_ai=true`, `archetype`, `front_photo`, optional `side_photo`, `previous_photo` | `{"status":"ok"\|"unavailable","analysis"}` |

`photos` is true only when Gemini is configured **and** the operator has set `GEMINI_PAID_TIER_CONFIRMED=true`, because
Google may use content sent through unpaid quota. Photo routes answer `503 {"detail":"photos_disabled"}` otherwise.

Errors: `401` bad token, `403` consent missing, `413` too large, `415` not an image, `422` invalid, `429` rate or daily limit
(with `Retry-After`), `503` unavailable. Bodies never echo request content.

### Food answer

The old fields (`name`, `portion`, `kcal`, `kcal_low`, `kcal_high`, `model`, `items[].name/portion/kcal`) stay, so older apps
keep working. The home backend still returns only those older fields. The app accepts both.

```json
{"status":"estimated","v":2,"name":"South Indian lunch","portion":"1 plate","kcal":640,"kcal_low":500,"kcal_high":820,"model":"...",
 "items":[{"name":"Steamed white rice","portion":"1 cup","kcal":205,"kcal_low":170,"kcal_high":250,
   "quantity":1,"unit":"cup","grams":158,"grams_low":130,"grams_high":190,"preparation":"steamed",
   "matches":["cooked white rice","sadam"],"portion_uncertainty":"medium","ingredient_uncertainty":"low",
   "protein_g":4.2,"carbs_g":44.5,"fat_g":0.4,"fiber_g":0.6,"sugar_g":null,"sodium_mg":null}]}
```

Other statuses: `no_food`, `unclear`, `no_estimate`, `unavailable`. In the item, `quantity`, `unit`, `grams*`, `preparation`,
`matches`, uncertainties and nutrients may be null or missing. `kcal` is required per item. Nothing missing is filled in.

### Label answer

`{"status":"read","v":1,"name":str|null,"basis":"100g"|"100ml"|"serving","serving_g":num|null,"serving_ml":num|null,"serving_text":str|null,
"nutrients":{"kcal","protein_g","carbs_g","fat_g","fiber_g","sugar_g","sat_fat_g","sodium_mg"}}`, each number or null.
Other statuses: `no_label`, `unclear`, `unavailable`. The user reviews label values before they are saved.

### Barcode answer

`{"status":"found","gtin","name","brand":str|null,"serving_g":num|null,"serving_ml":num|null,"serving_text":str|null,"basis":"100g"|"100ml",
"nutrients":{same keys as labels, per 100 g or 100 mL, number or null},"source":"USDA FoodData Central Branded Foods","fdc_id":int,"published":str|null}`,
or `not_found`, or `unavailable` (no `FDC_API_KEY` configured, or USDA did not answer). Only an exact GTIN match counts.

### What the app does with these answers

`PackagedFood` in `shared` passes barcodes and label values through the nutrition engine. Short UPC-E codes are expanded before the
lookup, so the service always gets a full GTIN. Values per serving with a serving weight are stored per 100 g. Values that contradict
each other are questioned, never changed. If the service has no answer, the user can ask Open Food Facts from the phone (ODbL 1.0,
credited next to the values); those results are kept only if the user saves the product.

### Home server additions

`GET /health` also returns `"sync_kinds": [...]`, the record kinds its sync store accepts. An app talking
to an older server without `sync_kinds` sends only the original kinds: `profile, session, routine, measurement, checkin, symptom`.
The home server has no label, meal idea or product routes; the app treats those as unavailable there. If a later version returns
`"photos_active": false`, the app keeps food photos waiting. New kinds: `food, water, sleep, habit, myfood, portion`. The server treats payloads as opaque encrypted JSON, as before.

## 2. Nutrition data (`nutrition/` → `core/src/main/kotlin/com/adhils/fitness/core/NutritionData.kt`)

Generated Kotlin, so Android and iOS share it without any resource loading. Never edited by hand. Since the larger food database was
added this is the fallback; see [nutrition data](nutrition-data.md).

```kotlin
package com.adhils.fitness.core
/** Generated by scripts/build_nutrition_db.py. Do not edit. */
internal object NutritionData {
    const val VERSION = "2026.12-1"                 // changes whenever any value changes
    const val SOURCES = "USDA FoodData Central: SR Legacy 2018-04; FNDDS 2021-2023 (2024-10-31)"
    val foods: List<String> = listOf("...chunk...", ...)     // each chunk < 20,000 characters, lines joined with \n
    val recipes: List<String> = listOf("...")
}
```

Fields are separated by a tab. Tabs, newlines, `|`, `;`, `=` never occur inside values. An empty number means **missing**, never zero.

**Food line** (per 100 g of edible portion):
`id, name, state, kcal, protein_g, carbs_g, fat_g, fiber_g, sugar_g, sat_fat_g, sodium_mg, portions, aliases, category`

- `id`: `usda-sr:<fdcId>` or `usda-fndds:<fdcId>`
- `state`: `raw`, `cooked` or empty
- `portions`: `label=grams;label=grams`, e.g. `1 cup=158;1 piece=40`; only weights the source states
- `aliases`: `a|b|c`, lower case; English spellings, transliterations and Tamil script

**Recipe line** (an original recipe template, always shown as an *estimated recipe*):
`id, name, version, yield_g, ingredients, portions, aliases, category`

- `id`: `recipe:<slug>`, or `recipe:<slug>@restaurant` for a second version
- `version`: `homemade` or `restaurant`
- `yield_g`: weight of the finished dish after cooking
- `ingredients`: `foodId=grams=role;...`; role is one of `main, oil, ghee, sugar, coconut, milk, other`
- `portions`: household weights such as `1 idli=40;1 ladle=75;1 katori=150`; editable by the user in the app

Every ingredient id must exist among the food lines and have kcal, protein, carbs and fat.
