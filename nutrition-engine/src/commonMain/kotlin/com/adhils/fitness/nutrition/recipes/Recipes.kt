package com.adhils.fitness.nutrition.recipes

import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import com.adhils.fitness.nutrition.nutrition.NutritionInputException
import kotlinx.serialization.Serializable

/**
 * [per100g] is a snapshot, so a catalogue update cannot change a saved recipe version.
 * [edible] removes bones and peel. [uptake] is the share eaten of frying oil, marinade or a drained liquid.
 */
@Serializable
data class RecipeIngredient(
    val name: String,
    val grams: Double,
    val per100g: NutrientProfile,
    val foodUid: String? = null,
    val edible: Double = 1.0,
    val uptake: Double = 1.0,
    val retention: Map<Nutrient, Double> = emptyMap(),
    val excluded: Boolean = false,
) {
    init {
        require(grams.isFinite() && grams in 0.0..NutritionCalculator.MAX_AMOUNT) { "Ingredient weight is out of range" }
        require(edible in 0.0..1.0 && uptake in 0.0..1.0) { "Edible share and uptake must be between 0 and 1" }
    }
    val consumedGrams: Double get() = if (excluded) 0.0 else grams * edible * uptake

    companion object {
        fun from(food: Food, grams: Double, name: String = food.name): RecipeIngredient {
            val profile = if (food.basis == NutritionBasis.PER_100_G) food.nutrition
            else NutritionCalculator.forGrams(food, 100.0)
            return RecipeIngredient(name, grams, profile, food.uid)
        }

        /** Plain water: known zeros, not missing values. */
        fun water(grams: Double) = RecipeIngredient("Water", grams, waterProfile, "builtin:water")

        private val waterProfile = NutrientProfile(Nutrient.entries.associateWith {
            NutrientAmount(if (it == Nutrient.WATER) 100.0 else 0.0, ValueKind.VERIFIED_DATABASE, "builtin:water")
        })
    }
}

/** Immutable. Editing produces a new version, and logged meals keep the version they used. */
@Serializable
data class Recipe(
    val id: String,
    val name: String,
    val ingredients: List<RecipeIngredient>,
    val version: Int = 1,
    val servings: Double? = null,
    /** Weighed finished dish. Null means unknown, and per-100 g values are then an approximation. */
    val cookedWeightGrams: Double? = null,
    val variation: String? = null,
    val favorite: Boolean = false,
    val aliases: List<String> = emptyList(),
) {
    init {
        require(name.isNotBlank() && name.length <= 200) { "A recipe needs a name" }
        require(ingredients.size <= 200) { "Too many ingredients" }
        require(version >= 1)
        require(servings == null || servings.isFinite() && servings > 0.0) { "Servings must be positive" }
        require(cookedWeightGrams == null || cookedWeightGrams.isFinite() && cookedWeightGrams > 0.0) { "Cooked weight must be positive" }
    }

    private fun edited(ingredients: List<RecipeIngredient> = this.ingredients, cooked: Double? = null) =
        copy(ingredients = ingredients, version = version + 1, cookedWeightGrams = cooked)

    /** The old cooked weight no longer describes the dish, so it is cleared unless a new one is given. */
    fun withIngredients(ingredients: List<RecipeIngredient>, cookedWeightGrams: Double? = null) = edited(ingredients, cookedWeightGrams)

    fun substitute(index: Int, replacement: RecipeIngredient, cookedWeightGrams: Double? = null) =
        edited(ingredients.mapIndexed { i, x -> if (i == index) replacement else x }, cookedWeightGrams)

    fun exclude(index: Int, cookedWeightGrams: Double? = null) =
        edited(ingredients.mapIndexed { i, x -> if (i == index) x.copy(excluded = true) else x }, cookedWeightGrams)

    /** For "less oil" or "extra ghee". The cooked weight moves with the change because fat does not evaporate. */
    fun adjustGrams(index: Int, grams: Double): Recipe {
        val old = ingredients[index]
        val new = old.copy(grams = grams)
        val cooked = cookedWeightGrams?.plus(new.consumedGrams - old.consumedGrams)?.takeIf { it > 0 }
        return edited(ingredients.mapIndexed { i, x -> if (i == index) new else x }, cooked)
    }

    fun scaled(factor: Double): Recipe {
        require(factor.isFinite() && factor > 0.0) { "Scale must be positive" }
        return copy(ingredients = ingredients.map { it.copy(grams = it.grams * factor) }, version = version + 1,
            servings = servings?.times(factor), cookedWeightGrams = cookedWeightGrams?.times(factor))
    }

    fun duplicate(newId: String, newName: String = "$name copy") = copy(id = newId, name = newName, version = 1, favorite = false)
}

data class RecipeNutrition(
    val total: NutrientProfile,
    /** Known sums with their gaps, for showing partial values. */
    val totals: NutritionTotals,
    val finishedGrams: Double,
    /** True when no cooked weight was given and the ingredient weight was used instead. */
    val yieldAssumed: Boolean,
    val per100g: NutrientProfile,
    val perServing: NutrientProfile?,
    val gramsPerServing: Double?,
)

object RecipeCalculator {
    fun calculate(recipe: Recipe, source: String = "recipe:${recipe.id}@${recipe.version}"): RecipeNutrition {
        val used = recipe.ingredients.filter { !it.excluded && it.consumedGrams > 0.0 }
        if (used.isEmpty()) throw NutritionInputException("The recipe has no ingredients")
        val parts = used.map {
            NutritionCalculator.withRetention(it.per100g.scaled(it.consumedGrams / 100.0), it.retention)
        }
        val total = NutritionCalculator.combineStrict(parts, ValueKind.RECIPE_CALCULATION, source)
        val inputWeight = used.sumOf { it.consumedGrams }
        val finished = recipe.cookedWeightGrams ?: inputWeight
        return RecipeNutrition(
            total = total,
            totals = NutritionCalculator.sum(parts),
            finishedGrams = finished,
            yieldAssumed = recipe.cookedWeightGrams == null,
            per100g = total.scaled(100.0 / finished),
            perServing = recipe.servings?.let { total.scaled(1.0 / it) },
            gramsPerServing = recipe.servings?.let { finished / it },
        )
    }

    /** Exposes a recipe as a food, so matching, portions and logging need no special case. */
    fun toFood(recipe: Recipe, provider: String = "personal"): Food {
        val n = calculate(recipe)
        return Food(
            uid = "recipe:${recipe.id}@${recipe.version}",
            name = recipe.name,
            nutrition = n.per100g,
            provider = provider,
            providerRecordId = recipe.id,
            providerVersion = recipe.version.toString(),
            state = PhysicalState.READY_TO_EAT,
            portions = listOfNotNull(n.gramsPerServing?.let {
                FoodPortion(MeasureUnit.SERVING, it, "1 serving", estimated = n.yieldAssumed)
            }),
            components = recipe.ingredients.filter { it.consumedGrams > 0 }
                .map { FoodComponent(it.name, it.consumedGrams / n.finishedGrams * 100.0, it.foodUid) },
            quality = DataQuality.RECIPE_ESTIMATE,
        )
    }

    /** Weight of raw food that produces [cookedGrams], for a stated [cookedPerRaw] yield. */
    fun rawFromCooked(cookedGrams: Double, cookedPerRaw: Double): Double {
        NutritionCalculator.checkAmount(cookedGrams, "cooked weight")
        require(cookedPerRaw.isFinite() && cookedPerRaw > 0.0) { "Yield must be positive" }
        return cookedGrams / cookedPerRaw
    }
}
