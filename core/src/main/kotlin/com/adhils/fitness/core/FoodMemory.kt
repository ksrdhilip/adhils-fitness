package com.adhils.fitness.core

import kotlinx.serialization.Serializable

@Serializable enum class MyFoodKind { MEAL, RECIPE, PRODUCT }
/** A meal, recipe or packaged food the user chose to keep. [items] make up [servings] servings. */
@Serializable data class MyFood(
    val id: String = newId(), val name: String, val aliases: List<String> = emptyList(), val kind: MyFoodKind = MyFoodKind.MEAL,
    val items: List<FoodItem>, val servings: Double = 1.0,
    /** Weight of the finished dish. Without it a weighed portion can't be worked out. */
    val yieldGrams: Double? = null,
    val barcode: String? = null, val favorite: Boolean = false, val updatedAt: Long
) {
    /** For one serving. */
    val nutrients: Nutrients get() = Nutrients.sum(items.map { it.nutrients }) * (1 / servings)
    fun record(): FoodRecord? = yieldGrams?.takeIf { it > 0 }?.let { y ->
        FoodRecord("mine:$id", name, null, Nutrients.sum(items.map { it.nutrients }) * (100 / y), listOf(Portion("1 serving", y / servings)), aliases, "Mine", ValueSource.USER, "Your recipe", updatedAt.toString())
    }
}
/** A weight the user corrected and asked to remember, for one food and one measure only. */
@Serializable data class LearnedPortion(val id: String = newId(), val foodId: String, val unit: String, val name: String, val grams: Double, val at: Long)

/** What the app has learned for one profile, all of it approved by the user and kept on the phone. */
@Serializable data class FoodMemory(
    val foods: List<MyFood> = emptyList(), val portions: List<LearnedPortion> = emptyList(),
    /** Weight in grams of the user's own bowl, plate, tumbler, ladle and so on. */
    val measures: Map<String, Double> = emptyMap()
) {
    fun portionFor(foodId: String, unit: String?): LearnedPortion? = portions.firstOrNull { it.foodId == foodId && it.unit == NutritionEngine.unitKey(unit) }
    /** Only the exact name or alias the user gave. One saved curry doesn't claim every curry. */
    fun match(names: List<String>): FoodRecord? {
        if (foods.isEmpty()) return null
        for (name in names) {
            val key = FoodIndex.normal(name)
            foods.firstOrNull { f -> f.yieldGrams != null && (f.aliases + f.name).any { FoodIndex.normal(it) == key } }?.record()?.let { return it }
        }
        return null
    }
}

object MemoryRules {
    /** Shown as starting points only. The user weighs their own. */
    val suggestedMeasures = listOf("bowl", "plate", "half plate", "tumbler", "katori", "ladle", "cup", "glass")
    private fun name(text: String): String = text.trim().also { require(it.isNotEmpty() && it.length <= 80) { "Enter a name of up to 80 characters." } }

    fun save(m: FoodMemory, food: MyFood): FoodMemory {
        name(food.name)
        require(food.items.isNotEmpty() && food.items.size <= 40) { "Add at least one food." }
        require(food.servings.isFinite() && food.servings in 0.1..100.0) { "Enter 0.1 to 100 servings." }
        require(food.yieldGrams == null || (food.yieldGrams.isFinite() && food.yieldGrams in 1.0..50_000.0)) { "Enter the cooked weight in grams." }
        require(food.items.all { it.nutrients.valid }) { "Check the amounts." }
        require(m.foods.any { it.id == food.id } || m.foods.size < 500) { "You can keep up to 500 meals. Remove one first." }
        val others = m.foods.filterNot { it.id == food.id }
        val clean = food.copy(name = food.name.trim(), aliases = food.aliases.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy(FoodIndex::normal).take(10))
        return m.copy(foods = others + clean)
    }
    /**
     * Keeps an entry as a usual meal. With [useForPhotos], a later photo recognised under the same name uses these values;
     * that is the user's choice each time, because one homemade curry says nothing about a restaurant's. Weights are kept, so editing the diary later doesn't change it. */
    fun fromEntry(e: FoodEntry, name: String, now: Long, useForPhotos: Boolean = false): MyFood {
        val items = e.items.ifEmpty { listOf(FoodItem(name = e.name, source = e.valueSource, direct = e.perServing)) }
        val weight = items.map { it.grams }.let { g -> if (g.all { it != null }) g.sumOf { it!! } else null }
        return MyFood(name = name.ifBlank { e.name }, aliases = listOfNotNull(e.estimate?.name?.takeIf { useForPhotos && it.isNotBlank() }), items = items.map { it.copy(id = newId()) }, yieldGrams = weight?.takeIf { it >= 1 }, updatedAt = now)
    }
    fun forget(m: FoodMemory, id: String) = m.copy(foods = m.foods.filterNot { it.id == id }, portions = m.portions.filterNot { it.id == id })
    fun favorite(m: FoodMemory, id: String, on: Boolean, now: Long) = m.copy(foods = m.foods.map { if (it.id == id) it.copy(favorite = on, updatedAt = now) else it })

    /** Remembers the weight of one unit. Replaces the earlier choice for the same food and unit, and nothing else. */
    fun learn(m: FoodMemory, item: FoodItem, now: Long): FoodMemory {
        val food = requireNotNull(item.foodId) { "Choose a food from the list first, so the app knows what to remember." }
        val grams = requireNotNull(item.grams) { "Enter a weight first." } / (item.quantity?.takeIf { it > 0 } ?: 1.0)
        val unit = NutritionEngine.unitKey(item.unit)
        val label = item.name + (item.unit?.takeIf { it.isNotBlank() }?.let { ", 1 $it" } ?: "")
        return m.copy(portions = m.portions.filterNot { it.foodId == food && it.unit == unit } + LearnedPortion(foodId = food, unit = unit, name = label.take(80), grams = NutritionEngine.round1(grams), at = now))
    }
    fun measure(m: FoodMemory, unit: String, grams: Double?): FoodMemory {
        val key = NutritionEngine.unitKey(name(unit))
        if (grams == null) return m.copy(measures = m.measures - key)
        require(grams.isFinite() && grams in 1.0..5000.0) { "Enter a weight from 1 to 5000 g." }
        return m.copy(measures = m.measures + (key to grams))
    }

    /** Names sent as hints with a photo: a handful of dishes the user saved, never the diary. */
    fun hints(m: FoodMemory): List<String> = m.foods.sortedByDescending { it.updatedAt }.filter { it.kind != MyFoodKind.PRODUCT }.sortedByDescending { it.favorite }.map { it.name.take(60) }.take(10)
}
