package com.adhils.fitness.core

import kotlin.test.*

class HealthAndCameraTest {
    private val steps = HealthMetric.STEPS
    private fun reading(m: HealthMetric = steps, v: Double? = 100.0, day: Long = 10, source: String? = "Watch app") = HealthReading(m, day, v, 1, 2, source)

    @Test fun importsNeedConsentAndNeverTouchManualEntries() {
        val manual = HealthReading(HealthMetric.SLEEP, 10, 400.0)
        val start = HealthState(mapOf(HealthMetric.SLEEP to 1L), listOf(manual))
        val after = HealthLog.merge(start, listOf(reading(HealthMetric.SLEEP, 380.0), reading()), 10, 99)
        assertContains(after.readings, manual); assertEquals(380.0, HealthLog.imported(after, HealthMetric.SLEEP, 10)!!.value)
        assertNull(HealthLog.imported(after, steps, 10))
        assertEquals(listOf(manual), HealthLog.deleteImported(after).readings)
        val off = HealthLog.revoke(after, HealthMetric.SLEEP)
        assertEquals(after.readings, off.readings); assertEquals(after.readings, HealthLog.merge(off, listOf(reading(HealthMetric.SLEEP, 1.0)), 10, 100).readings)
    }
    @Test fun missingStaysMissingAndIsNeverZero() {
        val on = HealthState(HealthMetric.entries.associateWith { 1L })
        val first = HealthLog.merge(on, listOf(reading(v = 500.0)), 10, 1)
        assertEquals(500.0, HealthLog.imported(HealthLog.merge(first, emptyList(), 10, 2), steps, 10)!!.value)
        assertTrue(HealthMetric.entries.filter { it != steps }.all { HealthLog.imported(first, it, 10) == null })
        assertTrue(HealthLog.merge(on, listOf(reading(v = null), reading(HealthMetric.HEART_RATE, 0.0), reading(v = Double.NaN)), 10, 1).readings.isEmpty())
        assertNull(HealthLog.merge(on, listOf(reading(HealthMetric.SLEEP, null)), 10, 1).readings.single().value)
        assertNull(HealthLog.unionMinutes(emptyList()))
    }
    @Test fun rereadingReplacesTheSameDayAndKeepsProvenance() {
        val on = HealthState(mapOf(steps to 1L))
        val twice = HealthLog.merge(HealthLog.merge(on, listOf(reading()), 10, 1), listOf(reading(v = 250.0, source = null)), 10, 2)
        assertEquals(250.0, twice.readings.single().value); assertNull(twice.readings.single().source)
        assertEquals(2, HealthLog.merge(twice, listOf(reading(day = 11)), 11, 3).readings.size)
    }
    @Test fun overlappingSleepIsCountedOnce() = assertEquals(90, HealthLog.unionMinutes(listOf(0L to 3_600_000L, 1_800_000L to 5_400_000L, 600_000L to 700_000L)))
    @Test fun oneProfileOwnsThePhonesHealthDataAndItNeverSyncs() {
        val s = ProfileStore().initialized(); val a = s.selectedId
        val linked = s.update { it.copy(health = HealthState(mapOf(steps to 1L), listOf(reading(source = "secret-watch").copy(importedAt = 1)))) }.add("B")
        assertEquals(a, HealthLog.otherOwner(linked, linked.selectedId)?.id); assertNull(HealthLog.otherOwner(linked, a))
        assertFalse(SyncEngine.records(linked.profiles.first().state).toString().contains("secret-watch"))
    }

    private fun squat(down: Boolean) = MutableList(33) { Joint(.5f, .5f) }.also { p ->
        fun set(i: Int, x: Float, y: Float) { p[i] = Joint(x, y) }
        set(11, .5f, .2f); set(13, .6f, .3f); set(15, .65f, .5f); set(23, .5f, .5f); set(25, .5f, .7f); set(27, .5f, .9f)
        if (down) { set(23, .3f, .68f); set(25, .55f, .65f); set(27, .55f, .9f) }
        listOf(11 to 12, 13 to 14, 15 to 16, 23 to 24, 25 to 26, 27 to 28).forEach { (a, b) -> p[b] = p[a].copy(x = p[a].x + .01f) }
    }
    @Test fun theDefaultClockMovesForward() {
        val clock = PoseTracker.monotonic(); val first = clock()
        while (clock() < first + 5) Unit
        assertTrue(clock() >= 5)
    }
    @Test fun repsCountAndLeavingTheFrameStopsEverything() {
        var t = 0L; val tracker = PoseTracker(Catalog.get("bodyweight-squat"), false) { t }
        repeat(60) { t += 50; tracker.frame(squat(it in 22..40), 1f) }
        assertEquals(1, tracker.latest.reps); assertTrue(tracker.latest.tracking)
        t += 50; assertFalse(tracker.frame(emptyList(), 1f).tracking)
    }
    @Test fun holdTimeNeedsATrackedBody() {
        var t = 0L; val tracker = PoseTracker(Catalog.get("wall-sit"), false) { t }
        repeat(40) { t += 100; tracker.frame(emptyList(), 1f); tracker.check() }
        assertEquals(0, tracker.latest.holdSeconds)
        repeat(33) { t += 100; tracker.frame(List(33) { Joint(.5f, .5f) }, 1f) }
        val held = tracker.latest.holdSeconds; assertTrue(held in 2..3)
        t += 5000; assertFalse(tracker.check().tracking); assertEquals(held, tracker.latest.holdSeconds)
    }
    @Test fun manualExercisesAreNotGuessed() {
        var t = 0L; val tracker = PoseTracker(Catalog.get("row"), true) { t }
        repeat(60) { t += 50; tracker.frame(squat(it in 22..40), 1f) }
        assertEquals(0, tracker.latest.reps)
    }
}
