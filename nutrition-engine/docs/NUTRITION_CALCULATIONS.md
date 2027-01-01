# Nutrition calculations

Same input, same output. Values keep full precision, and only `DisplayRounding` rounds (half up).

## Food

`amount = nutrient per 100 g x grams / 100`. Foods labelled per 100 ml use millilitres. Without a known density, weight and volume are never converted into each other.

## Unknown values

An unknown nutrient has no entry. Sums carry `missing` and `contributors`, so the screen can say "at least 42 g". A recipe's nutrient is unknown if any ingredient lacks it, because a partial sum would look complete.

A value can also be marked `lowerLimit`, when a small part of a dish had no record.

## Value kinds

`VERIFIED_DATABASE`, `MANUFACTURER_LABEL`, `RECIPE_CALCULATION`, `AI_ESTIMATE`, `USER_ENTERED`, `USER_CORRECTED`, `DERIVED`. The kind and source are stored per nutrient.

## Energy

The source's own kcal value is used. It is derived only when missing and protein, carbohydrate and fat are all known: protein x 4, digestible carbohydrate x 4, fibre x 2, sugar alcohol x 2.4, fat x 9, alcohol x 7. 1 kcal = 4.184 kJ.

## Carbohydrate

Stored carbohydrate includes fibre. US and Indian labels already do. EU, UK and Australian labels do not, so fibre is added on import. If the country is unknown, the importer reports its assumption.

## Portions

Order: weight, your own measure, the food's recorded portion, volume with density, typical household size. 26 units are supported. Exact units: gram, kilogram, milligram, ounce, pound, millilitre, centilitre, litre, US fluid ounce, US cup, metric cup, tablespoon, teaspoon.

Typical sizes are assumptions and are always marked estimated: katori 150 ml, tumbler 200 ml, glass 240 ml, ladle 60 ml, bowl 300 ml, spoon 5 ml. Piece, slice, plate, scoop, packet, serving and handful have no default. They need a food record or a personal measure.

## Recipes

Total = sum of ingredient weight x edible share x uptake x retention. Uptake is the share eaten of frying oil or marinade. Per 100 g uses the cooked weight. Without one, the ingredient weight is used and `yieldAssumed` is true, so a dish that loses water reads low per 100 g.

Retention factors are applied only when supplied. Templates do not use them, so vitamins in long-cooked dishes may read high.

## Days, weeks and months

Averages use days with entries. An empty day is unknown, not a fast. Exercise calories are never subtracted.
