# Recipe template and alias file formats

`datasets/recipes/*.json`: an array of templates. Every template is an original
recipe written for this project. Nutrition is never stored here: the database
builder calculates it from the listed USDA records, and the result is always
labelled as an estimate.

```json
{
  "id": "idli",
  "name": "Idli",
  "cuisine": "south-indian",
  "category": "breakfast",
  "state": "cooked",
  "preparation": "steamed",
  "aliases": [{"text": "இட்லி", "lang": "ta"}, {"text": "idly", "lang": "en"}],
  "ingredients": [
    {"name": "Parboiled rice, dry", "fdc": 169758, "grams": 300},
    {"name": "Urad dal, dry", "fdc": 0, "grams": 100},
    {"name": "Frying oil", "fdc": 0, "grams": 500, "uptake": 0.08},
    {"name": "Jaggery", "fdc": 0, "grams": 50, "proxy": "brown sugar"}
  ],
  "cookedYieldGrams": 900,
  "servings": 6,
  "portions": [{"unit": "piece", "label": "1 idli", "grams": 40}],
  "notes": "optional"
}
```

- `grams` is the weight as purchased in the state the FDC record describes
  (dry dal must use a dry record). `edible` (0-1) and `uptake` (0-1, share of
  frying oil or marinade that is eaten) are optional multipliers.
- `water` is listed as an ingredient with `"fdc": 0, "water": true`.
- `proxy` names the substitute when USDA has no record for the real ingredient.
- `cookedYieldGrams` is the finished weight, an authored assumption.
- `unit` is one of piece, slice, cup, bowl, katori, tumbler, ladle, plate,
  tablespoon, serving.

`datasets/aliases/*.json`: an array of
`{"fdc": 2708346, "names": [{"text": "...", "lang": "xx"}]}` that attach common,
regional and native-script names to a specific USDA record. A name may point at
one record only. Use `"recipe": "id"` in place of `fdc` to target a template.
