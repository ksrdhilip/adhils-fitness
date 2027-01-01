package com.adhils.fitness

import com.adhils.fitness.core.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.test.*

internal const val KEY = "synthetic-key-for-tests-only-0123456789"

internal class MemoryStorage(var main: StoredSnapshot = StoredSnapshot.Missing, var copy: StoredSnapshot = StoredSnapshot.Missing) : SnapshotStorage, PhotoFiles {
    var fail = false; var damaged = 0; val photos = mutableSetOf<String>()
    override fun load() = main
    override fun loadBackup() = copy
    override fun save(json: String) { if (fail) error("disk full"); main = StoredSnapshot.Text(json) }
    override fun keepAsBackup() { copy = main }
    override fun setAsideDamaged() { damaged++ }
    override fun readPhoto(path: String) = if (path in photos) byteArrayOf(1, 2, 3) else null
    override fun deletePhoto(path: String): Boolean { photos -= path; return true }
}

/** Plays the backend, including its side of the secure channel. */
internal class FakeBackend(var serverId: String = "server-a", var key: String = KEY) : BackendTransport {
    enum class Mode { ONLINE, OFFLINE, LOSE_REPLY }
    var mode = Mode.ONLINE; var gate: CompletableDeferred<Unit>? = null; var gemini = true; var kinds: String? = null
    val paths = mutableListOf<String>(); val wire = mutableListOf<String>(); val bodies = mutableListOf<String>()
    val rows = linkedMapOf<String, Pair<SyncRecord, Long>>(); private var seq = 0L; var users = 0; var holdOn: String? = null; var helloGate: CompletableDeferred<Unit>? = null
    fun rewind() { seq = 0 }
    var plan = """[{"exerciseId":"bench-press","targetSets":3,"targetReps":"8"},{"exerciseId":"plank","targetSets":2,"targetReps":"30s","targetSeconds":30},{"exerciseId":"pushup","targetSets":3,"targetReps":"8-12"}]"""
    var food = """{"status":"estimated","name":"Rice bowl","portion":"1 bowl","kcal":580,"kcal_low":450,"kcal_high":720,"model":"fake","items":[{"name":"Rice","portion":"1 cup","kcal":580}]}"""
    private var keys: List<HmacSha256> = emptyList()
    override fun apiKey() = KEY

