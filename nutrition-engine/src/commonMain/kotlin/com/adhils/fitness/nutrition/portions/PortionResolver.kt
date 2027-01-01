package com.adhils.fitness.nutrition.portions

import com.adhils.fitness.nutrition.matching.TextNormalizer
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import kotlinx.serialization.Serializable

enum class PortionSource {
    USER_WEIGHED, UNIT_CONVERSION, USER_MEASURE, FOOD_RECORD, DENSITY, HOUSEHOLD_DEFAULT,
    PERSONAL_RULE, AI_ESTIMATE, UNKNOWN,
}

@Serializable
data class ResolvedPortion(
    val grams: Double?,
    val milliliters: Double?,
    val source: PortionSource,
    val estimated: Boolean,
    val explanation: String,
)

sealed interface PortionResult {
    data class Resolved(val portion: ResolvedPortion) : PortionResult
    data class Unresolved(val reason: Reason, val message: String) : PortionResult
    enum class Reason { INVALID_AMOUNT, NO_DENSITY, NO_PORTION_WEIGHT }
}

object PortionResolver {
    fun resolve(quantity: Quantity, food: Food, measures: List<UserMeasure> = emptyList()): PortionResult {
        val amount = quantity.amount
        if (!amount.isFinite() || amount <= 0.0) return invalid("Quantity must be greater than zero")
        val unit = quantity.unit

        unit.exactGrams?.let { factor ->
            val source = if (quantity.estimated) PortionSource.UNIT_CONVERSION else PortionSource.USER_WEIGHED
            return finish(food, amount * factor, null, source, quantity.estimated, "Weight")
        }

        personal(quantity, food, measures)?.let { m ->
            val what = m.label ?: unit.names.first()
            return if (m.grams != null) finish(food, amount * m.grams, null, PortionSource.USER_MEASURE, quantity.estimated, "Your $what")
            else volume(food, amount * m.milliliters!!, PortionSource.USER_MEASURE, quantity.estimated, "Your $what")
        }

        portionFor(quantity, food)?.let { p ->
            if (p.grams == null) return volume(food, amount * p.millilitersPerUnit!!, PortionSource.FOOD_RECORD, quantity.estimated || p.estimated, p.label)
            return finish(food, amount * p.gramsPerUnit!!, unit.exactMilliliters?.times(amount),
                PortionSource.FOOD_RECORD, quantity.estimated || p.estimated, p.label)
        }

        unit.exactMilliliters?.let {
            return volume(food, amount * it, PortionSource.DENSITY, quantity.estimated, "Volume")
        }
        unit.typicalMilliliters?.let {
            return volume(food, amount * it, PortionSource.HOUSEHOLD_DEFAULT, true, "Typical ${unit.names.first()} of ${it.toInt()} ml")
        }
        return PortionResult.Unresolved(PortionResult.Reason.NO_PORTION_WEIGHT,
            "No weight is known for one ${unit.names.first()} of ${food.name}")
    }

    private fun personal(q: Quantity, food: Food, measures: List<UserMeasure>): UserMeasure? {
        val key = TextNormalizer.normalize(food.name)
        val label = q.label?.let(TextNormalizer::normalize)
        val sameUnit = measures.filter { it.unit == q.unit }
        return sameUnit.firstOrNull { it.foodKey != null && (it.foodKey == key || it.foodKey == food.uid || it.foodKey == label) }
            ?: sameUnit.firstOrNull { it.foodKey == null && (it.label == null || TextNormalizer.normalize(it.label) == label) }
    }

    private fun portionFor(q: Quantity, food: Food): FoodPortion? {
        val wanted = q.label?.let { TextNormalizer.tokens(it).toSet() }.orEmpty()
        // "1 piece" of pie is not the whole pie. The whole counts only when it is named.
        fun usable(p: FoodPortion) = p.unit != MeasureUnit.PIECE || TextNormalizer.tokens(p.label).let { l ->
            l.firstOrNull() == "piece" || l.none { it in WHOLE_ITEMS } || l.any { it in WHOLE_ITEMS && it in wanted }
        }
        val same = food.portions.filter { it.unit == q.unit && usable(it) }
            .ifEmpty { if (q.unit == MeasureUnit.PIECE) food.portions.filter { it.unit == MeasureUnit.SLICE } else emptyList() }
        if (same.isEmpty()) return null
        // "1 large" picks the large egg. Otherwise the source's own first portion is the default.
        return same.maxByOrNull { p -> TextNormalizer.tokens(p.label).count { it in wanted } }
    }

    private fun volume(food: Food, ml: Double, source: PortionSource, estimated: Boolean, why: String): PortionResult {
        if (!ml.isFinite() || ml > NutritionCalculator.MAX_AMOUNT) return invalid("Quantity is too large")
        val density = food.effectiveDensity
        if (density == null && food.basis == NutritionBasis.PER_100_G) {
            return PortionResult.Unresolved(PortionResult.Reason.NO_DENSITY,
                "The weight of one milliliter of ${food.name} is unknown")
        }
        return PortionResult.Resolved(ResolvedPortion(density?.times(ml), ml, source, estimated, why))
    }

    private fun finish(food: Food, grams: Double, ml: Double?, source: PortionSource, estimated: Boolean, why: String): PortionResult {
        if (!grams.isFinite() || grams > NutritionCalculator.MAX_AMOUNT) return invalid("Quantity is too large")
        val volume = ml ?: food.effectiveDensity?.takeIf { food.basis == NutritionBasis.PER_100_ML }?.let { grams / it }
        return PortionResult.Resolved(ResolvedPortion(grams, volume, source, estimated, why))
    }

    private val WHOLE_ITEMS = setOf("pie", "pizza", "cake", "loaf", "melon", "watermelon", "whole", "roast", "casserole", "quiche", "head", "fish", "chicken", "turkey", "ring", "cheesecake")

    private fun invalid(message: String) = PortionResult.Unresolved(PortionResult.Reason.INVALID_AMOUNT, message)
}
