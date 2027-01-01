package com.adhils.fitness.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

@Serializable enum class Nutrient(val label: String, val unit: String) {
    KCAL("Calories", "kcal"), PROTEIN("Protein", "g"), CARBS("Carbohydrates", "g"), FAT("Fat", "g"),
    FIBER("Fiber", "g"), SUGAR("Sugar", "g"), SAT_FAT("Saturated fat", "g"), SODIUM("Sodium", "mg")
}

/** Amounts of each nutrient. Null means "not known" and is never treated as zero. */
@Serializable data class Nutrients(
    val kcal: Double? = null, val protein: Double? = null, val carbs: Double? = null, val fat: Double? = null,
    val fiber: Double? = null, val sugar: Double? = null, val satFat: Double? = null, val sodiumMg: Double? = null
) {
    operator fun get(n: Nutrient): Double? = when (n) {
        Nutrient.KCAL -> kcal; Nutrient.PROTEIN -> protein; Nutrient.CARBS -> carbs; Nutrient.FAT -> fat
        Nutrient.FIBER -> fiber; Nutrient.SUGAR -> sugar; Nutrient.SAT_FAT -> satFat; Nutrient.SODIUM -> sodiumMg
    }
    fun with(n: Nutrient, v: Double?): Nutrients = when (n) {
        Nutrient.KCAL -> copy(kcal = v); Nutrient.PROTEIN -> copy(protein = v); Nutrient.CARBS -> copy(carbs = v); Nutrient.FAT -> copy(fat = v)
        Nutrient.FIBER -> copy(fiber = v); Nutrient.SUGAR -> copy(sugar = v); Nutrient.SAT_FAT -> copy(satFat = v); Nutrient.SODIUM -> copy(sodiumMg = v)
    }
    fun map(change: (Double) -> Double): Nutrients = of { n -> this[n]?.let(change) }
    operator fun times(factor: Double) = map { it * factor }
    val valid: Boolean get() = Nutrient.entries.all { n -> this[n].let { it == null || (it.isFinite() && it in 0.0..(if (n == Nutrient.SODIUM) 200_000.0 else 20_000.0)) } }

    companion object {
        fun of(value: (Nutrient) -> Double?) = Nutrient.entries.fold(Nutrients()) { acc, n -> acc.with(n, value(n)) }
        /** A nutrient is known only if every part knows it. Otherwise the sum would look complete when it isn't. */
        fun sum(parts: List<Nutrients>): Nutrients = if (parts.isEmpty()) Nutrients() else of { n -> if (parts.all { it[n] != null }) parts.sumOf { it[n]!! } else null }
    }
}

/** Where a number came from. Shown to the user next to it. */
@Serializable enum class ValueSource(val label: String) {
    DATABASE("Database values"), RECIPE("Estimated recipe"), AI("AI estimate"), LABEL("From the label"),
    USER("Your entry"), CORRECTED("Corrected by you"), MIXED("Database and estimates")
}

/**
 * One food within an entry. [per100] is a copy of the values used at the time, with [foodId] and [dataVersion] saying where
 * they came from, so a later update of the nutrition data never changes the diary.
 */
@Serializable data class FoodItem(
    val id: String = newId(), val name: String,
    val grams: Double? = null, val quantity: Double? = null, val unit: String? = null, val preparation: String? = null,
    val foodId: String? = null, val dataVersion: String? = null, val source: ValueSource,
    val per100: Nutrients? = null,
    /** Totals for this item when they aren't worked out from a weight, for example an AI estimate or typed values. */
    val direct: Nutrients? = null,
    val low: Int? = null, val high: Int? = null,
    /** Name of the household measure or usual portion of the user's that set the weight. */
    val usualPortion: String? = null,
    /** The user changed this item. Later answers never replace it. */
    val adjusted: Boolean = false
) {
    val nutrients: Nutrients get() = if (per100 != null && grams != null) per100 * (grams / 100.0) else direct ?: Nutrients()
}

data class Portion(val label: String, val grams: Double)
@Serializable data class RecipeIngredient(val foodId: String?, val name: String, val grams: Double, val role: String = "main", val per100: Nutrients)

/** A food the app can calculate with, from the bundled data or from the user's own recipes. */
data class FoodRecord(
    val id: String, val name: String, val state: String?, val per100: Nutrients, val portions: List<Portion>, val aliases: List<String>,
    val category: String, val source: ValueSource, val origin: String, val version: String,
    val ingredients: List<RecipeIngredient> = emptyList(), val yieldGrams: Double? = null
) {
    /** Same dish in its other version: homemade or restaurant. */
    val family: String get() = id.substringBefore('@')
}

