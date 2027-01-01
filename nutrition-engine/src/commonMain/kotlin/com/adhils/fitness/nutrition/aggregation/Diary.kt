package com.adhils.fitness.nutrition.aggregation

import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import kotlinx.serialization.Serializable

/** A calendar day without a time zone. The host decides which day a meal belongs to. */
@Serializable
data class DiaryDate(val year: Int, val month: Int, val day: Int) : Comparable<DiaryDate> {
    init { require(year in 1900..2200 && month in 1..12 && day in 1..lengthOfMonth(year, month)) { "Invalid date" } }

    val epochDay: Long get() {
        val y = if (month <= 2) year - 1 else year
        val era = y.floorDiv(400)
        val yoe = y - era * 400
        val doy = (153 * (month + (if (month > 2) -3 else 9)) + 2) / 5 + day - 1
        return era * 146097L + (yoe * 365 + yoe / 4 - yoe / 100 + doy) - 719468
    }
    /** 1 is Monday. */
    val dayOfWeek: Int get() = (epochDay + 3).mod(7) + 1
    fun plusDays(days: Int) = ofEpochDay(epochDay + days)
    override fun compareTo(other: DiaryDate) = epochDay.compareTo(other.epochDay)
    override fun toString() = "$year-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

    companion object {
        fun parse(text: String): DiaryDate? = Regex("""(\d{4})-(\d{2})-(\d{2})""").matchEntire(text)?.destructured
            ?.let { (y, m, d) -> try { DiaryDate(y.toInt(), m.toInt(), d.toInt()) } catch (_: IllegalArgumentException) { null } }

        fun ofEpochDay(day: Long): DiaryDate {
            val z = day + 719468
            val era = z.floorDiv(146097L)
            val doe = (z - era * 146097).toInt()
            val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
            val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
            val mp = (5 * doy + 2) / 153
            val m = if (mp < 10) mp + 3 else mp - 9
            return DiaryDate((yoe + era * 400).toInt() + if (m <= 2) 1 else 0, m, doy - (153 * mp + 2) / 5 + 1)
        }

        fun lengthOfMonth(year: Int, month: Int) = when (month) {
            2 -> if (year % 4 == 0 && year % 100 != 0 || year % 400 == 0) 29 else 28
            4, 6, 9, 11 -> 30
            else -> 31
        }
    }
}

enum class MealType { BREAKFAST, MORNING_SNACK, LUNCH, AFTERNOON_SNACK, DINNER, EVENING_SNACK, PRE_WORKOUT, POST_WORKOUT, CUSTOM }

/**
 * What the diary keeps. [items] are finished numbers, not references, so later catalogue or recipe
 * changes cannot alter history.
 */
@Serializable
data class LoggedMeal(
    val entryId: String,
    val profileId: String,
    val date: DiaryDate,
    val type: MealType,
    val name: String,
    val items: List<NutrientProfile>,
    val customType: String? = null,
    /** Identifies the AI request or import row that created the entry, to stop duplicates. */
    val sourceKey: String? = null,
    val revision: Int = 1,
    val deleted: Boolean = false,
) {
    /** A meal without items is an unknown meal, not one with zero calories. */
    internal val counted: List<NutrientProfile> get() = items.ifEmpty { listOf(NutrientProfile()) }
    val totals: NutritionTotals get() = NutritionCalculator.sum(counted)

    companion object {
        /** Calories only: the macros stay unknown. */
        fun manualCalories(entryId: String, profileId: String, date: DiaryDate, type: MealType, name: String, kcal: Double): LoggedMeal {
            NutritionCalculator.checkAmount(kcal, "calories")
            return LoggedMeal(entryId, profileId, date, type, name, listOf(NutrientProfile.of(ValueKind.USER_ENTERED, null, Nutrient.ENERGY to kcal)))
        }
    }
}

/** Targets come from the user. The engine has no defaults and recommends none. */
@Serializable
data class NutrientTarget(val nutrient: Nutrient, val amount: Double, val enabled: Boolean = true) {
    init { require(amount.isFinite() && amount > 0.0) { "A target must be positive" } }
}

data class TargetProgress(
    val nutrient: Nutrient,
    val consumed: Double?,
    val target: Double,
    val percent: Double?,
    val remaining: Double?,
    val over: Double?,
    /** False when some food did not report this nutrient, so [consumed] is a lower limit. */
    val complete: Boolean,
    val estimated: Boolean,
)

