package com.adhils.fitness.nutrition.personalization

import com.adhils.fitness.nutrition.aggregation.LoggedMeal
import com.adhils.fitness.nutrition.aggregation.MealType
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.recipes.Recipe
import kotlinx.serialization.Serializable

@Serializable
data class SavedMealItem(val name: String, val nutrition: NutrientProfile, val grams: Double? = null, val foodUid: String? = null)

/** "My usual breakfast". Values are snapshots, so logging it again gives what the user saved. */
@Serializable
data class SavedMeal(
    val id: String,
    val name: String,
    val items: List<SavedMealItem>,
    val type: MealType? = null,
    val favorite: Boolean = false,
)

enum class RuleMode { SUGGEST, APPLY }

/**
 * "My usual rice bowl is 220 g." It is tied to one dish name, one vessel and a weight range around the
 * portion that was corrected, so it does not touch every other bowl of rice.
 */
@Serializable
data class PortionRule(
    val id: String,
    val dishKey: String,
    val displayName: String,
    /** Weight of one [unit]. Two bowls count twice. */
    val grams: Double,
    val observedGrams: Double? = null,
    val unit: MeasureUnit? = null,
    val mode: RuleMode = RuleMode.SUGGEST,
) {
    init {
        require(dishKey.isNotBlank())
        require(grams.isFinite() && grams in 0.1..20_000.0) { "Portion is out of range" }
    }

    /** [estimatedGrams] is for one unit. */
    fun fits(key: String, unit: MeasureUnit?, estimatedGrams: Double?): Boolean {
        if (key != dishKey) return false
        if (this.unit != null && unit != null && this.unit != unit) return false
        if (observedGrams != null && estimatedGrams != null) return estimatedGrams in observedGrams * 0.6..observedGrams * 1.67
        // Without a weight to compare, the vessel must be the same one.
        return this.unit != null && this.unit == unit
    }
}

/** The user said "when you see X, it is my Y". Points at a catalogue food or a personal recipe. */
@Serializable
data class NameRule(
    val id: String,
    val dishKey: String,
    val foodUid: String? = null,
    val recipeId: String? = null,
    val mode: RuleMode = RuleMode.APPLY,
) {
    init { require((foodUid == null) != (recipeId == null)) { "Choose a food or a recipe" } }
}

@Serializable
data class MealSuggestion(val entryId: String, val name: String, val timesLogged: Int, val similarity: Double)

/** Everything a home server needs to restore one profile. Contains no other profile's data. */
@Serializable
data class PersonalExport(
    val formatVersion: Int = 1,
    val profileId: String,
    val exportedAt: Long,
    val recipes: List<Recipe> = emptyList(),
    val documents: List<PersonalDocument> = emptyList(),
    val history: List<LoggedMeal> = emptyList(),
)

/** [json] null marks a deletion, so that a deleted preference does not come back from another device. */
@Serializable
data class PersonalDocument(val kind: String, val id: String, val updatedAt: Long, val json: String?)
