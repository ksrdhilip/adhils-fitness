package com.adhils.fitness.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What the user can choose to sync, each on its own. Only training was ever synced before these choices existed. */
@Serializable enum class SyncScope(val label: String, val detail: String, val kinds: Set<String>) {
    TRAINING("Workouts & recovery", "Finished workouts, routines, body weight, check-in notes, symptom reports and preferences", setOf("profile", "session", "routine", "measurement", "checkin", "symptom")),
    FOOD("Food diary", "Entries with their calories and nutrients. Never photos", setOf("food")),
    WATER("Water", "Each drink with its time", setOf("water")),
    SLEEP("Sleep diary", "Your own sleep estimates", setOf("sleep")),
    HABITS("Habits", "Your habits and the days you did them", setOf("habit")),
    MEALS("Saved meals & recipes", "Usual meals, recipes and remembered portions", setOf("myfood", "portion"));
    companion object { fun of(key: String) = key.substringBefore(':').let { kind -> entries.firstOrNull { kind in it.kinds } } }
}
@Serializable data class SyncEntry(val rev: Int, val hash: String)
@Serializable data class SyncConflict(val key: String, val rev: Int, val hash: String, val deleted: Boolean = false, val payload: String? = null)
/**
 * Sync progress, stored in the same atomic snapshot as the data. What is pending is worked out by comparing the
 * data with [entries], so there is no separate queue that could be lost, reordered or replayed after a restart.
 */
@Serializable data class SyncState(
    val enabled: Boolean = false, val cursor: Long = 0,
    val entries: Map<String, SyncEntry> = emptyMap(),
    val conflicts: List<SyncConflict> = emptyList(),
    /** Hashes sent but not yet confirmed. They identify our own version if the reply was lost. */
    val sent: Map<String, String> = emptyMap(),
    /** Highest position the backend has reported. A lower one later means it was restored from an older copy. */
    val seen: Long = 0,
    val lastSyncAt: Long? = null,
    val scopes: Set<SyncScope> = setOf(SyncScope.TRAINING),
    /** Sync only on a connection the phone doesn't count as metered. */
    val wifiOnly: Boolean = false
) {
    fun covers(key: String) = SyncScope.of(key).let { it != null && it in scopes }
    /** Same choices, no progress. */
    fun restarted() = SyncState(enabled = enabled, scopes = scopes, wifiOnly = wifiOnly)
}
@Serializable data class SyncChange(val key: String, val base_rev: Int, val hash: String, val deleted: Boolean = false, val payload: String? = null)
@Serializable data class SyncPushRequest(val user_id: String, val changes: List<SyncChange>)
@Serializable data class SyncPushResult(val key: String, val status: String, val rev: Int, val hash: String = "", val deleted: Boolean = false, val payload: String? = null)
@Serializable data class SyncPushResponse(val results: List<SyncPushResult>, val top: Long = 0)
@Serializable data class SyncRecord(val key: String, val rev: Int, val hash: String, val deleted: Boolean = false, val payload: String? = null)
@Serializable data class SyncPullResponse(val records: List<SyncRecord>, val cursor: Long, val more: Boolean = false, val top: Long? = null)

object SyncEngine {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    const val BATCH = 50
    /** Kinds every backend version accepts. */
    val baseKinds = SyncScope.TRAINING.kinds

    /** Settings that belong to this device or to the connection never leave the phone. */
    private fun portable(p: Profile): Profile {
        val d = Profile()
        return p.copy(backendUserId = null, backendServerId = null, backendHostUrl = d.backendHostUrl, userSelfieUri = null, goalAvatarUri = null,
            healthSyncEnabled = false, healthPermissions = emptyMap(), connectedWearable = null)
    }
    /** A photo never leaves with an entry, and neither does its place in the analysis queue. */
    private fun portable(e: FoodEntry) = e.copy(photo = null, photoStatus = null, problem = null, attempts = 0)
    /**
     * Only the kinds the user chose. Day totals aren't sent, because they are always worked out from the entries.
     * Entries without calories wait until they have some. Chats, photos, video links and the workout in progress are never included.
     */
    fun records(state: AppState): Map<String, String> = buildMap {
        val scopes = state.sync.scopes
        if (SyncScope.TRAINING in scopes) putAll(training(state))
        if (SyncScope.FOOD in scopes) state.diary.food.filter { it.kcalPerServing != null }.forEach { put("food:${it.id}", json.encodeToString(portable(it))) }
        if (SyncScope.WATER in scopes) state.diary.water.forEach { put("water:${it.id}", json.encodeToString(it)) }
        if (SyncScope.SLEEP in scopes) state.diary.sleep.forEach { put("sleep:${it.epochDay}", json.encodeToString(it)) }
        if (SyncScope.HABITS in scopes) state.diary.habits.forEach { put("habit:${it.id}", json.encodeToString(it.copy(doneDays = it.doneDays.sorted().toSet()))) }
        if (SyncScope.MEALS in scopes) {
            state.memory.foods.forEach { put("myfood:${it.id}", json.encodeToString(it)) }
            state.memory.portions.forEach { put("portion:${it.id}", json.encodeToString(it)) }
        }
    }
    private fun training(state: AppState): Map<String, String> = buildMap {
        put("profile", json.encodeToString(portable(state.profile)))
        state.sessions.filter { it.finishedAt != null }.forEach { put("session:${it.id}", json.encodeToString(it)) }
        state.routines.forEach { put("routine:${it.id}", json.encodeToString(it)) }
        state.measurements.forEach { put("measurement:${it.at}:${it.weightKg}", json.encodeToString(it)) }
        state.weeklyCheckins.forEach { put("checkin:${it.id}", json.encodeToString(it.copy(frontPhotoUri = null, sidePhotoUri = null))) }
        state.symptomReports.forEach { put("symptom:${it.sessionId}", json.encodeToString(it)) }
    }
    fun hash(payload: String) = Sha256.hash(payload.encodeToByteArray()).toHex()

