# Offline nutrition data

The app has two sets of food data. Both work offline.

1. **The food database**, `nutrition-engine/datasets/bundled/nutrition-core.db`: 9,353 USDA foods and 213 recipes. It is used first.
2. **The compiled-in data**, `NutritionData.kt`: 1,654 USDA foods and 95 recipes. It is used when the database can't be opened or has no match,
   for restaurant versions of recipes, and for diary entries saved before the database was added.

## The food database

- `nutrition-engine/tools/build-catalog.sh` builds it and copies it to `datasets/bundled`. Android and iOS package that one file (10.6 MB).
- Then set `FOOD_DATABASE_ID` in `shared/.../FoodDatabase.kt` to the start of the file's new SHA-256. A test fails if they differ. Without this, phones keep the old file.
- On first use the app copies it to private storage that isn't backed up. An app update with a new ID replaces the copy. It holds no personal data.
- `FoodIndex` in `core` is the only place the app looks up food. `SqlFoodData` in `shared` connects it to the database.
- A rough match, for example after correcting a spelling, is used only if it agrees with the AI's calories to within about 0.6 to 1.7 times. The entry then asks the user to check it.
- Raw or dry staples are matched only when the name or preparation says so.
- Sources and licences: [nutrition-engine/docs/DATA_LICENSING.md](../nutrition-engine/docs/DATA_LICENSING.md).

## The compiled-in data

The rest of this page is about `core/src/main/kotlin/com/adhils/fitness/core/NutritionData.kt`. That file is generated.
Do not edit it by hand. The line format is in section 2 of `docs/ai-and-nutrition-contracts.md`.

## Sources and licence

| Source | Release | File |
|---|---|---|
| USDA FoodData Central, SR Legacy | April 2018 | `FoodData_Central_sr_legacy_food_json_2018-04.zip` |
| USDA FoodData Central, FNDDS 2021-2023 | 31 October 2024 | `FoodData_Central_survey_food_json_2024-10-31.zip` |

The [FoodData Central API guide](https://fdc.nal.usda.gov/api-guide/) says the data are in the public domain, not copyrighted, and
published under CC0 1.0 Universal. No permission is needed. USDA asks to be named as the source.

Suggested citation: U.S. Department of Agriculture, Agricultural Research Service. FoodData Central, 2019. fdc.nal.usda.gov.

`nutrition/sources.json` holds the download addresses, sizes and SHA-256 sums. The downloads are not kept in the project.

Every nutrient number in the compiled-in data comes from these two files.

## Files

- `nutrition/selection.json`: which USDA records are used, readable names, and categories.
- `nutrition/aliases.json`: other names for foods, in English, Indian English, transliteration and Tamil.
- `nutrition/recipes.json`: our own recipe templates, with a note on the assumptions of each one.
- `nutrition/recipe-check.tsv`: the calculated result of each recipe and the comparison with USDA.
- `nutrition/test_nutrition_data.py`: tests that read the generated file back.

## How to rebuild

1. Download the two zip files from the addresses in `nutrition/sources.json`. Put each in its own empty folder outside the project and unzip it there.
2. Run:

```
python3 -I scripts/build_nutrition_db.py --sr <folder>/FoodData_Central_sr_legacy_food_json_2018-04.json \
    --survey <folder>/surveyDownload.json --set-version 2027.01-1
.venv_faceswap/bin/python3 -m unittest nutrition/test_nutrition_data.py
```

The script looks for each zip next to its JSON file; `--sr-zip` and `--survey-zip` set another place. It stops if a file is not the recorded one.
The same input always gives the same output. If anything in the content changed, the script asks for a new version. Leave
`--set-version` out to check that nothing changed. `--list` prints the selected foods.

## What is included

- Common ingredients, raw and cooked, mostly from SR Legacy.
- Prepared dishes, drinks, breads, snacks and fast food, mostly from FNDDS.
- FNDDS records of Indian dishes. Their names end in "USDA survey version", so the plain dish name leads to our recipe, which has household portions.
- Left out: baby food, most alcohol, most brands, near-duplicates and rare foods.

`state` is set only when the USDA description makes it clear. Portions of USDA foods use only gram weights that USDA states. "1 piece" repeats the
stated weight of one egg, fruit or item.

One name may lead to several records only when they are forms of the same food. The build fails otherwise. An everyday word such as "potato" leads to the
form that is usually eaten.

## Missing values

An empty value means USDA gives no number. It is never turned into zero. A real zero stays 0. Sugar is missing most often, mainly in SR Legacy.
A food without energy, protein, carbohydrate or fat is not included. Values are rounded to one decimal, sodium to whole milligrams.

## Recipes are estimates

The recipes are typical home proportions written for this app. They were not copied from a book or website. They were not measured in a laboratory,
and no dietitian has checked them. The app must show them as estimated recipes. Users can change the ingredients and portion weights.

Assumptions:

- Raw ingredient weights go in. `yield_g` is the weight of the finished dish, so it accounts for water gained or lost.
- For deep-fried food only the oil that stays in the food is counted. The assumed amount is in each note.
- Restaurant versions use more fat, and often larger portions. They are guesses about a typical restaurant.
- Meat and fish weights are without bones.
- Vitamin and mineral losses in cooking are not modelled.
- Curry leaves, asafoetida and similar small amounts are left out.
- Household portions such as a ladle, katori or plate are typical weights, not standards.

Substitutions, because USDA has no close record:

| Wanted | Used |
|---|---|
| Paneer | Fresh white cheese (queso blanco). It is salted, so sodium is too high |
| Jaggery | Brown sugar |
| Tamarind extract | Raw tamarind pulp |
| Split moong dal | Whole mung beans |
| Roasted gram | Raw chickpeas |
| Garam masala | Curry powder |
| Seer fish | Spanish mackerel |
| Khoa | Whole milk powder |
| Vermicelli | Dry pasta |
| Filter coffee decoction | Black brewed coffee |

FNDDS has a record named paneer, but it states 22.5 g of carbohydrate per 100 g. Fresh pressed cheese has very little, so that record is left out.

There is no honest USDA record for poha, ragi, bajra, curry leaves, amla or soya chunks. They are not in the data.

## Comparison with USDA dishes

`nutrition/recipe-check.tsv` compares each recipe with the USDA record of the same dish. The large differences have known causes:

- Pakora: ours has 321 kcal per 100 g, FNDDS 125. The FNDDS recipe keeps all the batter water (72% water) and has little oil. Fried pakora is much drier.
- Chicken biryani: ours has 156 kcal, FNDDS 104. The FNDDS recipe has more potato than rice.
- Papad: ours is fried, the FNDDS record is grilled.
- Restaurant versions of chicken curry, fish curry, vegetable kurma, palak paneer and the biryanis have more fat than the USDA recipes.

## Why IFCT 2017 is not used

The Indian Food Composition Tables 2017 from ICMR-NIN would suit Indian ingredients better, but they are not published under an open licence that we
could confirm. Nothing here was taken from them. Using them would need written permission from the ICMR-National Institute of Nutrition, Hyderabad, that covers
storing the values in an app and distributing them.
