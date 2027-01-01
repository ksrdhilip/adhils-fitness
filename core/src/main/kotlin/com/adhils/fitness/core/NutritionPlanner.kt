package com.adhils.fitness.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/** The user's own targets. Nothing is suggested as a default, and a missing target simply isn't shown. */
@Serializable data class NutritionSettings(
    val targets: Map<Nutrient, Double> = emptyMap(), val waterTargetMl: Int? = null,
    val shown: Set<Nutrient> = setOf(Nutrient.KCAL, Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT, Nutrient.FIBER),
    /** Minutes of the day. Empty means no reminder. */
    val mealReminders: Set<Int> = emptySet(), val waterReminders: Set<Int> = emptySet()
)
object NutritionRules {
    private val limits = mapOf(Nutrient.KCAL to 1200.0..6000.0, Nutrient.PROTEIN to 10.0..400.0, Nutrient.CARBS to 20.0..900.0, Nutrient.FAT to 15.0..300.0,
        Nutrient.FIBER to 5.0..100.0, Nutrient.SUGAR to 0.0..300.0, Nutrient.SAT_FAT to 0.0..100.0, Nutrient.SODIUM to 500.0..6000.0)
    fun target(s: NutritionSettings, n: Nutrient, value: Double?): NutritionSettings {
        if (value == null) return s.copy(targets = s.targets - n)
        val range = limits.getValue(n)
        require(value.isFinite() && value in range) {
            "Enter ${range.start.roundToInt()} to ${range.endInclusive.roundToInt()} ${n.unit}." + if (n == Nutrient.KCAL && value < range.start) " For a lower target, please ask a doctor or dietitian." else "" }
        return s.copy(targets = s.targets + (n to value), shown = s.shown + n)
    }
    fun water(s: NutritionSettings, ml: Int?): NutritionSettings { require(ml == null || ml in 500..6000) { "Enter 500 to 6000 mL." }; return s.copy(waterTargetMl = ml) }
    fun show(s: NutritionSettings, n: Nutrient, on: Boolean) = s.copy(shown = if (on) s.shown + n else s.shown - n)
}

/** One day in a trend. [value] is null when nothing with this nutrient was logged, which isn't the same as zero. */
data class DayValue(val epochDay: Long, val value: Double?, val incomplete: Boolean)
data class Trend(val days: List<DayValue>) {
    val logged: Int get() = days.count { it.value != null }
    /** Average of the days that were logged. */
    val average: Double? get() = days.mapNotNull { it.value }.let { if (it.isEmpty()) null else it.average() }
}
data class MealIdea(val name: String, val why: String, val servings: Double, val nutrients: Nutrients, val meal: MyFood? = null, val entry: FoodEntry? = null, val items: List<FoodItem> = emptyList())
data class PlannedMeal(val slot: String, val idea: MealIdea)
data class DayPlan(val meals: List<PlannedMeal>, val totals: Nutrients)

/** Local rules only. Nothing here needs a network or leaves the phone. */
object NutritionCoach {
    fun trend(d: Diary, n: Nutrient, today: Long, days: Int): Trend {
        val byDay = d.food.groupBy { it.epochDay }
        return Trend(((today - days + 1)..today).map { day -> DiaryRules.nutrients(byDay[day].orEmpty()).getValue(n).let { DayValue(day, it.value, it.missing > 0) } })
    }
    fun waterTrend(d: Diary, today: Long, days: Int): Trend {
        val byDay = d.water.groupBy { it.epochDay }
        return Trend(((today - days + 1)..today).map { day -> DayValue(day, byDay[day]?.sumOf { it.ml }?.toDouble(), false) })
    }

    /** What is left of each target today. Null for a nutrient without a target or whose total is incomplete. */
    fun remaining(s: AppState, today: Long): Nutrients {
        val totals = DiaryRules.nutrients(s.diary.foodOn(today))
        return Nutrients.of { n -> s.nutrition.targets[n]?.let { target -> totals.getValue(n).let { t -> if (t.missing > 0) null else (target - (t.value ?: 0.0)).coerceAtLeast(0.0) } } }
    }
    /** Short facts about today. No advice about health, and nothing when a total is incomplete. */
    fun progress(s: AppState, today: Long): List<String> {
        val totals = DiaryRules.nutrients(s.diary.foodOn(today))
        return listOf(Nutrient.PROTEIN, Nutrient.FIBER).mapNotNull { n ->
            val target = s.nutrition.targets[n] ?: return@mapNotNull null; val t = totals.getValue(n)
            when {
                t.missing > 0 -> "${n.label}: ${t.missing} entr${if (t.missing == 1) "y has" else "ies have"} no value, so today's total is incomplete."
                (t.value ?: 0.0) >= target -> "${n.label}: you've reached your ${target.roundToInt()} ${n.unit} target."
                else -> "${n.label}: ${(target - (t.value ?: 0.0)).roundToInt()} ${n.unit} to go."
            }
        }
    }

