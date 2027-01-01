package com.adhils.fitness.nutrition.builder

import com.adhils.fitness.nutrition.database.CatalogEntry
import com.adhils.fitness.nutrition.matching.FoodTraits
import com.adhils.fitness.nutrition.models.*
import java.io.File

/** One imported USDA record. [group] is the SR category number, 0 for survey foods. */
class UsdaFood(val fdc: Int, val dataset: String, val group: Int, val entry: CatalogEntry) {
    val food get() = entry.food
}

class UsdaImport(private val raw: File, private val sources: Map<String, DataSource>) {
    val skipped = sortedMapOf<String, Int>()

    fun load(): List<UsdaFood> = listOf("usda-fndds", "usda-foundation", "usda-sr").parallelStream().map(::dataset).toList().flatten()

    private fun dataset(id: String): List<UsdaFood> {
        val dir = raw.resolve(id).walk().first { it.name == "food.csv" }.parentFile
        val survey = id == "usda-fndds"
        val wantedType = mapOf("usda-fndds" to "survey_fndds_food", "usda-foundation" to "foundation_food", "usda-sr" to "sr_legacy_food").getValue(id)
        val codes = Csv.rows(dir.resolve("nutrient.csv")).associate { it["id"]!! to it["nutrient_nbr"]!!.substringBefore('.') }
        val units = Csv.rows(dir.resolve("measure_unit.csv")).associate { it["id"]!! to it["name"]!! }
        val surveyCategories = dir.resolve("wweia_food_category.csv").takeIf { it.exists() }
            ?.let { f -> Csv.rows(f).associate { it["wweia_food_category"]!! to it["wweia_food_category_description"]!!.lowercase() } }.orEmpty()
        val foods = Csv.rows(dir.resolve("food.csv")).filter { it["data_type"] == wantedType }.toList()
        val ids = foods.map { it["fdc_id"]!! }.toHashSet()

        val nutrients = HashMap<String, HashMap<Int, Double>>()
        for (r in Csv.rows(dir.resolve("food_nutrient.csv"))) {
            val fdc = r["fdc_id"]!!
            if (fdc !in ids) continue
            // Survey files store the nutrient number directly. The other files store an internal id.
            val code = (if (survey) r["nutrient_id"]!! else codes[r["nutrient_id"]!!] ?: continue).toIntOrNull() ?: continue
            val amount = r["amount"]!!.toDoubleOrNull() ?: continue
            if (amount >= 0) nutrients.getOrPut(fdc) { HashMap() }.putIfAbsent(code, amount)
        }
        val portions = HashMap<String, MutableList<Triple<String, Double, Double>>>()
        for (r in Csv.rows(dir.resolve("food_portion.csv"))) {
            val fdc = r["fdc_id"]!!
            val grams = r["gram_weight"]!!.toDoubleOrNull() ?: continue
            if (fdc !in ids || grams <= 0) continue
            val (amount, text) = if (survey) leadingNumber(r["portion_description"]!!)
            else (r["amount"]!!.toDoubleOrNull() ?: 1.0) to
                listOf(units[r["measure_unit_id"]!!].orEmpty().takeIf { it != "undetermined" }.orEmpty(), r["modifier"]!!).filter { it.isNotBlank() }.joinToString(", ")
            if (amount > 0) portions.getOrPut(fdc) { ArrayList() } += Triple(text, amount, grams)
        }
        val source = sources.getValue(id)
        return foods.mapNotNull { r ->
            val fdc = r["fdc_id"]!!
            val n = nutrients[fdc].orEmpty()
            val values = Nutrient.entries.mapNotNull { nutrient ->
                val v = if (nutrient == Nutrient.ENERGY) n[208] ?: n[958] ?: n[957] else n[nutrient.code]
                v?.let { nutrient to NutrientAmount(it, ValueKind.VERIFIED_DATABASE) }
            }.toMap()
            val required = listOf(Nutrient.ENERGY, Nutrient.PROTEIN, Nutrient.CARBOHYDRATE, Nutrient.FAT)
            if (required.any { it !in values }) { synchronized(skipped) { skipped.merge("$id: energy or macros missing", 1, Int::plus) }; return@mapNotNull null }
            val name = r["description"]!!.replace(Regex("""\s*\(Includes foods for USDA's Food Distribution Program\)"""), "").replace(Regex("\\s+"), " ").trim()
            val group = if (survey) 0 else r["food_category_id"]!!.toInt()
            val brand = if (survey) null else brandOf(name, group)
            val state = FoodTraits.of(name).state
            val food = Food(
                uid = "$id:$fdc", name = name, nutrition = NutrientProfile(values), provider = id, providerRecordId = fdc, providerVersion = source.version,
                category = if (survey) surveyCategories[r["food_category_id"]!!] else groups[group],
                state = if (state == PhysicalState.UNKNOWN && survey) PhysicalState.READY_TO_EAT else state,
                brand = brand, country = brand?.let { "US" }, portions = PortionText.convert(portions[fdc].orEmpty(), survey),
                quality = if (survey) DataQuality.SURVEY_CALCULATED else DataQuality.ANALYTICAL,
            )
            UsdaFood(fdc.toInt(), id, group, CatalogEntry(food, priority = when (id) { "usda-fndds" -> 30; "usda-foundation" -> 20; else -> 10 }))
        }
    }

