package com.adhils.fitness.core

import kotlin.test.*

class DailyPlannerTest {
    private val ms = 86_400_000L
    private val epoch = 20_000L
    private val now = epoch * ms + ms / 2
    private fun day(name: String = "Wednesday") = CalendarDay(epoch, name) { it / ms }
    private fun trained(ago: Int, id: String = "curl", sets: Int = 3, rpe: Int = 8) = (now - ago * ms).let { t ->
        Session(startedAt = t, finishedAt = t, plan = listOf(PlannedExercise(id, sets = sets)), results = (0 until sets).map { SetResult(exerciseId = id, setIndex = it, reps = 10, rpe = rpe, savedAt = t) })
    }
    private fun main(s: DailySuggestion) = s.session!!.plan.map { Catalog.get(it.exerciseId) }.filter { it.pattern !in setOf("Warm-up", "Mobility") }

    @Test fun newProfileGetsVariedMovements() {
        for (focus in listOf("Freshest Muscles (Auto)", "Full Body")) for (minutes in listOf(20, 40, 60)) {
            val plan = Training.generate(AppState(), CheckIn(minutes = minutes, focus = focus)).plan.map { Catalog.get(it.exerciseId) }.filter { it.pattern !in setOf("Warm-up", "Mobility") }
            val patterns = plan.groupingBy { it.pattern }.eachCount()
            assertTrue(patterns.size >= 3, "$focus $minutes $patterns"); assertTrue(patterns.values.max() <= 2, "$focus $minutes $patterns")
        }
        val s = DailyPlanner.suggest(AppState(), day(), now)
        assertEquals(DailyKind.WORKOUT, s.kind); assertTrue(main(s).map { it.pattern }.distinct().size >= 3)
    }
    @Test fun varietyHoldsForOtherEquipmentAndFocus() {
        for (eq in listOf(setOf("Bodyweight"), setOf("Bands"), setOf("Dumbbells", "Bench"))) for (sessions in 0..3) {
            val state = AppState(profile = Profile(equipment = eq), sessions = (0 until sessions).map { trained(9 + it) })
            val s = DailyPlanner.suggest(state, day(), now, CheckIn(minutes = 45, focus = "Freshest Muscles (Auto)"))
            assertTrue(main(s).groupingBy { it.pattern }.eachCount().values.max() <= 2, "$eq ${main(s).map { it.id }}")
            assertTrue(main(s).all { Equipment.has(it, eq) })
        }
        assertTrue(Training.generate(AppState(), CheckIn(focus = "Lower Body")).plan.map { Catalog.get(it.exerciseId).pattern }.containsAll(listOf("Squat", "Hinge")))
    }
    @Test fun exclusionsNotesAndUnconfirmedEquipmentAreRespected() {
        val p = Profile(equipment = setOf("Bodyweight"), gymPreset = "Commercial Gym", excluded = setOf("bodyweight-squat", "pushup"), restrictions = "sore knee")
        val s = DailyPlanner.suggest(AppState(profile = p), day(), now)
        assertTrue(main(s).all { it.equipment == "Bodyweight" && it.id !in p.excluded })
        assertContains(s.cautions.single(), "not applied automatically")
    }
    @Test fun theReasonMatchesTheChosenFocus() {
        val s = DailyPlanner.suggest(AppState(profile = Profile(days = 4)), day(), now)
        assertTrue(s.reasons.any { it.startsWith(s.check!!.focus) }, s.reasons.toString())
    }
    @Test fun timeChangesTheLength() {
        fun size(m: Int) = main(DailyPlanner.suggest(AppState(), day(), now, CheckIn(minutes = m))).size
        assertTrue(size(20) < size(40) && size(40) < size(60))
    }
    @Test fun restDaysFollowTrainingNotAFixedCalendar() {
        fun kind(p: Profile, vararg ago: Int, on: String = "Wednesday") = DailyPlanner.suggest(AppState(profile = p, sessions = ago.map { trained(it) }), day(on), now).kind
        val regular = Profile(experience = "Intermediate", days = 4)
        assertEquals(DailyKind.WORKOUT, kind(regular)); assertEquals(DailyKind.DONE, kind(regular, 0))
        assertEquals(DailyKind.WORKOUT, kind(regular, 1)); assertEquals(DailyKind.REST, kind(regular, 1, 2))
        assertEquals(DailyKind.REST, kind(regular, 2, 3, 5, 6)); assertEquals(DailyKind.WORKOUT, kind(regular, 7, 8, 9, 10))
        assertEquals(DailyKind.REST, kind(Profile(days = 3), 1))
        for (d in listOf("Monday", "Sunday")) assertEquals(DailyKind.WORKOUT, kind(regular, on = d))
        val fixed = regular.copy(scheduleType = "specific_days", specificDays = setOf("Monday", "Friday"))
        assertEquals(DailyKind.REST, kind(fixed)); assertEquals(DailyKind.WORKOUT, kind(fixed, on = "Friday"))
        assertContains(DailyPlanner.suggest(AppState(profile = fixed), day(), now).reasons.single(), "Friday")
    }
    @Test fun theUsersChoiceWinsForThatDayOnly() {
        val s = AppState(profile = Profile(days = 3), sessions = listOf(trained(1)))
        assertEquals(DailyKind.WORKOUT, DailyPlanner.suggest(s.copy(dailyDecision = DailyDecision(epoch, "train")), day(), now).kind)
        assertEquals(DailyKind.REST, DailyPlanner.suggest(AppState(dailyDecision = DailyDecision(epoch, "rest")), day(), now).kind)
        assertEquals(DailyKind.WORKOUT, DailyPlanner.suggest(AppState(dailyDecision = DailyDecision(epoch - 1, "rest")), day(), now).kind)
    }
    @Test fun tiredMusclesAreAvoidedAndHeavyFatigueMeansAnEasyDay() {
        val p = Profile(experience = "Advanced", days = 6)
        val legs = AppState(profile = p, sessions = listOf(trained(1, "goblet-squat", 5, 10)))
        assertFalse(main(DailyPlanner.suggest(legs, day(), now)).any { it.pattern == "Squat" })
        val all = AppState(profile = p, sessions = listOf("goblet-squat", "rdl", "bench-press", "bent-over-row", "press", "curl", "plank", "calf-raise").map { trained(1, it, 6, 10) })
        assertEquals(DailyKind.RECOVERY, DailyPlanner.suggest(all, day(), now).kind)
    }
    @Test fun loggedWorkIsResumedAndSwapsStayCompatible() {
        val open = Session(plan = listOf(PlannedExercise("rdl")), results = listOf(SetResult(exerciseId = "rdl", setIndex = 0, reps = 8)))
        assertEquals(DailyKind.RESUME, DailyPlanner.suggest(AppState(sessions = listOf(open)), day(), now).kind)
        val s = Session(plan = listOf(PlannedExercise("rdl")))
        assertEquals("bridge", DailyPlanner.swap(s, "rdl", "bridge", AppState()).plan.single().exerciseId)
        assertFails { DailyPlanner.swap(s, "rdl", "hip-thrust", AppState()) }
    }
    @Test fun swapsSurviveARebuiltSuggestion() {
        val swaps = listOf("rdl" to "bridge", "bridge" to "good-morning", "missing" to "curl")
        repeat(2) { assertEquals(listOf("good-morning"), DailyPlanner.applySwaps(Session(plan = listOf(PlannedExercise("rdl"))), swaps, AppState()).plan.map { it.exerciseId }) }
    }
}
