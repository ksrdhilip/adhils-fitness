package com.adhils.fitness.nutrition.builder

import com.adhils.fitness.nutrition.database.CatalogAlias
import com.adhils.fitness.nutrition.database.CatalogEntry
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.recipes.*
import kotlinx.serialization.Serializable

@Serializable data class AliasText(val text: String, val lang: String? = null)
@Serializable data class TemplatePortion(val unit: String, val label: String, val grams: Double)
@Serializable data class TemplateIngredient(
    val name: String, val fdc: Int = 0, val grams: Double, val edible: Double = 1.0, val uptake: Double = 1.0,
    val water: Boolean = false, val proxy: String? = null,
)
@Serializable data class RecipeTemplate(
    val id: String, val name: String, val cuisine: String, val category: String? = null, val state: String? = null, val preparation: String? = null,
    val aliases: List<AliasText> = emptyList(), val ingredients: List<TemplateIngredient>, val cookedYieldGrams: Double,
    val servings: Double? = null, val portions: List<TemplatePortion> = emptyList(), val notes: String? = null,
)
@Serializable data class AliasGroup(val fdc: Int? = null, val recipe: String? = null, val names: List<AliasText>)

object Templates {
    const val SOURCE = "adhils-recipes"

    /** Uses the same calculator as user recipes in the app. */
    fun toEntry(t: RecipeTemplate, foods: Map<Int, UsdaFood>, version: String, regional: Boolean): CatalogEntry {
        val ingredients = t.ingredients.map { i ->
            if (i.water) RecipeIngredient.water(i.grams).copy(uptake = i.uptake)
            else {
                val food = (foods[i.fdc] ?: error("${t.id}: no usable USDA record ${i.fdc} for ${i.name}")).food
                RecipeIngredient(i.name, i.grams, food.nutrition, food.uid, i.edible, i.uptake)
            }
        }
        val recipe = Recipe(t.id, t.name, ingredients, servings = t.servings, cookedWeightGrams = t.cookedYieldGrams)
        val n = RecipeCalculator.calculate(recipe)
        val eaten = ingredients.sumOf { it.consumedGrams }
        require(t.cookedYieldGrams <= eaten * 1.001) { "${t.id}: yield ${t.cookedYieldGrams} g is more than its ingredients ($eaten g)" }
        // Fibre may stay unknown when one USDA ingredient record does not report it. Energy and macros may not.
        require(n.per100g.missingPrimary.all { it == Nutrient.FIBER }) { "${t.id}: an ingredient lacks ${n.per100g.missingPrimary}" }
        val proxies = t.ingredients.filter { it.proxy != null }.joinToString("; ") { "${it.name} calculated as ${it.proxy}" }
        val portions = t.portions.map { FoodPortion(MeasureUnit.valueOf(it.unit.uppercase()), it.grams, it.label, estimated = true) }
        val serving = n.gramsPerServing?.takeIf { portions.none { p -> p.unit == MeasureUnit.SERVING } }
            ?.let { FoodPortion(MeasureUnit.SERVING, it, "1 serving", estimated = true) }
        val food = Food(
            uid = "$SOURCE:${t.id}", name = t.name, nutrition = n.per100g, provider = SOURCE, providerRecordId = t.id, providerVersion = version,
            category = t.category ?: "recipe", cuisine = t.cuisine, state = PhysicalState.READY_TO_EAT, preparation = t.preparation,
            portions = portions + listOfNotNull(serving), components = ingredients.filter { it.consumedGrams > 0 }.map { FoodComponent(it.name, it.consumedGrams / n.finishedGrams * 100, it.foodUid) },
            quality = DataQuality.RECIPE_ESTIMATE, notes = listOfNotNull(t.notes, proxies.ifEmpty { null }).joinToString(" ").ifEmpty { null },
        )
        return CatalogEntry(food, (t.aliases + AliasText(t.name, "en")).map { CatalogAlias(it.text, it.lang, regional) }, priority = 40)
    }
}
