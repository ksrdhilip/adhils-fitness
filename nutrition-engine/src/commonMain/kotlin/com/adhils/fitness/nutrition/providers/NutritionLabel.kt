package com.adhils.fitness.nutrition.providers

import com.adhils.fitness.nutrition.matching.Gtin
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max

enum class LabelBasis { PER_SERVING, PER_100_G, PER_100_ML }

/** How the label counts carbohydrate. US and Indian labels include fibre. EU, UK and Australian labels do not. */
enum class CarbohydrateRule { TOTAL_INCLUDES_FIBER, AVAILABLE_EXCLUDES_FIBER, UNKNOWN }

/** One printed line, exactly as read. [lessThan] covers "<0.5 g". */
@Serializable
data class LabelLine(val name: String, val amount: Double, val unit: String, val lessThan: Boolean = false)

/** OCR or AI output for a packaged food. Nothing here is trusted until [LabelNormalizer] has checked it. */
@Serializable
data class NutritionLabel(
    val productName: String,
    val basis: LabelBasis,
    val lines: List<LabelLine>,
    val servingGrams: Double? = null,
    val servingMilliliters: Double? = null,
    val servingLabel: String? = null,
    val servingsPerPackage: Double? = null,
    val brand: String? = null,
    val manufacturer: String? = null,
    val barcode: String? = null,
    /** ISO 3166 two-letter code. Chooses the carbohydrate rule when [carbohydrateRule] is unknown. */
    val country: String? = null,
    val carbohydrateRule: CarbohydrateRule = CarbohydrateRule.UNKNOWN,
)

enum class LabelIssueCode {
    SERVING_SIZE_MISSING, INVALID_VALUE, UNKNOWN_LINE, UNSUPPORTED_UNIT, UPPER_BOUND_ONLY, CONFLICTING_VALUES,
    ENERGY_MISMATCH, IMPOSSIBLE_TOTAL, CARBOHYDRATE_RULE_ASSUMED, INVALID_BARCODE, MISSING_PRIMARY,
}

data class LabelIssue(val code: LabelIssueCode, val message: String)

data class LabelResult(val food: Food?, val issues: List<LabelIssue>) {
    /** False when the numbers contradict each other and a person should look before saving. */
    val consistent: Boolean get() = food != null && issues.none {
        it.code in setOf(LabelIssueCode.ENERGY_MISMATCH, LabelIssueCode.IMPOSSIBLE_TOTAL, LabelIssueCode.CONFLICTING_VALUES, LabelIssueCode.INVALID_VALUE)
    }
}

object LabelNormalizer {
    internal val netCarbCountries = setOf("GB", "UK", "IE", "AU", "NZ", "FR", "DE", "ES", "IT", "NL", "BE", "PT", "AT", "SE", "DK", "FI", "PL", "GR", "CZ", "HU", "RO", "BG", "HR", "SK", "SI", "LT", "LV", "EE", "LU", "MT", "CY", "NO", "CH")
    private val totalCarbCountries = setOf("US", "CA", "IN")

