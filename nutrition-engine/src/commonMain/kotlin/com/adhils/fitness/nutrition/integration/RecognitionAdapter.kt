package com.adhils.fitness.nutrition.integration

import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import com.adhils.fitness.nutrition.portions.QuantityParser
import kotlinx.serialization.json.*

sealed interface ParseOutcome {
    /** [notes] lists values that were ignored, without quoting any content. */
    data class Ok(val request: RecognitionRequest, val notes: List<String>) : ParseOutcome
    data class Invalid(val reason: String) : ParseOutcome
}

/**
 * Reads the cloud response. Field names may be camelCase or snake_case, and common synonyms are accepted.
 * Model output is untrusted: bad values are dropped one by one, and nothing here throws.
 */
object RecognitionAdapter {
    private const val MAX_LENGTH = 500_000
    private const val MAX_ITEMS = 60
    private const val MAX_KCAL = 20_000.0

    fun parse(body: String, requestId: String? = null, mealEntryId: String? = null, sequence: Long? = null): ParseOutcome {
        if (body.length > MAX_LENGTH) return ParseOutcome.Invalid("Response is too large")
        if (tooDeep(body)) return ParseOutcome.Invalid("Response is nested too deeply")
        val root = try { Json.parseToJsonElement(stripFence(body)) } catch (_: Exception) { return ParseOutcome.Invalid("Response is not valid JSON") }
        val obj = root as? JsonObject ?: return ParseOutcome.Invalid("Response is not an object")
        val version = obj.text("schemaVersion", "version") ?: "1.0"
        if (version.substringBefore('.') !in setOf("1", "v1")) return ParseOutcome.Invalid("Unsupported schema version")
        val meal = obj.obj("result", "meal", "analysis", "data") ?: obj
        fun id(given: String?, vararg names: String) = given ?: obj.text(*names) ?: meal.text(*names)
        val request = id(requestId, "requestId", "analysisId") ?: return ParseOutcome.Invalid("requestId is missing")
        val entry = id(mealEntryId, "mealEntryId", "entryId", "mealId") ?: return ParseOutcome.Invalid("mealEntryId is missing")
        val rawItems = meal.array("items", "foods", "foodItems", "components") ?: return ParseOutcome.Invalid("items is missing")

        val notes = mutableListOf<String>()
        val used = HashSet<String>()
        // Ids the response itself uses stay reserved for their own items.
        val taken = rawItems.mapNotNull { (it as? JsonObject)?.text("id", "itemId") }.toSet()
        val items = rawItems.take(MAX_ITEMS).mapIndexedNotNull { i, e ->
            val item = (e as? JsonObject)?.let { item(it, i, notes) }
            if (item == null) { notes += "Item ${i + 1} has no food name"; null }
            else item.copy(id = generateSequence(item.id) { "$it-$i" }.first { it !in taken && used.add(it) || it == item.id && used.add(it) })
        }
        if (rawItems.size > MAX_ITEMS) notes += "Only the first $MAX_ITEMS items were read"
        if (items.isEmpty()) return ParseOutcome.Invalid("No food was recognised")
        return ParseOutcome.Ok(RecognitionRequest(
            requestId = request, mealEntryId = entry, mealName = clean(meal.text("mealName", "name", "title", "dishName")) ?: items.first().name,
            items = items, schemaVersion = version, confidence = meal.share("confidence", "overallConfidence"),
            calorieRange = range(meal, "calorieRange", "caloriesRange", MAX_KCAL), model = (obj["model"] as? JsonObject)?.text("name", "id") ?: obj.text("model", "modelName", "modelVersion"),
            sequence = sequence ?: obj.number("sequence", "analysisVersion", "revision")?.toLong() ?: 0,
        ), notes)
    }