    /** [kinds] are those the backend accepts; an older one would refuse the whole batch over one it doesn't know. */
    fun pending(state: AppState, kinds: Set<String>? = null): List<SyncChange> {
        val current = records(state)
        val blocked = state.sync.conflicts.map { it.key }.toSet()
        val changed = current.filterKeys { it !in blocked }.mapNotNull { (key, payload) ->
            val known = state.sync.entries[key]; val h = hash(payload)
            if (known?.hash == h) null else SyncChange(key, known?.rev ?: 0, h, payload = payload)
        }
        val removed = state.sync.entries.filterKeys { it !in current && it !in blocked && state.sync.covers(it) }.map { (key, e) -> SyncChange(key, e.rev, "", deleted = true) }
        return (changed + removed).filter { kinds == null || it.key.substringBefore(':') in kinds }
    }

    /**
     * Turning a kind off only stops it: what the backend already has stays there, and is never mistaken for deleted.
     * Turning one on reads the backend from the start again, because its records were skipped until now.
     */
    fun setScope(state: AppState, scope: SyncScope, on: Boolean): AppState {
        val sync = state.sync
        return state.copy(sync = if (on) sync.copy(scopes = sync.scopes + scope, cursor = if (scope in sync.scopes) sync.cursor else 0)
            else sync.copy(scopes = sync.scopes - scope, conflicts = sync.conflicts.filterNot { SyncScope.of(it.key) == scope }))
    }

    /** Save this before pushing. */
    fun beforePush(state: AppState, batch: List<SyncChange>) = state.copy(sync = state.sync.copy(sent = state.sync.sent + batch.associate { it.key to it.hash }))

    /** The backend was restored from an older copy: what it once confirmed may be gone, so compare everything again. */
    fun backendWentBack(state: AppState, response: SyncPullResponse) = response.top != null && response.top < maxOf(state.sync.cursor, state.sync.seen)
    fun forgetProgress(state: AppState) = state.copy(sync = state.sync.restarted())

    /** Records exactly what was sent, so an edit made while the request was in flight stays pending. */
    fun afterPush(state: AppState, sent: List<SyncChange>, results: List<SyncPushResult>, top: Long = 0): AppState {
        val byKey = sent.associateBy { it.key }
        var entries = state.sync.entries; var conflicts = state.sync.conflicts
        for (r in results) {
            val change = byKey[r.key] ?: continue
            when (r.status) {
                "applied" -> entries = if (change.deleted) entries - r.key else entries + (r.key to SyncEntry(r.rev, change.hash))
                "conflict" -> conflicts = conflicts.filterNot { it.key == r.key } + SyncConflict(r.key, r.rev, r.hash, r.deleted, r.payload)
            }
        }
        return state.copy(sync = state.sync.copy(entries = entries, conflicts = conflicts, seen = maxOf(state.sync.seen, top), sent = state.sync.sent - results.map { it.key }.toSet()))
    }

