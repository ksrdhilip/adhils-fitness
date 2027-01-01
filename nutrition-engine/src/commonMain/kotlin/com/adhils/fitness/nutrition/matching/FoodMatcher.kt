package com.adhils.fitness.nutrition.matching

import com.adhils.fitness.nutrition.database.FoodCatalog
import com.adhils.fitness.nutrition.models.*
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max

enum class MatchMethod {
    USER_SELECTED, PERSONAL_RECIPE, BARCODE, EXACT_NAME, ALIAS, TRANSLITERATION, TEXT_SEARCH,
    INGREDIENTS, AI_ESTIMATE, MANUAL, NONE,
}

enum class MatchWarning {
    /** No record for the brand. The values are for a generic version. */
    GENERIC_FOR_BRAND,
    /** The record does not say how the food was cooked. */
    PREPARATION_UNCONFIRMED,
    /** At least one word was corrected for spelling. */
    SPELLING_CORRECTED,
    /** Another record fits about as well and has clearly different calories. */
    AMBIGUOUS,
    /** The record mentions something the query did not. */
    EXTRA_DESCRIPTION,
}

data class FoodQuery(
    val name: String,
    val alternateNames: List<String> = emptyList(),
    val preparation: String? = null,
    val state: PhysicalState = PhysicalState.UNKNOWN,
    val brand: String? = null,
    val barcode: String? = null,
    val foodUid: String? = null,
    /** True for meals and photos: an unstated state then means cooked or ready to eat, never raw meat or dry rice. */
    val asEaten: Boolean = true,
)

data class ScoredFood(val food: Food, val score: Double, val method: MatchMethod, val warnings: Set<MatchWarning> = emptySet())

@Serializable
data class FoodAlternative(val foodUid: String, val name: String, val kcalPer100: Double?, val score: Double)

data class MatchResult(val best: ScoredFood?, val alternatives: List<FoodAlternative>)

/**
 * Precision comes before coverage. Below [acceptScore] the result is "no match" with optional
 * suggestions, because an unrelated record is worse than a labelled estimate.
 */