object NutritionMath {
    /** Per 100 g of the finished dish. Cooking changes the weight, not the nutrients that went in. */
    fun recipePer100(ingredients: List<RecipeIngredient>, yieldGrams: Double): Nutrients {
        require(yieldGrams.isFinite() && yieldGrams > 0) { "Enter the cooked weight." }
        return Nutrients.sum(ingredients.map { it.per100 * (it.grams / 100.0) }) * (100.0 / yieldGrams)
    }
    fun source(items: List<FoodItem>): ValueSource? = items.map { it.source }.distinct().let { if (it.size > 1) ValueSource.MIXED else it.singleOrNull() }
}

/** Offline search over the bundled foods. Built once, on first use. */
object FoodIndex {
    const val VERSION = NutritionData.VERSION
    const val SOURCES = NutritionData.SOURCES

    private class Data(val all: List<FoodRecord>, val exact: Map<String, List<FoodRecord>>, val folded: Map<String, List<FoodRecord>>, val byId: Map<String, FoodRecord>)
    private val data by lazy { load() }
    val all: List<FoodRecord> get() = data.all
    fun byId(id: String): FoodRecord? = data.byId[id]

    private fun pairs(text: String) = text.split(';').filter { '=' in it }
    private fun load(): Data {
        val foods = NutritionData.foods.asSequence().flatMap { it.split('\n') }.filter { it.isNotEmpty() }.map { line ->
            val f = line.split('\t')
            FoodRecord(f[0], f[1], f[2].ifEmpty { null }, Nutrients(f[3].num(), f[4].num(), f[5].num(), f[6].num(), f[7].num(), f[8].num(), f[9].num(), f[10].num()),
                portions(f[11]), f[12].split('|').filter { it.isNotEmpty() }, f[13], ValueSource.DATABASE,
                if (f[0].startsWith("usda-fndds")) "USDA FNDDS" else "USDA SR Legacy", NutritionData.VERSION)
        }.toList()
        val ids = foods.associateBy { it.id }
        val recipes = NutritionData.recipes.asSequence().flatMap { it.split('\n') }.filter { it.isNotEmpty() }.map { line ->
            val f = line.split('\t'); val yieldG = f[3].toDouble()
            val parts = pairs(f[4]).map { p -> p.split('=').let { (id, g, role) -> ids.getValue(id).let { RecipeIngredient(id, it.name, g.toDouble(), role, it.per100) } } }
            FoodRecord(f[0], f[1], "cooked", NutritionMath.recipePer100(parts, yieldG), portions(f[5]), f[6].split('|').filter { it.isNotEmpty() }, f[7],
                ValueSource.RECIPE, if (f[2] == "restaurant") "Estimated restaurant recipe" else "Estimated home recipe", NutritionData.VERSION, parts, yieldG)
        }.toList()
        val all = foods + recipes
        fun keyed(key: (String) -> String) = buildMap<String, MutableList<FoodRecord>> {
            all.forEach { r -> (r.aliases + r.name + r.name.substringBefore(" (")).map(key).toSet().forEach { if (it.isNotEmpty()) getOrPut(it) { mutableListOf() }.add(r) } }
        }
        return Data(all, keyed(::normal), keyed(::folded), all.associateBy { it.id })
    }
    private fun String.num() = toDoubleOrNull()
    private fun portions(text: String) = pairs(text).mapNotNull { p -> p.substringAfterLast('=').toDoubleOrNull()?.let { Portion(p.substringBeforeLast('='), it) } }

    /** Lower case, with punctuation removed. Tamil vowel signs aren't letters to the platform, so everything beyond ASCII is kept. */
    fun normal(text: String): String {
        val out = StringBuilder(); var gap = false
        for (c in text.lowercase()) if (c in 'a'..'z' || c in '0'..'9' || (c.code > 127 && !c.isWhitespace())) { if (gap && out.isNotEmpty()) out.append(' '); gap = false; out.append(c) } else gap = true
        return out.toString()
    }
    /** Brings common transliterations together: dosai and dosa, vadai and vada, chappathi and chapati, poori and puri. */
    internal fun folded(text: String): String = normal(text).split(' ').joinToString(" ") { w ->
        if (w.any { it.code > 127 }) w else w.replace("zh", "l").replace("th", "t").replace("dh", "d").replace("bh", "b").replace("ee", "i").replace("oo", "u").replace("w", "v")
            .let { s -> s.filterIndexed { i, c -> i == 0 || s[i - 1] != c } }.let { if (it.length > 4 && it.endsWith("ai")) it.dropLast(1) else it }
            .let { if (it.length > 4 && it.endsWith("s")) it.dropLast(1) else it }
    }