    private fun item(o: JsonObject, index: Int, notes: MutableList<String>): RecognizedItem? {
        val name = clean(o.text("name", "foodName", "food", "label", "description")) ?: return null
        val where = "Item ${index + 1}"
        fun amount(what: String, max: Double, vararg names: String): Double? {
            val v = o.number(*names) ?: return null
            return if (v > 0 && v <= max) v else { notes += "$where: $what was out of range and ignored"; null }
        }
        val grams = amount("weight", NutritionCalculator.MAX_AMOUNT, "estimatedGrams", "grams", "weightGrams", "estimatedWeightGrams", "gramsEstimate", "weightG", "portionGrams")
        val nutrition = nutrition(o, where, notes)
        val confidence = o.share("confidence", "confidenceScore") ?: when (o.text("confidence")?.lowercase()) { "high" -> 0.9; "medium" -> 0.6; "low" -> 0.3; else -> null }
        val state = when (o.text("state", "cookingState")?.lowercase()) {
            "raw", "uncooked" -> PhysicalState.RAW; "cooked" -> PhysicalState.COOKED; "dry" -> PhysicalState.DRY; "ready_to_eat", "ready to eat" -> PhysicalState.READY_TO_EAT
            else -> PhysicalState.UNKNOWN
        }
        return RecognizedItem(
            id = o.text("id", "itemId") ?: "item-${index + 1}", name = name,
            alternateNames = listOfNotNull(clean(o.text("localName", "nativeName", "originalName")), clean(o.text("normalizedName", "canonicalName"))) +
                o.array("alternateNames", "aliases", "synonyms").orEmpty().mapNotNull { e -> clean((e as? JsonPrimitive)?.contentOrNull ?: (e as? JsonObject)?.text("name")) }.take(6),
            quantity = quantity(o), estimatedGrams = grams, gramsRange = range(o, "gramsRange", "weightRange", NutritionCalculator.MAX_AMOUNT),
            preparation = clean(o.text("preparation", "preparationMethod", "cookingMethod")), state = state, cuisine = clean(o.text("cuisine")), brand = clean(o.text("brand", "restaurant")),
            barcode = o.text("barcode", "gtin", "upc", "ean"),
            ingredients = o.array("ingredients", "candidateIngredients").orEmpty().take(40).mapNotNull { e ->
                when (e) {
                    is JsonPrimitive -> clean(e.contentOrNull)?.let { RecognizedIngredient(it) }
                    is JsonObject -> clean(e.text("name", "ingredient"))?.let { n ->
                        RecognizedIngredient(n, e.number("estimatedGrams", "grams", "weightGrams")?.takeIf { it > 0 && it <= NutritionCalculator.MAX_AMOUNT }, clean(e.text("preparation")))
                    }
                    else -> null
                }
            },
            aiNutrition = nutrition, calorieRange = range(o, "calorieRange", "caloriesRange", MAX_KCAL), confidence = confidence, componentOf = o.text("componentOf", "partOf"),
        )
    }

    private fun nutrition(o: JsonObject, where: String, notes: MutableList<String>): Map<Nutrient, Double> {
        val n = o.obj("nutrition", "estimatedNutrition", "nutrients", "macros", "aiEstimate")
        val out = mutableMapOf<Nutrient, Double>()
        for ((nutrient, names) in nutritionNames) {
            val v = (n?.number(*names) ?: o.number(*names)) ?: continue
            val limit = if (nutrient.unit == NutrientUnit.MG) 200_000.0 else MAX_KCAL
            if (v in 0.0..limit) out[nutrient] = v else notes += "$where: ${nutrient.label} was out of range and ignored"
        }
        if (Nutrient.ENERGY !in out) (n?.number("kj", "energyKj") ?: o.number("energyKj"))?.takeIf { it in 0.0..MAX_KCAL * 4.184 }?.let { out[Nutrient.ENERGY] = NutritionCalculator.kjToKcal(it) }
        return out
    }

