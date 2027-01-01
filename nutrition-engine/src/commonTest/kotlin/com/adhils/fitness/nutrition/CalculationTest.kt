package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.*
import com.adhils.fitness.nutrition.portions.*
import com.adhils.fitness.nutrition.recipes.*
import kotlin.test.*

class CalculationTest {
    private fun grams(q: Quantity, f: Food, m: List<UserMeasure> = emptyList()) = (PortionResolver.resolve(q, f, m) as PortionResult.Resolved).portion

    @Test fun per100GramFormula() {
        val n = NutritionCalculator.forGrams(TestData.chickenGrilled, 150.0)
        near(240.0, n[Nutrient.ENERGY]); near(45.0, n[Nutrient.PROTEIN]); near(6.0, n[Nutrient.FAT])
    }

    @Test fun fractionalAndMultipleServings() {
        near(80.0, grams(QuantityParser.parse("half cup")!!, TestData.riceCooked).grams)
        near(240.0, grams(QuantityParser.parse("1.5 cups")!!, TestData.riceCooked).grams)
        near(120.0, grams(QuantityParser.parse("3 idlis")!!, TestData.idli).grams)
        near(0.5, QuantityParser.parse("0.5 serving")!!.amount)
    }

    @Test fun quantityPhrases() {
        fun check(text: String, amount: Double, unit: MeasureUnit, label: String? = null) {
            val q = assertNotNull(QuantityParser.parse(text), text)
            near(amount, q.amount); assertEquals(unit, q.unit, text); assertEquals(label, q.label, text)
        }
        check("three-quarters cup", 0.75, MeasureUnit.CUP); check("quarter plate", 0.25, MeasureUnit.PLATE); check("half a bowl", 0.5, MeasureUnit.BOWL)
        check("1 1/2 cups", 1.5, MeasureUnit.CUP); check("1½ cups", 1.5, MeasureUnit.CUP); check("½ katori", 0.5, MeasureUnit.KATORI); check("2/3 tumbler", 2.0 / 3, MeasureUnit.TUMBLER)
        check("8 fl oz", 8.0, MeasureUnit.FLUID_OUNCE); check("one spoon of ghee", 1.0, MeasureUnit.SPOON, "ghee"); check("1 idli", 1.0, MeasureUnit.PIECE, "idli"); check("250 ml", 250.0, MeasureUnit.MILLILITER)
        check("2,5 kg", 2.5, MeasureUnit.KILOGRAM)
        for (bad in listOf("", "0 cups", "-2 cups", "1/0 cup", "some rice")) assertNull(QuantityParser.parse(bad), bad)
    }

    @Test fun volumeUsesDensity() {
        // 15 ml of oil is 13.8 g, not 15 g.
        near(13.8, grams(Quantity(15.0, MeasureUnit.MILLILITER), TestData.oil).grams)
        near(14.78676478125 * 0.92, grams(Quantity(1.0, MeasureUnit.TABLESPOON), TestData.oil).grams)
        // A cup weight implies the density of the same food.
        near(160.0 / 236.5882365 * 100, grams(Quantity(100.0, MeasureUnit.MILLILITER), TestData.riceCooked).grams)
    }

    @Test fun unknownDensityIsNotOneGramPerMilliliter() {
        val r = PortionResolver.resolve(Quantity(100.0, MeasureUnit.MILLILITER), TestData.vegetables)
        assertEquals(PortionResult.Reason.NO_DENSITY, assertIs<PortionResult.Unresolved>(r).reason)
        val plate = PortionResolver.resolve(Quantity(1.0, MeasureUnit.PLATE), TestData.vegetables)
        assertEquals(PortionResult.Reason.NO_PORTION_WEIGHT, assertIs<PortionResult.Unresolved>(plate).reason)
    }

