package com.adhils.fitness.nutrition.integration

import com.adhils.fitness.nutrition.database.FoodCatalog
import com.adhils.fitness.nutrition.matching.*
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import com.adhils.fitness.nutrition.personalization.*
import com.adhils.fitness.nutrition.portions.*
import com.adhils.fitness.nutrition.nutrition.NutritionInputException
import com.adhils.fitness.nutrition.recipes.Recipe
import com.adhils.fitness.nutrition.recipes.RecipeCalculator
import kotlin.math.max

/** The module's entry point. It works offline, and [personal] may be null for an anonymous lookup. */
class NutritionEngine(private val catalog: FoodCatalog) {
    private val matcher = FoodMatcher(catalog)

    fun search(text: String, limit: Int = 25): List<ScoredFood> = matcher.search(text, limit)
    fun food(uid: String): Food? = catalog.byUid(uid)
    fun foodByBarcode(code: String): Food? = Gtin.normalize(code)?.let(catalog::byBarcode)
    fun sources(): List<DataSource> = catalog.sources()

    fun analyze(request: RecognitionRequest, personal: ProfileNutrition): MealAnalysis {
        val (kept, merged) = withoutComponents(request)
        val messages = mutableListOf<String>()
        if (merged.isNotEmpty()) messages += "${merged.size} ingredient entries were already part of a dish"
        val items = kept.map { analyzeItem(it, personal) }
        val totals = NutritionCalculator.sum(items.map { it.nutrition })
        val status = when {
            items.any { it.nutrition[Nutrient.ENERGY] == null } -> AnalysisStatus.NEEDS_INPUT
            items.any(::incomplete) -> AnalysisStatus.PARTIAL
            else -> AnalysisStatus.COMPLETE
        }
        return MealAnalysis(request.requestId, request.mealEntryId, personal.profileId, request.mealName, items, totals, status,
            combinedRange(items), merged, catalog.version, request.sequence, messages = messages)
    }

    /** Recalculates one item after the user changes its portion. The new amount counts as the user's. */
    fun changePortion(analysis: MealAnalysis, itemId: String, quantity: Quantity, personal: ProfileNutrition): MealAnalysis = owned(analysis, personal) { edit(analysis, itemId) { item ->
        val food = item.foodUid?.let { resolveUid(it, personal) }
        if (food == null) {
            // AI-only item: its own numbers can still be scaled by weight.
            val old = item.grams
            val new = quantity.unit.exactGrams?.times(quantity.amount)
            if (old == null || old <= 0 || new == null || !new.isFinite() || new <= 0 || new > NutritionCalculator.MAX_AMOUNT) item.copy(messages = item.messages + "Enter a weight in grams to change this item")
            else item.copy(grams = new, quantity = quantity, nutrition = item.nutrition.scaled(new / old), portionSource = PortionSource.USER_WEIGHED, portionEstimated = quantity.estimated, calorieRange = null, personalization = null)
        } else when (val r = PortionResolver.resolve(quantity, food, personal.measures())) {
            is PortionResult.Unresolved -> item.copy(messages = item.messages + r.message)
            is PortionResult.Resolved -> {
                val fresh = nutritionOf(food, r.portion)
                val corrected = item.nutrition.values.filterValues { it.kind == ValueKind.USER_CORRECTED }
                val ratio = item.grams?.takeIf { it > 0 }?.let { old -> r.portion.grams?.div(old) }
                when {
                    fresh == null -> item.copy(messages = item.messages + "Enter a volume for this drink")
                    corrected.isNotEmpty() && ratio == null -> item.copy(messages = item.messages + "Your corrected values cannot be scaled. Enter them again")
                    // The user's own numbers grow and shrink with the portion instead of being replaced.
                    else -> item.copy(grams = r.portion.grams, milliliters = r.portion.milliliters, quantity = quantity,
                        nutrition = NutrientProfile(fresh.values + corrected.mapValues { it.value.copy(amount = it.value.amount * ratio!!) }),
                        status = if (corrected.isEmpty() && item.status == ItemStatus.NEEDS_INPUT) statusOf(food) else item.status,
                        portionSource = r.portion.source, portionEstimated = r.portion.estimated, calorieRange = null, personalization = null)
                }
            }
        }
    } }