    fun normalize(label: NutritionLabel, uid: String, kind: ValueKind = ValueKind.MANUFACTURER_LABEL, provider: String = "label", quality: DataQuality = DataQuality.LABEL): LabelResult {
        val issues = mutableListOf<LabelIssue>()
        fun issue(code: LabelIssueCode, message: String) { issues += LabelIssue(code, message) }

        val servingG = label.servingGrams?.takeIf { it.isFinite() && it > 0 && it <= 5000 }
        val servingMl = label.servingMilliliters?.takeIf { it.isFinite() && it > 0 && it <= 5000 }
        val (factor, basis) = when (label.basis) {
            LabelBasis.PER_100_G -> 1.0 to NutritionBasis.PER_100_G
            LabelBasis.PER_100_ML -> 1.0 to NutritionBasis.PER_100_ML
            LabelBasis.PER_SERVING -> when {
                servingG != null -> 100.0 / servingG to NutritionBasis.PER_100_G
                servingMl != null -> 100.0 / servingMl to NutritionBasis.PER_100_ML
                else -> {
                    issue(LabelIssueCode.SERVING_SIZE_MISSING, "Values are per serving, but the serving weight or volume is missing")
                    return LabelResult(null, issues)
                }
            }
        }

        val values = mutableMapOf<Nutrient, NutrientAmount>()
        var kcalLine: Double? = null
        var kjLine: Double? = null
        for (line in label.lines) {
            if (!line.amount.isFinite() || line.amount < 0) { issue(LabelIssueCode.INVALID_VALUE, "${line.name} has an invalid value"); continue }
            val key = line.name.trim().lowercase()
            if ("from fat" in key) continue
            val unit = line.unit.trim().lowercase().replace("μ", "µ")
            if (key.contains("energy") || key.contains("calorie") || key == "kcal" || key == "kj") {
                when (unit) {
                    "" -> if ("kj" in key) kjLine = line.amount else kcalLine = line.amount
                    "kcal", "cal", "calories" -> kcalLine = line.amount
                    "kj" -> kjLine = line.amount
                    else -> issue(LabelIssueCode.UNSUPPORTED_UNIT, "Energy unit ${line.unit} is not supported")
                }
                continue
            }
            if (key == "salt" || key == "salt equivalent") {
                // EU rule: salt = sodium x 2.5.
                toUnit(line.amount, unit, NutrientUnit.MG)?.let { values[Nutrient.SODIUM] = NutrientAmount(it / 2.5 * factor, kind, uid) }
                    ?: issue(LabelIssueCode.UNSUPPORTED_UNIT, "Salt unit ${line.unit} is not supported")
                continue
            }
            val nutrient = lineNames[key.removePrefix("total ").removePrefix("of which ").removePrefix("- ")] ?: lineNames[key]
            if (nutrient == null) { issue(LabelIssueCode.UNKNOWN_LINE, "${line.name} was not recognised"); continue }
            val amount = if (unit == "iu" && nutrient == Nutrient.VITAMIN_D) line.amount / 40.0 else toUnit(line.amount, unit, nutrient.unit)
            if (amount == null) { issue(LabelIssueCode.UNSUPPORTED_UNIT, "${line.name} is given in ${line.unit}, which cannot be converted safely"); continue }
            if (line.lessThan) issue(LabelIssueCode.UPPER_BOUND_ONLY, "${line.name} is printed as less than ${line.amount} ${line.unit}; the upper limit is used")
            val previous = values[nutrient]
            if (previous != null && abs(previous.amount - amount * factor) > 0.05 * max(previous.amount, 1.0)) {
                issue(LabelIssueCode.CONFLICTING_VALUES, "${line.name} appears twice with different values"); continue
            }
            values[nutrient] = NutrientAmount(amount * factor, if (line.lessThan) ValueKind.DERIVED else kind, uid)
        }

        val kcal = kcalLine
        val fromKj = kjLine?.let(NutritionCalculator::kjToKcal)
        if (kcal != null && fromKj != null && abs(kcal - fromKj) > max(5.0, 0.06 * kcal)) {
            issue(LabelIssueCode.CONFLICTING_VALUES, "The kcal and kJ values do not agree")
        }
        (kcal ?: fromKj)?.let { values[Nutrient.ENERGY] = NutrientAmount(it * factor, kind, uid) }

        val country = label.country?.uppercase()
        val rule = when {
            label.carbohydrateRule != CarbohydrateRule.UNKNOWN -> label.carbohydrateRule
            country in netCarbCountries -> CarbohydrateRule.AVAILABLE_EXCLUDES_FIBER
            country in totalCarbCountries -> CarbohydrateRule.TOTAL_INCLUDES_FIBER
            else -> { if (values[Nutrient.FIBER] != null) issue(LabelIssueCode.CARBOHYDRATE_RULE_ASSUMED, "Assumed that carbohydrate includes fiber"); CarbohydrateRule.TOTAL_INCLUDES_FIBER }
        }
        val carbs = values[Nutrient.CARBOHYDRATE]
        val fiber = values[Nutrient.FIBER]
        if (rule == CarbohydrateRule.AVAILABLE_EXCLUDES_FIBER && carbs != null && fiber != null) {
            values[Nutrient.CARBOHYDRATE] = carbs.copy(amount = carbs.amount + fiber.amount)
        }

        val profile = NutrientProfile(values)
        if (basis == NutritionBasis.PER_100_G) {
            val macros = listOf(Nutrient.PROTEIN, Nutrient.FAT, Nutrient.CARBOHYDRATE).sumOf { profile[it] ?: 0.0 }
            if (macros > 105 || (profile[Nutrient.ENERGY] ?: 0.0) > 930) {
                issue(LabelIssueCode.IMPOSSIBLE_TOTAL, "The values add up to more than 100 g per 100 g. Check the serving size")
                return LabelResult(null, issues)
            }
        }
        val expected = NutritionCalculator.deriveEnergyKcal(profile)
        val stated = profile[Nutrient.ENERGY]
        if (expected != null && stated != null && abs(expected - stated) > max(20.0, 0.25 * stated)) {
            issue(LabelIssueCode.ENERGY_MISMATCH, "Calories do not fit the protein, carbohydrate and fat values")
        }
        if (profile.missingPrimary.isNotEmpty()) issue(LabelIssueCode.MISSING_PRIMARY, "Not on the label: " + profile.missingPrimary.joinToString { it.label })
        val barcode = label.barcode?.let { code -> Gtin.normalize(code) ?: null.also { issue(LabelIssueCode.INVALID_BARCODE, "The barcode is not valid") } }

        val density = if (servingG != null && servingMl != null) servingG / servingMl else null
        val portions = buildList {
            if (servingG != null || servingMl != null) add(FoodPortion(MeasureUnit.SERVING, servingG, label.servingLabel ?: "1 serving", milliliters = servingMl))
            val perPack = label.servingsPerPackage?.takeIf { it.isFinite() && it > 0 && it <= 1000 }
            if ((servingG != null || servingMl != null) && perPack != null) add(FoodPortion(MeasureUnit.PACKET, servingG?.times(perPack), "1 package", milliliters = servingMl?.times(perPack)))
        }
        val food = Food(uid, label.productName.trim().ifEmpty { "Packaged food" }, profile, provider, label.barcode.orEmpty(), basis = basis,
            category = "packaged", brand = label.brand ?: label.manufacturer, country = country, barcode = barcode, state = PhysicalState.READY_TO_EAT,
            densityGramsPerMl = density?.takeIf { it in 0.02..3.0 }, portions = portions, quality = quality)
        return LabelResult(food, issues)
    }

