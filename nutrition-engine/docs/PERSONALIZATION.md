# Personalization

All of it stays on the device, in its own file. The module has no upload code and trains nothing.

## Rules

- `PersonalStore.forProfile(id)` is the only entry, and every query is bound to that profile.
- Calls that learn need `approvedByUser = true`. Set it only from a tap by the user, never from AI output.
- Results say what was used: `AnalyzedItem.personalization` holds the rule, whether it was applied, and both weights.

## When a saved portion applies

A rule is for one vessel: two bowls count twice. A weight the user measured always wins over a rule.

A rule fits when the dish name is the same and the vessel does not differ. If the original estimate was saved, the new estimate must also be within about 0.6 to 1.67 times of it. Saving 220 g for a bowl first read as 300 g therefore affects readings from 180 to 501 g, and never a small side bowl.

`RuleMode.SUGGEST` only reports the portion. `RuleMode.APPLY` uses it.

## Recipes

A recipe with the same name as a recognised dish is offered first in `alternatives`. It is used automatically only after the user links the name with `rememberName`.

Each save adds a version. Old diary entries keep their numbers and can still open the version they used.

## Functions

| Need | Call |
|---|---|
| Save as my usual meal | `saveUsualMeal`, then `logSavedMeal` |
| Log again | `logAgain` |
| Save recipe | `saveRecipe`, `duplicateRecipe` |
| Update personal portion | `portionRule` and `updatePersonalPortion` |
| My bowl, scoop or tumbler | `saveMeasure` |
| Save favorite | `setMealFavorite`, `setRecipeFavorite` |
| Similar previous meals | `recordMeal`, then `suggestSimilar` |
| Forget a preference | `forget` |
| Delete a recipe | `deleteRecipe` |
| Clear history | `clearPersonalizedHistory` |
| Home-server sync | `export`, `import` |

Sugar, milk, oil and ghee preferences are kept as recipe versions, not as separate settings.
