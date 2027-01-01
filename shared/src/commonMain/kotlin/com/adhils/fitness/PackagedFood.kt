package com.adhils.fitness

import com.adhils.fitness.core.*
import com.adhils.fitness.nutrition.matching.Gtin
import com.adhils.fitness.nutrition.models.NutritionBasis
import com.adhils.fitness.nutrition.models.NutrientProfile
import com.adhils.fitness.nutrition.providers.*
import com.adhils.fitness.nutrition.models.Nutrient as Stored

/** Barcodes and nutrition labels, checked by the nutrition engine and returned in the app's own terms. */
object PackagedFood {
    /**
     * The product number in a scanned or typed barcode. Null for a misread or anything that isn't a product code.
     * The short codes on small American packs (UPC-E) are written out in full, so both forms find the same product.
     */
    fun barcode(text: String): String? {
        val digits = text.filter { it in '0'..'9' }
        fun short() = Gtin.expandUpcE(digits)?.removePrefix("00")
        // An EAN-8 never starts with 0 on goods sold outside one shop, so such a code is a UPC-E.
        if (digits.startsWith("0")) short()?.let { return it }
        return Barcode.normal(digits)?.takeIf { Gtin.normalize(it) != null } ?: short()
    }

    /** [per100] is null when the weight of a serving isn't known. [problem] asks the user to look again; it never changes a value. */
    data class Checked(val per100: Nutrients?, val problem: String?)

    /** [basis] is "100g", "100ml" or "serving", as in [LabelReading]. */
    fun check(n: Nutrients, basis: String, servingGrams: Double? = null): Checked {
        if (!n.valid) return Checked(null, "One of the values is out of range.")
        val lines = listOfNotNull(
            n.kcal?.let { LabelLine("energy", it, "kcal") }, n.protein?.let { LabelLine("protein", it, "g") }, n.carbs?.let { LabelLine("carbohydrate", it, "g") },
            n.fat?.let { LabelLine("fat", it, "g") }, n.fiber?.let { LabelLine("fiber", it, "g") }, n.sugar?.let { LabelLine("sugar", it, "g") },
            n.satFat?.let { LabelLine("saturated fat", it, "g") }, n.sodiumMg?.let { LabelLine("sodium", it, "mg") })
        val how = when (basis) { "100g" -> LabelBasis.PER_100_G; "100ml" -> LabelBasis.PER_100_ML; else -> LabelBasis.PER_SERVING }
        fun read(rule: CarbohydrateRule) = LabelNormalizer.normalize(NutritionLabel("", how, lines, servingGrams = servingGrams, carbohydrateRule = rule), "label")
        val printed = read(CarbohydrateRule.TOTAL_INCLUDES_FIBER)
        if (printed.issues.any { it.code == LabelIssueCode.SERVING_SIZE_MISSING }) return Checked(null, null)
        val per100 = if (how == LabelBasis.PER_SERVING) printed.food?.let { nutrients(it.nutrition) } else n
        // European labels leave fiber out of carbohydrates. The values are only doubtful if they fit neither way of counting.
        val doubt = if (printed.consistent || read(CarbohydrateRule.AVAILABLE_EXCLUDES_FIBER).consistent) null
            else printed.issues.firstOrNull { it.code in serious }?.let { if (it.code == LabelIssueCode.IMPOSSIBLE_TOTAL) "These values are more than this weight of food can hold." else it.message.trimEnd('.') + "." }
        // The engine doesn't compare a part with its whole, such as sugar with carbohydrates.
        val part = (per100 ?: n).let { NutritionEngine.labelProblem(it.copy(kcal = null)) }
        return Checked(per100, doubt ?: part)
    }

    /** What Open Food Facts answered, or null when it doesn't have the product or its values contradict each other. */
    fun openProduct(body: String, gtin: String): Product? {
        val f = OpenFoodFactsProvider.parse(body, gtin)?.food ?: return null
        val n = nutrients(f.nutrition); if (n.kcal == null || !n.valid) return null
        val volume = f.basis == NutritionBasis.PER_100_ML
        val serving = f.portions.firstOrNull()?.let { if (volume) it.milliliters else it.grams }
        return Product(gtin, f.name.take(80), f.brand?.take(60), serving, f.portions.firstOrNull()?.label?.take(80), volume, n, OpenFoodFactsProvider.source.name, "", f.providerVersion.ifBlank { null },
            foodId = f.uid, note = OpenFoodFactsProvider.source.attribution + " See openfoodfacts.org. Volunteers enter these values, so they can be wrong." +
                if ((n.fiber ?: 0.0) > 0) " Carbohydrates here may include fiber that the package lists separately." else "")
    }
    fun openRequest(gtin: String): String? = OpenFoodFactsProvider.request(gtin)

    private val serious = setOf(LabelIssueCode.ENERGY_MISMATCH, LabelIssueCode.IMPOSSIBLE_TOTAL, LabelIssueCode.CONFLICTING_VALUES, LabelIssueCode.INVALID_VALUE)
    private fun nutrients(p: NutrientProfile) = Nutrients(p[Stored.ENERGY], p[Stored.PROTEIN], p[Stored.CARBOHYDRATE], p[Stored.FAT], p[Stored.FIBER], p[Stored.SUGAR], p[Stored.SATURATED_FAT], p[Stored.SODIUM])
}