    /** The user picked another food, for example one of the alternatives. */
    fun changeFood(analysis: MealAnalysis, itemId: String, foodUid: String, personal: ProfileNutrition): MealAnalysis = owned(analysis, personal) { edit(analysis, itemId) { item ->
        val food = requireNotNull(resolveUid(foodUid, personal)) { "Food not found" }
        val grams = item.grams
        val portion = if (grams != null) ResolvedPortion(grams, item.milliliters, item.portionSource, item.portionEstimated, "") else null
        item.copy(foodUid = food.uid, foodName = food.name, sourceVersion = food.providerVersion, status = statusOf(food), matchMethod = MatchMethod.USER_SELECTED, matchScore = 1.0,
            nutrition = portion?.let { nutritionOf(food, it) } ?: NutrientProfile(), ingredients = emptyList(), alternatives = emptyList(), warnings = emptySet(), calorieRange = null)
    } }

    /** Recipe ids are only unique within a profile, so an analysis may be edited by its own profile only. */
    private fun owned(a: MealAnalysis, personal: ProfileNutrition, block: () -> MealAnalysis): MealAnalysis {
        require(a.profileId == personal.profileId) { "This analysis belongs to another profile" }
        return block()
    }

    /** Typed corrections, such as calories from a menu. Other nutrients keep their source. */
    fun correctNutrition(analysis: MealAnalysis, itemId: String, values: Map<Nutrient, Double>): MealAnalysis = edit(analysis, itemId) { item ->
        item.copy(nutrition = item.nutrition.withOverrides(values), status = ItemStatus.USER_VALUE, calorieRange = null)
    }

    fun removeItem(analysis: MealAnalysis, itemId: String): MealAnalysis = refreshed(analysis.copy(items = analysis.items.filterNot { it.itemId == itemId }))

    private fun edit(a: MealAnalysis, id: String, change: (AnalyzedItem) -> AnalyzedItem): MealAnalysis {
        require(a.items.any { it.itemId == id }) { "Item not found" }
        return refreshed(a.copy(items = a.items.map { if (it.itemId == id) change(it) else it }))
    }

    private fun incomplete(i: AnalyzedItem) = i.status == ItemStatus.AI_ESTIMATE || i.missing.isNotEmpty() || i.nutrition.values.values.any { it.lowerLimit }

    private fun refreshed(a: MealAnalysis) = a.copy(totals = NutritionCalculator.sum(a.items.map { it.nutrition }), calorieRange = combinedRange(a.items), status = when {
        a.items.any { it.nutrition[Nutrient.ENERGY] == null } -> AnalysisStatus.NEEDS_INPUT
        a.items.any(::incomplete) -> AnalysisStatus.PARTIAL
        else -> AnalysisStatus.COMPLETE
    })

    private fun resolveUid(uid: String, personal: ProfileNutrition): Food? {
        if (!uid.startsWith("recipe:")) return catalog.byUid(uid)
        val id = uid.removePrefix("recipe:").substringBeforeLast('@')
        val version = uid.substringAfterLast('@', "").toIntOrNull()
        return (if (version != null) personal.recipe(id, version) else personal.recipe(id))?.let(::recipeFood)
    }

    /** Null for a stored recipe that has nothing to calculate. */
    private fun recipeFood(r: Recipe): Food? = try { RecipeCalculator.toFood(r) } catch (_: NutritionInputException) { null }

