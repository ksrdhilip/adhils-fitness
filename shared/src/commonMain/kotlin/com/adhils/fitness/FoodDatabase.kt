package com.adhils.fitness

import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.core.*
import com.adhils.fitness.nutrition.database.SqlFoodCatalog
import com.adhils.fitness.nutrition.matching.FoodMatcher
import com.adhils.fitness.nutrition.matching.FoodQuery
import com.adhils.fitness.nutrition.matching.MatchWarning
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.models.Nutrient as Stored

/** Start of the SHA-256 of datasets/bundled/nutrition-core.db. Part of the installed file's name, so an update replaces it. */
const val FOOD_DATABASE_ID = "ba00009ec19c"
const val FOOD_DATABASE_ASSET = "nutrition-core.db"
const val FOOD_DATABASE_FILE = "nutrition-core-$FOOD_DATABASE_ID.db"

/** Opens the food database that ships with the app. Null, or an error, when it isn't there. */
expect object PlatformFoodDatabase {
    fun open(): SqlDriver?
    /** Removes the installed copy, so the next start makes a new one. */
    fun discard()
}

fun openFoodCatalogue(): FoodCatalogue? {
    val driver = PlatformFoodDatabase.open() ?: return null
    return try { SqlFoodData(driver) } catch (e: Exception) { runCatching { driver.close() }; PlatformFoodDatabase.discard(); null }
}

/** The nutrition engine's catalogue and matching, in the app's own terms. Reads only, and never uses the network. */
class SqlFoodData(driver: SqlDriver) : FoodCatalogue {
    private val catalog = SqlFoodCatalog(driver)
    private val matcher = FoodMatcher(catalog)
    override val version = catalog.version
    override val sources = "USDA FoodData Central: " + catalog.sources().filter { it.id.startsWith("usda") }.joinToString("; ") { "${it.name.removePrefix("USDA ").substringBefore(" (")} (${it.version})" }

    override fun byId(id: String): FoodRecord? = catalog.byUid(id)?.let(::record)

    override fun match(names: List<String>, preparation: String?): FoodMatch? {
        if (names.isEmpty()) return null
        val how = preparation?.let { FoodIndex.normal(it) }.orEmpty().split(' ').filterNot { it in setOf("restaurant", "style", "homemade", "home") }.joinToString(" ")
        val state = if (how == "raw" || how == "uncooked") PhysicalState.RAW else PhysicalState.UNKNOWN
        val best = matcher.match(FoodQuery(names.first(), names.drop(1), how.ifEmpty { null }, state)).best ?: return null
        return record(best.food)?.let { FoodMatch(it, best.warnings.any { w -> w in rough }) }
    }

    /** What has been typed so far first, then close spellings. */
    override fun search(query: String, limit: Int): List<FoodRecord> {
        val typed = catalog.startingWith(query, limit)
        val rest = if (typed.size >= 5) emptyList() else matcher.search(query, 10).map { it.food.uid }.filter { id -> typed.none { it.uid == id } }.mapNotNull(catalog::byUid)
        return (typed + rest).take(limit).mapNotNull(::record)
    }

    /** Null for a food whose values are per volume and whose weight isn't known. */
    private fun record(f: Food): FoodRecord? {
        val perGram = if (f.basis == NutritionBasis.PER_100_G) 1.0 else 1 / (f.effectiveDensity ?: return null)
        fun of(n: Stored) = f.nutrition[n]?.times(perGram)
        val recipe = f.quality == DataQuality.RECIPE_ESTIMATE
        return FoodRecord(
            id = f.uid, name = f.name, state = when (f.state) { PhysicalState.RAW, PhysicalState.DRY -> "raw"; PhysicalState.COOKED -> "cooked"; else -> null },
            per100 = Nutrients(of(Stored.ENERGY), of(Stored.PROTEIN), of(Stored.CARBOHYDRATE), of(Stored.FAT), of(Stored.FIBER), of(Stored.SUGAR), of(Stored.SATURATED_FAT), of(Stored.SODIUM)),
            portions = f.portions.mapNotNull { p -> p.grams?.let { g ->
                val one = p.amount == 1.0
                Portion(if (p.label.firstOrNull()?.isDigit() == true) p.label else "${decimalPlain(p.amount)} ${p.label}", g, if (one) (p.unit.names.toList() + p.unit.name.lowercase()).toSet() else emptySet())
            } },
            aliases = emptyList(), category = f.category.orEmpty(), source = if (recipe) ValueSource.RECIPE else ValueSource.DATABASE,
            origin = when (f.provider) { "usda-fndds" -> "USDA FNDDS"; "usda-sr" -> "USDA SR Legacy"; "usda-foundation" -> "USDA Foundation Foods"; else -> "Estimated recipe" }, version = version)
    }
    private companion object { val rough = setOf(MatchWarning.SPELLING_CORRECTED, MatchWarning.EXTRA_DESCRIPTION, MatchWarning.AMBIGUOUS) }
}