    private fun leadingNumber(text: String): Pair<Double, String> {
        val first = text.substringBefore(' ')
        val amount = if ('/' in first) first.split('/').let { (a, b) -> (a.toDoubleOrNull() ?: return 1.0 to text) / (b.toDoubleOrNull() ?: return 1.0 to text) }
        else first.toDoubleOrNull() ?: return 1.0 to text
        return amount to text.substringAfter(' ', "")
    }

    /** USDA writes company names in capitals. Abbreviations and grades are not brands. */
    private fun brandOf(name: String, group: Int): String? {
        val notBrands = setOf("USDA", "NFS", "NLEA", "BBQ", "RTE", "RTD", "UHT", "US", "USA", "DHA", "ARA", "NS", "AND", "WITH", "FROM", "PUERTO", "RICO")
        val caps = Regex("""\b[A-Z][A-Z'&.\-]{2,}(?:\s+(?:[A-Z][A-Z'&.\-]{1,}|'N))*""").findAll(name.replace("McDONALD", "MCDONALD"))
            .map { it.value.trim('.', ' ', '-') }.firstOrNull { v -> v.split(' ').any { it !in notBrands && it.length > 2 } }
        return caps ?: if (group == 21) listOf("Pizza Hut", "Papa John", "Little Caesars").firstOrNull { it in name } else null
    }

    private companion object {
        val groups = mapOf(1 to "dairy", 2 to "spice", 3 to "baby food", 4 to "fat", 5 to "poultry", 6 to "soup-sauce", 7 to "processed meat", 8 to "breakfast cereal",
            9 to "fruit", 10 to "pork", 11 to "vegetable", 12 to "nut-seed", 13 to "beef", 14 to "beverage", 15 to "fish", 16 to "legume", 17 to "lamb-game",
            18 to "baked", 19 to "sweet", 20 to "grain", 21 to "fast food", 22 to "meal", 23 to "snack", 24 to "native american", 25 to "restaurant", 28 to "alcohol")
    }
}

object PortionText {
    private val skip = Regex("guideline amount|cubic inch|surface inch|yield|with ice|no ice|refuse|^oz|^lb|pound|^g$|gram|jar|gallon|quart|^nlea|milliliter|linear|100 calorie", RegexOption.IGNORE_CASE)
    private val rules = listOf(
        MeasureUnit.FLUID_OUNCE to Regex("^fl oz"), MeasureUnit.CUP to Regex("^cups?\\b"), MeasureUnit.TABLESPOON to Regex("^(tbsp|tablespoons?)\\b"),
        MeasureUnit.TEASPOON to Regex("^(tsp|teaspoons?)\\b"), MeasureUnit.SLICE to Regex("\\bslices?\\b"), MeasureUnit.SCOOP to Regex("\\bscoops?\\b"),
        MeasureUnit.PACKET to Regex("\\b(packet|pouch|package|can|bag|bottle|container|bar)\\b"), MeasureUnit.SERVING to Regex("^(serving|quantity not specified)"),
        MeasureUnit.BOWL to Regex("\\bbowl\\b"), MeasureUnit.HANDFUL to Regex("\\bhandful\\b"),
    )

    fun convert(rows: List<Triple<String, Double, Double>>, survey: Boolean): List<FoodPortion> = rows.mapNotNull { (text, amount, grams) ->
        val t = text.trim().lowercase()
        if (t.isEmpty() || skip.containsMatchIn(t)) return@mapNotNull null
        val unit = rules.firstOrNull { it.second.containsMatchIn(t) }?.first ?: MeasureUnit.PIECE
        val typical = t == "quantity not specified"
        FoodPortion(unit, grams, if (typical) "typical serving" else text.trim(), estimated = typical && survey, amount = amount)
    }.distinctBy { it.unit to it.label }
        // The first portion of a unit is its default, so a medium or regular size goes before small and large.
        .sortedBy { p -> val l = p.label.lowercase(); when { l == "piece" || l.startsWith("piece,") || l.startsWith("piece ") -> 0; "medium" in l || "regular" in l || l in setOf("item", "egg", "each", "cup", "slice") -> 0; "miniature" in l || "large" in l || "small" in l || "thin" in l -> 2; else -> 1 } }
        .take(10)
}

object Csv {
    fun rows(file: File): Sequence<Map<String, String>> = sequence {
        file.bufferedReader().use { reader ->
            val header = split(reader.readLine())
            while (true) {
                var line = reader.readLine() ?: break
                // A quoted field may contain a line break.
                while (line.count { it == '"' } % 2 != 0) line += "\n" + (reader.readLine() ?: break)
                if (line.isBlank()) continue
                val cells = split(line)
                yield(header.indices.associate { header[it] to cells.getOrElse(it) { "" } })
            }
        }
    }

    private fun split(line: String): List<String> {
        val out = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                quoted && c == '"' && line.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == ',' && !quoted -> { out += cell.toString(); cell.clear() }
                else -> cell.append(c)
            }
            i++
        }
        out += cell.toString()
        return out
    }
}
