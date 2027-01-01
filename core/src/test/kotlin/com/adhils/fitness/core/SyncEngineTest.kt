package com.adhils.fitness.core

import kotlin.test.*

/** Mirrors the rules in backend/sync_store.py. */
class FakeSyncServer {
    val rows = linkedMapOf<String, Pair<SyncRecord, Long>>(); private var seq = 0L
    fun push(changes: List<SyncChange>) = changes.map { c ->
        val row = rows[c.key]?.first
        when {
            row != null && row.deleted == c.deleted && (c.deleted || row.hash == c.hash) -> SyncPushResult(c.key, "applied", row.rev)
            row == null && c.deleted -> SyncPushResult(c.key, "applied", 0)
            (row?.rev ?: 0) != c.base_rev -> SyncPushResult(c.key, "conflict", row?.rev ?: 0, row?.hash ?: "", row?.deleted ?: true, row?.payload)
            else -> { rows[c.key] = SyncRecord(c.key, c.base_rev + 1, c.hash, c.deleted, c.payload) to ++seq; SyncPushResult(c.key, "applied", c.base_rev + 1) }
        }
    }
    fun pull(cursor: Long): SyncPullResponse {
        val page = rows.values.filter { it.second > cursor }.sortedBy { it.second }.take(3)
        return SyncPullResponse(page.map { it.first }, page.lastOrNull()?.second ?: cursor, rows.values.any { it.second > (page.lastOrNull()?.second ?: cursor) })
    }
}

class SyncEngineTest {
    private fun session(id: String, reps: Int = 8) = Session(id = id, startedAt = 1, finishedAt = 2, plan = listOf(PlannedExercise("rdl")),
        results = listOf(SetResult(id = "r$id", exerciseId = "rdl", setIndex = 0, reps = reps, savedAt = 2)))
    private fun phone(vararg s: Session) = AppState(sessions = s.toList(), sync = SyncState(enabled = true))
    private fun sync(start: AppState, server: FakeSyncServer): AppState {
        var s = start
        do { val page = server.pull(s.sync.cursor); s = SyncEngine.afterPull(s, page) } while (page.more)
        while (SyncEngine.pending(s).isNotEmpty()) { val batch = SyncEngine.pending(s).take(2); s = SyncEngine.afterPush(s, batch, server.push(batch)) }
        return s
    }

