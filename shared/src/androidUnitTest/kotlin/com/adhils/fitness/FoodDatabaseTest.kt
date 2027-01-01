package com.adhils.fitness

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.adhils.fitness.core.*
import java.io.File
import java.security.MessageDigest
import java.util.Properties
import kotlin.test.*

/** The app's food lookups on the real database file that ships with it. */
class FoodDatabaseTest {
    private val file = File("../nutrition-engine/datasets/bundled/$FOOD_DATABASE_ASSET")
    private val none = FoodMemory()
    private fun open() = SqlFoodData(JdbcSqliteDriver("jdbc:sqlite:file:${file.path}?mode=ro", Properties()))
    @BeforeTest fun connect() { FoodIndex.use(::open); assertTrue(FoodIndex.prepare()) }
    @AfterTest fun disconnect() = FoodIndex.use { null }
    private fun named(n: String, how: String? = null) = assertNotNull(FoodIndex.match(listOf(n), how), n)

    @Test fun theShippedFileIsTheOneTheAppExpects() {
        val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        assertTrue(sha.startsWith(FOOD_DATABASE_ID)); assertTrue(sha in File("../nutrition-engine/datasets/manifests/packs.json").readText())
        assertTrue(FoodIndex.VERSION.startsWith("nutrition-core@")); assertTrue("USDA" in FoodIndex.SOURCES && "Foundation" in FoodIndex.SOURCES, FoodIndex.SOURCES)
    }
    @Test fun riceOnAPlateIsNeverDryRice() {
        for (connected in listOf(true, false)) {
            if (!connected) FoodIndex.use { null }
            for (n in listOf("Basmati rice", "Ponni rice", "Sona masoori", "Rice", "White rice", "Steamed white rice")) {
                val r = FoodIndex.match(listOf(n)); if (r != null) assertTrue(r.per100.kcal!! in 90.0..220.0, "$connected $n ${r.name} ${r.per100.kcal}")
                assertTrue(NutritionEngine.item(SeenFood(n, kcal = 240, grams = 160.0), none).nutrients.kcal!! in 150.0..330.0, "$connected $n")
            }
            assertEquals("raw", named("raw rice", "raw").state); assertTrue(named("raw rice", "raw").per100.kcal!! > 300)
        }
        FoodIndex.use { null }; assertTrue(named("basmati rice").per100.kcal!! < 200)
    }
    @Test fun everydayAndIndianFoodsAreFound() {
        for (d in listOf("Idli", "Plain dosa", "Masala dosa", "Medu vada", "Pongal", "Upma", "Sambar", "Rasam", "Curd rice", "Coconut chutney", "Chapati", "Parotta", "Chicken biryani", "Chicken curry", "Dal", "Curd", "Filter coffee", "Chicken 65", "Paneer butter masala",
            "இட்லி", "சாம்பார்", "dosai", "banana", "boiled egg", "apple", "milk", "oats", "Pad thai", "Shakshuka", "Jollof rice", "Greek salad")) assertNotNull(named(d).per100.kcal, d)
        assertTrue(named("Falafel", "deep fried").per100.kcal!! in 200.0..400.0)
        for (n in listOf("mystery stew surprise", "Escamoles", "House special side")) assertTrue(FoodIndex.find(listOf(n))?.doubt ?: true, n)
    }
    @Test fun searchWorksWhileTyping() {
        for ((typed, want) in listOf("idl" to "idli", "bir chick" to "biryani", "bana" to "banana", "இட்" to "idli", "filter cof" to "coffee", "spagh" to "spaghetti")) assertTrue(FoodIndex.search(typed).any { want in it.name.lowercase() }, "$typed: " + FoodIndex.search(typed).map { it.name })
        assertEquals("Idli", FoodIndex.search("idli").first().name); assertTrue(FoodIndex.search("  ").isEmpty()); assertTrue(FoodIndex.search("%_'\"").size <= 30)
        assertTrue(FoodIndex.search("chiken biriyani").isNotEmpty()); val many = FoodIndex.search("chicken", 40); assertEquals(many.size, many.map { it.id }.toSet().size)
    }
    @Test fun theUsersPieceIsOnePiece() {
        val two = NutritionEngine.item(SeenFood("Idli", kcal = 0, quantity = 2.0, unit = "pieces"), none); assertEquals(80.0, two.grams); assertEquals(ValueSource.RECIPE, two.source)
        assertEquals(180.0, NutritionEngine.measureGrams(named("Sambar"), "katori", MemoryRules.measure(none, "katori", 180.0)))
    }
    @Test fun aRoughMatchIsMarkedAndMustAgreeWithTheEstimate() {
        val rough = FoodIndex.find(listOf("Buttermilk with curry leaves"))!!; assertTrue(rough.doubt)
        val k = rough.record.per100.kcal!!
        assertEquals(rough.record.name, NutritionEngine.item(SeenFood("Buttermilk with curry leaves", kcal = (k * 2).toInt(), grams = 200.0), none).doubt)
        val far = NutritionEngine.item(SeenFood("Buttermilk with curry leaves", kcal = (k * 4).toInt(), grams = 200.0), none); assertEquals(ValueSource.AI, far.source); assertNull(far.doubt)
        assertNull(NutritionEngine.item(SeenFood("Idli", kcal = 110, grams = 80.0), none).doubt)
    }
    @Test fun restaurantVersionsAndOlderChoicesStillWork() {
        val out = named("Chicken biryani", "restaurant style"); assertEquals("recipe:chicken-biryani@restaurant", out.id)
        val home = named("Chicken biryani"); assertTrue(home.id.startsWith("adhils-recipes:")); assertEquals(out.id, FoodIndex.otherVersion(home)?.id); assertEquals(home.id, FoodIndex.otherVersion(out)?.id)
        // Saved before this database existed.
        assertNotNull(FoodIndex.byId("recipe:idli")); assertNotNull(FoodIndex.byId("usda-sr:168878"))
        val old = FoodMemory(portions = listOf(LearnedPortion(foodId = "recipe:idli", unit = "piece", name = "Idli, 1 piece", grams = 55.0, at = 1)))
        assertEquals(110.0, NutritionEngine.item(SeenFood("Idli", kcal = 150, quantity = 2.0, unit = "piece", grams = 80.0), old).grams)
        val relearned = MemoryRules.learn(old, NutritionEngine.item(SeenFood("Idli", kcal = 150, quantity = 2.0, unit = "piece", grams = 80.0), old).copy(grams = 90.0), 2)
        assertEquals(90.0, NutritionEngine.item(SeenFood("Idli", kcal = 150, quantity = 2.0, unit = "piece", grams = 80.0), relearned).grams)
    }
    @Test fun unknownStaysUnknownAndValuesAreSane() {
        val seen = listOf("chicken", "rice", "soup", "salad", "tea", "bread", "fish", "curry", "cake", "oil").flatMap { FoodIndex.search(it, 200) }.distinctBy { it.id }; assertTrue(seen.size > 500)
        for (r in seen) { assertTrue(r.per100.valid, r.id); assertTrue((r.per100.kcal ?: 0.0) <= 905, r.id); assertTrue(r.portions.all { it.grams > 0 && it.label.isNotBlank() }, r.id) }
        assertTrue(seen.any { r -> Nutrient.entries.any { r.per100[it] == null } })
    }
    @Test fun aMissingOrBrokenDatabaseFallsBack() {
        FoodIndex.use { error("disk full") }; assertFalse(FoodIndex.prepare()); assertNotNull(FoodIndex.match(listOf("Idli"))); assertTrue(FoodIndex.search("idli").isNotEmpty())
        val gone = object : FoodCatalogue { override val version = "x"; override val sources = "x"; override fun byId(id: String) = error("closed"); override fun match(names: List<String>, preparation: String?) = error("closed"); override fun search(query: String, limit: Int) = error("closed") }
        FoodIndex.use { gone }; assertNotNull(FoodIndex.match(listOf("Idli"))); assertNotNull(FoodIndex.byId("recipe:idli")); assertTrue(FoodIndex.search("idli").isNotEmpty())
        val junk = File.createTempFile("junk", ".db").apply { writeText("not a database"); deleteOnExit() }
        FoodIndex.use { SqlFoodData(JdbcSqliteDriver("jdbc:sqlite:${junk.path}", Properties())) }; assertFalse(FoodIndex.prepare()); assertNotNull(FoodIndex.match(listOf("Idli")))
    }
    @Test fun aDayPlanUsesOneSetOfValues() {
        val s = AppState(nutrition = NutritionSettings(targets = mapOf(Nutrient.KCAL to 2000.0)))
        val plan = NutritionCoach.plan(s); assertEquals(4, plan.meals.size); assertTrue(plan.totals.kcal!! in 1200.0..2800.0, "${plan.totals.kcal}")
    }
}