    /** Prefers measured data over our own recipes, cooked food over raw, and home versions over restaurant ones. */
    private fun best(found: List<FoodRecord>, cooked: Boolean, restaurant: Boolean): FoodRecord? = found.minByOrNull { r ->
        (if (r.source == ValueSource.DATABASE) 0 else 1) + (if (cooked && r.state == "raw") 4 else 0) + (if (r.id.endsWith("@restaurant") != restaurant) 2 else 0)
    }
    /**
     * Finds the food with exactly this name or alias, allowing for spelling. Anything less certain returns null:
     * a wrong food is worse than none.
     */
    fun match(names: List<String>, preparation: String? = null): FoodRecord? {
        val how = normal(preparation.orEmpty()); val cooked = how != "raw"; val restaurant = "restaurant" in how
        for (name in names) {
            val hits = data.exact[normal(name)] ?: data.folded[folded(name)] ?: continue
            best(hits, cooked, restaurant)?.let { return it }
        }
        return null
    }
    /** Every word must appear at the start of a word in the name or an alias. */
    fun search(query: String, limit: Int = 30): List<FoodRecord> = search(query, data.all, limit)
    internal fun search(query: String, among: List<FoodRecord>, limit: Int): List<FoodRecord> {
        val plain = normal(query); if (plain.isEmpty()) return emptyList()
        val words = folded(query).split(' ')
        return among.mapNotNull { r ->
            val score = (listOf(r.name) + r.aliases).mapNotNull { text ->
                val n = normal(text)
                if (n == plain) return@mapNotNull 0
                val have = folded(text).split(' ')
                if (words.all { w -> have.any { it.startsWith(w) } }) (if (n.startsWith(plain)) 10 else 20) + minOf(have.size, 9) else null
            }.minOrNull()
            score?.let { r to it + (if (r.source == ValueSource.RECIPE) 1 else 0) }
        }.sortedWith(compareBy({ it.second }, { it.first.name.length })).take(limit).map { it.first }
    }
}

/** What the picture analysis said about one food, before any calculation. */
@Serializable data class SeenFood(
    val name: String, val portion: String = "", val kcal: Int, val low: Int? = null, val high: Int? = null,
    val quantity: Double? = null, val unit: String? = null, val grams: Double? = null, val gramsLow: Double? = null, val gramsHigh: Double? = null,
    val preparation: String? = null, val matches: List<String> = emptyList(),
    val portionUncertainty: String? = null, val ingredientUncertainty: String? = null, val nutrients: Nutrients = Nutrients()
)

object NutritionEngine {
    private val ml = setOf("ml", "milliliter", "milliliters", "millilitre", "millilitres")
    fun unitKey(unit: String?): String = FoodIndex.normal(unit.orEmpty()).let { if (it.length > 3 && it.endsWith("s")) it.dropLast(1) else it }

    /** Weight of a household measure of this food: the user's own first, then what the source states. */
    fun measureGrams(record: FoodRecord, unit: String?, memory: FoodMemory): Double? {
        val key = unitKey(unit); if (key.isEmpty()) return null
        if (key == "g" || key == "gram" || key in ml) return 1.0
        memory.measures[key]?.let { return it }
        // "1 cup" also matches "1 cup, cooked", but never "1/2 cup".
        val food = unitKey(record.name.substringBefore(','))
        return record.portions.firstOrNull { p ->
            val label = p.label.trim(); label.startsWith("1 ") && unitKey(label.drop(2).substringBefore(',').substringBefore('(').trim()).let { it == key || (key == "piece" && (it == food || it == "item" || it == "medium")) }
        }?.grams
    }

