package com.adhils.fitness.nutrition.providers

import com.adhils.fitness.nutrition.database.CatalogEntry
import com.adhils.fitness.nutrition.matching.Gtin
import com.adhils.fitness.nutrition.models.*
import kotlinx.serialization.json.*

/**
 * Online lookups are optional. The engine never opens a connection: the host sends [request] and hands the
 * body to [parse]. A request carries a barcode or a food name only, never a profile, meal or photo.
 */
interface OnlineFoodProvider {
    val source: DataSource
    fun request(barcode: String): String?
    /** Null when the answer is unusable or is for another barcode than [barcode]. */
    fun parse(body: String, barcode: String? = null): CatalogEntry?
}

/**
 * Data is under the ODbL. Cache results in their own database file and show [source].attribution.
 * See docs/DATA_LICENSING.md before combining it with any other catalogue.
 */
object OpenFoodFactsProvider : OnlineFoodProvider {
    override val source = DataSource("openfoodfacts", "Open Food Facts", "live", "ODbL 1.0 (contents: DbCL 1.0)",
        "Contains information from Open Food Facts, made available under the Open Database License.", "https://world.openfoodfacts.org/")

    private const val FIELDS = "code,product_name,brands,quantity,serving_quantity,serving_quantity_unit,serving_size,nutrition_data_per,nutriments,countries_tags,last_modified_t"

    override fun request(barcode: String): String? {
        val gtin = Gtin.normalize(barcode) ?: return null
        val code = gtin.trimStart('0').let { if (it.length <= 8) it.padStart(8, '0') else it.padStart(13, '0') }
        return "https://world.openfoodfacts.org/api/v2/product/$code.json?fields=$FIELDS"
    }