    private fun stream(k: HmacSha256, data: ByteArray) = ByteArray(data.size).also { out ->
        for (i in data.indices step 32) { val s = k.mac(ByteArray(8) { b -> ((i / 32).toLong() ushr (56 - 8 * b)).toByte() }); for (j in 0 until minOf(32, data.size - i)) out[i + j] = (data[i + j].toInt() xor s[j].toInt()).toByte() }
    }
    override suspend fun post(url: String, contentType: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int): HttpReply? {
        if (mode == Mode.OFFLINE) return null
        wire += url + headers + body.decodeToString()
        if (url.endsWith("/hello")) {
            helloGate?.await()
            val nonce = Json.parseToJsonElement(body.decodeToString()).jsonObject["client_nonce"]!!.jsonPrimitive.content
            val t = "$nonce|${"a".repeat(64)}|session|$serverId"; val root = HmacSha256(key.encodeToByteArray())
            val master = HmacSha256(root.mac("adhils-secure-v1|master|$t")); keys = listOf("c2s-enc", "s2c-enc", "s2c-mac").map { HmacSha256(master.mac(it)) }
            return HttpReply(200, AppJson.encodeToString(SecureHello.serializer(), SecureHello(1, "session", "a".repeat(64), serverId, root.mac("adhils-secure-v1|server-proof|$t").toHex())).encodeToByteArray())
        }
        val (enc, back, mac) = keys
        val plain = stream(enc, body.copyOf(body.size - 32)); val size = plain[2].toInt() and 255 shl 8 or (plain[3].toInt() and 255)
        val path = Json.parseToJsonElement(plain.decodeToString(4, 4 + size)).jsonObject["path"]!!.jsonPrimitive.content
        val content = plain.decodeToString(4 + size, plain.size); paths += path; bodies += content
        if (holdOn == null || path.endsWith(holdOn!!)) gate?.await()
        val reply = route(path, content).encodeToByteArray()
        if (mode == Mode.LOSE_REPLY) return null
        val head = """{"status":200}""".encodeToByteArray(); val c = stream(back, byteArrayOf(0, 0, 0, head.size.toByte()) + head + reply)
        return HttpReply(200, c + mac.mac(c))
    }
    private fun route(path: String, body: String): String = when {
        path == "/health" -> """{"gemini_active":$gemini${kinds?.let { ",\"sync_kinds\":$it" }.orEmpty()}}"""
        path.endsWith("/onboard") -> { val known = Regex("name=\"user_id\"\r\n\r\n([^\r]+)").find(body)?.groupValues?.get(1); """{"user_id":"${known ?: "user-${++users}"}"}""" }
        path.endsWith("/checkin") -> """{"ai_analysis":"looks steady"}"""
        path.endsWith("/food/estimate") -> food
        path.endsWith("/chat") -> if (gemini) """{"reply":"AI says hi","source":"gemini"}""" else """{"reply":"canned","source":"unavailable"}"""
        path.endsWith("/generate-workout") -> """{"plan":$plan}"""
        path.endsWith("/sync/pull") -> {
            val from = Json.parseToJsonElement(body).jsonObject["cursor"]!!.jsonPrimitive.long
            AppJson.encodeToString(SyncPullResponse.serializer(), SyncPullResponse(rows.values.filter { it.second > from }.map { it.first }, maxOf(from, seq), top = seq))
        }
        path.endsWith("/sync/push") -> { AppJson.encodeToString(SyncPushResponse.serializer(), SyncPushResponse(results = AppJson.decodeFromString(SyncPushRequest.serializer(), body).changes.map { c ->
            val row = rows[c.key]?.first
            if (row != null && row.hash == c.hash && row.deleted == c.deleted) SyncPushResult(c.key, "applied", row.rev)
            else if ((row?.rev ?: 0) != c.base_rev) SyncPushResult(c.key, "conflict", row?.rev ?: 0, row?.hash ?: "", row?.deleted ?: true, row?.payload)
            else { rows[c.key] = SyncRecord(c.key, c.base_rev + 1, c.hash, c.deleted, c.payload) to ++seq; SyncPushResult(c.key, "applied", c.base_rev + 1) }
        }, top = seq)) }
        else -> "{}"
    }
}

internal class FakeNetwork(var limited: Boolean? = false) : NetworkInfo {
    private var listener: (() -> Unit)? = null
    override fun metered() = limited
    override fun onConnected(callback: () -> Unit) { listener = callback }
    fun reconnect() { listener?.invoke() }
}
internal object NoCredentials : AiCredentials { override fun saveAiToken(origin: String, value: String) {} }

internal class FakeHealth : HealthSource {
    override val storeName = "Test Health"; var allow = true; var gate: CompletableDeferred<Unit>? = null; val asked = mutableListOf<Set<HealthMetric>>(); val days = mutableListOf<Pair<Long, Set<HealthMetric>>>()
    override fun request(metrics: Set<HealthMetric>, onResult: (Boolean) -> Unit) { asked += metrics; onResult(allow) }
    override suspend fun read(metrics: Set<HealthMetric>, epochDay: Long, dayStart: Long, now: Long): List<HealthReading> {
        days += epochDay to metrics; assertTrue(now > dayStart && now - dayStart <= 25 * 3_600_000L)
        gate?.await(); return if (HealthMetric.STEPS in metrics) listOf(HealthReading(HealthMetric.STEPS, epochDay, 1234.0, dayStart, now, "Synthetic watch")) else emptyList()
    }
}

class FitnessViewModelTest {
    private val health = FakeHealth()
    private val crashes = mutableListOf<Throwable>()
    @AfterTest fun nothingCrashed() { crashes.firstOrNull()?.let { throw AssertionError("Uncaught in the app", it) } }
    private val storage = MemoryStorage(); private val backend = FakeBackend()
    private fun app() = FitnessViewModel(storage, storage, BackendApi(backend, storage, Dispatchers.Unconfined), health, CoroutineScope(Dispatchers.Unconfined + SupervisorJob() + CoroutineExceptionHandler { _, e -> crashes += e }), background = false, network = FakeNetwork(), credentials = NoCredentials)
        // The AI coach has its own permission now. These tests are about what happens once it is given.
        .also { if (it.loadProblem.value == null && !storage.fail) it.allowCoach(true) }
    private fun saved() = SnapshotGuard.decode((storage.main as StoredSnapshot.Text).json)
    private fun FitnessViewModel.state() = store.value.selected.state
    private fun FitnessViewModel.workout(id: String = "rdl", reps: Int = 8) {
        startSuggestion(Session(plan = listOf(PlannedExercise(id))), store.value.selectedId)
        saveSet(SetResult(exerciseId = id, setIndex = 0, reps = reps)); finish()
    }