    private fun analyzeItem(raw: RecognizedItem, personal: ProfileNutrition): AnalyzedItem {
        val key = TextNormalizer.normalize(raw.name)
        val unit = raw.quantity?.unit?.takeIf { !it.isMass }
        // Rules are for one bowl, so an estimate for two bowls is compared and applied per bowl.
        fun count(r: PortionRule) = raw.quantity?.takeIf { r.unit != null && it.unit == r.unit }?.amount ?: 1.0
        val measured = raw.quantity?.estimated == false
        val rule = personal.portionRules().firstOrNull { !measured && it.fits(key, unit, raw.estimatedGrams?.div(count(it))) }
        val ruleGrams = rule?.let { it.grams * count(it) }
        val nameRule = personal.nameRule(raw.name)
        var info = rule?.let {
            val applied = it.mode == RuleMode.APPLY
            PersonalizationInfo(it.id, applied, (if (applied) "Used" else "Suggested") + " your usual portion for ${it.displayName}", raw.estimatedGrams, ruleGrams)
        }

        val match = match(raw, nameRule, personal)
        if (info == null && nameRule != null) {
            val applied = match.best?.method in setOf(MatchMethod.PERSONAL_RECIPE, MatchMethod.USER_SELECTED) && nameRule.mode == RuleMode.APPLY
            info = PersonalizationInfo(nameRule.id, applied, if (applied) "Used your saved choice for ${raw.name}" else "You have a saved choice for ${raw.name}")
        }
        val item = raw.copy(estimatedGrams = ruleGrams?.takeIf { rule.mode == RuleMode.APPLY } ?: raw.estimatedGrams)
        val personalPortion = rule?.mode == RuleMode.APPLY

        val best = match.best
        if (best != null) {
            val portion = portion(item, best.food, personal, personalPortion)
            val nutrition = portion?.let { nutritionOf(best.food, it) }
            if (portion != null && nutrition != null) {
                val messages = mutableListOf<String>()
                disagreement(raw, portion, nutrition)?.let(messages::add)
                return AnalyzedItem(raw.id, raw.name, statusOf(best.food), portion.grams, nutrition, portion.source, portion.estimated, best.method, best.score,
                    best.food.uid, best.food.name, best.food.providerVersion, raw.quantity, portion.milliliters, rangeFor(raw, best.food, personalPortion), match.alternatives,
                    // Shown for information. They are part of the dish and never added to it.
                    best.food.components.map { c -> IngredientBreakdown(c.name, portion.grams?.let { it * c.gramsPer100 / 100 }, c.foodUid, true) },
                    info, best.warnings, messages)
            }
            if (raw.aiNutrition[Nutrient.ENERGY] == null) {
                return AnalyzedItem(raw.id, raw.name, ItemStatus.NEEDS_INPUT, null, NutrientProfile(), PortionSource.UNKNOWN, true, best.method, best.score, best.food.uid, best.food.name,
                    best.food.providerVersion, raw.quantity, alternatives = match.alternatives, personalization = info, warnings = best.warnings, messages = listOf("The portion size is unknown"))
            }
        }
        fromIngredients(item, personal, info, match.alternatives, personalPortion)?.let { return it }
        return aiEstimate(raw, item, info, match.alternatives, personalPortion)
    }

    private fun match(item: RecognizedItem, rule: NameRule?, personal: ProfileNutrition): MatchResult {
        item.foodUid?.let { uid -> resolveUid(uid, personal)?.let { return MatchResult(ScoredFood(it, 1.0, MatchMethod.USER_SELECTED), emptyList()) } }
        if (rule?.mode == RuleMode.APPLY) {
            rule.recipeId?.let(personal::recipe)?.let(::recipeFood)?.let { return MatchResult(ScoredFood(it, 1.0, MatchMethod.PERSONAL_RECIPE), emptyList()) }
            rule.foodUid?.let(catalog::byUid)?.let { return MatchResult(ScoredFood(it, 1.0, MatchMethod.USER_SELECTED), emptyList()) }
        }
        val result = matcher.match(FoodQuery(item.name, item.alternateNames, item.preparation, item.state, item.brand, item.barcode))
        // A recipe that merely shares a dish name is offered. It replaces the match only after the user links the name.
        val food = personal.recipeNamed(item.name)?.let(::recipeFood) ?: return result
        return result.copy(alternatives = listOf(FoodAlternative(food.uid, "${food.name} (your recipe)", food.nutrition[Nutrient.ENERGY], 1.0)) + result.alternatives)
    }

