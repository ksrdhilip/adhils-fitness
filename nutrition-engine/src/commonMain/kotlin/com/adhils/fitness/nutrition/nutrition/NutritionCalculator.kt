package com.adhils.fitness.nutrition.nutrition

import com.adhils.fitness.nutrition.models.*
import kotlin.math.floor
import kotlin.math.pow

class NutritionInputException(message: String) : IllegalArgumentException(message)

object NutritionCalculator {
    const val KJ_PER_KCAL = 4.184
    /** Above this a single entry is a typo or a unit mix-up. */
    const val MAX_AMOUNT = 20_000.0

    /** nutrient per 100 g x grams / 100. Unknown nutrients stay absent. */
    fun forGrams(food: Food, grams: Double): NutrientProfile {
        checkAmount(grams, "grams")
        val basisAmount = when (food.basis) {
            NutritionBasis.PER_100_G -> grams
            NutritionBasis.PER_100_ML -> grams / (food.effectiveDensity
                ?: throw NutritionInputException("${food.name} is labelled per 100 ml and has no known density"))
        }
        return food.nutrition.scaled(basisAmount / 100.0)
    }

    fun forMilliliters(food: Food, milliliters: Double): NutrientProfile {
        checkAmount(milliliters, "milliliters")
        return when (food.basis) {
            NutritionBasis.PER_100_ML -> food.nutrition.scaled(milliliters / 100.0)
            NutritionBasis.PER_100_G -> forGrams(food, milliliters * (food.effectiveDensity
                ?: throw NutritionInputException("${food.name} has no known density")))
        }
    }

    fun sum(profiles: List<NutrientProfile>): NutritionTotals {
        val totals = Nutrient.entries.mapNotNull { nutrient ->
            val known = profiles.mapNotNull { it.values[nutrient] }
            if (known.isEmpty()) null
            else nutrient to NutrientTotal(
                knownAmount = known.sumOf { it.amount },
                contributors = known.size,
                missing = profiles.size - known.size + known.count { it.lowerLimit },
                estimated = known.any { it.kind.estimated },
            )
        }.toMap()
        return NutritionTotals(totals, profiles.size)
    }

    /**
     * Combines parts into one food. A nutrient any part does not report is unknown for the whole,
     * because a partial sum would look like a complete one.
     */
    fun combineStrict(parts: List<NutrientProfile>, kind: ValueKind, source: String?): NutrientProfile {
        val totals = sum(parts)
        return NutrientProfile(totals.values.filterValues { it.complete }
            .mapValues { NutrientAmount(it.value.knownAmount, kind, source) })
    }

    /**
     * Fallback energy when a source gives macros only. Fibre counts 2 kcal/g, sugar alcohol 2.4 and
     * alcohol 7, so this can differ from both a plain 4/4/9 sum and a printed label.
     */
    fun deriveEnergyKcal(profile: NutrientProfile): Double? {
        val protein = profile[Nutrient.PROTEIN] ?: return null
        val carbs = profile[Nutrient.CARBOHYDRATE] ?: return null
        val fat = profile[Nutrient.FAT] ?: return null
        val fiber = (profile[Nutrient.FIBER] ?: 0.0).coerceAtMost(carbs)
        val polyols = (profile[Nutrient.SUGAR_ALCOHOL] ?: 0.0).coerceAtMost(carbs - fiber)
        val alcohol = profile[Nutrient.ALCOHOL] ?: 0.0
        return protein * 4 + (carbs - fiber - polyols) * 4 + fiber * 2 + polyols * 2.4 + fat * 9 + alcohol * 7
    }

    fun withDerivedEnergy(profile: NutrientProfile): NutrientProfile {
        if (profile.isKnown(Nutrient.ENERGY)) return profile
        val kcal = deriveEnergyKcal(profile) ?: return profile
        return NutrientProfile(profile.values + (Nutrient.ENERGY to NutrientAmount(kcal, ValueKind.DERIVED)))
    }

    /** Retention factors are 0..1 per nutrient. Nutrients without a factor are unchanged. */
    fun withRetention(profile: NutrientProfile, retention: Map<Nutrient, Double>): NutrientProfile {
        if (retention.isEmpty()) return profile
        require(retention.values.all { it.isFinite() && it in 0.0..1.0 }) { "Retention factors must be between 0 and 1" }
        return NutrientProfile(profile.values.mapValues { (n, v) ->
            retention[n]?.let { v.copy(amount = v.amount * it) } ?: v
        })
    }

    fun kjToKcal(kj: Double): Double = kj / KJ_PER_KCAL
    fun kcalToKj(kcal: Double): Double = kcal * KJ_PER_KCAL

    internal fun checkAmount(value: Double, what: String) {
        if (!value.isFinite() || value < 0.0) throw NutritionInputException("$what must be a non-negative number")
        if (value > MAX_AMOUNT) throw NutritionInputException("$what is larger than $MAX_AMOUNT")
    }
}

/** Half-up rounding for display only. Stored values keep full precision. */
object DisplayRounding {
    fun round(value: Double, decimals: Int): Double {
        require(decimals in 0..6)
        val factor = 10.0.pow(decimals)
        // The epsilon keeps decimal ties such as 1.005 from falling to the lower side in binary.
        return floor(value * factor + 0.5 + 1e-9) / factor
    }

    fun decimalsFor(nutrient: Nutrient): Int = when (nutrient.unit) {
        NutrientUnit.KCAL -> 0
        NutrientUnit.G -> 1
        NutrientUnit.MG, NutrientUnit.UG -> 1
    }

    fun format(nutrient: Nutrient, value: Double?): String {
        if (value == null) return "unknown"
        val rounded = round(value, decimalsFor(nutrient))
        val whole = rounded.toLong()
        val tenth = floor((rounded - whole) * 10 + 0.5).toInt()
        return (if (tenth == 0) "$whole" else "$whole.$tenth") + " " + nutrient.unit.symbol
    }
}