    @Test fun personalMeasuresWinAndStayMeasured() {
        val mine = listOf(UserMeasure("m", MeasureUnit.KATORI, milliliters = 120.0), UserMeasure("s", MeasureUnit.BOWL, foodKey = "rice white cooked", grams = 220.0))
        val katori = grams(Quantity(1.0, MeasureUnit.KATORI, estimated = false), TestData.milk, mine)
        near(123.6, katori.grams); assertEquals(PortionSource.USER_MEASURE, katori.source); assertFalse(katori.estimated)
        near(220.0, grams(Quantity(1.0, MeasureUnit.BOWL), TestData.riceCooked, mine).grams)
        val typical = grams(Quantity(1.0, MeasureUnit.BOWL), TestData.milk, mine)
        assertEquals(PortionSource.HOUSEHOLD_DEFAULT, typical.source); assertTrue(typical.estimated)
        assertFailsWith<IllegalArgumentException> { UserMeasure("x", MeasureUnit.OUNCE, grams = 30.0) }
    }

    @Test fun massUnits() {
        near(453.59237, grams(Quantity(1.0, MeasureUnit.POUND), TestData.riceCooked).grams)
        near(56.69904625, grams(Quantity(2.0, MeasureUnit.OUNCE), TestData.riceCooked).grams)
    }

    @Test fun kilojoules() { near(100.0, NutritionCalculator.kjToKcal(418.4)); near(418.4, NutritionCalculator.kcalToKj(100.0)) }

    @Test fun derivedEnergyAccountsForFiberAlcoholAndPolyols() {
        val n = NutrientProfile.of(ValueKind.USER_ENTERED, null, Nutrient.PROTEIN to 10.0, Nutrient.CARBOHYDRATE to 30.0, Nutrient.FAT to 5.0, Nutrient.FIBER to 10.0, Nutrient.SUGAR_ALCOHOL to 5.0, Nutrient.ALCOHOL to 2.0)
        // 40 + 15x4 + 10x2 + 5x2.4 + 45 + 14
        near(191.0, NutritionCalculator.deriveEnergyKcal(n))
        assertNull(NutritionCalculator.deriveEnergyKcal(NutrientProfile.of(ValueKind.USER_ENTERED, null, Nutrient.PROTEIN to 10.0)))
        // A stated value is never replaced.
        near(130.0, NutritionCalculator.withDerivedEnergy(TestData.riceCooked.nutrition)[Nutrient.ENERGY])
    }

    @Test fun missingIsNeverZero() {
        val sum = NutritionCalculator.sum(listOf(TestData.shake.nutrition, TestData.riceCooked.nutrition))
        assertNull(TestData.shake.nutrition[Nutrient.FIBER])
        near(0.4, sum[Nutrient.FIBER]); assertEquals(1, sum.values.getValue(Nutrient.FIBER).missing); near(0.5, sum.completeness(Nutrient.FIBER))
        assertNull(sum[Nutrient.VITAMIN_C])
        assertEquals("unknown", DisplayRounding.format(Nutrient.VITAMIN_C, sum[Nutrient.VITAMIN_C]))
    }