class FoodMatcher(
    private val catalog: FoodCatalog,
    private val acceptScore: Double = 0.80,
    private val suggestScore: Double = 0.40,
) {
    fun match(query: FoodQuery): MatchResult {
        query.foodUid?.let { uid -> catalog.byUid(uid)?.let { return sure(it, MatchMethod.USER_SELECTED) } }
        query.barcode?.let(Gtin::normalize)?.let { code -> catalog.byBarcode(code)?.let { return sure(it, MatchMethod.BARCODE) } }

        val names = (listOf(query.name) + query.alternateNames).map { it.trim() }.filter { it.isNotEmpty() && it.length <= 300 }.distinct().take(8)
        if (names.isEmpty()) return MatchResult(null, emptyList())
        for (name in names) byKey(name, query)?.let { hit -> return MatchResult(hit, suggestions(names, query, hit.food)) }

        val ranked = names.flatMap { search(it, query) }.sortedWith(order).distinctBy { it.food.uid }
        val top = ranked.firstOrNull()?.takeIf { it.score >= acceptScore }
        val best = top?.let { t ->
            val rival = ranked.drop(1).firstOrNull { t.score - it.score <= 0.03 && differs(t.food, it.food) }
            val full = catalog.byUid(t.food.uid) ?: t.food
            t.copy(food = full, warnings = if (rival != null) t.warnings + MatchWarning.AMBIGUOUS else t.warnings)
        }
        return MatchResult(best, alternatives(ranked, best?.food))
    }

    /** For a search box. Raw foods are included and nothing is hidden for being uncertain. */
    fun search(text: String, limit: Int = 25): List<ScoredFood> {
        val query = FoodQuery(text, asEaten = false)
        val exact = listOfNotNull(byKey(text, query))
        return (exact + search(text, query)).distinctBy { it.food.uid }.filter { it.score >= 0.25 }.take(limit)
    }

    private fun sure(food: Food, method: MatchMethod) = MatchResult(ScoredFood(food, 1.0, method), emptyList())

    /** Exact names, aliases, then transliteration. Each hit must still agree on state and cooking method. */
    private fun byKey(name: String, query: FoodQuery): ScoredFood? {
        val key = TextNormalizer.normalize(name)
        if (key.isEmpty()) return null
        val prep = query.preparation?.let(TextNormalizer::normalize)?.ifEmpty { null }
        val brand = query.brand?.let(TextNormalizer::normalize)?.ifEmpty { null }
        val keys = listOfNotNull(
            brand?.let { "$it $key" },
            prep?.let { "$it $key" }, prep?.let { "$key $it" },
            when (query.state) { PhysicalState.RAW -> "raw $key"; PhysicalState.COOKED -> "cooked $key"; PhysicalState.DRY -> "dry $key"; else -> null },
            key, stripSize(key),
        ).distinct()
        // "Tamarind rice (puliyodarai)": the part in brackets is another name unless it adds something.
        val outside = name.substringBefore('(').takeIf { '(' in name && "with" !in name.substringAfter('(').lowercase() }
            ?.let(TextNormalizer::normalize)?.ifEmpty { null }
        val relaxed = (listOfNotNull(outside?.let { it to MatchWarning.EXTRA_DESCRIPTION }) + relaxedKeys(stripSize(key), prep)).filterNot { it.first in keys }
        val asked = FoodTraits.of(name, query.preparation, query.state)
        for (k in keys) {
            fun accept(food: Food, method: MatchMethod, score: Double): ScoredFood? {
                val verdict = compare(asked, food, query)
                return if (verdict.rejected || verdict.conflict) null else ScoredFood(food, score, method, verdict.warnings)
            }
            catalog.byAlias(k).firstNotNullOfOrNull { accept(it.food, MatchMethod.ALIAS, 0.98) }?.let { return it }
            catalog.byName(k).firstNotNullOfOrNull { accept(it, MatchMethod.EXACT_NAME, 1.0) }?.let { return it }
        }
        for ((k, warning) in relaxed) catalog.byAlias(k).forEach { hit ->
            val verdict = compare(asked, hit.food, query)
            if (!verdict.rejected && !verdict.conflict) return ScoredFood(hit.food, 0.9, MatchMethod.ALIAS, verdict.warnings + warning)
        }
        if (key.any { it.code >= 0x250 } || key.length < 4) return null
        val sound = TextNormalizer.transliterationKey(key)
        if (sound.length < 3) return null
        val hits = catalog.byTransliteration(sound)
        // Two foods sharing a coarse key means the key cannot decide.
        if (hits.distinctBy { it.food.uid }.size != 1) return null
        // Short names share sounds by chance: "aval" is rice flakes, not "aavalu" (mustard).
        val near = if (key.length < 6) 1 else 2
        if (hits.none { TextNormalizer.editDistance(key, TextNormalizer.normalize(it.alias), near) <= near }) return null
        val verdict = compare(asked, hits[0].food, query)
        return if (verdict.rejected || verdict.conflict) null
        else ScoredFood(hits[0].food, 0.9, MatchMethod.TRANSLITERATION, verdict.warnings + MatchWarning.SPELLING_CORRECTED)
    }

    /**
     * The name without a garnish or a word that hardly changes the nutrition, then with spelling fixed.
     * Oil, ghee, cheese, sauce and sugar are never ignored here.
     */
    private fun relaxedKeys(key: String, prep: String?): List<Pair<String, MatchWarning>> {
        val garnish = key.substringAfter(" with ", "").replace("curry leaf", "curryleaf").split(' ').filter { it.isNotEmpty() }
        val main = if (garnish.isNotEmpty() && garnish.all { it in GARNISHES }) key.substringBefore(" with ") else key
        val core = main.split(' ').filterNot { it in HARMLESS }.joinToString(" ").ifEmpty { main }
        val simple = listOf(main, core).flatMap { k -> listOfNotNull(prep?.let { "$it $k" }, k) }.map { it to MatchWarning.EXTRA_DESCRIPTION }
        val words = core.split(' ')
        if (words.size < 2) return simple
        fun plainWord(w: String) = w.length >= 4 && w.all { it in 'a'..'z' } && w !in setOf("with", "stuffed")
        fun commonness(w: String) = catalog.termWeight(FoodTraits.canonical(w))
        val unknown = words.filter { plainWord(it) && commonness(it) == null }
        // Two or more unknown words mean an unknown dish, not a typing mistake. A word that only one or two
        // records use may itself be a misspelling in the data, so the common spelling is tried as well.
        val suspects = if (unknown.isEmpty()) words.filter { w -> plainWord(w) && commonness(w)!! > RARE } else if (unknown.size == 1) unknown else emptyList()
        return simple + suspects.flatMap { bad ->
            catalog.similarTerms(bad).filter { it != bad }.map { fix -> words.joinToString(" ") { if (it == bad) fix else it } to MatchWarning.SPELLING_CORRECTED }
        }
    }

    private fun stripSize(key: String) = key.split(' ')
        .filterNot { it in setOf("small", "medium", "large", "big", "homemade", "fresh", "hot", "plate", "bowl", "cup", "glass", "piece", "slice", "serving", "delicious", "traditional") }
        .joinToString(" ").ifEmpty { key }

    private fun search(name: String, query: FoodQuery): List<ScoredFood> {
        val brandWords = query.brand?.let { TextNormalizer.tokens(it) }.orEmpty().toSet() + brandsIn(name)
        val asked = FoodTraits.of(name, query.preparation, query.state)
        val wanted = asked.words.filterNot { it in brandWords }
        // "Stir-fry" or "grilled" alone names a method, not a food.
        if (wanted.all(FoodTraits::isMethod)) return emptyList()

        // Each asked word maps to itself, or to close spellings when the catalogue does not know it.
        val unknownWeight = 9.0
        val lookup = wanted.associateWith { w ->
            if (catalog.termWeight(w) != null) listOf(w)
            else catalog.similarTerms(w)
        }
        val weights = HashMap<String, Double>()
        fun weight(term: String) = weights.getOrPut(term) { catalog.termWeight(term) ?: unknownWeight }
        val terms = lookup.values.flatten() + brandWords.filter { catalog.termWeight(it) != null }
        if (terms.isEmpty()) return emptyList()

        val totalWeight = wanted.sumOf { w -> lookup.getValue(w).ifEmpty { listOf(w) }.minOf(::weight) }
        return catalog.candidates(terms, CANDIDATES).mapNotNull { food ->
            val traits = FoodTraits.of(food.name, food.preparation, food.state)
            val have = traits.words.toSet()
            var matched = 0.0
            var corrected = false
            val used = HashSet<String>()
            for (w in wanted) {
                val hit = lookup.getValue(w).firstOrNull { it in have } ?: continue
                used += hit
                if (hit == w) matched += weight(w) else { matched += weight(hit) * 0.85; corrected = true }
            }
            if (used.isEmpty()) return@mapNotNull null
            val coverage = (matched / totalWeight).coerceAtMost(1.0)
            val head = traits.head.ifEmpty { traits.words }
            val headWeight = head.sumOf(::weight)
            val headCoverage = if (headWeight == 0.0) 0.0 else head.filter { it in used }.sumOf(::weight) / headWeight
            // At least one word of the food itself must be named, not only a descriptor.
            if (headCoverage == 0.0) return@mapNotNull null

            val brandHit = food.brand?.let { b -> TextNormalizer.tokens(b).any { it in brandWords } } ?: false
            val verdict = compare(asked, food, query, traits, brandHit)
            if (verdict.rejected) return@mapNotNull null
            val extras = (have - used - head.toSet() - traits.transformed).size
            var score = coverage * (0.6 + 0.4 * headCoverage) - minOf(extras * 0.015, 0.12) + verdict.adjustment
            val warnings = verdict.warnings.toMutableSet()
            if (brandWords.isNotEmpty()) { if (brandHit) score += 0.05 else { score -= 0.03; warnings += MatchWarning.GENERIC_FOR_BRAND } }
            if (corrected) warnings += MatchWarning.SPELLING_CORRECTED
            // Nothing confirms the correction of a lone word: "escamole" is one letter from "escarole". Suggest it only.
            if (corrected && wanted.size == 1) score = minOf(score, acceptScore - 0.01)
            if (headCoverage < 1.0) warnings += MatchWarning.EXTRA_DESCRIPTION
            ScoredFood(food, score.coerceIn(0.0, 0.97), MatchMethod.TEXT_SEARCH, warnings)
        }.filter { it.score > 0.0 }.sortedWith(order)
    }

    /** [conflict] is a stated cooking method, fat level or brand that disagrees. A curated name cannot override it. */
    private class Verdict(val rejected: Boolean, val adjustment: Double, val warnings: Set<MatchWarning>, val conflict: Boolean = false)

    private fun compare(asked: FoodTraits, food: Food, query: FoodQuery, known: FoodTraits? = null, brandHit: Boolean? = null): Verdict {
        val have = known ?: FoodTraits.of(food.name, food.preparation, food.state)
        val warnings = mutableSetOf<MatchWarning>()
        var adjust = 0.0
        var conflict = false
        val reject = Verdict(true, 0.0, emptySet())

        val uncooked = setOf(PhysicalState.RAW, PhysicalState.DRY)
        if (asked.state in uncooked && have.state == PhysicalState.COOKED) return reject
        if (asked.state == PhysicalState.COOKED && have.state in uncooked) return reject
        // "Chicken" on a plate is not raw chicken, and "rice" is not dry rice. Produce and dairy may be raw.
        if (asked.state == PhysicalState.UNKNOWN && query.asEaten && have.state in uncooked && food.category in COOK_FIRST) return reject
        if (asked.state == PhysicalState.UNKNOWN && query.asEaten && have.state == PhysicalState.DRY) adjust -= 0.3

        if (asked.method != null && have.method != asked.method) {
            if (have.method == null) { adjust -= 0.06; warnings += MatchWarning.PREPARATION_UNCONFIRMED }
            else if (!similar(asked.method, have.method)) { adjust -= 0.3; conflict = true } else adjust -= 0.05
        } else if (asked.method == null && have.method == CookMethod.FRIED && "fried" !in have.head) adjust -= 0.06

        if (asked.sweetened != null && have.sweetened != null && asked.sweetened != have.sweetened) return reject
        if (asked.sweetened == null && have.sweetened == true) adjust -= 0.03
        if (asked.fat != null && have.fat != null && asked.fat != have.fat) { adjust -= 0.3; conflict = true }
        if (asked.fat == null && (have.fat == FatLevel.FREE || have.fat == FatLevel.REDUCED)) adjust -= 0.06

        // "Rice flour" for "rice", or "orange" for "orange juice".
        adjust -= 0.25 * (have.transformed - asked.words.toSet()).size.coerceAtMost(2)
        adjust -= 0.25 * (asked.transformed - have.words.toSet()).size.coerceAtMost(2)
        if (asked.negated.any { it in have.words }) { adjust -= 0.3; conflict = true }

        if (food.brand != null) {
            val named = brandHit ?: TextNormalizer.tokens(food.brand).any { it in TextNormalizer.tokens(query.name + " " + query.brand.orEmpty()) }
            if (!named) { adjust -= 0.3; conflict = true }
        }
        return Verdict(false, adjust, warnings, conflict)
    }

    private fun similar(a: CookMethod, b: CookMethod): Boolean {
        val groups = listOf(setOf(CookMethod.GRILLED, CookMethod.ROASTED), setOf(CookMethod.BOILED, CookMethod.STEAMED))
        return groups.any { a in it && b in it }
    }

    private fun brandsIn(name: String): Set<String> {
        val key = " ${TextNormalizer.normalize(name)} "
        return KNOWN_BRANDS.filter { " $it " in key }.flatMap { it.split(' ') }.toSet()
    }

    private fun suggestions(names: List<String>, query: FoodQuery, chosen: Food) =
        alternatives(names.take(1).flatMap { search(it, query) }, chosen)

    private fun alternatives(ranked: List<ScoredFood>, chosen: Food?) = ranked
        .filter { it.food.uid != chosen?.uid && it.score >= suggestScore }.take(5)
        .map { FoodAlternative(it.food.uid, it.food.name, it.food.nutrition[Nutrient.ENERGY], it.score) }

    private fun differs(a: Food, b: Food): Boolean {
        val x = a.nutrition[Nutrient.ENERGY] ?: return true
        val y = b.nutrition[Nutrient.ENERGY] ?: return true
        return abs(x - y) > 0.2 * max(x, y) && abs(x - y) > 15
    }

    companion object {
        private const val CANDIDATES = 120
        private const val RARE = 8.0
        private val order = compareByDescending<ScoredFood> { it.score }.thenByDescending { it.food.quality == DataQuality.SURVEY_CALCULATED }
            .thenBy { it.food.name.length }.thenBy { it.food.uid }

        /** Catalogue categories that are normally cooked before eating. Set by the database builder. */
        val COOK_FIRST = setOf("grain", "legume", "poultry", "beef", "pork", "lamb-game", "fish")

        private val GARNISHES = setOf("lemon", "lime", "wedge", "coriander", "cilantro", "parsley", "mint", "basil", "dill", "chive", "herb", "garnish", "onion", "scallion",
            "spring", "green", "red", "fresh", "chopped", "sliced", "sesame", "seed", "pepper", "chili", "garlic", "ginger", "tomato", "cucumber", "lettuce", "curryleaf", "pomegranate", "radish", "seaweed")
        private val HARMLESS = setOf("fillet", "jasmine", "yellow", "authentic", "classic", "simple", "restaurant", "style", "seasoned", "spiced", "spicy", "mild", "freshly", "soft", "fluffy", "tender", "juicy", "golden", "garnished", "leftover")
        private val KNOWN_BRANDS = listOf(
            "mcdonald", "starbuck", "subway", "chipotle", "chick fil", "taco bell", "domino", "pizza hut", "burger king", "kfc", "wendy", "popeye", "dunkin",
            "papa john", "little caesar", "arby", "five guy", "panera", "olive garden", "applebee", "denny", "nando", "greggs", "tim horton", "saravana bhavan",
        )
    }
}