data class DaySummary(
    val date: DiaryDate,
    val totals: NutritionTotals,
    val byMeal: Map<MealType, NutritionTotals>,
    val progress: List<TargetProgress>,
    val mealCount: Int,
)

data class PeriodSummary(
    val from: DiaryDate,
    val to: DiaryDate,
    val totals: NutritionTotals,
    /** Averages use days that have an entry, because an unlogged day is unknown and not a fast. */
    val averagePerLoggedDay: Map<Nutrient, Double>,
    val loggedDays: Int,
    val calendarDays: Int,
    val days: List<DaySummary>,
)

/** Consumed nutrition only. Exercise calories are never read or subtracted here. */
object DiaryAggregator {
    /** Keeps the newest revision of each entry, then one entry per [LoggedMeal.sourceKey]. */
    fun effective(meals: List<LoggedMeal>, profileId: String): List<LoggedMeal> = meals
        .filter { it.profileId == profileId }
        .groupBy { it.entryId }.values.map { versions -> versions.maxBy { it.revision } }
        .groupBy { it.sourceKey ?: "entry:${it.entryId}" }.values
        // Deletions take part here. Otherwise deleting a meal would bring its duplicate back.
        .map { same -> same.sortedWith(compareByDescending<LoggedMeal> { it.revision }.thenBy { it.entryId }).first() }
        .filterNot { it.deleted }
        .sortedBy { it.entryId }

    fun day(meals: List<LoggedMeal>, profileId: String, date: DiaryDate, targets: List<NutrientTarget> = emptyList()): DaySummary =
        summarize(effective(meals, profileId).filter { it.date == date }, date, targets)

    fun period(meals: List<LoggedMeal>, profileId: String, from: DiaryDate, to: DiaryDate, targets: List<NutrientTarget> = emptyList()): PeriodSummary {
        require(from <= to && to.epochDay - from.epochDay <= 3700) { "Invalid period" }
        val byDate = effective(meals, profileId).filter { it.date in from..to }.groupBy { it.date }
        val days = byDate.entries.sortedBy { it.key }.map { summarize(it.value, it.key, targets) }
        val totals = NutritionCalculator.sum(byDate.values.flatten().flatMap { it.counted })
        val average = totals.values.mapNotNull { (n, _) ->
            // A day counts for a nutrient only when something that day reported it.
            val known = days.mapNotNull { it.totals[n] }
            if (known.isEmpty()) null else n to known.sum() / known.size
        }.toMap()
        return PeriodSummary(from, to, totals, average, days.size, (to.epochDay - from.epochDay + 1).toInt(), days)
    }

    fun week(meals: List<LoggedMeal>, profileId: String, anyDay: DiaryDate, firstDayOfWeek: Int = 1, targets: List<NutrientTarget> = emptyList()): PeriodSummary {
        require(firstDayOfWeek in 1..7)
        val start = anyDay.plusDays(-(anyDay.dayOfWeek - firstDayOfWeek).mod(7))
        return period(meals, profileId, start, start.plusDays(6), targets)
    }

    fun month(meals: List<LoggedMeal>, profileId: String, year: Int, month: Int, targets: List<NutrientTarget> = emptyList()): PeriodSummary =
        period(meals, profileId, DiaryDate(year, month, 1), DiaryDate(year, month, DiaryDate.lengthOfMonth(year, month)), targets)

    private fun summarize(meals: List<LoggedMeal>, date: DiaryDate, targets: List<NutrientTarget>): DaySummary {
        val totals = NutritionCalculator.sum(meals.flatMap { it.counted })
        return DaySummary(date, totals, meals.groupBy { it.type }.mapValues { (_, m) -> NutritionCalculator.sum(m.flatMap { it.counted }) },
            targets.filter { it.enabled }.map { progress(it, totals) }, meals.size)
    }

    fun progress(target: NutrientTarget, totals: NutritionTotals): TargetProgress {
        // Nothing eaten yet is a real zero. Something eaten with no data is unknown.
        val consumed = totals[target.nutrient] ?: if (totals.itemCount == 0) 0.0 else null
        val total = totals.values[target.nutrient]
        return TargetProgress(target.nutrient, consumed, target.amount, consumed?.let { it / target.amount * 100 },
            consumed?.let { (target.amount - it).coerceAtLeast(0.0) }, consumed?.let { (it - target.amount).coerceAtLeast(0.0) },
            complete = totals.itemCount == 0 || total?.complete == true, estimated = total?.estimated == true)
    }
}