    private fun quantity(o: JsonObject): Quantity? {
        val raw = o.find("quantity", "portion", "estimatedQuantity", "serving")
        val obj = raw as? JsonObject
        val amount = (obj?.number("amount", "value", "count", "quantity") ?: (raw as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() ?: o.number("count"))
        val unitText = obj?.text("unit") ?: o.text("unit", "quantityUnit", "portionUnit")
        if (amount != null) {
            if (amount <= 0 || amount > NutritionCalculator.MAX_AMOUNT) return null
            val label = clean(obj?.text("label", "size"))
            val unit = unitText?.let { MeasureUnit.parse(it) }
            // A unit such as "idli" or "taco" counts pieces of that thing.
            return if (unitText == null) Quantity(amount, MeasureUnit.PIECE, label) else Quantity(amount, unit ?: MeasureUnit.PIECE, label ?: unitText.takeIf { unit == null })
        }
        return (raw as? JsonPrimitive)?.contentOrNull?.let(QuantityParser::parse)
    }

    private fun range(o: JsonObject, name: String, other: String, max: Double): AmountRange? {
        val e = o.find(name, other) ?: return null
        val (low, high) = when (e) {
            is JsonArray -> if (e.size == 2) num(e[0]) to num(e[1]) else return null
            is JsonObject -> e.number("low", "min", "lower") to e.number("high", "max", "upper")
            else -> return null
        }
        return if (low != null && high != null && low >= 0 && high >= low && high <= max) AmountRange(low, high) else null
    }

    private val nutritionNames = mapOf(
        Nutrient.ENERGY to arrayOf("calories", "kcal", "estimatedCalories", "caloriesKcal", "energyKcal"),
        Nutrient.PROTEIN to arrayOf("protein", "proteinG", "proteinGrams", "estimatedProtein"),
        Nutrient.CARBOHYDRATE to arrayOf("carbs", "carbohydrates", "carbsG", "carbohydratesG", "carbsGrams", "carbohydrateGrams", "estimatedCarbs"),
        Nutrient.FAT to arrayOf("fat", "fatG", "fatGrams", "totalFat", "estimatedFat"),
        Nutrient.FIBER to arrayOf("fiber", "fibre", "fiberG", "fiberGrams", "estimatedFiber"),
        Nutrient.SUGAR to arrayOf("sugar", "sugarG", "sugarGrams"), Nutrient.SATURATED_FAT to arrayOf("saturatedFat", "saturatedFatG"),
        Nutrient.SODIUM to arrayOf("sodium", "sodiumMg"),
    )

    /** The JSON parser recurses, so extreme nesting would exhaust the stack. Brackets inside strings do not count. */
    private fun tooDeep(s: String): Boolean {
        var depth = 0; var quoted = false; var escaped = false
        for (c in s) when {
            escaped -> escaped = false
            quoted -> if (c == '\\') escaped = true else if (c == '"') quoted = false
            c == '"' -> quoted = true
            c == '[' || c == '{' -> if (++depth > 32) return true
            c == ']' || c == '}' -> depth--
        }
        return false
    }

    private fun stripFence(s: String) = s.trim().let { if (it.startsWith("```")) it.substringAfter('\n').substringBeforeLast("```") else it }

    /** Names go into searches and the UI, so control characters are removed and length is capped. */
    private fun clean(s: String?): String? = s?.filterNot { it.isISOControl() }?.trim()?.take(200)?.ifEmpty { null }
    private fun snake(name: String) = name.replace(Regex("([A-Z])")) { "_" + it.value.lowercase() }
    private fun JsonObject.find(vararg names: String): JsonElement? = names.firstNotNullOfOrNull { n -> (this[n] ?: this[snake(n)])?.takeIf { it !is JsonNull } }
    private fun JsonObject.text(vararg names: String) = (find(*names) as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.obj(vararg names: String) = find(*names) as? JsonObject
    private fun JsonObject.array(vararg names: String) = find(*names) as? JsonArray
    private fun num(e: JsonElement?) = (e as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }
    private fun JsonObject.number(vararg names: String) = names.firstNotNullOfOrNull { num(find(it)) }
    private fun JsonObject.share(vararg names: String) = number(*names)?.let { if (it > 1 && it <= 100) it / 100 else it }?.takeIf { it in 0.0..1.0 }
}
