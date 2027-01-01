# Data sources and coverage

Figures are for catalogue version 1.0.0. `tools/build-catalog.sh` prints them again on each build.

## Records

| Pack | Foods | Contents |
|---|---|---|
| `nutrition-core.db` | 9,566 | 5,280 FNDDS, 414 Foundation, 3,659 SR Legacy, 213 recipe templates |
| `nutrition-extended-1.0.0.db` | 3,873 | Branded, baby, baked and cereal products, extra meat cuts |
| `nutrition-restaurants-1.0.0.db` | 417 | US restaurant items, 2018 or older |

80 USDA records were skipped because they lacked energy or a macro.

The core pack has 12,168 names in 39 languages and up to 36 nutrients per food. Added sugar and sugar alcohol are supported, but these USDA releases do not report them.

## Recipe templates

213 templates: 56 South Indian, 35 North Indian, 2 pan-Indian and 120 from about 38 other cuisines. All dishes named in the project brief for India are covered, by a template or a USDA record.

Every ingredient weight, cooked yield and oil uptake is an authored assumption. None was measured in a kitchen. Where USDA has no record for an ingredient, a close substitute is used and written in the food's `notes`. Examples:

| Ingredient | Calculated as | Effect |
|---|---|---|
| Ragi | Millet flour | Calcium is understated |
| Paneer | Queso fresco | Small |
| Jaggery | Brown sugar | Small |
| Curry leaves | Coriander leaves | Small, used in tiny amounts |
| Garam masala, sambar powder | Curry powder | Small |
| Egusi | Watermelon seed kernels | Small |
| Ackee | Avocado | Rough |

Some dishes have both a USDA survey record and a template, for example idli and upma. The template is preferred where its names claim the dish.

USDA's record for paneer lists 22 g carbohydrate per 100 g, which looks high for plain paneer. It is imported unchanged.

## Coverage by cuisine

Strong: American food, and common international dishes that US households eat.

Good for well-known dishes only: Indian and South Indian. Every dish in the project brief is covered. A list of 50 other Indian names found no suitable record for 29 of them, including chicken korma, matar paneer, jeera rice and mor kuzhambu. See [MATCHING_EVALUATION.md](MATCHING_EVALUATION.md).

Partial, a few to a few dozen dishes each: Mexican, Italian, Chinese, Japanese, Korean, Thai, Vietnamese, Filipino, Malaysian, Indonesian, Sri Lankan, Bangladeshi, Greek, Lebanese, Turkish, Moroccan, Ethiopian, West and South African, Caribbean, British, French, Spanish, German, Brazilian, Peruvian, Argentinian, Hungarian.

Thin or absent: Central Asian, Caucasian, Nordic, Eastern European and most regional African and Pacific cooking.

**This is not worldwide coverage.** Any name is accepted. A dish without a record falls back to its weighed ingredients, then to the AI estimate with a label, then to manual entry.

Names in scripts other than Latin were written by an AI model and have not been checked by native speakers.

## Adding data

- Recipe or name: edit `datasets/recipes` or `datasets/aliases` (see `datasets/recipes/FORMAT.md`) and rebuild. The build stops if a name points at two foods, an id does not exist, or a yield exceeds its ingredients.
- New USDA release: change the URL, version and hash in `datasets/manifests/usda.json`, rebuild with a new version number, then run the tests.