    @Test fun invalidAmountsAreRejected() {
        for (bad in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, 1e9, Double.MAX_VALUE)) {
            assertFailsWith<NutritionInputException> { NutritionCalculator.forGrams(TestData.riceCooked, bad) }
            assertIs<PortionResult.Unresolved>(PortionResolver.resolve(Quantity(bad, MeasureUnit.KILOGRAM), TestData.riceCooked))
        }
        assertFailsWith<IllegalArgumentException> { NutrientAmount(-0.1, ValueKind.USER_ENTERED) }
    }

    @Test fun roundingIsHalfUpAndDisplayOnly() {
        near(1.01, DisplayRounding.round(1.005, 2)); near(2.5, DisplayRounding.round(2.45, 1)); near(3.0, DisplayRounding.round(2.5, 0))
        assertEquals("130 kcal", DisplayRounding.format(Nutrient.ENERGY, 129.5)); assertEquals("2.5 g", DisplayRounding.format(Nutrient.PROTEIN, 2.46))
        assertEquals("3 g", DisplayRounding.format(Nutrient.PROTEIN, 2.96))
        // Ten tenths equal one whole because nothing was rounded on the way.
        val tenth = NutritionCalculator.forGrams(TestData.riceCooked, 3.3)
        near(NutritionCalculator.forGrams(TestData.riceCooked, 33.0)[Nutrient.ENERGY]!!, NutritionCalculator.sum(List(10) { tenth })[Nutrient.ENERGY], 1e-9)
    }

    private val curry = Recipe("r", "Home curry", listOf(
        RecipeIngredient.from(TestData.chickenRaw, 500.0), RecipeIngredient.from(TestData.oil, 30.0), RecipeIngredient.water(300.0),
    ), servings = 4.0, cookedWeightGrams = 700.0)

    @Test fun recipeTotalsServingsAndYield() {
        val n = RecipeCalculator.calculate(curry)
        // 500 g x 120/100 + 30 g x 900/100
        near(870.0, n.total[Nutrient.ENERGY]); near(110.0, n.total[Nutrient.PROTEIN]); near(43.0, n.total[Nutrient.FAT])
        near(217.5, n.perServing!![Nutrient.ENERGY]); near(870.0 / 7, n.per100g[Nutrient.ENERGY]); near(175.0, n.gramsPerServing)
        near(870.0 / 2, NutritionCalculator.forGrams(RecipeCalculator.toFood(curry), 350.0)[Nutrient.ENERGY])
        assertTrue(RecipeCalculator.calculate(curry.copy(cookedWeightGrams = null)).yieldAssumed)
    }

    @Test fun recipeEdits() {
        val lessOil = curry.adjustGrams(1, 10.0)
        near(690.0, RecipeCalculator.calculate(lessOil).total[Nutrient.ENERGY]); near(680.0, lessOil.cookedWeightGrams); assertEquals(2, lessOil.version); assertEquals(1, curry.version)
        near(600.0, RecipeCalculator.calculate(curry.exclude(1)).total[Nutrient.ENERGY])
        near(1740.0, RecipeCalculator.calculate(curry.scaled(2.0)).total[Nutrient.ENERGY])
        near(870.0 / 7, RecipeCalculator.calculate(curry.scaled(2.0)).per100g[Nutrient.ENERGY])
        val grilled = curry.substitute(0, RecipeIngredient.from(TestData.chickenGrilled, 400.0), 650.0)
        near(910.0, RecipeCalculator.calculate(grilled).total[Nutrient.ENERGY])
    }

    @Test fun edibleShareFryingOilAndRetention() {
        val r = Recipe("f", "Fried", listOf(
            RecipeIngredient.from(TestData.chickenRaw, 1000.0).copy(edible = 0.7),
            RecipeIngredient.from(TestData.oil, 500.0).copy(uptake = 0.08),
        ))
        near(840.0 + 360.0, RecipeCalculator.calculate(r).total[Nutrient.ENERGY])
        val kept = NutritionCalculator.withRetention(NutrientProfile.of(ValueKind.VERIFIED_DATABASE, null, Nutrient.VITAMIN_C to 50.0, Nutrient.IRON to 2.0), mapOf(Nutrient.VITAMIN_C to 0.6))
        near(30.0, kept[Nutrient.VITAMIN_C]); near(2.0, kept[Nutrient.IRON])
        near(100.0, RecipeCalculator.rawFromCooked(280.0, 2.8))
    }

    @Test fun recipeWithAnUnknownNutrientLeavesItUnknown() {
        val r = Recipe("u", "Shake bowl", listOf(RecipeIngredient.from(TestData.shake, 200.0), RecipeIngredient.from(TestData.riceCooked, 100.0)))
        val n = RecipeCalculator.calculate(r)
        assertNull(n.total[Nutrient.FIBER]); near(0.4, n.totals[Nutrient.FIBER]); near(250.0, n.total[Nutrient.ENERGY])
        assertFailsWith<NutritionInputException> { RecipeCalculator.calculate(r.exclude(0).exclude(1)) }
    }
}
