package com.adhils.fitness.core

import kotlinx.serialization.encodeToString
import kotlin.test.*

/** In-memory storage that can fail on demand. */
class FakeStorage(var main: StoredSnapshot = StoredSnapshot.Missing, var copy: StoredSnapshot = StoredSnapshot.Missing) : SnapshotStorage {
    val damaged = mutableListOf<StoredSnapshot>(); var failSaves = false; var saves = 0
    override fun load() = main
    override fun loadBackup() = copy
    override fun save(json: String) { if (failSaves) error("disk full"); saves++; main = StoredSnapshot.Text(json) }
    override fun keepAsBackup() { copy = main }
    override fun setAsideDamaged() { damaged += main }
}

class StabilizationTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private fun finished(id: String, weight: Double, ago: Int, reps: Int = 10, rpe: Int? = 8, title: String = "Full Body", light: Boolean = false, program: String? = null) =
        Session(title = title, startedAt = now - ago * day, finishedAt = now - ago * day, light = light, programId = program,
            plan = listOf(PlannedExercise(id)), results = (0..2).map { SetResult(exerciseId = id, setIndex = it, reps = reps, weightKg = weight, rpe = rpe, savedAt = now - ago * day) })
    private fun json(store: ProfileStore) = AppJson.encodeToString(store)
    private val store = ProfileStore().initialized().update { it.copy(sessions = listOf(finished("rdl", 20.0, 3))) }

    @Test fun missingAndUnreadableDataAreNeverConfused() {
        assertEquals(LoadOutcome.Fresh, SnapshotGuard.open(FakeStorage()))
        assertIs<LoadOutcome.Loaded>(SnapshotGuard.open(FakeStorage(StoredSnapshot.Text(json(store)))))
        for (bad in listOf(StoredSnapshot.Unreadable("locked"), StoredSnapshot.Text(""), StoredSnapshot.Text("{broken"), StoredSnapshot.Missing)) {
            val failed = assertIs<LoadOutcome.Failed>(SnapshotGuard.open(FakeStorage(bad, StoredSnapshot.Text(json(store)))), bad.toString())
            assertEquals(1, failed.backup?.selected?.state?.sessions?.size)
        }
        assertNull(assertIs<LoadOutcome.Failed>(SnapshotGuard.open(FakeStorage(StoredSnapshot.Text("{broken"), StoredSnapshot.Unreadable("x")))).backup)
    }
    @Test fun retiredExercisesDoNotRejectHistory() {
        val old = store.update { it.copy(sessions = it.sessions + finished("retired-move", 5.0, 9), routines = listOf(SavedRoutine(name = "Old", plan = listOf(PlannedExercise("retired-move"))))) }
        val loaded = assertIs<LoadOutcome.Loaded>(SnapshotGuard.open(FakeStorage(StoredSnapshot.Text(json(old))))).store
        assertEquals(old.selected.state.sessions, loaded.selected.state.sessions)
        assertContains(Catalog.get("retired-move").name, "retired")
        assertFalse(validPlan(PlannedExercise("retired-move")))
    }
    @Test fun oldEquipmentLabelsAreUpgradedWithoutLosingUnknownOnes() {
        val old = ProfileStore().initialized().update { it.copy(profile = Profile(equipment = setOf("Resistance Bands", "Flat / Incline Bench", "Barbells", "Dumbbells"))) }
        assertEquals(setOf("Bands", "Bench", "Barbells", "Dumbbells"), SnapshotGuard.decode(json(old)).selected.state.profile.equipment)
    }
    @Test fun benchLiftsNeedDumbbellsToo() {
        assertFalse(Equipment.has(Catalog.get("bench-press"), setOf("Bench")))
        assertTrue(Equipment.has(Catalog.get("bench-press"), setOf("Bench", "Dumbbells")))
        assertTrue(Equipment.has(Catalog.get("bench-dip"), setOf("Flat / Incline Bench")))
        assertTrue(Equipment.has(Catalog.get("pushup"), emptySet()))
    }
    @Test fun lightAndGentleSessionsDoNotLowerLoads() {
        fun next(vararg s: Session) = Training.nextLoad("goblet-squat", AppState(profile = Profile(unit = "kg"), sessions = s.toList())).weightKg
        val normal = finished("goblet-squat", 20.0, 5)
        assertEquals(20.0, next(normal, finished("goblet-squat", 16.0, 1, light = true)))
        assertEquals(20.0, next(normal, finished("goblet-squat", 16.0, 1, title = "Full Body · Light")))
        assertEquals(20.0, next(normal, finished("goblet-squat", 5.0, 1, program = BeginnerGym.PROGRAM_ID)))
        assertEquals(16.0, next(finished("goblet-squat", 16.0, 1, light = true)))
        assertTrue(Training.generate(AppState(), CheckIn(energy = 1)).light)
    }
    @Test fun correctingASetKeepsTimeRestAndPosition() {
        var s = Session(plan = listOf(PlannedExercise("rdl"), PlannedExercise("curl")))
        s = Training.saveSet(s, SetResult(id = "one", exerciseId = "rdl", setIndex = 0, reps = 8, rpe = 7, notes = "good", savedAt = 5)).copy(currentExercise = 1, restUntil = 42)
        val edited = Training.saveSet(s, s.results.single().copy(id = "x", reps = 9, savedAt = 99))
        assertEquals(s.results.single().copy(reps = 9), edited.results.single())
        assertEquals(42, edited.restUntil); assertEquals(1, edited.currentExercise)
    }
    @Test fun supersetSkipsAPartnerWithFewerSets() {
        var s = Session(plan = listOf(PlannedExercise("goblet-squat", sets = 3, supersetGroup = "A"), PlannedExercise("plank", sets = 2, supersetGroup = "A")))
        for (i in 0..1) { s = Training.saveSet(s, SetResult(exerciseId = "goblet-squat", setIndex = i, reps = 8)); s = Training.saveSet(s, SetResult(exerciseId = "plank", setIndex = i, seconds = 30)) }
        assertEquals(0, Training.saveSet(s, SetResult(exerciseId = "goblet-squat", setIndex = 2, reps = 8)).currentExercise)
    }
    @Test fun coachEditsKeepExercisesTheyDoNotMention() {
        val s = Session(plan = listOf(PlannedExercise("rdl", supersetGroup = "A"), PlannedExercise("curl"), PlannedExercise("plank")))
        val state = AppState(profile = Profile(excluded = setOf("pushup")), sessions = listOf(s))
        fun apply(replace: Boolean, vararg c: PlanChange) = CoachChanges.apply(s, CoachProposal(s.id, 0, "x", replacePlan = replace, changes = c.toList()), state)
        val merged = apply(false, PlanChange("rdl", 4), PlanChange("press", 3))
        assertEquals(listOf("rdl", "curl", "plank", "press"), merged.plan.map { it.exerciseId })
        assertEquals("A", merged.plan.first().supersetGroup)
        assertEquals(listOf("press"), apply(true, PlanChange("press", 3)).plan.map { it.exerciseId })
        assertFails { apply(false, PlanChange("pushup", 3)) }
        assertFails { apply(false, PlanChange("band-row", 3)) }
    }
    @Test fun gentlePlanRulesFollowTheRoutineNotTheTitle() {
        val done = BeginnerGym.generate(AppState(), now).copy(title = "Renamed", finishedAt = now)
        val state = AppState(sessions = listOf(done))
        assertNotNull(BeginnerGym.unavailableReason(state, now + day))
        assertTrue(BeginnerGym.isProgram(SavedRoutine(name = "Mine", plan = done.plan)))
        assertTrue(BeginnerGym.isProgram(Session(title = BeginnerGym.title)))
        assertFalse(BeginnerGym.isProgram(SavedRoutine(name = "Mine", plan = listOf(PlannedExercise("rdl")))))
    }
    @Test fun timedPrescriptionsKeepTheirDuration() {
        fun p(id: String, target: String, seconds: Int? = null) = PlanPolicy.prescription(id, 3, target, seconds, 45)!!
        assertEquals(30, p("plank", "30s").seconds); assertEquals(45, p("plank", "30-45s").seconds)
        assertEquals(60, p("plank", "1 min").seconds); assertEquals(20, p("plank", "45s", 20).seconds)
        assertEquals(8 to 12, p("rdl", "8-12").let { it.minReps to it.maxReps })
        assertEquals(8 to 12, p("rdl", "30s").let { it.minReps to it.maxReps })
        assertNull(PlanPolicy.prescription("invented", 3, "8", null, 45))
    }
    @Test fun urgentSymptomsAreNotTreatedAsChat() {
        for (t in listOf("My chest hurts and I feel dizzy", "pain in my chest", "I can't breathe", "chest tightness")) assertTrue(OfflineCoach.isUrgent(t), t)
        for (t in listOf("Plan a chest workout", "My chest press is stuck", "sore legs")) assertFalse(OfflineCoach.isUrgent(t), t)
        assertContains(OfflineCoach.unavailable(AppState(), now), "can't answer")
    }
    @Test fun onlyValidatedMovementsCountAutomatically() {
        assertTrue(Catalog.get("press").autoCounted)
        for (id in listOf("dead-bug", "wall-pushup", "russian-twist", "row")) assertFalse(Catalog.get(id).autoCounted, id)
        assertEquals("timed", Catalog.get("suitcase-hold").effectiveCamera)
    }

    // Secure channel
    private fun hex(s: String) = s.encodeToByteArray()
    @Test fun hashesMatchPublishedVectors() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hash(hex("abc")).toHex())
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hash(hex("")).toHex())
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", Sha256.hash(hex("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq")).toHex())
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", Sha256().apply { repeat(1000) { update(ByteArray(1000) { 97 }) } }.digest().toHex())
        assertEquals("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", HmacSha256(hex("Jefe")).mac("what do ya want for nothing?").toHex())
        assertEquals("60e431591ee0b67f0d8a26aacbf5b77f8e0bc6213728c5140546040f0ee37f54",
            HmacSha256(ByteArray(131) { 0xaa.toByte() }).mac("Test Using Larger Than Block-Size Key - Hash Key First").toHex())
    }
    @Test fun aServerWithoutTheKeyIsRefused() {
        val forged = SecureHello(1, "s", "0".repeat(64), "server", "0".repeat(64))
        assertFailsWith<UnverifiedServerException> { SecureChannel("k".repeat(32), "1".repeat(64), forged) }
    }
}