    override fun parse(body: String, barcode: String?): CatalogEntry? {
        val root = parseObject(body) ?: return null
        val p = root["product"] as? JsonObject ?: return null
        val code = p.text("code") ?: root.text("code") ?: return null
        val gtin = Gtin.normalize(code) ?: return null
        if (barcode != null && Gtin.normalize(barcode) != gtin) return null
        // Labels follow the country of sale. With mixed countries the rule stays unknown.
        val sold = (p["countries_tags"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val rule = when {
            sold.isNotEmpty() && sold.all { it in netCarbTags } -> CarbohydrateRule.AVAILABLE_EXCLUDES_FIBER
            sold.isNotEmpty() && sold.all { it in setOf("en:united-states", "en:canada", "en:india") } -> CarbohydrateRule.TOTAL_INCLUDES_FIBER
            else -> CarbohydrateRule.UNKNOWN
        }
        val name = p.text("product_name") ?: return null
        val n = p["nutriments"] as? JsonObject ?: return null
        // All *_100g values are grams, except energy. Each missing key stays missing.
        val lines = buildList {
            n.number("energy-kcal_100g")?.let { add(LabelLine("energy", it, "kcal")) }
                ?: n.number("energy-kj_100g")?.let { add(LabelLine("energy", it, "kj")) }
                ?: n.number("energy_100g")?.let { add(LabelLine("energy", it, "kj")) }
            for ((key, line) in keys) n.number("${key}_100g")?.let { add(LabelLine(line, it, "g")) }
        }
        if (lines.isEmpty()) return null
        val liquid = p.text("nutrition_data_per") == "100ml" || p.text("serving_quantity_unit") == "ml"
        val serving = p.number("serving_quantity")
        val result = LabelNormalizer.normalize(NutritionLabel(
            productName = name, basis = if (liquid) LabelBasis.PER_100_ML else LabelBasis.PER_100_G, lines = lines,
            servingGrams = serving.takeIf { !liquid }, servingMilliliters = serving.takeIf { liquid }, servingLabel = p.text("serving_size"),
            brand = p.text("brands")?.substringBefore(',')?.trim(), barcode = code, carbohydrateRule = rule,
        ), "openfoodfacts:$gtin", provider = source.id, quality = DataQuality.CROWD_SOURCED)
        // Crowd-sourced entries that contradict themselves are dropped, not repaired.
        val food = result.food?.takeIf { result.consistent } ?: return null
        return CatalogEntry(food.copy(providerRecordId = code, providerVersion = p.number("last_modified_t")?.toLong()?.toString().orEmpty()), priority = 5)
    }

    private val netCarbTags = listOf("united-kingdom", "ireland", "australia", "new-zealand", "france", "germany", "spain", "italy", "netherlands", "belgium", "portugal",
        "austria", "sweden", "denmark", "finland", "poland", "greece", "czech-republic", "hungary", "romania", "bulgaria", "croatia", "slovakia", "slovenia", "lithuania",
        "latvia", "estonia", "luxembourg", "norway", "switzerland").map { "en:$it" }.toSet()
    private val keys = listOf("proteins" to "protein", "carbohydrates" to "carbohydrate", "fat" to "fat", "fiber" to "fiber", "sugars" to "sugar",
        "added-sugars" to "added sugar", "saturated-fat" to "saturated fat", "trans-fat" to "trans fat", "sodium" to "sodium", "cholesterol" to "cholesterol",
        "calcium" to "calcium", "iron" to "iron", "potassium" to "potassium", "vitamin-c" to "vitamin c", "vitamin-d" to "vitamin d")
}

/** USDA API responses. Public domain. The host holds the API key, so [request] leaves it out. */
object FoodDataCentralProvider : OnlineFoodProvider {
    override val source = DataSource("usda-api", "USDA FoodData Central API", "live", "CC0 1.0 Universal (public domain)",
        "U.S. Department of Agriculture, Agricultural Research Service. FoodData Central. fdc.nal.usda.gov.", "https://fdc.nal.usda.gov/")

    override fun request(barcode: String): String? =
        Gtin.normalize(barcode)?.let { "https://api.nal.usda.gov/fdc/v1/foods/search?dataType=Branded&pageSize=5&query=${it.trimStart('0').padStart(12, '0')}" }

    /** With [barcode], only a food with that barcode is returned. Without it, the first food is. */
    override fun parse(body: String, barcode: String?): CatalogEntry? {
        val root = parseObject(body) ?: return null
        val foods = (root["foods"] as? JsonArray)?.filterIsInstance<JsonObject>() ?: listOf(root)
        val f = (if (barcode == null) foods.firstOrNull() else foods.firstOrNull { f -> f.text("gtinUpc")?.let(Gtin::normalize)?.let { it == Gtin.normalize(barcode) } == true }) ?: return null
        val id = f.text("fdcId") ?: return null
        val name = f.text("description") ?: return null
        val values = (f["foodNutrients"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty().mapNotNull { n ->
            val nutrient = n.text("nutrientNumber")?.substringBefore('.')?.toIntOrNull()?.let(Nutrient::fromCode) ?: return@mapNotNull null
            val unit = n.text("unitName")?.lowercase()
            val expected = nutrient.unit.name.lowercase()
            val value = n.number("value")?.takeIf { it >= 0 } ?: return@mapNotNull null
            if (unit != null && unit != expected) null else nutrient to NutrientAmount(value, ValueKind.MANUFACTURER_LABEL, "usda-api:$id")
        }.toMap()
        if (Nutrient.ENERGY !in values) return null
        val liquid = f.text("servingSizeUnit")?.lowercase() in setOf("ml", "mlt")
        val serving = f.number("servingSize")?.takeIf { it > 0 && !liquid }
        return CatalogEntry(Food("usda-api:$id", name, NutrientProfile(values), source.id, id, basis = if (liquid) NutritionBasis.PER_100_ML else NutritionBasis.PER_100_G,
            category = "packaged", brand = f.text("brandName") ?: f.text("brandOwner"), country = "US", barcode = f.text("gtinUpc")?.let(Gtin::normalize), state = PhysicalState.READY_TO_EAT,
            portions = listOfNotNull(serving?.let { FoodPortion(MeasureUnit.SERVING, it, f.text("householdServingFullText") ?: "1 serving") }), quality = DataQuality.LABEL), priority = 5)
    }
}

/** A restaurant item with add-ons, sauces and removals. The base and each change are separate records. */
object MenuComposer {
    data class Change(val food: Food, val grams: Double, val remove: Boolean = false)

    /** A removal never takes a nutrient below zero. If a changed part lacks a nutrient, the result lacks it too. */
    fun compose(base: NutrientProfile, changes: List<Change>): NutrientProfile {
        var result = base
        for (c in changes) {
            val part = com.adhils.fitness.nutrition.nutrition.NutritionCalculator.forGrams(c.food, c.grams)
            result = NutrientProfile(result.values.mapNotNull { (n, v) ->
                part[n]?.let { n to NutrientAmount((if (c.remove) v.amount - it else v.amount + it).coerceAtLeast(0.0), ValueKind.RECIPE_CALCULATION, v.source) }
            }.toMap())
        }
        return result
    }
}

private fun parseObject(body: String): JsonObject? = try { Json.parseToJsonElement(body) as? JsonObject } catch (_: Exception) { null }
private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
private fun JsonObject.number(key: String): Double? = text(key)?.toDoubleOrNull()?.takeIf { it.isFinite() }