    private fun portion(item: RecognizedItem, food: Food, personal: ProfileNutrition, personalPortion: Boolean): ResolvedPortion? {
        item.estimatedGrams?.takeIf { personalPortion }?.let { return ResolvedPortion(it, null, PortionSource.PERSONAL_RULE, false, "Your usual portion") }
        val measures = personal.measures()
        // A measured amount or a personal measure beats the AI's weight guess. A typical household size does not.
        val resolved = item.quantity?.let { PortionResolver.resolve(it, food, measures) as? PortionResult.Resolved }?.portion
        if (resolved != null && (!item.quantity.estimated || resolved.source == PortionSource.USER_MEASURE || item.estimatedGrams == null)) return resolved
        return item.estimatedGrams?.let { g ->
            val ml = food.effectiveDensity?.takeIf { food.basis == NutritionBasis.PER_100_ML }?.let { g / it }
            if (food.basis == NutritionBasis.PER_100_ML && ml == null) resolved
            else ResolvedPortion(g, ml, PortionSource.AI_ESTIMATE, true, "AI estimate")
        } ?: resolved
    }

    /** Null when a drink is known by volume only and the portion by weight only, or the reverse. */
    private fun nutritionOf(food: Food, p: ResolvedPortion): NutrientProfile? = when {
        food.basis == NutritionBasis.PER_100_ML && p.milliliters != null -> NutritionCalculator.forMilliliters(food, p.milliliters)
        p.grams != null && (food.basis == NutritionBasis.PER_100_G || food.effectiveDensity != null) -> NutritionCalculator.forGrams(food, p.grams)
        else -> null
    }

    private fun statusOf(food: Food) = if (food.quality == DataQuality.RECIPE_ESTIMATE) ItemStatus.RECIPE_ESTIMATE else ItemStatus.MATCHED

    /** Used for an unknown dish when the AI listed weighed ingredients and nearly all of them have records. */
    private fun fromIngredients(item: RecognizedItem, personal: ProfileNutrition, info: PersonalizationInfo?, alternatives: List<FoodAlternative>, personalPortion: Boolean): AnalyzedItem? {
        val weighed = item.ingredients.filter { it.grams != null }
        if (weighed.size < 2 || weighed.size != item.ingredients.size) return null
        val matches = weighed.map { it to matcher.match(FoodQuery(it.name, preparation = it.preparation)).best?.takeIf { m -> m.food.basis == NutritionBasis.PER_100_G || m.food.effectiveDensity != null } }
        val total = weighed.sumOf { it.grams!! }
        val known = matches.filter { it.second != null }.sumOf { it.first.grams!! }
        if (known < total * 0.95) return null
        val parts = matches.map { (i, m) -> m?.let { NutritionCalculator.forGrams(it.food, i.grams!!) } ?: NutrientProfile() }
        val sums = NutritionCalculator.sum(parts)
        val partial = matches.any { it.second == null }
        val profile = NutrientProfile(sums.values.filterValues { it.complete || partial && it.contributors == matches.count { m -> m.second != null } }
            .mapValues { NutrientAmount(it.value.knownAmount, ValueKind.RECIPE_CALCULATION, "ingredients", lowerLimit = partial) })
        if (!profile.isKnown(Nutrient.ENERGY)) return null
        val grams = item.estimatedGrams ?: total
        val unmatched = matches.filter { it.second == null }.map { it.first.name }
        return AnalyzedItem(item.id, item.name, ItemStatus.INGREDIENT_ESTIMATE, grams, profile.scaled(grams / total), if (personalPortion) PortionSource.PERSONAL_RULE else PortionSource.AI_ESTIMATE, !personalPortion,
            MatchMethod.INGREDIENTS, matches.mapNotNull { it.second?.score }.min(), quantity = item.quantity, calorieRange = item.calorieRange, alternatives = alternatives,
            ingredients = matches.map { (i, m) -> IngredientBreakdown(i.name, i.grams!! * grams / total, m?.food?.uid, m != null) }, personalization = info,
            messages = if (unmatched.isEmpty()) emptyList() else listOf("Not included: ${unmatched.joinToString()}"))
    }

