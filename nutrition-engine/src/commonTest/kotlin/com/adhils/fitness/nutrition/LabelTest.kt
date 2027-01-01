package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import com.adhils.fitness.nutrition.portions.*
import com.adhils.fitness.nutrition.providers.*
import kotlin.test.*

class LabelTest {
    private fun codes(r: LabelResult) = r.issues.map { it.code }.toSet()

    @Test fun usPerServingProteinShake() {
        val r = LabelNormalizer.normalize(NutritionLabel("Example shake", LabelBasis.PER_SERVING, listOf(
            LabelLine("Calories", 160.0, "kcal"), LabelLine("Total Fat", 3.0, "g"), LabelLine("Total Carbohydrate", 5.0, "g"), LabelLine("Dietary Fiber", 1.0, "g"),
            LabelLine("Protein", 30.0, "g"), LabelLine("Sodium", 250.0, "mg")), servingGrams = 341.0, servingMilliliters = 325.0, servingsPerPackage = 4.0, country = "US", barcode = "012345678905"), "user:1")
        val f = assertNotNull(r.food); assertTrue(r.consistent)
        near(160.0, NutritionCalculator.forGrams(f, 341.0)[Nutrient.ENERGY], 1e-9); near(5.0, NutritionCalculator.forGrams(f, 341.0)[Nutrient.CARBOHYDRATE], 1e-9)
        val half = (PortionResolver.resolve(Quantity(0.5, MeasureUnit.SERVING), f) as PortionResult.Resolved).portion
        near(15.0, NutritionCalculator.forGrams(f, half.grams!!)[Nutrient.PROTEIN], 1e-9); near(341.0 / 325, f.densityGramsPerMl)
        assertEquals("00012345678905", f.barcode); assertEquals(ValueKind.MANUFACTURER_LABEL, f.nutrition.values.getValue(Nutrient.PROTEIN).kind)
    }

    @Test fun euLabelConvertsKilojoulesSaltAndNetCarbs() {
        val r = LabelNormalizer.normalize(NutritionLabel("Example muesli", LabelBasis.PER_100_G, listOf(
            LabelLine("Energy", 1569.0, "kJ"), LabelLine("Fat", 7.0, "g"), LabelLine("of which saturates", 1.0, "g"), LabelLine("Carbohydrate", 60.0, "g"), LabelLine("Fibre", 9.0, "g"),
            LabelLine("Protein", 11.0, "g"), LabelLine("Salt", 0.5, "g")), country = "DE"), "user:2")
        val n = r.food!!.nutrition
        near(375.0, n[Nutrient.ENERGY]); near(69.0, n[Nutrient.CARBOHYDRATE]); near(200.0, n[Nutrient.SODIUM]); near(1.0, n[Nutrient.SATURATED_FAT]); assertTrue(r.consistent, r.issues.toString())
    }

    @Test fun indianPer100MlLabel() {
        val r = LabelNormalizer.normalize(NutritionLabel("Example buttermilk", LabelBasis.PER_100_ML, listOf(
            LabelLine("Energy", 30.0, "kcal"), LabelLine("Protein", 1.5, "g"), LabelLine("Carbohydrate", 3.0, "g"), LabelLine("Total Fat", 1.3, "g")), country = "IN"), "user:3")
        val f = r.food!!
        near(60.0, NutritionCalculator.forMilliliters(f, 200.0)[Nutrient.ENERGY]); assertNull(f.nutrition[Nutrient.FIBER]); assertTrue(LabelIssueCode.MISSING_PRIMARY in codes(r))
        // Weight alone is not enough without a density.
        assertFails { NutritionCalculator.forGrams(f, 200.0) }
    }

    @Test fun contradictionsAndGapsAreReported() {
        val base = NutritionLabel("X", LabelBasis.PER_100_G, listOf(LabelLine("Energy", 100.0, "kcal"), LabelLine("Fat", 30.0, "g"), LabelLine("Carbohydrate", 40.0, "g"), LabelLine("Protein", 10.0, "g")))
        assertFalse(LabelNormalizer.normalize(base, "u").consistent)
        assertNull(LabelNormalizer.normalize(base.copy(basis = LabelBasis.PER_SERVING), "u").food)
        assertNull(LabelNormalizer.normalize(base.copy(basis = LabelBasis.PER_SERVING, servingGrams = 10.0), "u").food)
        val odd = LabelNormalizer.normalize(base.copy(lines = listOf(LabelLine("Vitamin A", 500.0, "IU"), LabelLine("Mystery", 1.0, "g"), LabelLine("Protein", -4.0, "g"), LabelLine("Fiber", 1.0, "g", lessThan = true)), barcode = "111"), "u")
        assertTrue(codes(odd).containsAll(listOf(LabelIssueCode.UNSUPPORTED_UNIT, LabelIssueCode.UNKNOWN_LINE, LabelIssueCode.INVALID_VALUE, LabelIssueCode.UPPER_BOUND_ONLY, LabelIssueCode.INVALID_BARCODE)))
        assertEquals(setOf(Nutrient.FIBER), odd.food!!.nutrition.values.keys)
        assertTrue(LabelIssueCode.CONFLICTING_VALUES in codes(LabelNormalizer.normalize(base.copy(lines = base.lines + LabelLine("Energy", 900.0, "kJ")), "u")))
    }

    @Test fun openFoodFactsAndUsdaResponses() {
        val off = """{"code":"012345678905","product":{"product_name":"Example bar","brands":"ExampleCo, Other","serving_quantity":"50","serving_size":"1 bar (50 g)","nutrition_data_per":"100g",
            "nutriments":{"energy-kcal_100g":400,"proteins_100g":40,"carbohydrates_100g":30,"fat_100g":13,"sodium_100g":0.5}}}"""
        val f = assertNotNull(OpenFoodFactsProvider.parse(off)).food
        near(500.0, f.nutrition[Nutrient.SODIUM]); near(50.0, f.portions.first().grams); assertNull(f.nutrition[Nutrient.FIBER]); assertEquals(DataQuality.CROWD_SOURCED, f.quality); assertEquals("ExampleCo", f.brand)
        assertNull(OpenFoodFactsProvider.parse(off.replace("400", "40"))); assertNull(OpenFoodFactsProvider.parse("nope")); assertNull(OpenFoodFactsProvider.parse("{}"))
        assertTrue("0012345678905" in OpenFoodFactsProvider.request("012345678905")!!); assertNull(OpenFoodFactsProvider.request("123"))
        val fdc = """{"foods":[{"fdcId":1,"description":"EXAMPLE OATS","gtinUpc":"012345678905","brandName":"EXAMPLE","servingSize":40.0,"servingSizeUnit":"g",
            "foodNutrients":[{"nutrientNumber":"208","unitName":"KCAL","value":375},{"nutrientNumber":"203","unitName":"G","value":12.5},{"nutrientNumber":"318","unitName":"IU","value":0}]}]}"""
        near(375.0, FoodDataCentralProvider.parse(fdc)!!.food.nutrition[Nutrient.ENERGY])
    }

    @Test fun restaurantAddOnsAndRemovals() {
        val base = NutritionCalculator.forGrams(TestData.burger, 200.0)
        val out = MenuComposer.compose(base, listOf(MenuComposer.Change(TestData.oil, 10.0), MenuComposer.Change(TestData.riceCooked, 50.0, remove = true)))
        near(540.0 + 90 - 65, out[Nutrient.ENERGY]); assertTrue(out.hasEstimates)
    }
}