    private fun toUnit(amount: Double, unit: String, target: NutrientUnit): Double? {
        val grams = when (unit) {
            "g", "gram", "grams", "gm" -> amount
            "mg" -> amount / 1e3
            "µg", "ug", "mcg" -> amount / 1e6
            else -> return null
        }
        return when (target) { NutrientUnit.G -> grams; NutrientUnit.MG -> grams * 1e3; NutrientUnit.UG -> grams * 1e6; NutrientUnit.KCAL -> null }
    }

    private val lineNames: Map<String, Nutrient> = buildMap {
        fun put(n: Nutrient, vararg names: String) = names.forEach { put(it, n) }
        put(Nutrient.PROTEIN, "protein", "proteins", "protéines", "proteína", "eiweiß")
        put(Nutrient.CARBOHYDRATE, "carbohydrate", "carbohydrates", "carbs", "carb", "glucides", "carbohidratos", "kohlenhydrate")
        put(Nutrient.FAT, "fat", "fats", "matières grasses", "grasas", "fett", "lipids")
        put(Nutrient.FIBER, "fiber", "fibre", "dietary fiber", "dietary fibre", "fibres")
        put(Nutrient.SUGAR, "sugar", "sugars", "sucres", "azúcares", "zucker")
        put(Nutrient.ADDED_SUGAR, "added sugar", "added sugars", "includes added sugars")
        put(Nutrient.SUGAR_ALCOHOL, "sugar alcohol", "sugar alcohols", "polyols", "erythritol")
        put(Nutrient.SATURATED_FAT, "saturated fat", "saturates", "saturated", "saturated fatty acids")
        put(Nutrient.MONOUNSATURATED_FAT, "monounsaturated fat", "monounsaturates", "mono-unsaturates")
        put(Nutrient.POLYUNSATURATED_FAT, "polyunsaturated fat", "polyunsaturates")
        put(Nutrient.TRANS_FAT, "trans fat", "trans", "trans fatty acids")
        put(Nutrient.CHOLESTEROL, "cholesterol"); put(Nutrient.SODIUM, "sodium"); put(Nutrient.POTASSIUM, "potassium"); put(Nutrient.CALCIUM, "calcium")
        put(Nutrient.IRON, "iron"); put(Nutrient.MAGNESIUM, "magnesium"); put(Nutrient.ZINC, "zinc"); put(Nutrient.PHOSPHORUS, "phosphorus")
        put(Nutrient.VITAMIN_A, "vitamin a"); put(Nutrient.VITAMIN_C, "vitamin c"); put(Nutrient.VITAMIN_D, "vitamin d"); put(Nutrient.VITAMIN_E, "vitamin e")
        put(Nutrient.VITAMIN_B6, "vitamin b6"); put(Nutrient.VITAMIN_B12, "vitamin b12"); put(Nutrient.THIAMIN, "thiamin", "thiamine", "vitamin b1")
        put(Nutrient.RIBOFLAVIN, "riboflavin", "vitamin b2"); put(Nutrient.NIACIN, "niacin", "vitamin b3"); put(Nutrient.CAFFEINE, "caffeine"); put(Nutrient.ALCOHOL, "alcohol")
    }
}
