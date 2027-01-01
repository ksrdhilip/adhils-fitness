# Nutrition engine

Offline nutrition for ADhils Fitness: food matching, portions, calories and macros, recipes, personal meals and diary totals. Kotlin Multiplatform for Android (as a JVM library) and iOS.

**Status:** complete and tested as a module. The app uses its food database and name matching through `shared/.../FoodDatabase.kt`. The app keeps its own diary, saved meals, portions and AI reply reading, so those parts of this module are not used. Accuracy on real photos and measured meals has not been tested.

## Use

```kotlin
val engine = NutritionEngine(SqlFoodCatalog(catalogDriver))
val me = PersonalStore(personalDriver, clock).forProfile(profileId)
val parsed = RecognitionAdapter.parse(json) as ParseOutcome.Ok
val meal = engine.analyze(parsed.request, me)
println(DisplayRounding.format(Nutrient.PROTEIN, meal.totals[Nutrient.PROTEIN]))
```

## Build and test

Needs JDK 17 or newer, Gradle 8.13, Python 3, and Xcode for iOS tests.

```bash
GRADLE=gradle tools/build-catalog.sh
```

```bash
gradle jvmTest
```

```bash
gradle iosSimulatorArm64Test
```

Tests that need the real catalogue are skipped if the first command has not been run.

To see what the matcher does with your own list of names:

```bash
gradle -q :database-builder:matchNames -Pnames=/path/to/names.tsv
```

## Documents

- [Architecture](docs/ARCHITECTURE.md)
- [Integrate with the app](docs/SESSION_1_HANDOFF.md) and [with the AI service](docs/SESSION_2_HANDOFF.md)
- [Recognition contract](docs/GEMINI_CONTRACT.md)
- [Data sources and coverage](docs/DATA_SOURCES.md) and [licensing](docs/DATA_LICENSING.md)
- [Calculations](docs/NUTRITION_CALCULATIONS.md), [personalization](docs/PERSONALIZATION.md)
- [Offline database](docs/OFFLINE_DATABASE.md), [schema](docs/DATABASE_SCHEMA.md), [performance](docs/PERFORMANCE.md)
- [Name-matching evaluation](docs/MATCHING_EVALUATION.md)
