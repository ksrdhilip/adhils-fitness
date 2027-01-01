package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.aggregation.*
import com.adhils.fitness.nutrition.models.*
import kotlin.test.*

class DiaryTest {
    private val day = DiaryDate(2026, 3, 11)
    private fun meal(id: String, date: DiaryDate, kcal: Double, type: MealType = MealType.LUNCH, source: String? = null, who: String = "a", revision: Int = 1) =
        LoggedMeal(id, who, date, type, "m", listOf(profile(kcal, 10.0, 20.0, 5.0, 2.0)), sourceKey = source, revision = revision)

    @Test fun calendar() {
        assertEquals(0, DiaryDate(1970, 1, 1).epochDay); assertEquals(4, DiaryDate(1970, 1, 1).dayOfWeek); assertEquals(3, day.dayOfWeek)
        assertEquals(DiaryDate(2024, 2, 29), DiaryDate(2024, 2, 28).plusDays(1)); assertEquals(DiaryDate(2027, 1, 1), DiaryDate(2026, 12, 31).plusDays(1))
        for (d in -200000L..200000L step 997) assertEquals(d, if (DiaryDate.ofEpochDayOrNull(d) == null) d else DiaryDate.ofEpochDay(d).epochDay)
        assertNull(DiaryDate.parse("2026-02-30")); assertEquals("2026-03-11", DiaryDate.parse("2026-03-11").toString())
    }
    private fun DiaryDate.Companion.ofEpochDayOrNull(d: Long) = try { ofEpochDay(d) } catch (_: IllegalArgumentException) { null }

    @Test fun dayTotalsAndTargets() {
        val meals = listOf(meal("1", day, 400.0, MealType.BREAKFAST), meal("2", day, 700.0), meal("3", day.plusDays(1), 999.0), meal("4", day, 555.0, who = "b"))
        val s = DiaryAggregator.day(meals, "a", day, listOf(NutrientTarget(Nutrient.ENERGY, 1000.0), NutrientTarget(Nutrient.PROTEIN, 40.0), NutrientTarget(Nutrient.FAT, 50.0, enabled = false)))
        near(1100.0, s.totals[Nutrient.ENERGY]); near(400.0, s.byMeal.getValue(MealType.BREAKFAST)[Nutrient.ENERGY]); assertEquals(2, s.progress.size)
        near(110.0, s.progress[0].percent); near(100.0, s.progress[0].over); near(0.0, s.progress[0].remaining); near(20.0, s.progress[1].remaining)
    }

    @Test fun manualCaloriesDoNotInventMacros() {
        val manual = LoggedMeal.manualCalories("m", "a", day, MealType.DINNER, "Dinner out", 800.0)
        val s = DiaryAggregator.day(listOf(meal("1", day, 400.0), manual), "a", day, listOf(NutrientTarget(Nutrient.PROTEIN, 50.0)))
        near(1200.0, s.totals[Nutrient.ENERGY]); near(10.0, s.totals[Nutrient.PROTEIN]); assertFalse(s.progress.single().complete); near(0.5, s.totals.completeness(Nutrient.PROTEIN))
        assertNull(DiaryAggregator.day(listOf(manual), "a", day, listOf(NutrientTarget(Nutrient.PROTEIN, 50.0))).progress.single().consumed)
        near(0.0, DiaryAggregator.day(emptyList(), "a", day, listOf(NutrientTarget(Nutrient.PROTEIN, 50.0))).progress.single().consumed)
    }

    @Test fun duplicatesRevisionsAndDeletions() {
        val meals = listOf(meal("1", day, 400.0, source = "ai:1"), meal("1", day, 300.0, source = "ai:1", revision = 2), meal("9", day, 400.0, source = "ai:1"), meal("2", day, 50.0), meal("2", day, 50.0, revision = 2).copy(deleted = true))
        near(300.0, DiaryAggregator.day(meals, "a", day).totals[Nutrient.ENERGY])
    }

    @Test fun weekAndMonthAverageLoggedDaysOnly() {
        val meals = listOf(meal("1", DiaryDate(2026, 3, 9), 1000.0), meal("2", DiaryDate(2026, 3, 15), 2000.0), meal("3", DiaryDate(2026, 3, 16), 600.0), meal("4", DiaryDate(2026, 2, 28), 1.0))
        val w = DiaryAggregator.week(meals, "a", day)
        assertEquals(DiaryDate(2026, 3, 9), w.from); assertEquals(2, w.loggedDays); assertEquals(7, w.calendarDays); near(3000.0, w.totals[Nutrient.ENERGY]); near(1500.0, w.averagePerLoggedDay[Nutrient.ENERGY])
        assertEquals(DiaryDate(2026, 3, 8), DiaryAggregator.week(meals, "a", day, firstDayOfWeek = 7).from)
        val m = DiaryAggregator.month(meals, "a", 2026, 3); near(3600.0, m.totals[Nutrient.ENERGY]); near(1200.0, m.averagePerLoggedDay[Nutrient.ENERGY]); assertEquals(31, m.calendarDays)
    }
}
