package com.adhils.fitness.nutrition

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.adhils.fitness.nutrition.database.*
import com.adhils.fitness.nutrition.integration.*
import com.adhils.fitness.nutrition.matching.*
import com.adhils.fitness.nutrition.models.Nutrient
import org.junit.Assume
import java.io.File
import java.util.Properties
import kotlin.test.*

/**
 * Checks name matching against the built catalogue. These are functional checks on names, not a
 * measurement of photo recognition or portion accuracy.
 */
class RealCatalogTest {
    private val root = File(System.getProperty("nutrition.root"))
    private val file = root.resolve("datasets/dist/nutrition-core.db")
    private val driver by lazy { JdbcSqliteDriver("jdbc:sqlite:file:${file.path}?mode=ro", Properties()) }
    private val catalog by lazy { SqlFoodCatalog(driver) }
    private val engine by lazy { NutritionEngine(catalog) }

    @BeforeTest fun requireCatalog() = Assume.assumeTrue("Run tools/build-catalog.sh first", file.exists())

    /** Columns: query, preparation, pattern the record name must match ("-" means no match), kcal range per 100 g. */
    @Test fun expectedMatches() {
        val matcher = FoodMatcher(catalog)
        val rows = root.resolve("fixtures/matching-cases.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
        val failures = rows.mapNotNull { (name, prep, pattern, range) ->
            val best = matcher.match(FoodQuery(name, preparation = prep.ifBlank { null })).best
            val kcal = best?.food?.nutrition?.get(Nutrient.ENERGY)
            val got = "$name ($prep) -> ${best?.food?.name} [$kcal kcal, ${best?.method}, ${best?.score}]"
            val ok = if (pattern == "-") best == null else best != null && Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(best.food.name) &&
                range.split('-').let { (lo, hi) -> kcal!! in lo.toDouble()..hi.toDouble() }
            if (ok) null else got
        }
        println("matching cases: ${rows.size}, failed: ${failures.size}")
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test fun foodsNamedInTheBrief() {
        val matcher = FoodMatcher(catalog)
        val names = root.resolve("fixtures/brief-foods.txt").readLines().flatMap { it.split(',') }.map { it.trim() }.filter { it.isNotEmpty() }
        val results = names.map { it to matcher.match(FoodQuery(it)).best }
        File(root, "build/brief-foods-report.tsv").writeText(results.joinToString("\n") { (n, b) -> "$n\t${b?.food?.name}\t${b?.food?.nutrition?.get(Nutrient.ENERGY)?.toInt()}\t${b?.method}" })
        val missing = results.filter { it.second == null }.map { it.first }
        println("brief foods: ${names.size}, without a record: $missing")
        // These words name no single food, so refusing to guess is the intended answer.
        assertEquals(emptyList(), missing - VAGUE)
    }

    @Test fun everyFixtureResponseIsHandled() {
        val me = TestData.store().forProfile("fixture")
        for (f in root.resolve("fixtures/gemini-responses").listFiles()!!.filter { it.extension == "json" }.sorted()) {
            val outcome = RecognitionAdapter.parse(f.readText())
            if (f.name.startsWith("invalid-")) { assertIs<ParseOutcome.Invalid>(outcome, f.name); continue }
            val result = engine.analyze(assertIs<ParseOutcome.Ok>(outcome, f.name).request, me)
            println("${f.name}: ${result.status}, ${result.totals[Nutrient.ENERGY]?.toInt()} kcal; " + result.items.joinToString { "${it.name} -> ${it.foodName ?: it.status} ${it.grams?.toInt()}g" })
            assertNotNull(result.totals[Nutrient.ENERGY], f.name)
        }
    }

    @Test fun catalogueIsSoundAndAttributed() {
        assertTrue(CatalogWriter(driver).problems().isEmpty())
        assertTrue(catalog.sources().all { it.license.isNotBlank() && it.attribution.isNotBlank() })
        val sql = Sql(driver)
        assertEquals(0, sql.count("SELECT COUNT(*) FROM food f WHERE (SELECT COUNT(*) FROM nutrient n WHERE n.food_id = f.id AND n.code IN (203,204,205,208)) < 4"))
        assertEquals(0, sql.count("SELECT COUNT(*) FROM nutrient n JOIN food f ON f.id = n.food_id WHERE f.source_id = 'adhils-recipes' AND n.kind <> 2"))
    }

    @Test fun performance() {
        val open = measure { SqlFoodCatalog(JdbcSqliteDriver("jdbc:sqlite:file:${file.path}?mode=ro", Properties())) }
        val names = listOf("masala dosa", "grilled chicken breast", "cooked rice", "spaghetti with meat sauce", "unknown lemongrass thing", "chiken curry", "beef burrito", "greek yogurt", "tomato soup", "apple")
        val matcher = FoodMatcher(catalog)
        names.forEach { matcher.match(FoodQuery(it)) }
        val times = (0 until 300).map { i -> measure { matcher.match(FoodQuery(names[i % names.size])) } }.sorted()
        val rt = Runtime.getRuntime(); System.gc(); val before = rt.totalMemory() - rt.freeMemory()
        val fresh = SqlFoodCatalog(JdbcSqliteDriver("jdbc:sqlite:file:${file.path}?mode=ro", Properties())); fresh.similarTerms("chiken"); System.gc()
        println("PERF foods=${catalog.foodCount()} size=${file.length() / 1024}KiB open=%.1fms match median=%.2fms p95=%.2fms max=%.2fms heap=+%dKiB".format(open, times[150], times[285], times.last(), (rt.totalMemory() - rt.freeMemory() - before) / 1024))
        assertNotNull(fresh.termWeight("rice"))
        assertTrue(times[285] < 150, "95th percentile match took ${times[285]} ms")
    }
    private val VAGUE = setOf("Stir-fry", "Kebab", "Breakfast bowl", "Mass gainer", "Meal replacement powder", "Plant protein")
    private fun measure(block: () -> Unit): Double { val t = System.nanoTime(); block(); return (System.nanoTime() - t) / 1e6 }
}