    private fun ideas(s: AppState): List<MealIdea> {
        val mine = s.memory.foods.filter { it.nutrients.kcal != null }.map { MealIdea(it.name, if (it.favorite) "One of your favorites" else "One of your saved meals", 1.0, it.nutrients, meal = it) }
        val often = frequent(s.diary).map { (e, times) -> MealIdea(e.name, "You've logged this $times time${if (times == 1) "" else "s"}", 1.0, e.perServing, entry = e) }
        return (mine + often).distinctBy { FoodIndex.normal(it.name) }
    }
    /** Named foods with calories, most often logged first. */
    fun frequent(d: Diary): List<Pair<FoodEntry, Int>> = d.food.filter { it.kcalPerServing != null && it.name.isNotBlank() }.groupBy { FoodIndex.normal(it.name) }.values
        .map { same -> same.maxBy { it.at } to same.size }.sortedWith(compareByDescending<Pair<FoodEntry, Int>> { it.second }.thenByDescending { it.first.at })

    /** Foods the user already eats that fit what is left today. Empty when there is nothing to go on. */
    fun suggest(s: AppState, today: Long, limit: Int = 3): List<MealIdea> {
        val left = remaining(s, today); val kcalLeft = left.kcal; val proteinLeft = left.protein
        val all = ideas(s).filter { kcalLeft == null || it.nutrients.kcal!! <= maxOf(kcalLeft, 0.0) * 1.05 }
        return if (proteinLeft != null && proteinLeft >= 5) all.filter { (it.nutrients.protein ?: 0.0) >= 5 }.sortedByDescending { minOf(it.nutrients.protein!!, proteinLeft) / it.nutrients.kcal!!.coerceAtLeast(50.0) }
            .take(limit).map { it.copy(why = it.why + " · ${it.nutrients.protein!!.roundToInt()} g protein") }
        else all.take(limit)
    }

    private val slots = listOf("Breakfast" to .25, "Lunch" to .35, "Snack" to .10, "Dinner" to .30)
    private val starters = mapOf(
        "Breakfast" to listOf("recipe:idli", "recipe:upma", "recipe:ven-pongal", "recipe:plain-dosa"), "Lunch" to listOf("recipe:sambar-rice", "recipe:curd-rice", "recipe:south-indian-thali", "recipe:vegetable-biryani"),
        "Snack" to listOf("recipe:sundal", "recipe:buttermilk"), "Dinner" to listOf("recipe:chapati", "recipe:dal", "recipe:chana-masala", "recipe:rajma"))
    /**
     * A simple day built from the user's calorie target, their own meals first and starter recipes after that.
     * [round] gives a different choice each time. It is a set of ideas, and nothing is logged.
     */
    fun plan(s: AppState, round: Int = 0): DayPlan {
        val target = requireNotNull(s.nutrition.targets[Nutrient.KCAL]) { "Set a calorie target first." }
        val own = ideas(s); val used = mutableSetOf<String>()
        val meals = slots.map { (slot, share) ->
            val goal = target * share
            val starter = starters.getValue(slot).mapNotNull(FoodIndex::byId).map { FoodIndex.match(listOf(it.name)) ?: it }.mapNotNull { r ->
                val grams = (r.portions.firstOrNull { "serving" in it.units } ?: r.portions.firstOrNull())?.grams ?: return@mapNotNull null
                val item = NutritionEngine.fromRecord(r, grams); MealIdea(r.name, "Starter idea · estimated recipe", 1.0, item.nutrients, items = listOf(item))
            }
            fun fit(i: MealIdea): Pair<MealIdea, Double>? {
                val kcal = i.nutrients.kcal?.takeIf { it > 0 } ?: return null
                val servings = ((goal / kcal) * 2).roundToInt().coerceIn(1, 8) / 2.0
                return i.copy(servings = servings, nutrients = i.nutrients * servings) to abs(kcal * servings - goal) / goal
            }
            val options = (own.mapNotNull(::fit).filter { it.second < .3 }.sortedBy { it.second } + starter.mapNotNull(::fit).sortedBy { it.second }.let { all -> all.filter { it.second < .3 }.ifEmpty { all.take(1) } }).map { it.first }
            val fresh = options.filter { it.name !in used }.ifEmpty { options }
            PlannedMeal(slot, fresh[round % fresh.size]).also { used += it.idea.name }
        }
        return DayPlan(meals, Nutrients.sum(meals.map { it.idea.nutrients }))
    }

    /** Plain numbers for the last seven whole days. */
    fun weekly(s: AppState, today: Long): List<String> {
        val kcal = trend(s.diary, Nutrient.KCAL, today - 1, 7)
        if (kcal.logged == 0) return emptyList()
        return buildList {
            add("Food logged on ${kcal.logged} of the last 7 days.")
            s.nutrition.shown.sorted().forEach { n ->
                val t = trend(s.diary, n, today - 1, 7); val avg = t.average ?: return@forEach
                val target = s.nutrition.targets[n]?.let { " · target ${it.roundToInt()} ${n.unit}" }.orEmpty()
                add("${n.label}: ${avg.roundToInt()} ${n.unit} a day on ${t.logged} logged day${if (t.logged == 1) "" else "s"}$target" + if (t.days.any { it.incomplete }) ". Some entries had no value." else "")
            }
            waterTrend(s.diary, today - 1, 7).let { w -> w.average?.let { add("Water: ${it.roundToInt()} mL a day on ${w.logged} logged day${if (w.logged == 1) "" else "s"}") } }
        }
    }
}