    @Test fun offlineChangesArriveOnceAndNothingIsLeftWaiting() {
        val server = FakeSyncServer()
        val first = sync(phone(session("a"), session("b")), server)
        assertTrue(SyncEngine.pending(first).isEmpty()); assertEquals(3, server.rows.size)
        val again = sync(first.copy(sessions = first.sessions + session("c")), server)
        assertEquals(4, server.rows.size); assertEquals(1, server.rows["session:a"]!!.first.rev)
        assertEquals(3, again.sessions.size)
    }
    @Test fun lostReplyIsRepeatedWithoutADuplicate() {
        val server = FakeSyncServer(); val start = phone(session("a"))
        server.push(SyncEngine.pending(start)) // the reply never arrives and the app restarts
        val restarted = AppJson.decodeFromString<AppState>(AppJson.encodeToString(AppState.serializer(), start))
        val done = sync(restarted, server)
        assertEquals(1, server.rows["session:a"]!!.first.rev); assertTrue(done.sync.conflicts.isEmpty()); assertEquals(1, done.sessions.size)
    }
    @Test fun editsMadeDuringARequestStayPending() {
        val server = FakeSyncServer(); val start = phone(session("a"))
        val sent = SyncEngine.pending(start); val replies = server.push(sent)
        val edited = start.copy(sessions = listOf(session("a", 12)))
        val after = SyncEngine.afterPush(edited, sent, replies)
        assertEquals(listOf("session:a"), SyncEngine.pending(after).map { it.key })
        sync(after, server); assertEquals(2, server.rows["session:a"]!!.first.rev)
    }
    @Test fun conflictingEditsAreKeptUntilTheUserChooses() {
        for (keepPhone in listOf(true, false)) {
            val server = FakeSyncServer(); val base = sync(phone(session("a")), server)
            sync(base.copy(sessions = listOf(session("a", 5))), server) // another copy of the profile syncs first
            val mine = sync(base.copy(sessions = listOf(session("a", 12))), server)
            assertEquals(12, mine.sessions.single().results.single().reps)
            assertEquals("session:a", mine.sync.conflicts.single().key)
            assertContains(server.rows["session:a"]!!.first.payload!!, "\"reps\":5")
            val resolved = sync(SyncEngine.resolve(mine, "session:a", keepPhone), server)
            assertEquals(if (keepPhone) 12 else 5, resolved.sessions.single().results.single().reps)
            assertContains(server.rows["session:a"]!!.first.payload!!, if (keepPhone) "\"reps\":12" else "\"reps\":5")
            assertTrue(resolved.sync.conflicts.isEmpty() && SyncEngine.pending(resolved).isEmpty())
        }
    }
    @Test fun anOlderRestoredCopyCatchesUpInsteadOfOverwriting() {
        val server = FakeSyncServer(); val old = sync(phone(session("a")), server)
        sync(old.copy(sessions = listOf(session("a", 11), session("b"))), server)
        val restored = sync(old, server)
        assertEquals(listOf(11, 8), restored.sessions.sortedBy { it.id }.map { it.results.single().reps }); assertTrue(restored.sync.conflicts.isEmpty())
    }
    @Test fun deletionsConflictWithEdits() {
        val server = FakeSyncServer(); val base = sync(phone(session("a")), server)
        sync(base.copy(sessions = emptyList()), server)
        val edited = sync(base.copy(sessions = listOf(session("a", 9))), server)
        assertTrue(edited.sync.conflicts.single().deleted); assertEquals(1, edited.sessions.size)
        val kept = sync(SyncEngine.resolve(edited, "session:a", true), server)
        assertFalse(server.rows["session:a"]!!.first.deleted); assertEquals(1, kept.sessions.size)
        assertTrue(sync(base, server).sync.conflicts.isEmpty())
    }
    @Test fun privateAndDeviceOnlyDataNeverLeaves() {
        val state = phone(session("a")).copy(chats = listOf(ChatEntry("you", "secret-chat")), videos = mapOf("rdl" to "secret-video"),
            profile = Profile(backendHostUrl = "http://secret-host", backendUserId = "secret-user", userSelfieUri = "secret-selfie"),
            weeklyCheckins = listOf(WeeklyCheckinRecord(id = "w", weekNumber = 1, date = "2026-01-01", frontPhotoUri = "/secret/photo.jpg")))
        val active = state.copy(sessions = state.sessions + Session(id = "open", plan = listOf(PlannedExercise("rdl"))))
        val sent = SyncEngine.pending(active).joinToString { it.key + it.payload }
        assertFalse("secret" in sent); assertFalse("open" in sent)
    }
    @Test fun invalidBackendRecordsAreHeldNotApplied() {
        val bad = SyncRecord("session:z", 1, "h", payload = """{"id":"other","finishedAt":2}""")
        val after = SyncEngine.afterPull(phone(session("a")), SyncPullResponse(listOf(bad), 1))
        assertEquals(1, after.sessions.size); assertEquals("session:z", after.sync.conflicts.single().key)
    }
    @Test fun aLateConfirmationFollowedByAnEditIsNotAConflict() {
        val server = FakeSyncServer(); val start = phone(session("a")); val batch = SyncEngine.pending(start)
        val sent = SyncEngine.beforePush(start, batch); server.push(batch) // reply lost
        val done = sync(sent.copy(sessions = listOf(session("a", 12))), server)
        assertTrue(done.sync.conflicts.isEmpty() && done.sync.sent.isEmpty()); assertEquals(12, done.sessions.single().results.single().reps)
        assertContains(server.rows["session:a"]!!.first.payload!!, "\"reps\":12")
    }
    @Test fun aRestoredBackendIsNoticed() {
        val synced = sync(phone(session("a")), FakeSyncServer()).let { it.copy(sync = it.sync.copy(cursor = 9)) }
        assertTrue(SyncEngine.backendWentBack(synced, SyncPullResponse(emptyList(), 9, top = 3)))
        assertFalse(SyncEngine.backendWentBack(synced, SyncPullResponse(emptyList(), 9, top = 9)))
        assertEquals(2, SyncEngine.pending(SyncEngine.forgetProgress(synced)).size)
    }
    @Test fun timesAreSentEvenWhenARecordIsMadeAndReadInTheSameMillisecond() = repeat(500) {
        val sent = SyncEngine.records(AppState(sessions = listOf(Session(finishedAt = 1, results = listOf(SetResult(exerciseId = "rdl", setIndex = 0)))), measurements = listOf(Measurement(weightKg = 80.0))))
        assertTrue(sent.filterKeys { it.startsWith("session:") }.values.all { "\"startedAt\"" in it && "\"savedAt\"" in it })
        assertTrue(sent.filterKeys { it.startsWith("measurement:") }.values.all { "\"at\"" in it })
    }
}