/** Retail barcodes, stored as 14 digits so UPC, EAN and GTIN forms of one product agree. */
object Gtin {
    /** Null when the digits are not a valid code. UPC-E must be expanded first with [expandUpcE]. */
    fun normalize(raw: String): String? {
        val digits = raw.filterNot { it == ' ' || it == '-' }
        if (digits.any { it !in '0'..'9' } || digits.length !in setOf(8, 12, 13, 14)) return null
        val padded = digits.padStart(14, '0')
        return padded.takeIf { it.any { c -> c != '0' } && checkDigit(it.dropLast(1)) == it.last().digitToInt() }
    }

    fun expandUpcE(code: String): String? {
        if (code.length != 8 || code.any { it !in '0'..'9' } || code[0] !in '0'..'1') return null
        val d = code.substring(1, 7)
        val body = when (d[5]) {
            '0', '1', '2' -> d.substring(0, 2) + d[5] + "0000" + d.substring(2, 5)
            '3' -> d.substring(0, 3) + "00000" + d.substring(3, 5)
            '4' -> d.substring(0, 4) + "00000" + d[4]
            else -> d.substring(0, 5) + "0000" + d[5]
        }
        return normalize(code[0] + body + code[7])
    }

    private fun checkDigit(body: String): Int {
        val sum = body.reversed().mapIndexed { i, c -> c.digitToInt() * if (i % 2 == 0) 3 else 1 }.sum()
        return (10 - sum % 10) % 10
    }
}
