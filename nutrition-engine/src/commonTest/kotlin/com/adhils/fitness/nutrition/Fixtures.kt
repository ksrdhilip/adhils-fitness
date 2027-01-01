package com.adhils.fitness.nutrition

import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.nutrition.database.*
import com.adhils.fitness.nutrition.integration.*
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.personalization.PersonalStore
import kotlin.math.abs
import kotlin.test.assertTrue

/** A fresh in-memory database on every platform. */
expect fun testDriver(): SqlDriver

fun near(expected: Double, actual: Double?, tolerance: Double = 1e-6) =
    assertTrue(actual != null && abs(expected - actual) <= tolerance, "expected $expected but was $actual")

fun profile(kcal: Double, p: Double, c: Double, f: Double, fiber: Double? = null, kind: ValueKind = ValueKind.VERIFIED_DATABASE, source: String? = null) =
    NutrientProfile(buildMap {
        put(Nutrient.ENERGY, NutrientAmount(kcal, kind, source)); put(Nutrient.PROTEIN, NutrientAmount(p, kind, source))
        put(Nutrient.CARBOHYDRATE, NutrientAmount(c, kind, source)); put(Nutrient.FAT, NutrientAmount(f, kind, source))
        fiber?.let { put(Nutrient.FIBER, NutrientAmount(it, kind, source)) }
    })

/** Synthetic records with round numbers, so that expected results can be worked out by hand. */
object TestData {
    val source = DataSource("test", "Synthetic test foods", "1", "none", "Synthetic", "")

    fun food(id: String, name: String, n: NutrientProfile, state: PhysicalState = PhysicalState.UNKNOWN, category: String? = null, portions: List<FoodPortion> = emptyList(),
             brand: String? = null, barcode: String? = null, density: Double? = null, quality: DataQuality = DataQuality.ANALYTICAL) =
        Food("test:$id", name, n, "test", id, "1", state = state, category = category, portions = portions, brand = brand, barcode = barcode, densityGramsPerMl = density, quality = quality)

    val riceCooked = food("rice-cooked", "Rice, white, cooked", profile(130.0, 2.5, 28.0, 0.5, 0.4), PhysicalState.COOKED, "grain", listOf(FoodPortion(MeasureUnit.CUP, 160.0, "cup")))
    val riceRaw = food("rice-raw", "Rice, white, raw", profile(360.0, 7.0, 80.0, 0.6, 1.3), PhysicalState.RAW, "grain")
    val riceFlour = food("rice-flour", "Rice flour, white", profile(366.0, 6.0, 80.0, 1.4, 2.4), PhysicalState.DRY, "grain")
    val chickenGrilled = food("chicken-grilled", "Chicken breast, grilled", profile(160.0, 30.0, 0.0, 4.0, 0.0), PhysicalState.COOKED, "poultry")
    val chickenFried = food("chicken-fried", "Chicken breast, fried", profile(260.0, 25.0, 10.0, 13.0, 0.5), PhysicalState.COOKED, "poultry")
    val chickenRaw = food("chicken-raw", "Chicken breast, raw", profile(120.0, 22.0, 0.0, 2.6, 0.0), PhysicalState.RAW, "poultry")
    val vegetables = food("veg", "Mixed vegetables, cooked", profile(60.0, 3.0, 12.0, 0.2, 4.0), PhysicalState.COOKED, "vegetable")
    val oil = food("oil", "Oil, sunflower", profile(900.0, 0.0, 0.0, 100.0, 0.0), category = "fat", density = 0.92)
    val milk = food("milk", "Milk, whole", profile(61.0, 3.2, 4.8, 3.3, 0.0), category = "dairy", density = 1.03)
    val milkSkim = food("milk-skim", "Milk, fat free", profile(34.0, 3.4, 5.0, 0.1, 0.0), category = "dairy", density = 1.035)
    val almondPlain = food("almond-plain", "Almond milk, unsweetened", profile(15.0, 0.5, 0.6, 1.2, 0.2), category = "beverage")
    val almondSweet = food("almond-sweet", "Almond milk, sweetened", profile(38.0, 0.5, 6.0, 1.2, 0.2), category = "beverage")
    val idli = food("idli", "Idli", profile(130.0, 4.0, 26.0, 0.5, 1.5), PhysicalState.READY_TO_EAT, "breakfast", listOf(FoodPortion(MeasureUnit.PIECE, 40.0, "1 idli", true)), quality = DataQuality.RECIPE_ESTIMATE)
    val dosa = food("dosa", "Plain dosa", profile(180.0, 4.0, 30.0, 5.0, 1.5), PhysicalState.READY_TO_EAT, "breakfast", listOf(FoodPortion(MeasureUnit.PIECE, 90.0, "1 dosa", true)), quality = DataQuality.RECIPE_ESTIMATE)
    val biryani = food("biryani", "Chicken biryani", profile(170.0, 9.0, 20.0, 6.0, 1.0), PhysicalState.READY_TO_EAT, "rice", quality = DataQuality.RECIPE_ESTIMATE)
        .copy(components = listOf(FoodComponent("Basmati rice, raw", 30.0), FoodComponent("Chicken thigh, raw", 30.0), FoodComponent("Onion", 10.0)))
    val shake = food("shake", "Protein shake, vanilla", profile(60.0, 10.0, 3.0, 1.0), category = "beverage", brand = "ExampleFit", barcode = "00012345678905", density = 1.05)
    val burger = food("burger", "EXAMPLEBURGER, double burger", profile(270.0, 14.0, 20.0, 14.0, 1.0), brand = "EXAMPLEBURGER", category = "fast food")
    val curry = food("curry", "Chicken curry", profile(120.0, 12.0, 5.0, 6.0, 1.0), PhysicalState.READY_TO_EAT, "recipe")

    val entries = listOf(riceCooked, riceRaw, riceFlour, chickenFried, chickenRaw, vegetables, oil, milk, milkSkim, almondPlain, almondSweet, biryani, shake, burger, curry)
        .map { CatalogEntry(it) } + listOf(
        CatalogEntry(chickenGrilled, listOf(CatalogAlias("grilled chicken", "en"))),
        CatalogEntry(idli, listOf(CatalogAlias("idli", "en", true), CatalogAlias("இட்லி", "ta", true)), 40),
        CatalogEntry(dosa, listOf(CatalogAlias("dosa", "en", true), CatalogAlias("dosai", "ta", true), CatalogAlias("தோசை", "ta", true)), 40),
    )

    fun catalogDriver(): SqlDriver = testDriver().also { CatalogWriter(it).create("test-core", "1", listOf(source), entries.asSequence()) }
    fun engine() = NutritionEngine(SqlFoodCatalog(catalogDriver()))

    fun store(driver: SqlDriver = testDriver()): PersonalStore { var t = 1000L; var id = 0; return PersonalStore(driver, { t++ }, { "id-${id++}" }) }

    fun request(vararg items: RecognizedItem, name: String = "Meal", id: String = "req-1", entry: String = "entry-1", sequence: Long = 0) =
        RecognitionRequest(id, entry, name, items.toList(), sequence = sequence)
    fun item(name: String, grams: Double? = null, prep: String? = null, id: String = name) = RecognizedItem(id, name, estimatedGrams = grams, preparation = prep)
}
