package com.adhils.fitness

import com.adhils.fitness.core.*
import kotlin.math.abs
import kotlin.test.*

/** Barcodes and labels as the app uses them. All products here are made up. */
class PackagedFoodTest {
    private fun near(want: Double, got: Double?) = assertTrue(got != null && abs(want - got) < 0.01, "$want, not $got")
    private fun answer(code: String, more: String = "", nutriments: String = """"energy-kcal_100g":400,"proteins_100g":10,"carbohydrates_100g":60,"fat_100g":13.3,"sodium_100g":0.2""") =
        """{"code":"$code","status":1,"product":{"code":"$code","product_name":"Test bar","brands":"Synthetic, Other","serving_quantity":"40","serving_size":"1 bar (40 g)","nutrition_data_per":"100g"$more,"nutriments":{$nutriments}}}"""

    @Test fun everyFormOfABarcodeIsOneProduct() {
        assertEquals("012345678905", PackagedFood.barcode("0 12345-67890 5"))
        assertEquals("042100005264", PackagedFood.barcode("04252614"), "UPC-E")
        assertTrue(Barcode.same(PackagedFood.barcode("04252614"), PackagedFood.barcode("0042100005264")))
        assertEquals("96385074", PackagedFood.barcode("96385074"), "EAN-8")
        for (bad in listOf("", "hello", "012345678900", "04252615", "00000000", "000000000000", "https://example.com/1")) assertNull(PackagedFood.barcode(bad), bad)
    }
    @Test fun aServingWeightTurnsALabelIntoValuesForAnyWeight() {
        val n = Nutrients(kcal = 160.0, protein = 4.0, carbs = 26.0, fat = 5.0, sodiumMg = 80.0)
        val c = PackagedFood.check(n, "serving", 40.0); assertNull(c.problem); val p = c.per100!!
        near(400.0, p.kcal); near(10.0, p.protein); near(65.0, p.carbs); near(12.5, p.fat); near(200.0, p.sodiumMg); assertNull(p.fiber)
        assertEquals(PackagedFood.Checked(null, null), PackagedFood.check(n, "serving"))
        assertEquals(n, PackagedFood.check(n, "100g").per100); assertEquals(n, PackagedFood.check(n, "100ml").per100)
        assertNull(PackagedFood.check(Nutrients(kcal = 100.0), "serving", 30.0).problem, "missing values are not a problem")
    }
    @Test fun misreadLabelsAreQuestioned() {
        assertNotNull(PackagedFood.check(Nutrients(kcal = 40.0, protein = 10.0, carbs = 60.0, fat = 13.0), "100g").problem, "a lost zero")
        assertContains(PackagedFood.check(Nutrients(kcal = 160.0, protein = 4.0, carbs = 26.0, fat = 5.0), "serving", 4.0).problem!!, "weight", message = "a serving of 4 g")
        assertNotNull(PackagedFood.check(Nutrients(kcal = 400.0, carbs = 20.0, sugar = 40.0), "100g").problem)
        assertNotNull(PackagedFood.check(Nutrients(kcal = -1.0), "100g").problem)
    }
    @Test fun europeanAndAmericanFiberAreBothFine() {
        val bran = Nutrients(kcal = 334.0, protein = 14.0, carbs = 48.0, fat = 3.5, fiber = 27.0)
        assertNull(PackagedFood.check(bran, "100g").problem); assertNull(PackagedFood.check(bran.copy(carbs = 75.0), "100g").problem)
    }
    @Test fun openFoodFactsIsReadAndCredited() {
        val p = PackagedFood.openProduct(answer("0012345678905"), "012345678905")!!
        assertEquals("Test bar", p.name); assertEquals("Synthetic", p.brand); assertEquals(40.0, p.servingGrams); assertFalse(p.perVolume); near(200.0, p.per100.sodiumMg); assertNull(p.per100.fiber)
        assertTrue("Open Database License" in p.note!! && "openfoodfacts.org" in p.note && "wrong" in p.note && "fiber" !in p.note); assertEquals("openfoodfacts:00012345678905", p.foodId)
        assertNull(PackagedFood.openProduct(answer("0042100005264"), "012345678905"), "another product")
        assertNull(PackagedFood.openProduct(answer("0012345678905", nutriments = """"proteins_100g":10"""), "012345678905"), "no calories")
        assertNull(PackagedFood.openProduct(answer("0012345678905", nutriments = """"energy-kcal_100g":40,"proteins_100g":10,"carbohydrates_100g":60,"fat_100g":13"""), "012345678905"), "contradicts itself")
        for (bad in listOf("", "<html>Sign in</html>", "{}", """{"status":0}""")) assertNull(PackagedFood.openProduct(bad, "012345678905"))
        val drink = PackagedFood.openProduct(answer("0012345678905", ""","serving_quantity_unit":"ml"""", """"energy-kcal_100g":42,"carbohydrates_100g":10.5,"proteins_100g":0,"fat_100g":0"""), "012345678905")!!
        assertTrue(drink.perVolume); assertEquals(40.0, drink.servingGrams)
    }
    @Test fun theRequestHoldsOnlyTheNumber() {
        val url = PackagedFood.openRequest("012345678905")!!
        assertTrue(url.startsWith("https://world.openfoodfacts.org/api/v2/product/0012345678905.json?fields=")); assertNull(PackagedFood.openRequest("nonsense"))
    }
}
