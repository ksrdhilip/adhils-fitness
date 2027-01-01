# Recognition contract, version 1

The cloud service returns JSON. `RecognitionAdapter.parse` reads it, and `NutritionEngine.analyze` returns a `MealAnalysis`. Session 2's format was not committed when this was written, so this contract is a proposal, not a confirmed match.

Required: `requestId`, `mealEntryId` (or pass both to `parse`), and `items` with a `name` each. Everything else is optional. Unknown fields are ignored.

Field names, units and examples: [SESSION_2_HANDOFF.md](SESSION_2_HANDOFF.md). Example files: `fixtures/gemini-responses`.

## Order of matching

1. Food chosen by the user
2. The user's linked recipe or food
3. Barcode
4. Exact name or alias, in any supported script
5. South Asian spelling variants
6. Text search that checks raw or cooked, cooking method, sweetening, fat level and brand
7. Weighed ingredients, when at least 95% of the weight has records
8. The AI's own numbers, labelled `AI_ESTIMATE`
9. `NEEDS_INPUT`

A record below the accepted score is offered in `alternatives` only.

## Result

| Field | Meaning |
|---|---|
| `status` | `COMPLETE`, `PARTIAL` (AI numbers or missing values) or `NEEDS_INPUT` |
| `totals` | Sum per nutrient with the number of items that did not report it |
| `calorieRange` | Present only when the response gave a weight or calorie range |
| `mergedItemIds` | Entries left out because their dish already contains them |
| `items[].portionSource` | Where the weight came from |
| `items[].warnings` | For example `AMBIGUOUS` or `GENERIC_FOR_BRAND` |

`LogPolicy.decide` then tells the host whether the diary may change. It refuses when the entry is missing, deleted, edited by the user, owned by another profile, already updated by this request, or updated by a newer one. Set `EntrySnapshot.latestRequestId` to the request the app started last. Without it, answers with the same `sequence` are treated as outdated once one has been applied.
