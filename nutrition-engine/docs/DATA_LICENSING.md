# Data licensing

Checked 31 December 2026. This is an engineering review, not legal advice.

## In the catalogue

| Source | Licence | What we do |
|---|---|---|
| USDA FoodData Central: Foundation Foods, SR Legacy, FNDDS 2021-2023 | Public domain, CC0 1.0. USDA asks to be named as the source. | Imported. Attribution is stored in each database and returned by `NutritionEngine.sources()`. |
| ADhils recipe templates | Written for this project | Nutrition is calculated from USDA ingredients and always labelled as an estimate. |

Show this text on an "About nutrition data" screen:

> U.S. Department of Agriculture, Agricultural Research Service. FoodData Central. fdc.nal.usda.gov.

Source: <https://fdc.nal.usda.gov/api-guide.html>

## Must not be imported

**ICMR-NIN Indian Food Composition Tables 2017.** Page 3 of the official PDF allows personal copies, but says that no part may be "stored or reproduced in any electronic format for creating a product" without written permission from the National Institute of Nutrition, Hyderabad. No IFCT value was used. To add it later, ask NIN for written permission and import it as its own pack.

Source: <https://www.nin.res.in/ebooks/IFCT2017_16122024.pdf>

## Supported in code, not bundled

**Open Food Facts.** The database is under the Open Database License (ODbL) 1.0, its contents under the Database Contents License, and product photos under CC BY-SA. Commercial use is allowed. The conditions are attribution and share-alike: a public database derived from it must also be offered under the ODbL.

- Keep results in their own database file. Never merge them into `nutrition-core.db`.
- Show "Contains information from Open Food Facts, made available under the Open Database License", with a link.
- Product photos are not used.
- Their API asks for an identifying User-Agent and limits request rates. Use an app name and a contact address the owner chooses. Do not put a user's details in it.

Sources: <https://world.openfoodfacts.org/terms-of-use>, <https://openfoodfacts.github.io/openfoodfacts-server/api/>

**USDA Branded Foods.** Public domain. It was not bundled because of its size. `FoodDataCentralProvider` reads API answers. A free USDA key belongs on the server, not in the app.

## Evaluated, not imported

| Source | Terms found | Before importing |
|---|---|---|
| CIQUAL (France, ANSES) | ANSES states reuse under the French Open Licence | Confirm the licence version on the download page |
| CoFID (United Kingdom) | Open Government Licence, source must be acknowledged. The separate CoFID API is non-commercial. | Confirm on the GOV.UK page. Do not use the API. |
| Canadian Nutrient File | Open Government Licence - Canada, per secondary sources | Confirm for the 2026 release |
| Australian Food Composition Database | Conflicting statements: CC BY and CC BY-SA | Ask FSANZ which one applies to the data files |

## Restaurants and brands

The restaurant pack holds USDA SR Legacy records from 2018 or older. Menus and recipes have changed since, and the records describe US products. Present them as approximate. No values were taken from restaurant websites. Brand names identify products only and do not imply endorsement.

## Keeping licences apart

Each pack is a separate SQLite file with its own `source` table. Packs are searched together in memory and never written into one file.