    private fun aiEstimate(raw: RecognizedItem, item: RecognizedItem, info: PersonalizationInfo?, alternatives: List<FoodAlternative>, personalPortion: Boolean): AnalyzedItem {
        val given = NutrientProfile(raw.aiNutrition.mapValues { NutrientAmount(it.value, ValueKind.AI_ESTIMATE, "ai") })
        val complete = NutritionCalculator.withDerivedEnergy(given)
        val rescale = if (personalPortion && raw.estimatedGrams != null) item.estimatedGrams!! / raw.estimatedGrams else 1.0
        val usable = complete.isKnown(Nutrient.ENERGY)
        return AnalyzedItem(raw.id, raw.name, if (usable) ItemStatus.AI_ESTIMATE else ItemStatus.NEEDS_INPUT, item.estimatedGrams, complete.scaled(rescale),
            when { item.estimatedGrams == null -> PortionSource.UNKNOWN; personalPortion -> PortionSource.PERSONAL_RULE; else -> PortionSource.AI_ESTIMATE }, !personalPortion,
            if (usable) MatchMethod.AI_ESTIMATE else MatchMethod.NONE, quantity = raw.quantity, calorieRange = raw.calorieRange.takeIf { rescale == 1.0 }, alternatives = alternatives,
            personalization = info, messages = listOf(if (usable) "No matching record. These are AI estimates" else "No matching record. Enter the nutrition or choose a food"))
    }

    /** Only from a weight range that the AI gave. No range is invented. */
    private fun rangeFor(item: RecognizedItem, food: Food, personalPortion: Boolean): AmountRange? {
        val r = item.gramsRange?.takeIf { !personalPortion && food.basis == NutritionBasis.PER_100_G } ?: return null
        val kcal = food.nutrition[Nutrient.ENERGY] ?: return null
        return AmountRange(kcal * r.low / 100, kcal * r.high / 100)
    }

    private fun combinedRange(items: List<AnalyzedItem>): AmountRange? {
        if (items.none { it.calorieRange != null } || items.any { it.nutrition[Nutrient.ENERGY] == null }) return null
        return AmountRange(items.sumOf { it.calorieRange?.low ?: it.nutrition[Nutrient.ENERGY]!! }, items.sumOf { it.calorieRange?.high ?: it.nutrition[Nutrient.ENERGY]!! })
    }

    private fun disagreement(item: RecognizedItem, portion: ResolvedPortion, n: NutrientProfile): String? {
        val ai = item.aiNutrition[Nutrient.ENERGY] ?: return null
        val own = n[Nutrient.ENERGY] ?: return null
        if (portion.source != PortionSource.AI_ESTIMATE) return null
        return if (max(ai, own) > 2 * minOf(ai, own) && max(ai, own) - minOf(ai, own) > 75) "The AI estimate differs a lot from this record. Check the match" else null
    }

    /**
     * Removes entries already inside another entry. An explicit `componentOf` is trusted. Otherwise a dish
     * counts as duplicated only when it carries the meal's name, lists every other entry as an ingredient,
     * and weighs about as much as they do together.
     */
    private fun withoutComponents(request: RecognitionRequest): Pair<List<RecognizedItem>, List<String>> {
        val ids = request.items.map { it.id }.toSet()
        fun insideAnother(i: RecognizedItem): Boolean {
            // Follow the chain so that a loop (a in b, b in a) cannot remove both.
            val seen = mutableSetOf(i.id)
            var parent = i.componentOf
            while (parent != null) {
                if (parent !in ids || !seen.add(parent)) return false
                val next = request.items.first { it.id == parent }.componentOf
                if (next == null) return true
                parent = next
            }
            return false
        }
        val explicit = request.items.filter(::insideAnother).map { it.id }
        val rest = request.items.filter { it.id !in explicit }
        val mealKey = TextNormalizer.normalize(request.mealName)
        val dish = rest.firstOrNull { TextNormalizer.normalize(it.name) == mealKey } ?: return rest to explicit
        val others = rest - dish
        if (others.size < 2) return rest to explicit
        val dishGrams = dish.estimatedGrams ?: return rest to explicit
        val otherGrams = others.sumOf { it.estimatedGrams ?: return rest to explicit }
        val known = (dish.ingredients.map { it.name } + matcher.match(FoodQuery(dish.name, dish.alternateNames)).best?.food?.components.orEmpty().map { it.name } + dish.name)
            .flatMap { TextNormalizer.tokens(it) }.toSet()
        val allInside = others.all { o -> FoodTraits.of(o.name).head.let { head -> head.isNotEmpty() && head.all { it in known } } }
        return if (allInside && otherGrams in dishGrams * 0.75..dishGrams * 1.25) listOf(dish) to explicit + others.map { it.id } else rest to explicit
    }

    companion object { const val VERSION = "1.0.0" }
}
