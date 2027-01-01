# Handoff to Session 2 (Cloud Run and Gemini)

The engine does the nutrition work. The model only needs to name foods and estimate portions. Nothing in `cloud-ai/` was read or changed.

## Response format

```json
{
  "schemaVersion": "1.0",
  "requestId": "a unique id per analysis",
  "mealEntryId": "the diary entry being analysed",
  "sequence": 1,
  "mealName": "South Indian breakfast",
  "model": "model name",
  "items": [
    {
      "id": "1",
      "name": "Idli",
      "localName": "இட்லி",
      "alternateNames": ["steamed rice cake"],
      "quantity": {"amount": 3, "unit": "piece"},
      "estimatedGrams": 125,
      "gramsRange": {"low": 105, "high": 150},
      "preparation": "steamed",
      "state": "cooked",
      "cuisine": "south-indian",
      "confidence": 0.95,
      "nutrition": {"calories": 170, "protein": 5, "carbs": 33, "fat": 0.6, "fiber": 1.9}
    }
  ]
}
```

Snake case works too. So do a wrapper object (`result`, `meal`, `data`) and `foods` in place of `items`.

| Field | Need | Notes |
|---|---|---|
| `schemaVersion` | Recommended | Only major version 1 is read |
| `requestId`, `mealEntryId` | Required | The app may supply them when it parses. A retry must keep the same `requestId`. |
| `sequence` | Recommended | Increase it for each new analysis of the same entry, so a late answer is ignored |
| `name` | Required | Plain and specific: "Grilled chicken breast", not "Healthy protein" |
| `estimatedGrams` | Strongly recommended | Weight of the edible food as served |
| `quantity` | Recommended | Use it when the food can be counted |
| `alternateNames` | Optional | Other names for the same food. Put different guesses in `alternatives`, which is ignored for now. |
| `preparation` | Recommended | One cooking method: grilled, fried, baked, boiled, steamed, roasted, stir-fried, raw |
| `nutrition` | Recommended | For the whole portion shown, not per 100 g. Used only when no record matches. |
| `gramsRange`, `calorieRange` | Optional | Send a range only if the model gave one |
| `brand`, `barcode` | Optional | Only when readable in the photo |
| `componentOf` | For mixed dishes | The `id` of the dish that already contains this item |

Leave out anything unknown. Do not send `0` for a missing value, because 0 is read as a real zero.

## Names

Use the common English name in `name` and the local name in `localName`, in its own script. Do not translate a dish into a description: "Masala dosa", not "rice crepe with potato". Do not force an unfamiliar dish into a familiar one.

## Units

`g kg mg oz lb ml cl l "fl oz" cup "metric cup" tbsp tsp katori tumbler glass ladle bowl spoon piece slice plate scoop packet serving handful`. Fractions are decimals, such as 0.5. An unrecognised unit such as `"taco"` counts as pieces. Text such as `"1 1/2 cups"` is also read.

## Mixed dishes

Send the dish once, with `ingredients` inside it:

```json
{"id": "dish", "name": "Chicken biryani", "estimatedGrams": 380,
 "ingredients": [{"name": "basmati rice", "grams": 230}, {"name": "chicken", "grams": 120}, {"name": "oil", "grams": 15}]}
```

If the parts are also separate items, give each `"componentOf": "dish"`. List side dishes such as raita normally. For a dish we have no record of, weighed ingredients improve the result a lot. Give a weight for every ingredient, or the list is not used.

## Examples

`fixtures/gemini-responses` has fictional responses that the tests run: South Indian breakfast, mezze plate, biryani with parts, an unfamiliar dish, a packaged shake, a snake-case response, and four invalid ones.

## Invalid responses

Rejected with a reason: text that is not JSON, no `items`, no named food, missing ids, another major version, more than 500,000 characters. Single bad values, such as a negative weight, are dropped and the rest is kept. At most 60 items are read.

## Please confirm

1. That your response can carry `requestId`, `mealEntryId` and `sequence`.
2. That `nutrition` is for the whole portion.
3. One real response with personal data removed, to add as a test.
