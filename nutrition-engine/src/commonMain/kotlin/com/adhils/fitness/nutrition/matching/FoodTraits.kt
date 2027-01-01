package com.adhils.fitness.nutrition.matching

import com.adhils.fitness.nutrition.models.PhysicalState

enum class CookMethod { GRILLED, ROASTED, FRIED, STIR_FRIED, BOILED, STEAMED, SMOKED, CURED }
enum class FatLevel { FULL, REDUCED, FREE }

/**
 * The properties that make two similarly named foods nutritionally different.
 * [words] are content words. [negated] holds what follows "without" or "no".
 */
data class FoodTraits(
    val words: List<String>,
    val head: List<String>,
    val negated: Set<String>,
    val state: PhysicalState,
    val method: CookMethod?,
    val sweetened: Boolean?,
    val fat: FatLevel?,
    val transformed: Set<String>,
) {
    companion object {
        private val methods = mapOf(
            "grilled" to CookMethod.GRILLED, "broiled" to CookMethod.GRILLED, "barbecued" to CookMethod.GRILLED,
            "bbq" to CookMethod.GRILLED, "chargrilled" to CookMethod.GRILLED, "tandoori" to CookMethod.GRILLED,
            "roasted" to CookMethod.ROASTED, "baked" to CookMethod.ROASTED, "roast" to CookMethod.ROASTED, "rotisserie" to CookMethod.ROASTED, "toasted" to CookMethod.ROASTED,
            "fried" to CookMethod.FRIED, "deepfried" to CookMethod.FRIED, "breaded" to CookMethod.FRIED, "battered" to CookMethod.FRIED, "crispy" to CookMethod.FRIED,
            "sauteed" to CookMethod.STIR_FRIED, "stirfried" to CookMethod.STIR_FRIED,
            "boiled" to CookMethod.BOILED, "poached" to CookMethod.BOILED, "simmered" to CookMethod.BOILED, "stewed" to CookMethod.BOILED, "braised" to CookMethod.BOILED,
            "steamed" to CookMethod.STEAMED, "smoked" to CookMethod.SMOKED, "cured" to CookMethod.CURED,
        )
        /** Words that turn a food into a different product. Both sides must agree on them. */
        private val transforming = setOf(
            "flour", "powder", "powdered", "dried", "dehydrated", "juice", "oil", "syrup", "candied", "concentrate", "condensed", "evaporated",
            "babyfood", "baby", "infant", "toddler", "formula", "imitation", "substitute", "meatless", "vegetarian", "vegan", "chip", "mix", "paste", "sauce", "soup",
            "pickled", "sprouted", "extract", "bran", "starch", "peel", "skin", "leaf", "seed", "fat", "broth", "bouillon", "gravy", "jam", "jelly",
            "pie", "cake", "bread", "pudding", "ice", "frozen", "liver", "gizzard", "heart", "kidney", "tongue", "brain", "feet", "spread", "dressing", "dip",
            "puffed", "canned", "decaffeinated", "instant", "diet", "ingredient",
        )
        private val neutral = setOf(
            "cooked", "raw", "fresh", "regular", "plain", "prepared", "uncooked", "unprepared", "commercially", "homemade", "traditional", "whole", "all",
            "recipe", "kind", "not", "specified", "eaten", "further", "ready", "heat", "eat", "usda", "include", "distribution", "program",
            "broiler", "fryer", "variety", "commercial", "added", "form", "average", "piece", "hot", "cold", "warm", "small", "medium", "large", "delicious",
            "enriched", "unenriched", "meat", "only", "lean", "food",
        )
        /** USDA group words that come before the food itself. */
        private val groupHeads = setOf(
            "beverage", "snack", "candy", "nut", "spice", "cereal", "fish", "crustacean", "mollusk", "seed", "restaurant", "latino", "chinese", "italian",
            "family", "fast", "alcoholic", "vegetable", "cheese", "sauce", "soup", "oil", "bread", "game", "leavening", "agent", "sweetener", "supplement", "babyfood",
        )
        private val rawWords = setOf("raw", "uncooked", "unprepared")
        private val dryWords = setOf("dry", "dried", "flour", "powder", "powdered", "dehydrated")
        private val cookedWords = setOf("cooked", "prepared", "heated", "toasted") + methods.keys

        fun of(text: String, preparation: String? = null, knownState: PhysicalState? = null): FoodTraits {
            val joined = text.lowercase().replace("deep-fried", "deepfried").replace("deep fried", "deepfried")
                .replace("stir-fried", "stirfried").replace("stir fried", "stirfried").replace("stir-fry", "stirfried").replace("stir fry", "stirfried").replace("pan-fried", "fried").replace("char-grilled", "chargrilled")
                .replace("gluten-free", "glutenfree").replace("low fat", "lowfat").replace("low-fat", "lowfat").replace("reduced fat", "reducedfat").replace("reduced-fat", "reducedfat")
                .replace("full fat", "fullfat").replace("full-fat", "fullfat").replace("whole milk", "fullfat milk").replace("milk, whole", "milk, fullfat")
                .replace("fat free", "fatfree").replace("fat-free", "fatfree").replace("non fat", "fatfree").replace("non-fat", "fatfree").replace("nonfat", "fatfree").replace("skimmed", "fatfree").replace("skim", "fatfree")
                .replace("sugar-free", "without sugar").replace("sugar free", "without sugar").replace("no-", "no ").replace("non-", "no ")
            val negated = mutableSetOf<String>()
            val segments = joined.split(',', '(', ')', ';').map { segment ->
                val kept = mutableListOf<String>()
                var negating = false
                for (w in TextNormalizer.words(segment)) when {
                    w == "without" || w == "no" -> negating = true
                    negating && w in setOf("and", "or", "with", "but") -> negating = w == "and" || w == "or"
                    negating -> negated += w
                    else -> kept += w
                }
                kept
            }
            val prep = preparation?.let { TextNormalizer.words(it.lowercase().replace("deep-fried", "deepfried").replace("stir-fried", "stirfried").replace("pan-fried", "fried").replace("sugar-free", "without sugar")) }.orEmpty()
            val all = segments.flatten() + prep
            val set = all.toSet()

            val method = all.firstNotNullOfOrNull { methods[it] }
            val state = knownState?.takeIf { it != PhysicalState.UNKNOWN } ?: when {
                set.any { it in rawWords } -> PhysicalState.RAW
                // "Milk, dry, prepared" is no longer dry.
                set.any { it in cookedWords } -> PhysicalState.COOKED
                set.any { it in dryWords } -> PhysicalState.DRY
                else -> PhysicalState.UNKNOWN
            }
            val sweetened = when {
                "unsweetened" in set || "sugar" in negated || "sweetener" in negated -> false
                "sweetened" in set || "presweetened" in set || "sweet" in set && "potato" !in set && "corn" !in set -> true
                else -> null
            }
            val fat = when {
                "fatfree" in set -> FatLevel.FREE
                "lowfat" in set || "reducedfat" in set || "light" in set || "lite" in set || "1" in set || "2" in set -> FatLevel.REDUCED
                "fullfat" in set -> FatLevel.FULL
                else -> null
            }
            fun content(list: List<String>) = list.map { canonical(it) }
                .filter { it.isNotEmpty() && it !in neutral && TextNormalizer.tokens(it).isNotEmpty() }
            val words = content(all).distinct()
            val head = segments.map { content(it) }.filter { it.isNotEmpty() }
                .let { s -> s.firstOrNull { seg -> !seg.all { it in groupHeads } } ?: s.firstOrNull() }.orEmpty().distinct()
            return FoodTraits(words, head, negated, state, method, sweetened, fat, words.filter { it in transforming }.toSet())
        }

        /** One index word per cooking method, so "broiled" finds "grilled". */
        fun canonical(word: String): String = methods[word]?.name?.lowercase() ?: when (word) {
            "unsweetened", "sweetened", "presweetened" -> ""
            "yoghurt", "yogourt" -> "yogurt"
            "prawn" -> "shrimp"
            "chilli", "chile", "chily", "chilly" -> "chili"
            "doughnut" -> "donut"
            "omelette" -> "omelet"
            "chappatti", "chapatti", "chapathi" -> "chapati"
            "veg", "veggy", "veggie" -> "vegetable"
            "kabob", "kebap", "kabab" -> "kebab"
            "catsup" -> "ketchup"
            else -> word
        }

        private val methodTerms = CookMethod.entries.map { it.name.lowercase() }.toSet() + "fry"
        fun isMethod(term: String): Boolean = term in methodTerms

        /** Terms stored in the search index for a food. */
        fun indexTerms(name: String): List<String> = of(name).words
    }
}