    /** Works out one recognised food. Falls back to the clearly labelled AI estimate rather than to a doubtful match. */
    fun item(seen: SeenFood, memory: FoodMemory): FoodItem {
        val names = listOf(seen.name) + seen.matches
        val record = memory.match(names) ?: FoodIndex.match(names, seen.preparation)
        val ai = FoodItem(name = seen.name, grams = seen.grams, quantity = seen.quantity, unit = seen.unit, preparation = seen.preparation, source = ValueSource.AI,
            direct = seen.nutrients.copy(kcal = seen.kcal.toDouble()), low = seen.low, high = seen.high)
        if (record?.per100?.kcal == null) return ai
        val usual = memory.portionFor(record.id, seen.unit)
        val quantity = seen.quantity ?: 1.0
        // "ml" without an amount says nothing about how much there was.
        val bare = seen.quantity == null && unitKey(seen.unit).let { it == "g" || it == "gram" || it in ml }
        val grams = usual?.let { it.grams * quantity } ?: seen.grams ?: if (bare) null else measureGrams(record, seen.unit, memory)?.let { it * quantity }
        if (grams == null || grams <= 0 || grams > 5000) return ai
        val kcal = record.per100.kcal * grams / 100
        // A very different energy density means the match is probably wrong, for example dry against cooked rice.
        val density = seen.grams?.takeIf { it > 0 }?.let { seen.kcal / it * 100 }
        val own = record.source == ValueSource.USER
        if (!own && density != null && density >= 15 && record.per100.kcal / density !in 0.4..2.5) return ai
        // The same check when the weight came from a household measure.
        if (!own && usual == null && seen.grams == null && seen.kcal >= 15 && kcal / seen.kcal !in 0.4..2.5) return ai
        var low = seen.gramsLow?.takeIf { usual == null }?.let { record.per100.kcal * it / 100 } ?: kcal
        var high = seen.gramsHigh?.takeIf { usual == null }?.let { record.per100.kcal * it / 100 } ?: kcal
        if (!own && seen.ingredientUncertainty in setOf("medium", "high")) { seen.low?.let { low = minOf(low, it.toDouble()) }; seen.high?.let { high = maxOf(high, it.toDouble()) } }
        val known = low < kcal || high > kcal
        return FoodItem(name = seen.name, grams = round1(grams), quantity = seen.quantity, unit = seen.unit, preparation = seen.preparation, foodId = record.id,
            dataVersion = record.version, source = if (own) ValueSource.RECIPE else record.source, per100 = record.per100,
            low = if (known) minOf(low, kcal).roundToInt() else null, high = if (known) maxOf(high, kcal).roundToInt() else null, usualPortion = usual?.name)
    }
    fun fromRecord(record: FoodRecord, grams: Double, name: String = record.name): FoodItem {
        require(grams.isFinite() && grams in 0.1..5000.0) { "Enter a weight from 0.1 to 5000 g." }
        return FoodItem(name = name.take(80), grams = grams, foodId = record.id, dataVersion = record.version, source = if (record.source == ValueSource.USER) ValueSource.RECIPE else record.source, per100 = record.per100)
    }
    fun round1(v: Double) = kotlin.math.round(v * 10) / 10

    /** Macros that don't fit in the weight or the energy are a sign of a misread label. */
    fun labelProblem(n: Nutrients): String? {
        val macros = listOfNotNull(n.protein, n.carbs, n.fat).sum()
        val energy = if (n.protein != null && n.carbs != null && n.fat != null) n.protein * 4 + n.carbs * 4 + n.fat * 9 else null
        return when {
            !n.valid -> "One of the values is out of range."
            macros > 105 -> "Protein, carbohydrates and fat add up to more than the food weighs."
            n.sugar != null && n.carbs != null && n.sugar > n.carbs + 0.5 -> "Sugar is higher than carbohydrates."
            n.satFat != null && n.fat != null && n.satFat > n.fat + 0.5 -> "Saturated fat is higher than fat."
            n.kcal != null && energy != null && abs(energy - n.kcal) > maxOf(60.0, n.kcal * .35) -> "The calories don't fit the protein, carbohydrates and fat."
            else -> null
        }
    }
}

/** Room for a future recognition model on the phone. Nothing is bundled today, and the app says so. */
interface LocalFoodRecognizer {
    val available: Boolean
    /** The model's name for the entry's record, for example "on-device model 1". */
    val name: String
    suspend fun recognise(photo: String): List<SeenFood>?
}
object NoLocalRecognizer : LocalFoodRecognizer {
    override val available = false
    override val name = "none"
    override suspend fun recognise(photo: String): List<SeenFood>? = null
}