    @Test fun aFailedLoadNeverOverwritesTheFile() {
        val broken = StoredSnapshot.Text("{broken"); storage.main = broken
        val vm = app()
        assertNotNull(vm.loadProblem.value)
        vm.edit { it.copy(profile = it.profile.copy(name = "New")) }; vm.addProfile("Other")
        assertSame(broken, storage.main); assertEquals(1, vm.store.value.profiles.size)
        vm.startFresh()
        assertNull(vm.loadProblem.value); assertEquals(1, storage.damaged)
    }
    @Test fun theLastGoodCopyCanBeRestored() {
        app().workout(); app() // a second launch makes the copy
        storage.main = StoredSnapshot.Unreadable("locked")
        val vm = app(); assertContains(vm.loadProblem.value!!.backupSummary!!, "1 finished")
        vm.restoreBackup()
        assertEquals(1, vm.state().sessions.size); assertEquals(1, saved().selected.state.sessions.size); assertEquals(1, storage.damaged)
    }
    @Test fun aFailedSaveIsShownAndNotPretended() {
        val vm = app(); storage.fail = true
        vm.bodyWeight(80.0)
        assertContains(vm.error.value!!, "disk full"); assertTrue(vm.state().measurements.isEmpty())
    }
    @Test fun offlineTrainingNeedsNoBackendAndSurvivesARestart() {
        backend.mode = FakeBackend.Mode.OFFLINE
        val vm = app(); vm.workout(); vm.bodyWeight(80.0); vm.saveRoutine("Mine", listOf(PlannedExercise("rdl"))); vm.regenerateWorkout(CheckIn(minutes = 20))
        vm.logWeeklyCheckin(1, 80.0, null, null); vm.generateGoalWorkout(); vm.ask("How do I squat?")
        assertNull(vm.error.value); assertFalse(vm.busy.value)
        assertContains(vm.state().chats.last().text, "can't answer")
        assertEquals(vm.store.value, app().store.value)
    }
    @Test fun lateResultsStayWithTheProfileThatAskedForThem() {
        val vm = app(); val a = vm.store.value.selectedId
        storage.photos += listOf("front", "side")
        backend.gate = CompletableDeferred()
        vm.logWeeklyCheckin(1, 150.0, "front", "side", shareForAnalysis = true); vm.generateGoalWorkout()
        vm.addProfile("B"); backend.gate!!.complete(Unit)
        val b = vm.state()
        assertTrue(b.weeklyCheckins.isEmpty() && b.measurements.isEmpty() && b.sessions.isEmpty())
        val first = vm.store.value.profiles.first { it.id == a }.state
        assertEquals("looks steady", first.weeklyCheckins.single().aiAnalysis); assertEquals(1, first.measurements.size); assertEquals(1, first.sessions.size)
    }
    @Test fun clearingDropsLateResultsAndDeletesPhotosOnly() {
        val vm = app(); storage.photos += listOf("front", "side", "unrelated")
        backend.gate = CompletableDeferred()
        vm.logWeeklyCheckin(1, null, "front", "side", shareForAnalysis = true); vm.ask("hello")
        vm.clearProfileData(); backend.gate!!.complete(Unit)
        assertTrue(vm.state().weeklyCheckins.isEmpty() && vm.state().chats.isEmpty())
        assertEquals(setOf("unrelated"), storage.photos); val copy = SnapshotGuard.decode((storage.copy as StoredSnapshot.Text).json).selected.state
        assertTrue(copy.weeklyCheckins.isEmpty() && copy.chats.isEmpty()); assertTrue(backend.bodies.none { "hello" in it })
    }
    @Test fun photosAreSentOnlyWhenChosen() {
        val vm = app(); storage.photos += listOf("front", "side")
        vm.logWeeklyCheckin(1, null, "front", "side")
        assertTrue(backend.paths.none { it.endsWith("/checkin") })
        vm.logWeeklyCheckin(2, null, "front", "side", shareForAnalysis = true)
        assertEquals(1, backend.paths.count { it.endsWith("/checkin") })
    }
    @Test fun nothingPrivateGoesToAnImpostor() {
        backend.key = "a-different-key-entirely-000000000000"
        val vm = app(); vm.saveProfile(vm.state().profile.copy(name = "PrivateName")); vm.workout(); vm.setSyncEnabled(true); vm.ask("PrivateQuestion")
        assertFalse(vm.backendActive.value); assertTrue(backend.paths.isEmpty())
        assertTrue(backend.wire.all { "/hello" in it && KEY !in it && "Private" !in it })
        assertTrue(SyncEngine.pending(vm.state()).isNotEmpty()); assertContains(vm.syncProgress.value.message!!, "did not prove")
    }
    @Test fun theKeyAndDataAreNeverReadableOnTheWire() {
        val vm = app(); vm.saveProfile(vm.state().profile.copy(name = "PrivateName")); vm.workout(); vm.setSyncEnabled(true); vm.ask("PrivateQuestion")
        assertTrue(backend.bodies.any { "PrivateQuestion" in it })
        assertTrue(backend.wire.none { KEY in it || "PrivateQuestion" in it || "PrivateName" in it })
    }
    @Test fun offlineWorkSyncsOnceAfterRestartAndReconnect() {
        app().setSyncEnabled(true)
        backend.mode = FakeBackend.Mode.OFFLINE
        app().apply { workout(); bodyWeight(80.0); syncNow(); assertContains(syncProgress.value.message!!, "Waiting") }
        var vm = app(); val waiting = SyncEngine.pending(vm.state()).size; assertTrue(waiting >= 2)
        backend.mode = FakeBackend.Mode.LOSE_REPLY; vm.syncNow() // hello succeeds, replies are lost
        vm = app(); backend.mode = FakeBackend.Mode.ONLINE; vm.syncNow()
        assertTrue(SyncEngine.pending(vm.state()).isEmpty()); assertEquals("Everything is synced.", vm.syncProgress.value.message)
        vm.syncNow(); assertTrue(backend.rows.filterKeys { it != "profile" }.values.all { it.first.rev == 1 })
        assertEquals(1, backend.rows.keys.count { it.startsWith("session:") }); assertEquals(1, backend.users)
    }
    @Test fun aLostPushReplyIsNotDuplicated() {
        val vm = app(); vm.workout(); vm.syncProfileToBackend()
        vm.edit { it.copy(sync = it.sync.copy(enabled = true)) }
        backend.rows.clear(); val change = SyncEngine.pending(vm.state()).first { it.key.startsWith("session:") }
        backend.rows[change.key] = SyncRecord(change.key, 1, change.hash, payload = change.payload) to 0L // stored, but the app never heard
        vm.syncNow()
        assertEquals(1, backend.rows[change.key]!!.first.rev); assertEquals(1, vm.state().sessions.size); assertTrue(vm.state().sync.conflicts.isEmpty())
    }
    @Test fun conflictsAreShownAndResolvedByTheUser() {
        val vm = app(); vm.workout(); vm.setSyncEnabled(true)
        val key = backend.rows.keys.first { it.startsWith("session:") }; val row = backend.rows[key]!!.first
        val theirs = row.payload!!.replace("\"reps\":8", "\"reps\":5")
        backend.rows[key] = row.copy(rev = 2, hash = SyncEngine.hash(theirs), payload = theirs) to 99L
        vm.edit { s -> s.copy(sessions = s.sessions.map { it.copy(results = it.results.map { r -> r.copy(reps = 12) }) }) }
        vm.syncNow()
        assertEquals(key, vm.state().sync.conflicts.single().key); assertEquals(12, vm.state().sessions.single().results.single().reps); assertEquals(theirs, backend.rows[key]!!.first.payload)
        vm.resolveConflict(key, keepPhone = false)
        assertEquals(5, vm.state().sessions.single().results.single().reps); assertTrue(vm.state().sync.conflicts.isEmpty())
    }
    @Test fun aDifferentDatabasePausesUntilAccepted() {
        val vm = app(); vm.workout(); vm.setSyncEnabled(true)
        backend.serverId = "server-b"; backend.rows.clear(); val before = backend.paths.size
        vm.workout("curl"); vm.syncNow()
        assertTrue(vm.differentBackend.value); assertTrue(backend.rows.isEmpty()); assertTrue(backend.paths.drop(before).all { it == "/health" })
        vm.useThisBackend(); vm.syncNow()
        assertEquals(2, backend.rows.keys.count { it.startsWith("session:") })
    }
    @Test fun checkingTheBackendDoesNotRegister() {
        val vm = app(); vm.checkBackend(); assertTrue(vm.backendActive.value); assertEquals(0, backend.users)
        vm.setSyncEnabled(true); vm.deleteBackendCopy(); app(); assertEquals(1, backend.users)
    }
    @Test fun aNewBackendUserGetsEverythingAgain() {
        val vm = app(); vm.workout(); vm.setSyncEnabled(true); backend.rows.clear()
        vm.edit { it.copy(profile = it.profile.copy(backendUserId = null, backendServerId = null)) }; vm.syncProfileToBackend(); vm.syncNow()
        assertEquals(1, backend.rows.keys.count { it.startsWith("session:") })
    }
    @Test fun aRestoredOlderBackendGetsTheMissingRecords() {
        val vm = app(); vm.workout(); vm.setSyncEnabled(true); backend.rows.clear(); backend.rewind()
        vm.syncNow(); assertEquals(1, backend.rows.keys.count { it.startsWith("session:") }); assertEquals("Everything is synced.", vm.syncProgress.value.message)
    }
    @Test fun switchingSyncOffStopsTheNextBatch() {
        val vm = app(); vm.edit { s -> s.copy(measurements = (1..120).map { Measurement(it.toLong(), 80.0) }) }
        backend.holdOn = "/push"; backend.gate = CompletableDeferred()
        vm.setSyncEnabled(true); vm.setSyncEnabled(false); backend.gate!!.complete(Unit); assertEquals(1, backend.paths.count { it.endsWith("/push") }); assertFalse(vm.state().sync.enabled)
    }
    @Test fun aFailedCheckinKeepsItsPhotos() {
        val vm = app(); storage.photos += listOf("front", "side"); storage.fail = true; var closed = false
        vm.logWeeklyCheckin(1, 80.0, "front", "side", onSaved = { closed = true })
        assertFalse(closed); assertEquals(2, storage.photos.size)
    }
    @Test fun registeringTwiceKeepsOneUser() {
        val vm = app(); vm.syncProfileToBackend(); vm.syncProfileToBackend(); vm.checkBackend()
        assertEquals(1, backend.users); assertEquals("user-1", vm.state().profile.backendUserId)
    }
    @Test fun backendPlansFollowProfileRules() {
        storage.main = StoredSnapshot.Text(AppJson.encodeToString(ProfileStore.serializer(), ProfileStore().initialized().update { it.copy(profile = Profile(equipment = setOf("Bodyweight"), excluded = setOf("pushup"))) }))
        val vm = app(); vm.generateGoalWorkout()
        assertEquals(listOf("plank" to 30), vm.state().active!!.plan.map { it.exerciseId to it.seconds })
        backend.plan = """[{"exerciseId":"bench-press"}]"""; vm.generateGoalWorkout()
        assertTrue(vm.state().active!!.plan.all { PlanPolicy.allows(Catalog.get(it.exerciseId), vm.state().profile) } && vm.state().active!!.plan.isNotEmpty())
    }
    @Test fun aSavedGentleRoutineKeepsItsRecoveryRule() {
        val vm = app(); vm.startBeginnerGym()
        vm.saveSet(SetResult(exerciseId = "bridge", setIndex = 0, reps = 8)); vm.finish()
        val done = vm.state().sessions.single(); vm.saveRoutine("Mine", done.plan)
        vm.start(CheckIn(), vm.state().routines.single())
        assertContains(vm.error.value!!, "recovery day"); assertNull(vm.state().active)
    }
    @Test fun placesRememberTheirOwnEquipment() {
        val vm = app(); vm.switchGymPreset("Commercial Gym"); assertContains(vm.error.value!!, "equipment your gym has"); vm.error.value = null
        vm.confirmEquipment("Home Gym", setOf("Bands")); vm.confirmEquipment("Commercial Gym", setOf("Machines", "Dumbbells"))
        vm.switchGymPreset("Home Gym"); assertEquals(setOf("Bands", "Bodyweight"), vm.state().profile.equipment)
        vm.switchGymPreset("Commercial Gym"); assertEquals(setOf("Machines", "Dumbbells", "Bodyweight"), vm.state().profile.equipment)
    }
    @Test fun aiStatusAndRepliesAreHonest() {
        backend.gemini = false
        val vm = app(); assertTrue(vm.backendActive.value); assertFalse(vm.geminiActive.value); assertContains(vm.connectionStatus.value, "off")
        vm.ask("hello"); assertFalse("canned" in vm.state().chats.last().text)
        vm.ask("I have chest pain"); assertEquals(OfflineCoach.URGENT_TEXT, vm.state().chats.last().text)
    }
    @Test fun deletingTheBackendCopyKeepsThePhone() {
        val vm = app(); vm.workout(); vm.setSyncEnabled(true); vm.deleteBackendCopy()
        assertTrue(backend.paths.any { it == "/api/v1/user/user-1" }); assertFalse(vm.state().sync.enabled); assertEquals(1, vm.state().sessions.size); assertNull(vm.state().profile.backendUserId)
    }
    @Test fun healthReadingsAreOptInPerMetricAndPerProfile() {
        val vm = app(); assertTrue(health.asked.isEmpty())
        vm.setHealthMetric(HealthMetric.STEPS, true); vm.setHealthMetric(HealthMetric.HEART_RATE, true)
        assertEquals(listOf(setOf(HealthMetric.STEPS), setOf(HealthMetric.HEART_RATE)), health.asked)
        assertEquals("Synthetic watch", vm.state().health.readings.single().source)
        vm.addProfile("B"); vm.setHealthMetric(HealthMetric.STEPS, true)
        assertContains(vm.error.value!!, "linked to"); assertTrue(vm.state().health == HealthState()); vm.error.value = null
        health.allow = false; vm.selectProfile(vm.store.value.profiles.first().id); vm.setHealthMetric(HealthMetric.SLEEP, true)
        assertFalse(HealthMetric.SLEEP in vm.state().health.consents)
        assertTrue(backend.bodies.none { "Synthetic watch" in it || "1234" in it })
    }
    @Test fun pastDaysAreReadOnlyAfterTheCoachIsAllowed() {
        val vm = app(); val today = calendarDay().epochDay
        vm.setCoachUse(HealthMetric.STEPS, true); assertContains(vm.error.value!!, "Turn on"); vm.error.value = null
        vm.setHealthMetric(HealthMetric.STEPS, true); vm.setHealthMetric(HealthMetric.HEART_RATE, true)
        assertTrue(health.days.all { it.first == today }); health.days.clear()
        vm.setCoachUse(HealthMetric.STEPS, true)
        assertEquals(14, health.days.count { it.first < today }); assertTrue(health.days.filter { it.first < today }.all { it.second == setOf(HealthMetric.STEPS) })
        assertEquals(15, vm.state().health.readings.size); health.days.clear()
        vm.refreshHealth(); assertEquals(listOf(today), health.days.map { it.first }) // full days aren't read twice
        vm.setHealthMetric(HealthMetric.STEPS, false); assertTrue(vm.state().coach.healthUse.isEmpty())
        assertTrue(backend.bodies.none { "1234" in it })
    }
    @Test fun coachChoicesBelongToOneProfileAndLeaveAStartedWorkoutAlone() {
        val vm = app(); val a = vm.store.value.selectedId
        vm.startSuggestion(Session(plan = listOf(PlannedExercise("rdl", weightKg = 10.0))), a); val plan = vm.state().active!!.plan
        vm.setLoadTarget("rdl", 30.0); vm.setWeeklyGoal(2); vm.hideInsight("effort", null); vm.choose { it.copy(muscle = "Back") }
        assertEquals(plan, vm.state().active!!.plan); assertEquals(30.0, Training.nextLoad("rdl", vm.state()).weightKg)
        vm.addProfile("B"); assertEquals(CoachState(), vm.state().coach); assertEquals(3, vm.state().profile.days); assertNull(vm.choices.value.muscle)
        assertEquals(CoachState(), app().also { it.selectProfile(a); it.clearProfileData() }.state().coach)
    }
    private fun FitnessViewModel.foods() = state().diary.food
    private fun FitnessViewModel.total() = DiaryRules.total(foods())
    private fun FitnessViewModel.snap(name: String = "meal") { storage.photos += name; addFoodPhoto(store.value.selectedId, name) }
    private fun sent() = backend.paths.count { it.endsWith("/food/estimate") }

