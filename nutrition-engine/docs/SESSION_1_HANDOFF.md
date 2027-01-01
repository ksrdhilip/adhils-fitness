# Handoff to Session 1 (Android and iOS app)

The module is finished and tested on its own. It is not connected to the app, and no file outside `nutrition-engine/` was changed.

**Check first:** the main checkout has an uncommitted `nutrition/` folder with recipes, aliases and sources. It was not opened. Decide whether it overlaps with this module before integrating.

## 1. Build setup

In the root `settings.gradle.kts`:

```kotlin
include(":app", ":core", ":shared", ":nutrition-engine")
```

In `shared/build.gradle.kts`:

```kotlin
commonMain.dependencies { implementation(project(":nutrition-engine")) }
androidMain.dependencies { implementation("app.cash.sqldelight:android-driver:2.1.0") }
```

Add `linkerOpts("-lsqlite3")` to the `shared` iOS framework. No SQLDelight Gradle plugin is needed. The module's own `settings.gradle.kts` is ignored inside the host build.

The host uses dependency verification. Add the new libraries with your normal process (`gradle --write-verification-metadata sha256 ...`) and review the added lines. On this Mac, verification already fails on the committed `main` for `kotlin-stdlib` and `kotlin-reflect` 2.0.21, with or without this module.

Tested in a scratch copy of the host build: the module compiles for JVM and iOS simulator, with verification turned off for that test only. Linking into the app was not tested.

## 2. Catalogue file

```bash
GRADLE=gradle nutrition-engine/tools/build-catalog.sh
```

Copy `datasets/dist/nutrition-core.db` into the Android assets and the iOS bundle. It is about 10.6 MiB, or 3.6 MiB compressed. On first start, and after each app update with a new catalogue version, copy it from the assets to private app storage under a versioned name, such as `nutrition-core-1.0.0.db`. Write to a temporary name and then rename.

## 3. Open it

Android:

```kotlin
val catalogDriver = AndroidSqliteDriver(HostSchema, context, "nutrition-core-1.0.0.db")
val personalDriver = AndroidSqliteDriver(HostSchema, context, "nutrition-personal.db")
```

iOS:

```kotlin
val catalogDriver = openNutritionDatabase("nutrition-core-1.0.0.db", directory)
val personalDriver = openNutritionDatabase("nutrition-personal.db", directory)
```

Shared:

```kotlin
val engine = NutritionEngine(SqlFoodCatalog(catalogDriver))
val store = PersonalStore(personalDriver, clock = ::nowMillis)
val me = store.forProfile(activeProfileId)   // get a new one after every profile switch
```

An analysis can be edited only with its own profile. Another profile causes an exception.

Use one background thread for the engine and the store. Exclude `nutrition-personal.db` from cloud backup if the app's privacy rules require it.

## 4. Photo result to diary

```kotlin
when (val parsed = RecognitionAdapter.parse(body, requestId, entryId, sequence)) {
    is ParseOutcome.Invalid -> showManualEntry(parsed.reason)
    is ParseOutcome.Ok -> {
        val result = engine.analyze(parsed.request, store.forProfile(entry.profileId))
        // Read the entry again now, in the same transaction that writes it.
        when (val d = LogPolicy.decide(result, currentEntrySnapshot())) {
            is LogDecision.Apply -> replaceItems(d.entryId, d.date, d.items, result)
            is LogDecision.Skip -> Unit // deleted, edited, duplicate, outdated or another profile
        }
    }
}
```

Create the entry when the photo is taken, so its day does not change when analysis ends after midnight. Save the `requestId` you started last and pass it as `latestRequestId`. Also save the applied `requestId` and `sequence`. After any manual edit, set `editedByUser`. Save `MealAnalysis` as JSON (it is `@Serializable`), so the user can edit it later.

## 5. Everyday calls

| Need | Call |
|---|---|
| Search box | `engine.search(text)` |
| Barcode | `engine.foodByBarcode(code)`. Expand UPC-E with `Gtin.expandUpcE` first. |
| Label scan | `LabelNormalizer.normalize(label, uid)`. If `consistent` is false, ask the user to check. |
| Typed portion | `QuantityParser.parse("1 1/2 cups")`, then `PortionResolver.resolve(quantity, food, me.measures())` |
| Change portion, food or numbers | `engine.changePortion`, `changeFood`, `correctNutrition`, `removeItem` |
| Recipe editor | Edit a `Recipe`, preview with `RecipeCalculator.calculate`, then `me.saveRecipe(recipe, approvedByUser = true)` |
| Calories only | `LoggedMeal.manualCalories(...)` |
| Day, week, month | `DiaryAggregator.day`, `week`, `month` |
| Credits screen | `engine.sources()` |

Saved meals, rules and history are listed in [PERSONALIZATION.md](PERSONALIZATION.md).

## 6. Dashboard

`DaySummary.progress` has consumed, target, percent, remaining and over for each enabled target. Format with `DisplayRounding.format`. Please show these states:

- `consumed == null`: "Unknown", never 0.
- `complete == false`: "at least 102 g".
- `estimated == true`: mark as an estimate.

Targets come from the user. The module suggests none. Log water separately. A drink's volume is in `AnalyzedItem.milliliters` if you want to offer it, but it is never added for you. Do not subtract exercise calories.

When `AnalyzedItem.warnings` contains `EXTRA_DESCRIPTION`, `SPELLING_CORRECTED` or `AMBIGUOUS`, log the meal as usual and show a small "Check this match" hint with `alternatives`. In the second blind test, all three wrong matches carried a warning.

## 7. Diary storage and migration

Your diary table must store `LoggedMeal` or the same fields. `items` must hold the finished numbers, not food ids. Existing app data needs no change. `PersonalStore` creates its own tables.

If the app already has nutrition entries, convert each to `LoggedMeal` once. Leave unknown nutrients out, and use the old row id as `entryId` so a repeat run does not duplicate it.

## 8. Home server

`me.export(includeHistory)` returns one profile's recipes, rules, measures and deletions. `me.import(data)` merges it: the newest change wins, and another profile's file is refused. Sending it is up to your sync code. Ask the user before including history.

## 9. Errors

| Case | What happens |
|---|---|
| Wrong or damaged catalogue | `CatalogException` or an SQLite error when opening. Copy the bundled file again. |
| Failed pack or update | Exception, and the previous version stays active |
| Learning without approval | `ApprovalRequiredException` |
| Impossible amount | `NutritionInputException`, or `PortionResult.Unresolved` with a message |
| Bad AI response | `ParseOutcome.Invalid`, no exception |

Messages contain food names but no profile ids. Do not log `MealAnalysis`, `LoggedMeal` or exports.
