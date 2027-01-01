# Architecture

One Kotlin Multiplatform module. All logic is in `commonMain`. The only platform code opens a database file on iOS.

```
recognition JSON -> RecognitionAdapter -> NutritionEngine -> MealAnalysis -> LogPolicy -> host diary
                                            |        |
                                      FoodCatalog   ProfileNutrition
                                      (read-only)   (one profile)
```

| Package | Job |
|---|---|
| `models` | Nutrients, foods, units. Shared by everything else. |
| `database` | Catalogue schema, reading, writing, updates and packs |
| `providers` | Nutrition labels, Open Food Facts and USDA answers, menu add-ons |
| `matching` | Name rules, food traits, scoring, barcodes |
| `nutrition`, `portions`, `recipes` | Calculations |
| `personalization` | The personal store |
| `aggregation` | Days, weeks, months and targets |
| `integration` | Recognition contract, engine and diary decision |

## Decisions

- **SQLDelight runtime without its Gradle plugin.** We need its tested Android, iOS and JVM drivers, not generated code. The host build gains a library, not a plugin. The cost is hand-written SQL, kept to three files and covered by tests. SQLDelight 2.1.0 was tested with Kotlin 2.1.21 here on the JVM and iOS simulator.
- **The database is built by the same Kotlin code the app runs.** Name keys and recipe results cannot drift apart.
- **No network code.** The host owns connections, keys and consent.
- **Unknown is the absence of a value.** It cannot be confused with zero.
- **Results are snapshots.** A diary entry never depends on a catalogue row or a recipe version.

The host owns the diary, screens, camera, scanning, threads and sync transport.
