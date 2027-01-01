package com.adhils.fitness.core

import kotlin.test.*

class ActivityCoachTest {
    private val ms = 86_400_000L
    private val epoch = 20_000L
    private val today = CalendarDay(epoch, "Wednesday") { it / ms }
    private fun at(ago: Int) = (epoch - ago) * ms + ms / 2
    private fun trained(ago: Int, id: String = "goblet-squat", kg: Double = 20.0, reps: Int = 9, rpe: Int? = 7, sets: Int = 3, light: Boolean = false) = Session(startedAt = at(ago), finishedAt = at(ago), light = light,
        plan = listOf(PlannedExercise(id, sets = sets.coerceAtMost(10))), results = (0 until sets).map { SetResult(exerciseId = id, setIndex = it, reps = reps, weightKg = kg, rpe = rpe, savedAt = at(ago)) })
    private val profile = Profile(unit = "kg", weightStep = 2.0, days = 3, experience = "Intermediate", equipment = setOf("Dumbbells"))
    private fun state(vararg s: Session, p: Profile = profile) = AppState(profile = p, sessions = s.toList())
    private fun report(s: AppState) = ActivityCoach.report(s, today)
    private fun ids(s: AppState) = report(s).insights.map { it.id }

    @Test fun noDataMeansNoAdvice() {
        val r = report(AppState())
        assertTrue(r.insights.isEmpty()); assertTrue(r.notAssessed.any { "no finished workouts" in it })
        assertTrue(r.notAssessed.any { it.startsWith("Sleep: not used") } && r.notAssessed.any { it.startsWith("Steps: not used") })
    }
    @Test fun readyForMoreShowsItsEvidenceAndChangesNothing() {
        val s = state(trained(2, reps = 12)); val i = report(s).insights.single { it.id == "load-up:goblet-squat" }
        assertEquals(InsightAction.SetLoad("goblet-squat", 20.0, 22.0), i.action)
        assertEquals(epoch - 2 to epoch - 2, i.fromDay to i.toDay); assertContains(i.evidence.single().value, "12 × 20 kg (effort 7)"); assertEquals("Workouts you logged", i.source)
        assertNull(i.caution); assertContains(report(s.copy(profile = profile.copy(restrictions = "sore knee"))).insights.first { it.id.startsWith("load-up") }.caution!!, "sore knee")
    }
    @Test fun theUsersWeightIsUsedUntilTheNextSession() {
        val s = ActivityCoach.setTarget(state(trained(2, reps = 12)), "goblet-squat", 20.0, at(1))
        assertEquals(20.0, Training.nextLoad("goblet-squat", s).weightKg); assertFalse("load-up:goblet-squat" in ids(s))
        assertEquals(20.0, Training.nextLoad("goblet-squat", s.copy(sessions = s.sessions + trained(0, kg = 10.0, light = true))).weightKg)
        assertEquals(22.0, Training.nextLoad("goblet-squat", s.copy(sessions = s.sessions + trained(0, reps = 12))).weightKg)
        assertFails { ActivityCoach.setTarget(s, "goblet-squat", Double.NaN, 1) }; assertFails { ActivityCoach.setTarget(s, "invented", 5.0, 1) }
    }
    @Test fun missedRepsSuggestLessAndExclusionsAreLeftAlone() {
        val s = state(trained(5, reps = 5), trained(2, reps = 5))
        assertEquals(18.0, (report(s).insights.first { it.id == "load-down:goblet-squat" }.action as InsightAction.SetLoad).suggestedKg, .001)
        assertTrue(ids(s.copy(profile = profile.copy(excluded = setOf("goblet-squat")))).none { "goblet-squat" in it })
        assertTrue(ids(s.copy(profile = profile.copy(equipment = setOf("Bodyweight")))).none { "goblet-squat" in it })
    }
    @Test fun levelledOffNeedsWeeksOfHistory() {
        val flat = listOf(30, 24, 18, 11, 4).map { trained(it) }.toTypedArray()
        val i = report(state(*flat)).insights.first { it.id == "plateau:goblet-squat" }
        assertEquals(epoch - 30, i.fromDay); assertNull(i.action)
        val press = report(state(*listOf(30, 24, 18, 11, 4).map { trained(it, "press") }.toTypedArray())).insights.first { it.id == "plateau:press" }
        // The stand-in trains the same main muscle: a pike push-up, not a chest push-up.
        assertContains(press.advice, "swap in pike push-up")
        assertFalse("plateau:goblet-squat" in ids(state(*flat.take(4).toTypedArray())))
        assertFalse("plateau:goblet-squat" in ids(state(*flat.dropLast(1).toTypedArray(), trained(4, kg = 24.0))))
    }
    @Test fun restComesBeforeDoingMore() {
        val busy = (0..5).map { trained(it, reps = 12) }.toTypedArray()
        assertEquals("rest", ids(state(*busy)).first()); assertTrue(ids(state(*busy)).none { it.startsWith("load-up") || it.startsWith("muscle") })
        val spike = listOf(25, 21, 16, 10).map { trained(it) } + listOf(1, 3, 5).map { trained(it, sets = 10) }
        assertEquals("rest", ids(state(*spike.toTypedArray())).first())
        assertTrue("rest" in ids(state(*listOf(1, 3, 5).map { trained(it, rpe = 10) }.toTypedArray())))
        assertFalse("rest" in ids(state(trained(1), trained(4))))
    }
    @Test fun worseSymptomsPauseEverythingElseAndCannotBeHidden() {
        val gentle = trained(2, "bridge", 0.0).copy(programId = BeginnerGym.PROGRAM_ID)
        val s = state(trained(4, reps = 12), gentle).copy(symptomReports = listOf(SymptomReport(gentle.id, "worse", at(1))))
        assertEquals(listOf("symptoms"), ids(s)); assertEquals(listOf("symptoms"), ids(ActivityCoach.hide(s, "symptoms", null)))
        assertTrue("load-up:goblet-squat" in ids(s.copy(symptomReports = listOf(SymptomReport(gentle.id, "well", at(1))))))
    }
    @Test fun anUnmetGoalSuggestsASmallerOneAfterFourWeeks() {
        val s = state(trained(30), trained(20), trained(12), trained(5), trained(2), p = profile.copy(days = 5))
        assertEquals(InsightAction.SetWeeklyGoal(5, 1), report(s).insights.first { it.id == "schedule" }.action)
        assertNull(report(s.copy(profile = s.profile.copy(scheduleType = "specific_days", specificDays = setOf("Monday")))).insights.first { it.id == "schedule" }.action)
        val new = state(trained(6), p = profile.copy(days = 5)); assertFalse("schedule" in ids(new)); assertTrue(report(new).notAssessed.any { "needs 4 weeks" in it })
    }
    @Test fun aNeglectedMuscleIsOnlyRaisedIfItCanBeTrained() {
        val squats = listOf(20, 15, 9, 3).map { trained(it) }.toTypedArray()
        val gap = report(state(*squats)).insights.first { it.id.startsWith("muscle:") }; val m = (gap.action as InsightAction.TrainMuscle).muscle
        assertEquals("0", gap.evidence.first().value)
        val none = profile.copy(excluded = Catalog.exercises.filter { m in Recovery.extractMuscles(it) }.map { it.id }.toSet())
        assertFalse("muscle:$m" in ids(state(*squats, p = none)))
        val plan = Training.generate(state(*squats), CheckIn(targetMuscles = setOf(m))).plan
        assertTrue(plan.any { m in Recovery.extractMuscles(Catalog.get(it.exerciseId)) })
    }
    @Test fun missingEffortIsNamedNotAssumed() {
        val s = state(trained(8, reps = 12, rpe = null), trained(4, reps = 12, rpe = null), trained(2, reps = 12, rpe = null))
        assertContains(report(s).insights.first { it.id == "effort" }.evidence.single().value, "0 of 9"); assertFalse("load-up:goblet-squat" in ids(s))
    }
    @Test fun dismissedSuggestionsStayAwayAndComeBack() {
        val s = state(trained(2, reps = 12)); val id = "load-up:goblet-squat"
        assertFalse(id in ids(ActivityCoach.hide(s, id, epoch + 14))); assertEquals(1, report(ActivityCoach.hide(s, id, null)).hiddenCount)
        assertTrue(id in ids(ActivityCoach.hide(s, id, epoch)))
    }

