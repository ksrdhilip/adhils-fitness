package com.adhils.fitness.core

import kotlin.test.*

class DiaryTest {
    private val est = FoodEstimate("Rice bowl", "1 bowl", 580, 450, 720, listOf(FoodPart("Rice", "1 cup", 580)), "fake-model", 5)
    private fun photo(allowed: Boolean = true) = DiaryRules.addPhoto(Diary(foodAnalysisAllowedAt = if (allowed) 1L else null), "p", "/x/checkin_photos/a.jpg", 10, 1)

    @Test fun waterAddsUpPerDayAndCanBeCorrected() {
        var d = Diary(); DiaryRules.glasses.forEach { d = DiaryRules.addWater(d, it, 10, 1) }; d = DiaryRules.addWater(d, 100, 11, 2)
        assertEquals(950, d.waterOn(10).sumOf { it.ml }); d = DiaryRules.editWater(d, d.water[0].id, 300); assertEquals(1050, d.waterOn(10).sumOf { it.ml })
        for (bad in listOf(0, -5, 5001)) assertFails { DiaryRules.addWater(d, bad, 10, 1) }
    }
    @Test fun unknownCaloriesAreNeverCountedAsZero() {
        val d = photo(false)
        assertEquals(FoodTotal(null, 1, false, 1), DiaryRules.total(d.food)); assertEquals(PhotoStatus.KEPT, d.food.single().photoStatus)
        val more = DiaryRules.addFood(d, "Yogurt", 160, 1.5, 10, 2)
        assertEquals(FoodTotal(240, 2, false, 1), DiaryRules.total(more.food))
        assertEquals(FoodTotal(null, 0, false, 0), DiaryRules.total(emptyList()))
    }
    @Test fun anEstimateIsLoggedLabelledAndKeepsItsSource() {
        val d = DiaryRules.applyEstimate(photo(), "p", est); val e = d.food.single()
        assertEquals(580, e.kcal); assertTrue(e.estimated); assertEquals(est, e.estimate); assertTrue(DiaryRules.total(d.food).includesEstimates)
        val portion = DiaryRules.editFood(d, "p", "Rice bowl", 580, 0.5, 9).food.single(); assertEquals(290, portion.kcal); assertTrue(portion.estimated)
        val mine = DiaryRules.editFood(d, "p", "My bowl", 610, 1.0, 9).food.single(); assertFalse(mine.estimated); assertEquals(est, mine.estimate)
    }
    @Test fun failuresAndBadNumbersAddNothing() {
        assertNull(DiaryRules.failPhoto(photo(), "p", "No food").food.single().kcal)
        for (bad in listOf(est.copy(kcal = -1, low = -1), est.copy(kcal = 20000, high = 20000), est.copy(name = " "), est.copy(low = 600), est.copy(high = 100))) {
            val e = DiaryRules.applyEstimate(photo(), "p", bad).food.single(); assertNull(e.kcal, bad.toString()); assertEquals(PhotoStatus.NO_ESTIMATE, e.photoStatus)
        }
    }
    @Test fun aLateEstimateNeverReplacesTheUsersEntry() {
        val typed = DiaryRules.editFood(photo(), "p", "Soup", 200, 1.0, 3)
        assertEquals(200, DiaryRules.applyEstimate(typed, "p", est).food.single().kcal); assertEquals(200, DiaryRules.failPhoto(typed, "p", "x").food.single().kcal)
        assertTrue(DiaryRules.waiting(typed).isEmpty())
        val once = DiaryRules.applyEstimate(photo(), "p", est); assertEquals(once, DiaryRules.applyEstimate(once, "p", est.copy(kcal = 700, high = 800)))
    }
    @Test fun withdrawingPermissionTakesBackWaitingPhotos() {
        val off = DiaryRules.allowAnalysis(photo(), false, 2)
        assertEquals(PhotoStatus.KEPT, off.food.single().photoStatus); assertTrue(DiaryRules.waiting(off).isEmpty()); assertFails { DiaryRules.retryPhoto(off, "p") }
        assertEquals(1, DiaryRules.waiting(DiaryRules.retryPhoto(DiaryRules.allowAnalysis(off, true, 3), "p")).size)
    }
    @Test fun aPutBackPhotoRespectsWithdrawnPermission() {
        val e = photo().food.single(); assertEquals(PhotoStatus.KEPT, DiaryRules.putBack(Diary(), e).food.single().photoStatus)
        assertEquals(PhotoStatus.WAITING, DiaryRules.putBack(Diary(foodAnalysisAllowedAt = 1), e).food.single().photoStatus)
        assertEquals(1, DiaryRules.putBack(photo(), e).food.size)
    }
    @Test fun sleepIsTheUsersEstimateAcrossMidnight() {
        val log = SleepLog(10, 22 * 60 + 45, 6 * 60 + 30, 25, "Rested", 1); assertEquals(465, log.inBed); assertEquals(440, log.asleep)
        val d = DiaryRules.saveSleep(DiaryRules.saveSleep(Diary(), log), log.copy(awakeMinutes = 0)); assertEquals(1, d.sleep.size)
        assertFails { DiaryRules.saveSleep(d, log.copy(awakeMinutes = 465)) }; assertFails { DiaryRules.saveSleep(d, log.copy(wakeMinute = log.bedMinute)) }
    }
    @Test fun habitsRepeatAndToggleByDay() {
        var d = DiaryRules.saveHabit(DiaryRules.saveHabit(Diary(), null, "Walk", "Daily"), null, "Pack bag", "Training days"); d = DiaryRules.saveHabit(d, null, "Desk stretch", "Weekdays")
        val p = Profile(scheduleType = "specific_days", specificDays = setOf("Monday"))
        assertEquals(listOf("Walk"), DiaryRules.habitsFor(d, "Sunday", p).map { it.name }); assertEquals(3, DiaryRules.habitsFor(d, "Monday", p).size)
        val on = DiaryRules.toggleHabit(d, d.habits[0].id, 10); assertEquals(setOf(10L), on.habits[0].doneDays); assertEquals(d, DiaryRules.toggleHabit(on, d.habits[0].id, 10))
    }
    @Test fun theDiaryStaysOutOfSync() {
        val s = AppState(diary = DiaryRules.addFood(photo(), "secret-food", 100, 1.0, 10, 1))
        assertFalse("secret-food" in SyncEngine.records(s).toString() || "checkin_photos" in SyncEngine.records(s).toString())
    }
    @Test fun olderSavesStillOpen() {
        val json = """{"version":1,"selectedId":"a","profiles":[{"id":"a","state":{"profile":{"name":"Old","theme":"Dark"}}}]}"""
        val s = SnapshotGuard.decode(json).selected.state; assertEquals(Diary(), s.diary); assertEquals("Dark", s.profile.theme)
    }
    @Test fun todayAndWorkoutShareTheSameChoices() {
        val day = CalendarDay(20_000, "Wednesday") { it / 86_400_000 }; val c = SuggestionChoices(20_000, minutes = 20, noGym = true)
        val p = DailyPlanner.plan(AppState(), day, c, 20_000L * 86_400_000); assertTrue(p.session!!.plan.all { Catalog.get(it.exerciseId).equipment == "Bodyweight" })
        val old = p.session!!.plan[1].exerciseId; val new = Catalog.alternatives(old, p.state.profile).first { a -> p.session!!.plan.none { it.exerciseId == a.id } }.id
        assertTrue(DailyPlanner.plan(AppState(), day, c.copy(swaps = listOf(old to new)), 20_000L * 86_400_000).session!!.plan.any { it.exerciseId == new })
        assertEquals(SuggestionChoices(20_000), DailyPlanner.plan(AppState(), day, c.copy(epochDay = 19_999)).choices)
    }
}