    /** [from] is the position that was asked for. If it was reset meanwhile, because another kind was turned on, it stays reset. */
    fun afterPull(state: AppState, response: SyncPullResponse, from: Long = state.sync.cursor): AppState {
        var next = state
        // Reports refer to sessions, so sessions go first.
        for (r in response.records.sortedBy { if (it.key.startsWith("symptom:")) 1 else 0 }) next = receive(next, r)
        return next.copy(sync = next.sync.copy(cursor = if (state.sync.cursor != from) state.sync.cursor else maxOf(from, response.cursor), seen = maxOf(next.sync.seen, response.top ?: 0)))
    }
    private fun receive(state: AppState, r: SyncRecord): AppState {
        if (!state.sync.covers(r.key)) return state
        val known = state.sync.entries[r.key]
        if (known != null && known.rev >= r.rev) return state
        // Our own earlier version coming back is a late confirmation. Later edits simply stay pending.
        if (state.sync.sent[r.key] == (if (r.deleted) "" else r.hash)) return state.copy(sync = state.sync.copy(sent = state.sync.sent - r.key,
            entries = if (r.deleted && records(state)[r.key] == null) state.sync.entries - r.key else state.sync.entries + (r.key to SyncEntry(r.rev, if (r.deleted) "" else r.hash))))
        val local = records(state)[r.key]; val localHash = local?.let(::hash)
        val untouched = localHash == known?.hash // also true when both are absent
        return when {
            r.deleted && local == null -> state.copy(sync = state.sync.copy(entries = state.sync.entries - r.key))
            !r.deleted && localHash == r.hash -> state.withEntry(r.key, SyncEntry(r.rev, r.hash))
            // A new phone's default profile settings are replaced only by an explicit choice.
            untouched -> applied(state, r) ?: state.withConflict(r)
            else -> state.withConflict(r)
        }
    }
    private fun AppState.withEntry(key: String, entry: SyncEntry) = copy(sync = sync.copy(entries = sync.entries + (key to entry),
        conflicts = sync.conflicts.filterNot { it.key == key }))
    private fun AppState.withConflict(r: SyncRecord) = copy(sync = sync.copy(conflicts = sync.conflicts.filterNot { it.key == r.key } +
        SyncConflict(r.key, r.rev, r.hash, r.deleted, r.payload)))

    /** Applies a backend copy, or returns null if it is not valid here. */
    private fun applied(state: AppState, r: SyncRecord): AppState? = runCatching {
        val id = r.key.substringAfter(':', "")
        val body = r.payload
        require(r.deleted || body != null)
        val changed = when (r.key.substringBefore(':')) {
            "profile" -> if (r.deleted) state else {
                val mine = state.profile
                state.copy(profile = json.decodeFromString<Profile>(body!!).copy(backendUserId = mine.backendUserId, backendServerId = mine.backendServerId,
                    backendHostUrl = mine.backendHostUrl, userSelfieUri = mine.userSelfieUri, goalAvatarUri = mine.goalAvatarUri,
                    healthSyncEnabled = mine.healthSyncEnabled, healthPermissions = mine.healthPermissions, connectedWearable = mine.connectedWearable))
            }
            "session" -> {
                val value = body?.let { json.decodeFromString<Session>(it) }?.also { require(it.id == id && it.finishedAt != null) }
                state.copy(sessions = (state.sessions.filterNot { it.id == id } + listOfNotNull(value)).sortedBy { it.finishedAt ?: Long.MAX_VALUE })
            }
            "routine" -> state.copy(routines = state.routines.filterNot { it.id == id } +
                listOfNotNull(body?.let { json.decodeFromString<SavedRoutine>(it) }?.also { require(it.id == id) }))
            "measurement" -> state.copy(measurements = (state.measurements.filterNot { "${it.at}:${it.weightKg}" == id } +
                listOfNotNull(body?.let { json.decodeFromString<Measurement>(it) })).sortedBy { it.at })
            "checkin" -> {
                val mine = state.weeklyCheckins.firstOrNull { it.id == id }
                state.copy(weeklyCheckins = (state.weeklyCheckins.filterNot { it.id == id } +
                    listOfNotNull(body?.let { json.decodeFromString<WeeklyCheckinRecord>(it) }?.also { require(it.id == id) }
                        ?.copy(frontPhotoUri = mine?.frontPhotoUri, sidePhotoUri = mine?.sidePhotoUri))).sortedBy { it.weekNumber })
            }
            "symptom" -> state.copy(symptomReports = state.symptomReports.filterNot { it.sessionId == id } +
                listOfNotNull(body?.let { json.decodeFromString<SymptomReport>(it) }?.also { require(it.sessionId == id) }))
            "food" -> {
                val mine = state.diary.food.firstOrNull { it.id == id }
                val value = body?.let { json.decodeFromString<FoodEntry>(it) }?.also { require(it.id == id && it.kcalPerServing in 0..9999 && it.servings in 0.01..99.0 && it.perServing.valid && it.items.all { i -> i.nutrients.valid }) }
                state.copy(diary = state.diary.copy(food = (state.diary.food.filterNot { it.id == id } +
                    listOfNotNull(value?.let(::portable)?.copy(photo = mine?.photo, photoStatus = mine?.photoStatus))).sortedBy { it.at }))
            }
            "water" -> state.copy(diary = state.diary.copy(water = (state.diary.water.filterNot { it.id == id } +
                listOfNotNull(body?.let { json.decodeFromString<WaterEntry>(it) }?.also { require(it.id == id && it.ml in 1..5000) })).sortedBy { it.at }))
            "sleep" -> state.copy(diary = state.diary.copy(sleep = state.diary.sleep.filterNot { it.epochDay.toString() == id } +
                listOfNotNull(body?.let { json.decodeFromString<SleepLog>(it) }?.also { require(it.epochDay.toString() == id && it.bedMinute in 0..1439 && it.wakeMinute in 0..1439) })))
            "habit" -> state.copy(diary = state.diary.copy(habits = body.let { b ->
                // Kept in place, so the list doesn't jump around.
                val value = b?.let { json.decodeFromString<Habit>(it) }?.also { require(it.id == id && it.name.isNotBlank()) }
                val at = state.diary.habits.indexOfFirst { it.id == id }
                if (value != null && at >= 0) state.diary.habits.toMutableList().also { it[at] = value } else state.diary.habits.filterNot { it.id == id } + listOfNotNull(value)
            }))
            "myfood" -> state.copy(memory = state.memory.copy(foods = state.memory.foods.filterNot { it.id == id } +
                listOfNotNull(body?.let { json.decodeFromString<MyFood>(it) }?.also { require(it.id == id && it.items.isNotEmpty() && it.servings in 0.1..100.0 && it.items.all { i -> i.nutrients.valid }) })))
            "portion" -> state.copy(memory = state.memory.copy(portions = state.memory.portions.filterNot { it.id == id } +
                listOfNotNull(body?.let { json.decodeFromString<LearnedPortion>(it) }?.also { require(it.id == id && it.grams in 0.1..5000.0) })))
            else -> error("Unsupported record")
        }.validated()
        if (r.deleted) changed.copy(sync = changed.sync.copy(entries = changed.sync.entries - r.key, conflicts = changed.sync.conflicts.filterNot { it.key == r.key }))
        else changed.withEntry(r.key, SyncEntry(r.rev, records(changed)[r.key]?.let(::hash) ?: r.hash))
    }.getOrNull()