    private fun reading(m: HealthMetric, ago: Int, v: Double?, partial: Boolean = false, source: String? = "Synthetic watch") =
        HealthReading(m, epoch - ago, v, at(ago), if (partial) at(ago) else (epoch - ago + 1) * ms, source, importedAt = 1)
    private fun health(use: Set<HealthMetric>, vararg r: HealthReading) = AppState(health = HealthState(use.associateWith { 1L }, r.toList()), coach = CoachState(healthUse = use))

    @Test fun sleepNeedsPermissionAndEnoughNights() {
        val nights = (0..4).map { reading(HealthMetric.SLEEP, it, 330.0) }.toTypedArray(); val on = setOf(HealthMetric.SLEEP)
        val i = report(health(on, *nights)).insights.single(); assertEquals("sleep", i.id)
        assertContains(i.source, "Synthetic watch"); assertContains(i.evidence[1].value, "5 of 7"); assertContains(i.evidence[0].value, "5h 30m")
        assertTrue(ids(health(on, *nights).let { it.copy(coach = CoachState()) }).isEmpty())
        val few = report(health(on, nights[0], nights[1], reading(HealthMetric.SLEEP, 2, null), reading(HealthMetric.SLEEP, 3, null)))
        assertTrue(few.insights.isEmpty()); assertTrue(few.notAssessed.any { "only 2 of the last 7" in it })
    }
    @Test fun partOfADayIsNotAStepTotal() {
        val on = setOf(HealthMetric.STEPS); val before = (8..14).map { reading(HealthMetric.STEPS, it, 9000.0) }
        assertEquals(listOf("steps"), ids(health(on, *(before + (1..6).map { reading(HealthMetric.STEPS, it, 4000.0) }).toTypedArray())))
        val part = report(health(on, *(before + (0..6).map { reading(HealthMetric.STEPS, it, 500.0, partial = true) }).toTypedArray()))
        assertTrue(part.insights.isEmpty()); assertTrue(part.notAssessed.any { "there are 0 and 7" in it })
    }
    @Test fun coachChoicesStayOnThePhone() {
        val s = ActivityCoach.setTarget(ActivityCoach.hide(state(), "secret-id", null), "rdl", 33.0, 1)
        assertFalse("secret-id" in SyncEngine.records(s).toString()); assertFalse("33.0" in SyncEngine.records(s).toString())
    }
}
