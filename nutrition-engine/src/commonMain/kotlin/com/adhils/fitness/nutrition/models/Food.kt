package com.adhils.fitness.nutrition.models

import kotlinx.serialization.Serializable

enum class PhysicalState { RAW, DRY, COOKED, READY_TO_EAT, UNKNOWN }

enum class NutritionBasis { PER_100_G, PER_100_ML }

enum class DataQuality { ANALYTICAL, SURVEY_CALCULATED, LABEL, CROWD_SOURCED, RECIPE_ESTIMATE, USER, AI }

@Serializable
data class FoodPortion(
    val unit: MeasureUnit,
    /** Null only for drinks labelled by volume with an unknown weight. */
    val grams: Double?,
    val label: String,
    /** True when the weight is an assumption instead of a source measurement. */
    val estimated: Boolean = false,
    val amount: Double = 1.0,
    val milliliters: Double? = null,
) {
    init {
        require(grams != null || milliliters != null) { "A portion needs a weight or a volume" }
        require(listOfNotNull(grams, milliliters).all { it.isFinite() && it > 0.0 }) { "Portion size must be positive" }
        require(amount.isFinite() && amount > 0.0) { "Portion amount must be positive" }
    }
    val gramsPerUnit: Double? get() = grams?.div(amount)
    val millilitersPerUnit: Double? get() = milliliters?.div(amount)
}

/** A named share of a template recipe, for display and for ingredient-level questions. */
@Serializable
data class FoodComponent(val name: String, val gramsPer100: Double, val foodUid: String? = null)

@Serializable
data class Food(
    val uid: String,
    val name: String,
    val nutrition: NutrientProfile,
    val provider: String,
    val providerRecordId: String = "",
    val providerVersion: String = "",
    val basis: NutritionBasis = NutritionBasis.PER_100_G,
    val category: String? = null,
    val cuisine: String? = null,
    val state: PhysicalState = PhysicalState.UNKNOWN,
    val preparation: String? = null,
    val brand: String? = null,
    val country: String? = null,
    val barcode: String? = null,
    val densityGramsPerMl: Double? = null,
    val portions: List<FoodPortion> = emptyList(),
    val components: List<FoodComponent> = emptyList(),
    val quality: DataQuality = DataQuality.USER,
    val notes: String? = null,
) {
    /** Explicit density, else one derived from a recorded volume portion. Never a silent 1 g/ml. */
    val effectiveDensity: Double? get() = densityGramsPerMl
        ?: portions.firstOrNull { it.unit.exactMilliliters != null && it.grams != null }
            ?.let { it.gramsPerUnit!! / it.unit.exactMilliliters!! }

    val isEstimate: Boolean get() = quality == DataQuality.RECIPE_ESTIMATE || quality == DataQuality.AI
}

@Serializable
data class DataSource(
    val id: String,
    val name: String,
    val version: String,
    val license: String,
    val attribution: String,
    val url: String,
)
