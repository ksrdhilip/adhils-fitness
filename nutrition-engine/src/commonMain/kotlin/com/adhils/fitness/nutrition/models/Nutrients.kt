package com.adhils.fitness.nutrition.models

import kotlinx.serialization.Serializable

enum class NutrientUnit(val symbol: String) { KCAL("kcal"), G("g"), MG("mg"), UG("µg") }

/** [code] is the stable USDA nutrient number and the key stored in catalogue databases. Never renumber. */
enum class Nutrient(val code: Int, val label: String, val unit: NutrientUnit) {
    ENERGY(208, "Calories", NutrientUnit.KCAL),
    PROTEIN(203, "Protein", NutrientUnit.G),
    /** Total carbohydrate including fibre ("by difference"). EU-style labels are converted on import. */
    CARBOHYDRATE(205, "Carbohydrates", NutrientUnit.G),
    FAT(204, "Fat", NutrientUnit.G),
    FIBER(291, "Fiber", NutrientUnit.G),
    SUGAR(269, "Total sugar", NutrientUnit.G),
    ADDED_SUGAR(539, "Added sugar", NutrientUnit.G),
    SUGAR_ALCOHOL(299, "Sugar alcohol", NutrientUnit.G),
    SATURATED_FAT(606, "Saturated fat", NutrientUnit.G),
    MONOUNSATURATED_FAT(645, "Monounsaturated fat", NutrientUnit.G),
    POLYUNSATURATED_FAT(646, "Polyunsaturated fat", NutrientUnit.G),
    TRANS_FAT(605, "Trans fat", NutrientUnit.G),
    CHOLESTEROL(601, "Cholesterol", NutrientUnit.MG),
    SODIUM(307, "Sodium", NutrientUnit.MG),
    POTASSIUM(306, "Potassium", NutrientUnit.MG),
    CALCIUM(301, "Calcium", NutrientUnit.MG),
    IRON(303, "Iron", NutrientUnit.MG),
    MAGNESIUM(304, "Magnesium", NutrientUnit.MG),
    PHOSPHORUS(305, "Phosphorus", NutrientUnit.MG),
    ZINC(309, "Zinc", NutrientUnit.MG),
    COPPER(312, "Copper", NutrientUnit.MG),
    MANGANESE(315, "Manganese", NutrientUnit.MG),
    SELENIUM(317, "Selenium", NutrientUnit.UG),
    VITAMIN_A(320, "Vitamin A (RAE)", NutrientUnit.UG),
    VITAMIN_C(401, "Vitamin C", NutrientUnit.MG),
    VITAMIN_D(328, "Vitamin D", NutrientUnit.UG),
    VITAMIN_E(323, "Vitamin E", NutrientUnit.MG),
    VITAMIN_K(430, "Vitamin K", NutrientUnit.UG),
    THIAMIN(404, "Thiamin (B1)", NutrientUnit.MG),
    RIBOFLAVIN(405, "Riboflavin (B2)", NutrientUnit.MG),
    NIACIN(406, "Niacin (B3)", NutrientUnit.MG),
    VITAMIN_B6(415, "Vitamin B6", NutrientUnit.MG),
    FOLATE(435, "Folate (DFE)", NutrientUnit.UG),
    VITAMIN_B12(418, "Vitamin B12", NutrientUnit.UG),
    CHOLINE(421, "Choline", NutrientUnit.MG),
    CAFFEINE(262, "Caffeine", NutrientUnit.MG),
    ALCOHOL(221, "Alcohol", NutrientUnit.G),
    WATER(255, "Water", NutrientUnit.G);

    companion object {
        val primary: List<Nutrient> = listOf(ENERGY, PROTEIN, CARBOHYDRATE, FAT, FIBER)
        private val byCode = entries.associateBy { it.code }
        fun fromCode(code: Int): Nutrient? = byCode[code]
    }
}

/** Where a number came from. An unknown value has no entry at all, so it cannot be mistaken for zero. */
enum class ValueKind(val estimated: Boolean) {
    VERIFIED_DATABASE(false),
    MANUFACTURER_LABEL(false),
    RECIPE_CALCULATION(true),
    AI_ESTIMATE(true),
    USER_ENTERED(false),
    USER_CORRECTED(false),
    /** Computed from other known values of the same food, for example energy from macros. */
    DERIVED(true),
}

/** [source] is a food uid such as `usda-sr:168878`, kept per nutrient because one food may mix sources. */
@Serializable
data class NutrientAmount(
    val amount: Double,
    val kind: ValueKind,
    val source: String? = null,
    /** True when part of the food could not be counted, so the real amount is higher. */
    val lowerLimit: Boolean = false,
) {
    init { require(amount.isFinite() && amount >= 0.0) { "Nutrient amounts must be finite and non-negative" } }
}

@Serializable
data class NutrientProfile(val values: Map<Nutrient, NutrientAmount> = emptyMap()) {
    /** Null means unknown. Callers must not replace it with zero. */
    operator fun get(nutrient: Nutrient): Double? = values[nutrient]?.amount
    fun isKnown(nutrient: Nutrient): Boolean = nutrient in values
    val missingPrimary: List<Nutrient> get() = Nutrient.primary.filterNot { it in values }
    val hasEstimates: Boolean get() = values.values.any { it.kind.estimated }

    /** Mono plus poly, only when both are known. */
    val unsaturatedFat: Double? get() {
        val mono = this[Nutrient.MONOUNSATURATED_FAT] ?: return null
        val poly = this[Nutrient.POLYUNSATURATED_FAT] ?: return null
        return mono + poly
    }

    fun scaled(factor: Double): NutrientProfile {
        require(factor.isFinite() && factor >= 0.0) { "Scale factor must be finite and non-negative" }
        return NutrientProfile(values.mapValues { (_, v) -> v.copy(amount = v.amount * factor) })
    }

    /** Values in [corrections] win. Everything else keeps its own provenance. */
    fun withOverrides(corrections: Map<Nutrient, Double>, kind: ValueKind = ValueKind.USER_CORRECTED): NutrientProfile =
        NutrientProfile(values + corrections.mapValues { NutrientAmount(it.value, kind) })

    /** Fills gaps only. Known values are never replaced. */
    fun filledFrom(other: NutrientProfile): NutrientProfile = NutrientProfile(other.values + values)

    companion object {
        fun of(kind: ValueKind, source: String?, vararg amounts: Pair<Nutrient, Double>): NutrientProfile =
            NutrientProfile(amounts.associate { it.first to NutrientAmount(it.second, kind, source) })
    }
}

/** A sum that remembers what it could not include. */
@Serializable
data class NutrientTotal(
    val knownAmount: Double,
    val contributors: Int,
    /** Items that did not report it, or reported only a lower limit. */
    val missing: Int,
    val estimated: Boolean,
) {
    val complete: Boolean get() = missing == 0
}

@Serializable
data class NutritionTotals(val values: Map<Nutrient, NutrientTotal> = emptyMap(), val itemCount: Int = 0) {
    /** Sum of the known part, or null when no item reported this nutrient. */
    operator fun get(nutrient: Nutrient): Double? = values[nutrient]?.knownAmount

    /** Share of items that fully reported this nutrient, 0..1. An empty total counts as complete. */
    fun completeness(nutrient: Nutrient): Double =
        if (itemCount == 0) 1.0 else (itemCount - (values[nutrient]?.missing ?: itemCount)).toDouble() / itemCount
}
