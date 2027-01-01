package com.adhils.fitness.nutrition.models

import kotlinx.serialization.Serializable

/**
 * [exactGrams] and [exactMilliliters] are fixed definitions. [typicalMilliliters] is a household
 * assumption that a profile can override, so results using it are always marked estimated.
 * Units with none of the three only resolve through a food record or a personal measure.
 */
enum class MeasureUnit(
    val exactGrams: Double? = null,
    val exactMilliliters: Double? = null,
    val typicalMilliliters: Double? = null,
    vararg val names: String,
) {
    GRAM(1.0, null, null, "g", "gram", "gm", "gms", "gr"),
    KILOGRAM(1000.0, null, null, "kg", "kilogram", "kilo"),
    MILLIGRAM(0.001, null, null, "mg", "milligram"),
    OUNCE(28.349523125, null, null, "oz", "ounce"),
    POUND(453.59237, null, null, "lb", "lbs", "pound"),

    MILLILITER(null, 1.0, null, "ml", "milliliter", "millilitre", "cc"),
    CENTILITER(null, 10.0, null, "cl", "centiliter", "centilitre"),
    LITER(null, 1000.0, null, "l", "liter", "litre", "ltr"),
    FLUID_OUNCE(null, 29.5735295625, null, "fl oz", "floz", "fluid ounce", "fl_oz", "fluid_ounce"),
    /** US customary cup. */
    CUP(null, 236.5882365, null, "cup"),
    METRIC_CUP(null, 250.0, null, "metric cup", "metric_cup"),
    TABLESPOON(null, 14.78676478125, null, "tbsp", "tablespoon", "tbs"),
    TEASPOON(null, 4.92892159375, null, "tsp", "teaspoon"),

    KATORI(null, null, 150.0, "katori", "vati", "kinnam"),
    TUMBLER(null, null, 200.0, "tumbler", "davara"),
    GLASS(null, null, 240.0, "glass"),
    LADLE(null, null, 60.0, "ladle", "karandi"),
    BOWL(null, null, 300.0, "bowl", "kinnam bowl"),
    SPOON(null, null, 5.0, "spoon"),

    PIECE(null, null, null, "piece", "pc", "pcs", "item", "whole", "unit", "each", "count", "no", "nos"),
    SLICE(null, null, null, "slice"),
    PLATE(null, null, null, "plate", "thali"),
    SCOOP(null, null, null, "scoop"),
    PACKET(null, null, null, "packet", "pack", "package", "pouch", "sachet", "can", "bottle", "container", "bar"),
    SERVING(null, null, null, "serving", "portion", "helping", "order"),
    HANDFUL(null, null, null, "handful"),
    ;

    val isMass: Boolean get() = exactGrams != null
    val isVolume: Boolean get() = exactMilliliters != null

    companion object {
        private val byName: Map<String, MeasureUnit> =
            entries.flatMap { u -> (u.names.toList() + u.name.lowercase()).map { it to u } }.toMap()

        fun parse(text: String): MeasureUnit? {
            val key = text.trim().lowercase().trimEnd('.')
            return byName[key]
                ?: byName[key.removeSuffix("s")]
                ?: byName[key.removeSuffix("es")]
        }
    }
}

@Serializable
data class Quantity(
    val amount: Double,
    val unit: MeasureUnit,
    /** What is being counted, for example "idli" in "2 idlis". */
    val label: String? = null,
    /** False only when the user weighed or measured it. */
    val estimated: Boolean = true,
)

/**
 * A profile's own bowl, scoop or plate. With [foodKey] it applies to that food only.
 * Exactly one of [grams] and [milliliters] is set.
 */
@Serializable
data class UserMeasure(
    val id: String,
    val unit: MeasureUnit,
    val label: String? = null,
    val foodKey: String? = null,
    val grams: Double? = null,
    val milliliters: Double? = null,
) {
    init {
        require((grams == null) != (milliliters == null)) { "Set either grams or milliliters" }
        val v = grams ?: milliliters!!
        require(v.isFinite() && v > 0.0 && v <= 20_000.0) { "Measure is out of range" }
        require(!unit.isMass && !unit.isVolume || unit == MeasureUnit.CUP) { "${unit.name} has a fixed definition" }
    }
}