    /** The user's decision. The phone's copy is sent as a new revision; the backend keeps the one it replaces. */
    fun resolve(state: AppState, key: String, keepPhone: Boolean): AppState {
        val c = state.sync.conflicts.firstOrNull { it.key == key } ?: return state
        if (keepPhone) {
            val cleared = state.copy(sync = state.sync.copy(conflicts = state.sync.conflicts - c))
            return if (c.deleted && records(state)[key] == null) cleared.copy(sync = cleared.sync.copy(entries = cleared.sync.entries - key))
            else cleared.withEntry(key, SyncEntry(c.rev, if (c.deleted) "" else c.hash))
        }
        return requireNotNull(applied(state, SyncRecord(c.key, c.rev, c.hash, c.deleted, c.payload))) { "The backend copy can't be used on this phone. Keep the phone's version instead." }
    }

    fun describe(key: String, state: AppState, conflict: SyncConflict? = null): String {
        val text = conflict?.payload ?: records(state)[key]
        return when (key.substringBefore(':')) {
            "profile" -> "Profile and preferences"
            "session" -> "Workout: " + (text?.let { runCatching { json.decodeFromString<Session>(it) }.getOrNull() }?.let { "${it.title}, ${it.results.size} sets" } ?: "deleted")
            "routine" -> "Routine: " + (text?.let { runCatching { json.decodeFromString<SavedRoutine>(it) }.getOrNull() }?.name ?: "deleted")
            "measurement" -> "Body weight entry"
            "checkin" -> "Weekly check-in details"
            "symptom" -> "Next-day symptom report"
            "food" -> "Food: " + (text?.let { runCatching { json.decodeFromString<FoodEntry>(it) }.getOrNull() }?.let { "${it.name}, ${it.kcal} kcal" } ?: "deleted")
            "water" -> "Drink: " + (text?.let { runCatching { json.decodeFromString<WaterEntry>(it) }.getOrNull() }?.let { "${it.ml} mL" } ?: "deleted")
            "sleep" -> "Sleep entry"
            "habit" -> "Habit: " + (text?.let { runCatching { json.decodeFromString<Habit>(it) }.getOrNull() }?.name ?: "deleted")
            "myfood" -> "Saved meal: " + (text?.let { runCatching { json.decodeFromString<MyFood>(it) }.getOrNull() }?.name ?: "deleted")
            "portion" -> "Remembered portion"
            else -> "Item"
        }
    }
}