    @Test fun waterAndFoodUpdateTheTotalAndSurviveARestart() {
        backend.mode = FakeBackend.Mode.OFFLINE
        val vm = app(); listOf(200, 250, 500).forEach(vm::addWater); vm.addFood("Oats", 320, 1.0)
        assertEquals(950, vm.state().diary.water.sumOf { it.ml }); vm.undoLastDrink(); vm.editWater(vm.state().diary.water[0].id, 300)
        vm.saveSleep(1365, 390, 25, "Rested"); vm.saveHabit(null, "Walk", "Daily"); vm.toggleHabit(vm.state().diary.habits[0].id)
        assertEquals(550, vm.state().diary.water.sumOf { it.ml }); assertEquals(320, vm.total().kcal); assertEquals(vm.state().diary, app().state().diary)
    }
    @Test fun aPhotoIsNeverSentWithoutPermission() {
        val vm = app(); vm.snap()
        assertEquals(0, sent()); assertEquals(PhotoStatus.KEPT, vm.foods().single().photoStatus); assertNull(vm.total().kcal)
        vm.retryFood(vm.foods().single().id); assertEquals(0, sent()); assertNotNull(vm.error.value)
    }
    @Test fun anAllowedPhotoIsLoggedAutomaticallyAndCanBeCorrectedOrUndone() {
        val vm = app(); vm.allowFoodAnalysis(true); vm.snap()
        val e = vm.foods().single(); assertEquals("Rice bowl", e.name); assertTrue(e.estimated); assertEquals(580, vm.total().kcal); assertEquals("fake", e.estimate!!.model)
        vm.editFood(e.id, "Small bowl", 580, 0.5); assertEquals(290, vm.total().kcal)
        vm.removeFood(e.id); assertNull(vm.total().kcal); assertTrue("meal" in storage.photos)
        vm.putBackFood(); assertEquals(290, vm.total().kcal)
        vm.removeFood(e.id); vm.forgetRemoved(); assertFalse("meal" in storage.photos); vm.putBackFood(); assertTrue(vm.foods().isEmpty())
    }
    @Test fun anOfflinePhotoWaitsThroughARestartAndIsLoggedOnce() {
        app().allowFoodAnalysis(true); backend.mode = FakeBackend.Mode.OFFLINE
        app().apply { snap(); assertEquals(PhotoStatus.WAITING, foods().single().photoStatus); assertEquals(FoodTotal(null, 1, false, 1), total()) }
        backend.mode = FakeBackend.Mode.LOSE_REPLY; assertEquals(PhotoStatus.WAITING, app().foods().single().photoStatus)
        backend.mode = FakeBackend.Mode.ONLINE; val vm = app()
        assertEquals(580, vm.total().kcal); assertEquals(1, vm.foods().size); val n = sent(); vm.estimateWaitingFood(); assertEquals(n, sent())
        val ids = backend.bodies.filter { "name=\"photo\"" in it }.map { Regex("name=\"request_id\"\r\n\r\n([^\r]+)").find(it)!!.groupValues[1] }; assertEquals(1, ids.toSet().size)
    }
    @Test fun aFailedAnalysisAddsNothingAndSaysWhy() {
        val vm = app(); vm.allowFoodAnalysis(true)
        for (answer in listOf("""{"status":"no_food"}""", """{"status":"no_estimate"}""", """{"status":"estimated","name":"Soup","kcal":100}""", "{}")) {
            backend.food = answer; vm.snap(); val e = vm.foods().last(); assertEquals(PhotoStatus.NO_ESTIMATE, e.photoStatus, answer); assertNull(e.kcal); assertFalse(e.problem.isNullOrBlank())
        }
        assertNull(vm.total().kcal); vm.editFood(vm.foods()[0].id, "Soup", 150, 1.0); assertEquals(150, vm.total().kcal)
    }
    @Test fun aBusyBackendKeepsThePhotoWaiting() {
        val vm = app(); vm.allowFoodAnalysis(true); backend.food = """{"status":"unavailable"}"""; vm.snap()
        assertEquals(PhotoStatus.WAITING, vm.foods().single().photoStatus); assertNull(vm.foods().single().kcal)
    }
    @Test fun turningEstimatesOffWhileConnectingStopsTheUpload() {
        val vm = app(); vm.allowFoodAnalysis(true); vm.snap("first"); val sent = { backend.paths.count { it.endsWith("/food/estimate") } }; assertEquals(1, sent())
        val gate = CompletableDeferred<Unit>(); backend.helloGate = gate; vm.snap("second"); vm.allowFoodAnalysis(false); gate.complete(Unit)
        assertEquals(1, sent()); assertNull(vm.foods().last().kcal); assertEquals(PhotoStatus.KEPT, vm.foods().last().photoStatus)
    }
    @Test fun undoingAGlassRemovesThatGlass() {
        val vm = app(); vm.logGlass(250); val g = vm.glassAdded.value!!; vm.addWater(400); vm.undoGlass(g)
        assertEquals(listOf(400), vm.state().diary.water.map { it.ml })
    }
    @Test fun clearedDataCannotBePutBack() {
        val vm = app(); vm.addFood("Oats", 320, 1.0); vm.removeFood(vm.foods()[0].id); vm.clearProfileData(); vm.putBackFood(); assertTrue(vm.foods().isEmpty())
    }
    @Test fun savingAnUnchangedPortionKeepsIt() {
        for (v in listOf(2.3, 1.15, 0.57, 4.35, 1.0, 12.5)) { var x = v; repeat(5) { x = decimalPlain(x).toDouble() }; assertEquals(v, x) }
    }
    @Test fun aLatePhotoAnswerStaysWithItsProfileAndRespectsChanges() {
        val vm = app(); vm.allowFoodAnalysis(true); val a = vm.store.value.selectedId
        backend.holdOn = "/food/estimate"; backend.gate = CompletableDeferred(); vm.snap(); val id = vm.foods().single().id
        assertEquals(id, vm.analysingFood.value); vm.addProfile("B"); backend.gate!!.complete(Unit)
        assertTrue(vm.foods().isEmpty()); assertNull(vm.analysingFood.value)
        vm.selectProfile(a); assertEquals(580, vm.total().kcal)
        backend.gate = CompletableDeferred(); vm.snap("second"); val e = vm.foods().last(); vm.editFood(e.id, "Mine", 100, 1.0); backend.gate!!.complete(Unit)
        assertEquals("Mine", vm.foods().last().name); assertEquals(680, vm.total().kcal)
    }
    @Test fun withdrawingPermissionStopsWaitingPhotos() {
        val vm = app(); vm.allowFoodAnalysis(true); backend.mode = FakeBackend.Mode.OFFLINE; vm.snap(); vm.allowFoodAnalysis(false)
        backend.mode = FakeBackend.Mode.ONLINE; vm.estimateWaitingFood(); app(); assertEquals(0, sent())
    }
    @Test fun anImpostorNeverReceivesAFoodPhoto() {
        app().allowFoodAnalysis(true); backend.key = "a-different-key-entirely-000000000000"
        val vm = app(); vm.snap(); assertEquals(0, sent()); assertEquals(PhotoStatus.WAITING, vm.foods().single().photoStatus)
    }
    @Test fun clearingRemovesFoodPhotosAndLateAnswers() {
        val vm = app(); vm.allowFoodAnalysis(true); backend.holdOn = "/food/estimate"; backend.gate = CompletableDeferred(); vm.snap()
        vm.clearProfileData(); backend.gate!!.complete(Unit); assertEquals(Diary(), vm.state().diary); assertTrue(storage.photos.isEmpty())
    }
    @Test fun revokingWhileReadingDiscardsTheResult() {
        val vm = app(); health.gate = CompletableDeferred()
        vm.setHealthMetric(HealthMetric.STEPS, true); vm.setHealthMetric(HealthMetric.STEPS, false); health.gate!!.complete(Unit)
        assertTrue(vm.state().health.readings.isEmpty())
    }
    @Test fun onlyPrivateOrEncryptedAddressesAreAllowed() {
        for (ok in listOf("https://example.com", "http://192.168.1.5:8000", "http://10.0.0.2:8000", "http://172.20.1.1", "http://mac.local:8000")) assertTrue(BackendApi.isAllowedAddress(ok), ok)
        for (bad in listOf("http://example.com", "http://8.8.8.8", "http://172.32.0.1", "http://192.168.1.5@evil.com", "ftp://10.0.0.2", "http://10.0.0.999")) assertFalse(BackendApi.isAllowedAddress(bad), bad)
    }
}
