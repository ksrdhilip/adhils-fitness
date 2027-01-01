# Database schema

The schema is defined once, in `CatalogSchema.kt` and `PersonalStore.kt`.

## Catalogue (read-only, no personal data)

| Table | Purpose |
|---|---|
| `meta` | Schema, name-rule and catalogue versions, and record counts for integrity checks |
| `source` | Name, version, licence and attribution of each source |
| `food` | One row per food. `uid` is stable, such as `usda-sr:168878` |
| `nutrient` | `(food_id, code, amount, kind)`. `code` is the USDA nutrient number. **No row means unknown.** |
| `portion` | Gram weight of a cup, piece, katori and so on |
| `component` | What a recipe template contains, per 100 g |
| `alias` | Regional names, native scripts and a sound-alike key for South Asian spellings |
| `term`, `vocab` | Search index and word weights |

Search uses its own index because FTS5 is not in the system SQLite of every supported Android version.

## Personal store (a separate file)

| Table | Purpose |
|---|---|
| `personal_doc` | Saved meals, portion rules, name rules, measures and recipe pointers, as JSON. A null `json` marks a deletion for sync. |
| `recipe_version` | Every version of every recipe. Rows are only added, until the user clears everything. |
| `meal_history` | Copies of logged meals, used for suggestions only |

Every primary key starts with `profile_id`.

## Versions

- `CatalogSchema.VERSION`: table layout. An app refuses a catalogue with another version.
- `TextNormalizer.VERSION`: name rules. Raise it when a rule changes, because stored keys depend on it.
- Catalogue version: the data, for example `1.0.0`.
