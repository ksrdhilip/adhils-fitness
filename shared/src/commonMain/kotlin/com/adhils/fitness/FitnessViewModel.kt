package com.adhils.fitness

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.adhils.fitness.core.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shown instead of the app when saved data exists but can't be used. Saving stays blocked until the user decides. */
data class LoadProblem(val reason: String, val backupSummary: String?)
/** The AI assistant's own state. It says nothing about the home server, and the home server says nothing about it. */
data class AiStatus(val state: State = State.CHECKING, val photos: Boolean = false, val problem: AiProblem.Kind? = null) {
    enum class State { CHECKING, AVAILABLE, UNAVAILABLE }
    val label: String get() = when (state) {
        State.CHECKING -> "Checking"
        State.AVAILABLE -> if (photos) "Available" else "Available, without photo analysis"
        State.UNAVAILABLE -> when (problem) { AiProblem.Kind.OFFLINE, null -> "Waiting for a connection"; AiProblem.Kind.SIGN_IN -> "Needs its access code"; AiProblem.Kind.LIMIT -> "Usage limit reached for now"; else -> "Not available right now" }
    }
}
data class SyncProgress(val running: Boolean = false, val message: String? = null)

open class FitnessViewModel(
    private val storage: SnapshotStorage = PlatformStorage,
    private val photos: PhotoFiles = PlatformStorage,
    private val api: BackendApi = BackendApi(PlatformBackendClient, PlatformStorage),
    private val health: HealthSource = PlatformHealth,
    scope: CoroutineScope? = null,
    private val background: Boolean = true,
    private val network: NetworkInfo = PlatformNetwork,
    private val credentials: AiCredentials = PlatformBackendClient,
    private val localFood: LocalFoodRecognizer = NoLocalRecognizer
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope
    private val mutex = Mutex()
    private val registration = Mutex()
    private val syncing = Mutex()
    /** Goes up when a profile's data is cleared, so late results for the old data are dropped. */
    private val epochs = mutableMapOf<String, Long>()
    private fun epochOf(id: String) = epochs[id] ?: 0L
    val store = MutableStateFlow(ProfileStore().initialized())
    val ready = MutableStateFlow(false)
    val loadProblem = MutableStateFlow<LoadProblem?>(null)
    val error = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val proposal = MutableStateFlow<CoachReply?>(null)
    val connectionStatus = MutableStateFlow("Not checked")
    val lastPrBadges = MutableStateFlow<List<String>>(emptyList())
    val livePostureFeedback = MutableStateFlow<String?>(null)
    val postureBusy = MutableStateFlow(false)
    /** The backend answered and proved it is the user's own. */
    val backendActive = MutableStateFlow(false)
    val geminiActive = MutableStateFlow(false)
    val aiStatus = MutableStateFlow(AiStatus())
    /** Record kinds the connected home server accepts. Null until it has answered. */
    val homeKinds = MutableStateFlow<Set<String>?>(null)
    /** The address now answers with a different database from the one this profile used. */
    val differentBackend = MutableStateFlow(false)
    val syncProgress = MutableStateFlow(SyncProgress())
    val checkinBusy = MutableStateFlow(false)

    private fun open() {
        work.launch {
            when (val outcome = SnapshotGuard.open(storage)) {
                LoadOutcome.Fresh -> loadProblem.value = null
                is LoadOutcome.Loaded -> {
                    store.value = outcome.store
                    loadProblem.value = null
                    // Best effort: an older copy is still useful if this one can't be made.
                    runCatching { storage.keepAsBackup() }
                    runCatching { photos.removeUnreferenced(outcome.store.profiles.flatMap { photoPaths(it.state) }.toSet()) }
                }
                is LoadOutcome.Failed -> loadProblem.value = LoadProblem(outcome.reason, outcome.backup?.let { copy ->
                    "${copy.profiles.size} profile${if (copy.profiles.size == 1) "" else "s"}, ${copy.profiles.sumOf { it.state.sessions.count { s -> s.finishedAt != null } }} finished workouts"
                })
            }
            ready.value = true
            if (loadProblem.value == null) {
                applyReminders(store.value.selectedId)
                refreshHealth()
                checkBackend()
                checkAi()
                estimateWaitingFood()
            }
        }
    }
    private fun applyReminders(id: String) { WorkoutNotificationManager.apply(profileOf(id)); WorkoutNotificationManager.applyWindDown(stateOf(id).diary.windDown); WorkoutNotificationManager.applyFood(stateOf(id).nutrition) }

    fun retryLoad() { ready.value = false; open() }

    /** Uses the last good copy. The unreadable file is kept next to it. */
    fun restoreBackup() = recover {
        val copy = (SnapshotGuard.open(storage) as? LoadOutcome.Failed)?.backup ?: error("There is no usable copy to restore.")
        storage.setAsideDamaged()
        storage.save(AppJson.encodeToString(copy))
        store.value = copy
    }
    /** Starts empty, keeping the unreadable file on the device. */
    fun startFresh() = recover {
        storage.setAsideDamaged()
        val fresh = ProfileStore().initialized()
        storage.save(AppJson.encodeToString(fresh))
        store.value = fresh
    }
    private fun recover(action: () -> Unit) {
        work.launch {
            try { mutex.withLock { action() }; loadProblem.value = null; checkBackend(); checkAi() }
            catch (e: Exception) { error.value = e.message ?: "Could not recover your data" }
        }
    }

    /** Saves first, then shows the result, so the screen never claims something that isn't stored. */
    private suspend fun commit(change: (ProfileStore) -> ProfileStore): Boolean = try {
        mutex.withLock {
            check(loadProblem.value == null) { "Your saved data needs attention before anything can be changed." }
            val next = change(store.value).validated()
            if (next != store.value) {
                storage.save(AppJson.encodeToString(next))
                store.value = next
            }
        }
        true
    } catch (e: CancellationException) { throw e } catch (e: Exception) {
        error.value = e.message ?: "Could not save changes"
        false
    }
    private fun mutate(change: (ProfileStore) -> ProfileStore) { work.launch { commit(change) } }

    /** For results that arrive later: only the profile that asked, and only if its data hasn't been cleared since. */
    private suspend fun commitFor(id: String, epoch: Long, change: (AppState) -> AppState): Boolean {
        if (epochOf(id) != epoch || store.value.profiles.none { it.id == id }) return false
        return commit { current -> if (epochOf(id) != epoch) current else current.update(id, change) }
    }
    /** Ends whatever was running for a profile that has been removed, without an error. */
    private class ProfileGone : CancellationException("The profile was removed.")
    private fun stateOf(id: String): AppState = (store.value.profiles.firstOrNull { it.id == id } ?: throw ProfileGone()).state
    private fun profileOf(id: String): Profile = stateOf(id).profile
    private fun hostOf(p: Profile) = p.backendHostUrl.ifBlank { PlatformBackendClient.defaultHostUrl }

    fun edit(id: String = store.value.selectedId, change: (AppState) -> AppState) = mutate { it.update(id, change) }
    fun selectProfile(id: String) = switchTo { it.select(id) }
    fun addProfile(name: String) = switchTo { it.add(name) }
    private fun switchTo(change: (ProfileStore) -> ProfileStore) {
        proposal.value = null; lastPrBadges.value = emptyList(); choices.value = SuggestionChoices(); forgetRemoved()
        work.launch {
            if (!commit(change)) return@launch
            // Each profile has its own backend settings, so nothing carries over from the previous one.
            backendActive.value = false; geminiActive.value = false; differentBackend.value = false; homeKinds.value = null; aiStatus.value = AiStatus()
            syncProgress.value = SyncProgress(); labelResult.value = null; ideas.value = null
            applyReminders(store.value.selectedId)
            refreshHealth()
            checkBackend()
            checkAi()
            estimateWaitingFood()
        }
    }
    fun saveProfile(profile: Profile) {
        val id = store.value.selectedId
        work.launch {
            // The form may have been open while the backend registration changed.
            if (commit { it.update(id) { s -> s.copy(profile = profile.copy(onboardingComplete = true, equipment = Equipment.normalize(profile.equipment),
                    backendUserId = s.profile.backendUserId, backendServerId = s.profile.backendServerId)) } } && store.value.selectedId == id)
                WorkoutNotificationManager.apply(profileOf(id))
        }
    }

    fun startBeginnerGym() = edit { state ->
        lastPrBadges.value = emptyList()
        state.copy(sessions = state.sessions + BeginnerGym.generate(state))
    }

    fun reportNextDaySymptoms(sessionId: String, status: String) = edit { state ->
        require(status in setOf("well", "worse"))
        val session = state.sessions.firstOrNull { it.id == sessionId && BeginnerGym.isProgram(it) && it.finishedAt != null }
            ?: error("Completed beginner session not found")
        require(nowMillis() - session.finishedAt!! >= 18L * 60 * 60 * 1000) { "Record symptoms the next day." }
        state.copy(symptomReports = state.symptomReports.filterNot { it.sessionId == sessionId } + SymptomReport(sessionId, status))
    }

    fun start(check: CheckIn, routine: SavedRoutine? = null) = edit { state ->
        val active = state.active
        require(active == null || active.results.isEmpty()) { "Resume or finish your current workout first." }
        lastPrBadges.value = emptyList()
        val base = if (active == null) state else state.copy(sessions = state.sessions.filterNot { it.id == active.id })
        val session = when {
            routine == null -> Training.generate(state, check)
            // The gentle gym plan keeps its recovery rules however it is started.
            BeginnerGym.isProgram(routine) -> BeginnerGym.generate(base)
            else -> Session(title = routine.name, plan = PlanPolicy.filter(routine.plan, state.profile), programId = routine.programId)
        }
        require(session.plan.isNotEmpty()) { "No exercises in this routine match the selected profile." }
        val sessionsWithoutUnstarted = if (active != null && active.results.isEmpty()) {
            state.sessions.filterNot { it.id == active.id }
        } else state.sessions
        state.copy(sessions = sessionsWithoutUnstarted + session)
    }

    /** Starts a suggestion exactly as the user reviewed it. */
    fun startSuggestion(session: Session, profileId: String) = edit(profileId) { state ->
        val active = state.active
        require(active == null || active.results.isEmpty()) { "Resume or finish your current workout first." }
        lastPrBadges.value = emptyList()
        val plan = PlanPolicy.filter(session.plan, state.profile)
        require(plan.size == session.plan.size) { "Your equipment or exclusions changed. Review the suggestion again." }
        state.copy(sessions = state.sessions.filterNot { it.id == active?.id } + session.copy(id = newId(), startedAt = nowMillis()))
    }
    fun decideToday(epochDay: Long, choice: String?) = edit { it.copy(dailyDecision = choice?.let { c -> DailyDecision(epochDay, c) }) }

    /** Rebuilds what is left of the current workout, always keeping exercises that already have logged sets. */
    private fun replan(state: AppState, check: CheckIn): AppState {
        val fresh = Training.generate(state, check)
        val active = state.active ?: return state.copy(sessions = state.sessions + fresh)
        val loggedIds = active.results.map { it.exerciseId }.toSet()
        val kept = active.plan.filter { it.exerciseId in loggedIds }
        val room = (fresh.plan.size - kept.size).coerceAtLeast(0)
        val plan = (kept + fresh.plan.filter { it.exerciseId !in loggedIds }.take(room)).distinctBy { it.exerciseId }
        val updated = active.copy(title = fresh.title, plan = plan, light = fresh.light, programId = null,
            currentExercise = active.currentExercise.coerceIn(plan.indices), revision = active.revision + 1)
        return state.copy(sessions = state.sessions.map { if (it.id == active.id) updated else it })
    }
    fun regenerateWorkout(check: CheckIn) = edit { state ->
        replan(state.copy(profile = state.profile.copy(minutes = check.minutes)), check)
    }

    private fun session(change: (Session) -> Session) = edit { state ->
        val active = state.active ?: error("No active workout")
        state.copy(sessions = state.sessions.map { if (it.id == active.id) change(it) else it })
    }

    fun saveSet(result: SetResult) = edit { state ->
        val active = state.active ?: error("No active workout")
        lastPrBadges.value = Recovery.detectPRs(state, active.id, result)
        val updated = Training.saveSet(active, result)
        state.copy(sessions = state.sessions.map { if (it.id == active.id) updated else it })
    }

    fun toggleSuperset(index: Int) = session { Training.toggleSupersetWithNext(it, index) }
    fun moveExercise(index: Int, delta: Int) = session { Training.moveExercise(it, index, delta) }
    fun adjustSetCount(exerciseId: String, delta: Int) = session { Training.adjustSetCount(it, exerciseId, delta) }

    /** Moves to another training place, remembering the equipment set for the one being left. */
    private fun atPlace(profile: Profile, preset: String, equipment: Set<String>): Profile = profile.copy(
        gymPreset = preset, equipment = equipment,
        savedEquipment = profile.savedEquipment + (profile.gymPreset to profile.equipment) + (preset to equipment)
    )
    fun switchGymPreset(preset: String, check: CheckIn? = null) = edit { state ->
        val equipment = if (preset == state.profile.gymPreset) state.profile.equipment else state.profile.savedEquipment[preset] ?: when (preset) {
            "Bodyweight / Travel" -> setOf("Bodyweight")
            "Commercial Gym" -> error("Choose the equipment your gym has first.")
            else -> setOf("Bodyweight", "Dumbbells", "Bands")
        }
        val checkIn = check ?: CheckIn(minutes = state.profile.minutes)
        val next = state.copy(profile = atPlace(state.profile, preset, equipment).copy(minutes = checkIn.minutes))
        if (next.active != null) replan(next, checkIn) else next
    }
    /** Saves the equipment the user ticked for a place and trains there from now on. */
    fun confirmEquipment(preset: String, equipment: Set<String>) = edit { state ->
        state.copy(profile = atPlace(state.profile, preset, Equipment.normalize(equipment) + "Bodyweight"))
    }

    fun nextExercise(index: Int) = session { it.copy(currentExercise = index.coerceIn(it.plan.indices)) }

    fun changeRest(delta: Long) = session {
        val now = nowMillis()
        it.copy(restUntil = if (delta == 0L) 0 else (it.restUntil.coerceAtLeast(now) + delta).coerceAtLeast(now))
    }

    fun adjustTimers(exerciseId: String, exerciseDelta: Int = 0, restDelta: Int = 0) = session { Training.adjustTimers(it, exerciseId, exerciseDelta, restDelta) }

    fun addExercise(newId: String) = edit { state ->
        val active = state.active ?: error("No active workout")
        val updated = Training.addExercise(active, newId, state)
        state.copy(sessions = state.sessions.map { if (it.id == active.id) updated else it })
    }

    fun removeExercise(exerciseId: String) = session { Training.removeExercise(it, exerciseId) }

    fun replace(oldId: String, newId: String, remember: Boolean) {
        val id = store.value.selectedId
        edit(id) { state ->
            val active = state.active ?: error("No active workout")
            val updated = Training.replace(active, oldId, newId, state.profile)
            state.copy(
                sessions = state.sessions.map { if (it.id == active.id) updated else it },
                profile = if (remember) state.profile.copy(excluded = state.profile.excluded + oldId) else state.profile
            )
        }
    }

    fun finish() = session {
        require(it.results.isNotEmpty()) { "Log a set before finishing, or discard the workout." }
        it.copy(finishedAt = nowMillis(), restUntil = 0, revision = it.revision + 1)
    }

    fun discard() = edit { it.copy(sessions = it.sessions.filter { s -> s.finishedAt != null }) }
    fun saveRoutine(name: String, plan: List<PlannedExercise>, programId: String? = null) = edit { it.copy(routines = it.routines + SavedRoutine(name = name, plan = plan, programId = programId)) }
    fun bodyWeight(value: Double) = edit { require(value.isFinite() && value in 1.0..650.0); it.copy(measurements = it.measurements + Measurement(weightKg = value)) }
    fun video(exerciseId: String, uri: String, profileId: String) = edit(profileId) { it.copy(videos = it.videos + (exerciseId to uri)) }
    private fun photoPaths(state: AppState) = state.weeklyCheckins.flatMap { listOfNotNull(it.frontPhotoUri, it.sidePhotoUri) }.toSet() + state.diary.photos

    /** Removes a profile with its photos, waiting requests and learned foods. A copy on the home server stays until it is deleted there. */
    fun removeProfile(id: String) {
        epochs[id] = epochOf(id) + 1
        forgetRemoved()
        work.launch {
            val old = store.value.profiles.firstOrNull { it.id == id }?.let { photoPaths(it.state) } ?: return@launch
            val wasSelected = store.value.selectedId == id
            if (!commit { it.remove(id) }) return@launch
            runCatching { storage.keepAsBackup() }.onFailure { error.value = "The profile was removed, but an older safety copy could not be replaced: ${it.message}" }
            removePhotos(old)
            if (wasSelected) switchTo { it }
        }
    }

    /** Clears this phone's copy, including check-in photos. A backend copy is only removed by [deleteBackendCopy]. */
    fun clearProfileData() {
        val id = store.value.selectedId
        epochs[id] = epochOf(id) + 1
        proposal.value = null; ideas.value = null; labelResult.value = null
        // Otherwise "Put back" could return an entry to a cleared profile.
        forgetRemoved()
        work.launch {
            val old = photoPaths(stateOf(id))
            if (!commit { it.update(id) { s -> AppState(profile = s.profile, ai = AiSettings(serviceUrl = s.ai.serviceUrl)) } }) return@launch
            // The last-good copy would otherwise still hold the cleared data.
            runCatching { storage.keepAsBackup() }.onFailure { error.value = "Data was cleared, but an older safety copy could not be replaced: ${it.message}" }
            removePhotos(old)
            WorkoutNotificationManager.applyWindDown(WindDown()); WorkoutNotificationManager.applyFood(NutritionSettings())
        }
    }
    private fun removePhotos(paths: Set<String>) {
        val used = store.value.profiles.flatMap { photoPaths(it.state) }.toSet()
        val left = (paths - used).count { path -> !runCatching { photos.deletePhoto(path) }.getOrDefault(false) }
        if (left > 0) error.value = "$left photo file${if (left == 1) "" else "s"} could not be deleted from this phone."
    }
    /** Photos picked for a check-in that was cancelled. */
    fun discardPhotos(paths: List<String>) = removePhotos(paths.toSet())

    fun deleteBackendCopy() {
        val id = store.value.selectedId
        work.launch {
            val p = profileOf(id)
            val uid = p.backendUserId; val server = p.backendServerId
            if (uid == null || server == null) { error.value = "This profile has no backend copy."; return@launch }
            syncing.withLock {
                try {
                    api.deleteUserData(hostOf(p), uid, server)
                    commit { it.update(id) { s -> s.copy(profile = s.profile.copy(backendUserId = null, backendServerId = null), sync = s.sync.restarted().copy(enabled = false)) } }
                    syncProgress.value = SyncProgress(message = "The backend copy was deleted and sync is off. This phone still has your data.")
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    error.value = "The backend copy was not deleted: ${e.message}"
                }
            }
        }
    }

    fun applyProposal() {
        val suggestion = proposal.value?.proposal ?: return
        edit { CoachChanges.applyToState(it, suggestion) }
        proposal.value = null
    }

    fun checkBackend() {
        val id = store.value.selectedId
        work.launch { connect(id, register = false) }
    }

    /** True when this profile's own backend answered and proved itself. Registers the profile only when something needs it. */
    private suspend fun connect(id: String, register: Boolean = true): Boolean {
        val p = profileOf(id)
        val host = hostOf(p)
        fun report(active: Boolean, gemini: Boolean, text: String, different: Boolean = false) {
            if (store.value.selectedId != id) return
            backendActive.value = active; connectionStatus.value = text; differentBackend.value = different
            // Only the older single-backend setup learns about AI here. A separate AI service reports for itself.
            if (usesHomeAi(id)) { geminiActive.value = gemini; aiStatus.value = if (gemini) AiStatus(AiStatus.State.AVAILABLE, photos = homePhotos[id] != false)
                else AiStatus(AiStatus.State.UNAVAILABLE, problem = if (active) AiProblem.Kind.BUSY else AiProblem.Kind.OFFLINE) }
        }
        val status = try { api.connect(host) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            report(false, false, "Waiting for your home server. ${e.message ?: "It can't be reached."} Everything is saved on this phone.")
            return false
        }
        if (hostOf(profileOf(id)) != host) return false
        if (p.backendServerId != null && p.backendServerId != status.serverId) {
            report(false, false, "Paused: this backend has a different database from the one this profile uses.", different = true)
            return false
        }
        homePhotos[id] = status.photosActive
        val kinds = status.syncKinds ?: SyncEngine.baseKinds
        kindsOf[id] = kinds
        if (store.value.selectedId == id) homeKinds.value = kinds
        if (register && !register(id, status.serverId, refresh = false)) {
            report(false, false, "Your backend answered but could not register this profile.")
            return false
        }
        val features = listOfNotNull("AI coach".takeIf { status.geminiActive }, "face swap".takeIf { status.faceswapActive })
        report(true, status.geminiActive, if (!usesHomeAi(id)) "Connected" else if (features.isEmpty()) "Connected. AI features are off on your backend." else "Connected: ${features.joinToString(" and ")} available")
        return true
    }
    private suspend fun register(id: String, serverId: String, refresh: Boolean): Boolean = registration.withLock {
        val p = profileOf(id); val epoch = epochOf(id)
        if (!refresh && !p.backendUserId.isNullOrBlank() && p.backendServerId == serverId) return@withLock true
        val user = api.register(hostOf(p), p.name.ifBlank { "Athlete" }, p.goalArchetype, p.gymPreset, p.backendUserId, serverId) ?: return@withLock false
        commitFor(id, epoch) {
            // A new backend user has none of this profile's records, whatever was confirmed before.
            val base = if (it.profile.backendUserId == user.userId) it else SyncEngine.forgetProgress(it)
            base.copy(profile = it.profile.copy(backendUserId = user.userId, backendServerId = user.serverId))
        }
    }

    fun syncProfileToBackend() {
        val id = store.value.selectedId
        work.launch {
            if (!connect(id)) return@launch
            val server = profileOf(id).backendServerId ?: return@launch
            if (!register(id, server, refresh = true)) error.value = "Your profile could not be updated on the backend."
        }
    }
    /** The user accepts a different database. Everything counts as unsent there. */
    fun useThisBackend() {
        val id = store.value.selectedId
        work.launch {
            if (commit { it.update(id) { s -> s.copy(profile = s.profile.copy(backendUserId = null, backendServerId = null), sync = s.sync.restarted()) } }) connect(id)
        }
    }

    fun updateBackendHost(newUrl: String) {
        val id = store.value.selectedId
        work.launch {
            if (commit { it.update(id) { s -> s.copy(profile = s.profile.copy(backendHostUrl = newUrl.trim())) } }) connect(id)
        }
    }
    private suspend fun reachable(id: String) = (backendActive.value && store.value.selectedId == id && profileOf(id).backendServerId != null) || connect(id)

    // AI connection -------------------------------------------------------------------------------------------------------

    private val homePhotos = mutableMapOf<String, Boolean?>()
    private val kindsOf = mutableMapOf<String, Set<String>>()
    private fun usesHomeAi(id: String) = stateOf(id).ai.serviceUrl.isBlank()
    private fun showAi(id: String, status: AiStatus) { if (store.value.selectedId == id) { aiStatus.value = status; geminiActive.value = status.state == AiStatus.State.AVAILABLE } }

    /**
     * How this profile reaches AI. With its own AI service nothing here contacts the home server, registers a profile or waits for
     * sync. Without one, the home backend answers as before.
     */
    private suspend fun route(id: String, photo: Boolean = false): AiRoute {
        val url = stateOf(id).ai.serviceUrl
        if (url.isNotBlank()) return api.cloud(url)
        if (!reachable(id)) throw AiProblem(AiProblem.Kind.OFFLINE)
        // Without an active model a photo stays here instead of being sent for nothing.
        if (photo && store.value.selectedId == id && !geminiActive.value && !(connect(id) && geminiActive.value)) throw AiProblem(AiProblem.Kind.BUSY)
        if (photo && homePhotos[id] == false) throw AiProblem(AiProblem.Kind.PHOTOS_OFF)
        val p = profileOf(id)
        return api.home(hostOf(p), p.backendUserId ?: throw AiProblem(AiProblem.Kind.OFFLINE), p.backendServerId, AiInfo(geminiActive.value, homePhotos[id] != false))
    }
    fun checkAi() { val id = store.value.selectedId; work.launch { checkAi(id) } }
    private suspend fun checkAi(id: String) {
        if (usesHomeAi(id)) return
        val url = stateOf(id).ai.serviceUrl
        val found = try { api.cloud(url).status().let { if (it.gemini) AiStatus(AiStatus.State.AVAILABLE, it.photos) else AiStatus(AiStatus.State.UNAVAILABLE, problem = AiProblem.Kind.BUSY) } }
            catch (e: AiProblem) { AiStatus(AiStatus.State.UNAVAILABLE, problem = e.kind) }
        if (stateOf(id).ai.serviceUrl == url) showAi(id, found)
    }
    /**
     * Sets or clears the AI service for this profile. The access code is stored for that address only. Moving to another address
     * withdraws earlier permissions, because they were given for a different service.
     */
    fun setAiService(address: String, accessCode: String?) {
        val id = store.value.selectedId
        val origin = if (address.isBlank()) "" else CloudAi.origin(address)
        if (origin == null) { error.value = "Enter the AI service address, starting with https://"; return }
        work.launch {
            try { if (!accessCode.isNullOrBlank()) credentials.saveAiToken(origin, accessCode.trim()) } catch (e: Exception) { error.value = e.message ?: "The access code could not be saved."; return@launch }
            val moved = stateOf(id).ai.serviceUrl != origin
            if (!commit { it.update(id) { s -> if (!moved) s else s.copy(ai = AiSettings(serviceUrl = origin), diary = DiaryRules.allowAnalysis(s.diary, false, nowMillis())) } }) return@launch
            showAi(id, AiStatus())
            if (moved) notice.value = "AI service changed. Choose again what may be sent to it."
            if (origin.isEmpty()) connect(id, register = false) else checkAi(id)
        }
    }
    /** Questions, plans and meal ideas. Food photos have their own permission. */
    fun allowCoach(allowed: Boolean) = edit { it.copy(ai = it.ai.copy(coachAllowedAt = if (allowed) it.ai.coachAllowedAt ?: nowMillis() else null)) }
    /** Recent messages that may go along with a question: none from before the user agreed, and none about symptoms. */
    private fun sendable(s: AppState): List<Pair<String, String>> = s.chats.filter { it.at >= (s.ai.coachAllowedAt ?: Long.MAX_VALUE) && it.text != OfflineCoach.URGENT_TEXT && !OfflineCoach.isUrgent(it.text) }.takeLast(6).map { it.role to it.text }
    private fun coachAllowed(id: String) = stateOf(id).ai.coachAllowedAt != null

    // Sync ---------------------------------------------------------------------------------------------------------

    fun setSyncEnabled(enabled: Boolean) {
        val id = store.value.selectedId
        work.launch {
            if (commit { it.update(id) { s -> s.copy(sync = s.sync.copy(enabled = enabled)) } } && enabled) sync(id)
            else if (!enabled) syncProgress.value = SyncProgress()
        }
    }
    fun syncNow() { val id = store.value.selectedId; work.launch { sync(id) } }
    fun setSyncScope(scope: SyncScope, on: Boolean) {
        val id = store.value.selectedId
        work.launch { if (commit { it.update(id) { s -> SyncEngine.setScope(s, scope, on) } } && on && stateOf(id).sync.enabled) sync(id) }
    }
    fun setSyncWifiOnly(on: Boolean) = edit { it.copy(sync = it.sync.copy(wifiOnly = on)) }
    fun resolveConflict(key: String, keepPhone: Boolean) {
        val id = store.value.selectedId
        work.launch { if (commit { it.update(id) { s -> SyncEngine.resolve(s, key, keepPhone) } }) sync(id) }
    }

    /** Returns true when nothing is left to send. Every step is saved, so it can stop anywhere and continue later. */
    private suspend fun sync(id: String): Boolean = syncing.withLock {
        if (store.value.profiles.none { it.id == id } || !stateOf(id).sync.enabled) return@withLock false
        val epoch = epochOf(id)
        fun show(progress: SyncProgress) { if (store.value.selectedId == id) syncProgress.value = progress }
        if (stateOf(id).sync.wifiOnly && network.metered() != false) { show(SyncProgress(message = "Waiting for Wi-Fi. Your changes are saved on this phone.")); return@withLock false }
        show(SyncProgress(running = true))
        try {
            if (!connect(id)) { show(SyncProgress(message = "Waiting. ${connectionStatus.value}")); return@withLock false }
            val p = profileOf(id)
            val host = hostOf(p); val user = p.backendUserId!!; val server = p.backendServerId!!
            // Switching sync off stops it before the next request.
            fun stopped() = !stateOf(id).sync.enabled
            while (true) {
                if (stopped()) return@withLock false
                val from = stateOf(id).sync.cursor
                val page = api.pull(host, user, server, from)
                val restored = SyncEngine.backendWentBack(stateOf(id), page)
                if (!commitFor(id, epoch) { if (restored) SyncEngine.forgetProgress(it) else SyncEngine.afterPull(it, page, from) }) return@withLock false
                // Turning another kind on meanwhile starts again from the beginning.
                if (!restored && !page.more && stateOf(id).sync.cursor >= from) break
            }
            while (true) {
                val batch = SyncEngine.pending(stateOf(id), kindsOf[id] ?: SyncEngine.baseKinds).take(SyncEngine.BATCH)
                if (batch.isEmpty()) break
                if (stopped() || !commitFor(id, epoch) { SyncEngine.beforePush(it, batch) }) return@withLock false
                val reply = api.push(host, user, server, batch)
                val results = reply.results
                check(batch.all { sent -> results.any { it.key == sent.key && it.status in setOf("applied", "conflict") } }) { "Your backend didn't confirm every change." }
                if (!commitFor(id, epoch) { SyncEngine.afterPush(it, batch, results, reply.top) }) return@withLock false
            }
            commitFor(id, epoch) { it.copy(sync = it.sync.copy(lastSyncAt = nowMillis())) }
            val conflicts = stateOf(id).sync.conflicts.size
            show(SyncProgress(message = if (conflicts == 0) "Everything is synced." else "$conflicts item${if (conflicts == 1) " needs" else "s need"} your decision."))
            true
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            show(SyncProgress(message = "Not finished: ${e.message} Your changes are safe on this phone and will be retried."))
            false
        } finally {
            if (syncProgress.value.running) show(SyncProgress())
        }
    }
    /** While the app is open, retries waiting changes, backing off when the home server isn't there. */
    private suspend fun autoSync() {
        var wait = 60_000L
        while (true) {
            delay(wait)
            if (loadProblem.value != null) continue
            val id = store.value.selectedId
            val synced = try { nothingToSync(id) || sync(id) } catch (_: ProfileGone) { true }
            wait = if (synced) 60_000L else minOf(wait * 2, 900_000L)
        }
    }
    private fun nothingToSync(id: String) = stateOf(id).let { !it.sync.enabled || SyncEngine.pending(it, kindsOf[id]).isEmpty() }
    /** The same for waiting photos, on its own schedule: neither ever waits for the other. */
    private suspend fun autoAnalyse() {
        var wait = 30_000L
        while (true) {
            delay(wait)
            if (loadProblem.value != null) continue
            val done = try { estimateFood(store.value.selectedId) } catch (_: ProfileGone) { true }
            wait = if (done) 30_000L else minOf(wait * 2, 900_000L)
        }
    }
    /** A connection came back: both queues get a chance at once instead of waiting for their next turn. */
    private fun reconnected() {
        if (!ready.value || loadProblem.value != null) return
        checkAi(); estimateWaitingFood()
        val id = store.value.selectedId
        work.launch { if (!nothingToSync(id)) sync(id) }
    }

    // Health readings ----------------------------------------------------------------------------------------------

    /** Turning a metric on asks the phone for that metric only. Turning it off stops reading it at once. */
    fun setHealthMetric(metric: HealthMetric, on: Boolean) {
        val id = store.value.selectedId
        val epoch = epochOf(id)
        if (!on) { edit(id) { it.copy(health = HealthLog.revoke(it.health, metric), coach = it.coach.copy(healthUse = it.coach.healthUse - metric)) }; return }
        HealthLog.otherOwner(store.value, id)?.let {
            error.value = "${health.storeName} on this phone is linked to ${it.state.profile.name.ifBlank { "another profile" }}. Turn it off there first, so readings don't mix."
            return
        }
        health.request(setOf(metric)) { answered ->
            if (!answered) { error.value = "${health.storeName} isn't available, or access to ${metric.label.lowercase()} wasn't allowed."; return@request }
            work.launch {
                val saved = commitFor(id, epoch) { s ->
                    check(HealthLog.otherOwner(store.value, id) == null) { "${health.storeName} is already linked to another profile." }
                    s.copy(health = s.health.copy(consents = s.health.consents + (metric to nowMillis())))
                }
                if (saved) readHealth(id)
            }
        }
    }
    fun refreshHealth() { val id = store.value.selectedId; work.launch { readHealth(id) } }
    fun deleteHealthReadings() = edit { it.copy(health = HealthLog.deleteImported(it.health)) }
    private suspend fun readHealth(id: String) {
        val start = stateOf(id)
        if (start.health.consents.isEmpty()) return
        val epoch = epochOf(id); val now = nowMillis(); val today = calendarDay(now).epochDay
        // Trends need whole past days. They are read only for metrics the user allowed the coach to use.
        val trend = start.coach.healthUse.filter { it in start.health.consents }.toSet()
        val found = mutableListOf<HealthReading>()
        try {
            for (day in (if (trend.isEmpty()) today else today - 14)..today) {
                val from = startOfEpochDay(day); val end = minOf(now, startOfEpochDay(day + 1))
                val wanted = if (day == today) start.health.consents.keys else trend.filter { m ->
                    // Skip days that are already stored in full.
                    val stored = HealthLog.imported(start.health, m, day)
                    stored == null || (m != HealthMetric.SLEEP && (stored.end ?: 0) < end)
                }.toSet()
                val (nights, rest) = wanted.partition { it == HealthMetric.SLEEP }
                if (rest.isNotEmpty()) found += health.read(rest.toSet(), day, from, end)
                // A night belongs to the day it ends, so the following evening is left out.
                if (nights.isNotEmpty()) found += health.read(nights.toSet(), day, from, minOf(end, from + 18 * 3_600_000L))
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            error.value = "${health.storeName} couldn't be read: ${e.message}"; return
        }
        // Merging checks consent again, in case it was withdrawn while reading.
        commitFor(id, epoch) { it.copy(health = HealthLog.merge(it.health, found, today, now)) }
    }

    // Food, water, sleep and habits ------------------------------------------------------------------------------------

    private fun diary(id: String = store.value.selectedId, change: (Diary) -> Diary) = edit(id) { it.copy(diary = change(it.diary)) }
    private fun today() = calendarDay().epochDay

    /** A short message at the bottom of the screen. */
    val notice = MutableStateFlow<String?>(null)
    /** Counts glasses added with one tap, so the screen can confirm each and offer Undo. */
    data class Glass(val profileId: String, val entryId: String, val ml: Int)
    val glassAdded = MutableStateFlow<Glass?>(null)
    /** Undoes exactly the glass that was named, whatever was logged since. */
    fun undoGlass(g: Glass) = diary(g.profileId) { d -> d.copy(water = d.water.filterNot { it.id == g.entryId }) }
    fun logGlass(ml: Int) {
        val id = store.value.selectedId
        work.launch {
            val entry = newId()
            if (commit { it.update(id) { s -> s.copy(diary = DiaryRules.addWater(s.diary, ml, today(), nowMillis(), entry)) } }) glassAdded.value = Glass(id, entry, ml)
        }
    }
    fun addWater(ml: Int) = diary { DiaryRules.addWater(it, ml, today(), nowMillis()) }
    fun editWater(entryId: String, ml: Int) = diary { DiaryRules.editWater(it, entryId, ml) }
    fun removeWater(entryId: String) = diary { d -> d.copy(water = d.water.filterNot { it.id == entryId }) }
    fun undoLastDrink() = diary { d -> d.waterOn(today()).lastOrNull()?.let { last -> d.copy(water = d.water - last) } ?: d }

    fun addFood(name: String, kcal: Int, servings: Double) = diary { DiaryRules.addFood(it, name, kcal, servings, today(), nowMillis()) }
    fun editFood(entryId: String, name: String, kcal: Int, servings: Double) = diary { DiaryRules.editFood(it, entryId, name, kcal, servings, nowMillis()) }

    /** The last removed entry, so a mistaken Undo can itself be undone. Its photo is deleted only once this is let go. */
    data class Removed(val profileId: String, val entry: FoodEntry)
    val removedFood = MutableStateFlow<Removed?>(null)
    fun removeFood(entryId: String) {
        val id = store.value.selectedId
        val entry = stateOf(id).diary.food.firstOrNull { it.id == entryId } ?: return
        work.launch {
            if (!commit { it.update(id) { s -> s.copy(diary = s.diary.copy(food = s.diary.food.filterNot { f -> f.id == entryId })) } }) return@launch
            forgetRemoved()
            removedFood.value = Removed(id, entry)
        }
    }
    fun putBackFood() {
        val r = removedFood.value ?: return
        removedFood.value = null
        edit(r.profileId) { s -> s.copy(diary = DiaryRules.putBack(s.diary, r.entry)) }
        estimateWaitingFood()
    }
    fun forgetRemoved() {
        val r = removedFood.value ?: return
        removedFood.value = null
        r.entry.photo?.let { removePhotos(setOf(it)) }
    }

    /** Whose food photo the camera or library is open for, so the result still arrives if Android rebuilds the screen. */
    var foodPhotoFor: String? = null

    /** The user's answer to "analyse later?" when they take a photo without a connection. */
    var analyseNextPhoto = true
    /** Takes one waiting photo back out of the queue. */
    fun stopWaiting(entryId: String) = diary { DiaryRules.stopWaiting(it, entryId) }

    /** Saves the photo entry first, for the profile that opened the camera, then asks for an estimate if that is allowed. */
    fun addFoodPhoto(profileId: String, path: String, analyse: Boolean = analyseNextPhoto) {
        foodPhotoFor = null; analyseNextPhoto = true
        work.launch {
            val saved = commit { it.update(profileId) { s -> s.copy(diary = DiaryRules.addPhoto(s.diary, newId(), path, today(), nowMillis(), analyse)) } }
            if (!saved) { removePhotos(setOf(path)); return@launch }
            estimateFood(profileId)
        }
    }
    fun allowFoodAnalysis(allowed: Boolean) = diary { DiaryRules.allowAnalysis(it, allowed, nowMillis()) }
    fun retryFood(entryId: String) {
        val id = store.value.selectedId
        work.launch { if (commit { it.update(id) { s -> s.copy(diary = DiaryRules.retryPhoto(s.diary, entryId)) } }) estimateFood(id) }
    }
    fun estimateWaitingFood() { val id = store.value.selectedId; work.launch { estimateFood(id) } }

    private val estimating = Mutex()
    /** Entry being analysed right now, for progress on screen. */
    val analysingFood = MutableStateFlow<String?>(null)
    /** Returns true when nothing is left waiting. The entry ID makes a repeat after a lost reply return the first answer. */
    private suspend fun estimateFood(id: String): Boolean = estimating.withLock {
        // One photo that keeps failing must not hold up the ones after it.
        val failed = mutableSetOf<String>(); var lost = 0
        while (true) {
            if (store.value.profiles.none { it.id == id }) return@withLock true
            val epoch = epochOf(id)
            val entry = DiaryRules.waiting(stateOf(id).diary).firstOrNull { it.id !in failed } ?: break
            fun wanted() = epochOf(id) == epoch && store.value.profiles.any { it.id == id } && DiaryRules.waiting(stateOf(id).diary).any { it.id == entry.id }
            try {
                val route = if (localFood.available) null else route(id, photo = true)
                // Permission or the entry may have gone while connecting.
                if (!wanted()) { failed += entry.id; continue }
                analysingFood.value = entry.id
                val answer = if (route == null) onThisPhone(entry.photo!!) else route.food(entry.id, entry.photo!!, MemoryRules.hints(stateOf(id).memory), ::wanted)
                val saved = commitFor(id, epoch) { s -> s.copy(diary = when (answer) {
                    is FoodAnswer.Estimate -> DiaryRules.applyEstimate(s.diary, entry.id, answer.value, s.memory)
                    is FoodAnswer.None -> DiaryRules.failPhoto(s.diary, entry.id, answer.reason)
                }) }
                if (!saved) return@withLock false
                lost = 0
                if (route != null && aiStatus.value.problem != null) showAi(id, AiStatus(AiStatus.State.AVAILABLE, photos = true))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                // No usable answer for now: it stays waiting and is tried again later.
                failed += entry.id
                val kind = (e as? AiProblem)?.kind ?: AiProblem.Kind.OFFLINE
                when (kind) {
                    AiProblem.Kind.WITHDRAWN -> Unit
                    // Counted, so it is tried again a few times and then left to the user.
                    AiProblem.Kind.BUSY, AiProblem.Kind.UNREADABLE -> {
                        if (analysingFood.value == null) return@withLock false
                        commitFor(id, epoch) { s -> s.copy(diary = DiaryRules.missed(s.diary, entry.id, nowMillis())) }
                        // Two in a row are about the service, so the rest aren't sent for nothing.
                        if (kind == AiProblem.Kind.BUSY && ++lost >= 2) return@withLock false
                    }
                    // A single lost reply may be about this photo. A second one is about the connection.
                    AiProblem.Kind.OFFLINE -> if (analysingFood.value == null || ++lost >= 2) { showAi(id, AiStatus(AiStatus.State.UNAVAILABLE, problem = kind)); return@withLock false }
                    else -> { showAi(id, AiStatus(AiStatus.State.UNAVAILABLE, problem = kind)); return@withLock false }
                }
            } finally {
                analysingFood.value = null
            }
        }
        if (store.value.profiles.none { it.id == id }) true else DiaryRules.waiting(stateOf(id).diary).isEmpty()
    }
    private suspend fun onThisPhone(photo: String): FoodAnswer {
        val seen = localFood.recognise(photo)?.takeIf { it.isNotEmpty() } ?: return FoodAnswer.None("The food wasn't recognised.")
        val kcal = seen.sumOf { it.kcal }
        return FoodAnswer.Estimate(FoodEstimate(seen.joinToString(", ") { it.name }.take(80), "1 serving", kcal, seen.sumOf { it.low ?: it.kcal }, seen.sumOf { it.high ?: it.kcal }, emptyList(), localFood.name, nowMillis(), seen))
    }

    // Nutrition ------------------------------------------------------------------------------------------------------------

    fun addItems(name: String, items: List<FoodItem>, servings: Double, id: String) = diary { DiaryRules.addItems(it, name, items, servings, today(), nowMillis(), id) }
    fun editItems(entryId: String, name: String, items: List<FoodItem>, servings: Double) = diary { DiaryRules.editItems(it, entryId, name, items, servings, nowMillis()) }
    fun editTotals(entryId: String, name: String, kcal: Int, macros: Nutrients, servings: Double) = diary { DiaryRules.editTotals(it, entryId, name, kcal, macros, servings, nowMillis()) }
    fun addTotals(id: String, name: String, kcal: Int, macros: Nutrients, servings: Double) = diary { d ->
        if (d.food.any { it.id == id }) d else DiaryRules.editTotals(DiaryRules.addFood(d, name, kcal, servings, today(), nowMillis(), id), id, name, kcal, macros, servings, nowMillis()).let { next -> next.copy(food = next.food.map { if (it.id == id) it.copy(editedAt = null) else it }) } }
    /** [id] belongs to the form that was open, so a second tap adds nothing. */
    fun logAgain(entry: FoodEntry, servings: Double, id: String) = diary { DiaryRules.logAgain(it, entry, servings, today(), nowMillis(), id) }
    fun logMeal(food: MyFood, servings: Double, id: String) = diary { d ->
        val one = food.items.map { i -> i.copy(id = newId(), grams = i.grams?.let { it / food.servings }, direct = i.direct?.times(1 / food.servings), low = null, high = null) }
        DiaryRules.addItems(d, food.name, one, servings, today(), nowMillis(), id, fromMeal = food.id) }

    private fun memory(change: (FoodMemory) -> FoodMemory) = edit { it.copy(memory = change(it.memory)) }
    fun saveAsUsual(entry: FoodEntry, name: String, useForPhotos: Boolean) { memory { MemoryRules.save(it, MemoryRules.fromEntry(entry, name, nowMillis(), useForPhotos)) }; notice.value = "Saved to your meals." }
    fun saveMeal(food: MyFood) = memory { MemoryRules.save(it, food.copy(updatedAt = nowMillis())) }
    fun favoriteMeal(id: String, on: Boolean) = memory { MemoryRules.favorite(it, id, on, nowMillis()) }
    fun forgetLearned(id: String) = memory { MemoryRules.forget(it, id) }
    fun rememberPortion(item: FoodItem) { memory { MemoryRules.learn(it, item, nowMillis()) }; notice.value = "Remembered for ${item.name}. You can forget it under My meals." }
    fun setMeasure(unit: String, grams: Double?) = memory { MemoryRules.measure(it, unit, grams) }
    /** Meals already in the diary stay as they are. */
    fun clearMemory() = memory { FoodMemory() }

    private fun nutrition(change: (NutritionSettings) -> NutritionSettings) = edit { it.copy(nutrition = change(it.nutrition)) }
    fun setTarget(n: Nutrient, value: Double?) = nutrition { NutritionRules.target(it, n, value) }
    fun setWaterTarget(ml: Int?) = nutrition { NutritionRules.water(it, ml) }
    fun showNutrient(n: Nutrient, on: Boolean) = nutrition { NutritionRules.show(it, n, on) }
    fun setFoodReminders(meals: Set<Int>, water: Set<Int>) {
        val id = store.value.selectedId
        work.launch { if (commit { it.update(id) { s -> s.copy(nutrition = s.nutrition.copy(mealReminders = meals, waterReminders = water)) } } && store.value.selectedId == id) WorkoutNotificationManager.applyFood(stateOf(id).nutrition) }
    }

    /** A label or product for the user to check. Nothing is saved until they do. */
    sealed interface Scan { data object Working : Scan; data class Label(val value: LabelReading) : Scan; data class Found(val value: Product) : Scan; data class Failed(val text: String, val gtin: String? = null) : Scan }
    val labelResult = MutableStateFlow<Scan?>(null)
    /** The picture of the label is deleted as soon as it has been read. */
    fun readLabel(path: String) {
        val id = store.value.selectedId; val epoch = epochOf(id)
        labelResult.value = Scan.Working
        work.launch {
            val result = try {
                if (stateOf(id).diary.foodAnalysisAllowedAt == null) Scan.Failed("Allow food photos to be analysed first. You can also type the values.")
                else when (val a = route(id, photo = true).also { if (stateOf(id).diary.foodAnalysisAllowedAt == null || epochOf(id) != epoch) throw AiProblem(AiProblem.Kind.WITHDRAWN) }.label(newId(), path)) { is LabelAnswer.Read -> Scan.Label(a.value); is LabelAnswer.None -> Scan.Failed(a.reason) }
            } catch (e: AiProblem) { Scan.Failed(e.kind.text + " You can type the values instead.") } finally { removePhotos(setOf(path)) }
            if (store.value.selectedId == id && epochOf(id) == epoch && labelResult.value == Scan.Working) labelResult.value = result
        }
    }
    /** Looks at the user's own products first, which works offline. */
    fun lookUpBarcode(code: String) {
        val gtin = PackagedFood.barcode(code)
        if (gtin == null) { labelResult.value = Scan.Failed("That isn't a complete product barcode."); return }
        val id = store.value.selectedId; val epoch = epochOf(id)
        labelResult.value = Scan.Working
        work.launch {
            val result = try { route(id).product(gtin)?.let { Scan.Found(it) } ?: Scan.Failed("This product isn't in the USDA database. Scan its label or type the values, and it will be remembered.", gtin) }
                catch (e: AiProblem) { Scan.Failed((if (e.kind == AiProblem.Kind.UNSUPPORTED) "Product lookup isn't set up on your AI service." else e.kind.text) + " Scan its label or type the values, and it will be remembered.", gtin) }
            if (store.value.selectedId == id && epochOf(id) == epoch && labelResult.value == Scan.Working) labelResult.value = result
        }
    }

    /** Only when the user taps for it, because the number goes to an outside website. */
    fun lookUpOpenFoodFacts(gtin: String) {
        val id = store.value.selectedId; val epoch = epochOf(id)
        if (labelResult.value == Scan.Working) return
        labelResult.value = Scan.Working
        work.launch {
            val result = try { api.openFoodFacts(gtin)?.let { Scan.Found(it) } ?: Scan.Failed("Open Food Facts doesn't have usable values for this product. Scan its label or type the values, and it will be remembered.") }
                catch (e: AiProblem) { Scan.Failed(if (e.kind == AiProblem.Kind.OFFLINE) "Open Food Facts can't be reached right now." else "Open Food Facts is busy. Try again later.", gtin) }
            if (store.value.selectedId == id && epochOf(id) == epoch && labelResult.value == Scan.Working) labelResult.value = result
        }
    }

    sealed interface Ideas { data object Working : Ideas; data class Ready(val list: List<MealIdea>) : Ideas; data class Failed(val text: String) : Ideas }
    val ideas = MutableStateFlow<Ideas?>(null)
    /** The AI names foods and weights. The numbers come from the nutrition data on this phone, or aren't shown. */
    fun askForIdeas(avoid: String = "") {
        val id = store.value.selectedId; val epoch = epochOf(id)
        if (ideas.value == Ideas.Working) return
        if (!coachAllowed(id)) { ideas.value = Ideas.Failed("Turn on the AI assistant in Settings first."); return }
        ideas.value = Ideas.Working
        work.launch {
            val s = stateOf(id)
            val result = try {
                val names = NutritionCoach.frequent(s.diary).map { it.first.name }.take(20)
                Ideas.Ready(route(id).also { if (!coachAllowed(id) || epochOf(id) != epoch) throw AiProblem(AiProblem.Kind.WITHDRAWN) }.ideas(NutritionCoach.remaining(s, today()), names, avoid).map { i ->
                    val items = i.items.map { (name, grams) -> NutritionEngine.item(SeenFood(name, kcal = 0, grams = grams), s.memory).let { if (it.source == ValueSource.AI) it.copy(direct = null) else it } }
                    MealIdea(i.title, i.why, 1.0, Nutrients.sum(items.map { it.nutrients }), items = items)
                })
            } catch (e: AiProblem) { Ideas.Failed(e.kind.text) }
            if (store.value.selectedId == id && epochOf(id) == epoch) ideas.value = result
        }
    }

    fun saveSleep(bed: Int, wake: Int, awake: Int, feeling: String) = diary { DiaryRules.saveSleep(it, SleepLog(today(), bed, wake, awake, feeling, nowMillis())) }
    fun removeSleep() = diary { d -> d.copy(sleep = d.sleep.filterNot { it.epochDay == today() }) }
    fun saveHabit(habitId: String?, name: String, repeat: String) = diary { DiaryRules.saveHabit(it, habitId, name, repeat) }
    fun removeHabit(habitId: String) = diary { d -> d.copy(habits = d.habits.filterNot { it.id == habitId }) }
    fun toggleHabit(habitId: String) = diary { DiaryRules.toggleHabit(it, habitId, today()) }
    fun setWindDown(value: WindDown) {
        val id = store.value.selectedId
        work.launch { if (commit { it.update(id) { s -> s.copy(diary = s.diary.copy(windDown = value)) } } && store.value.selectedId == id) WorkoutNotificationManager.applyWindDown(value) }
    }

    // Activity coach -----------------------------------------------------------------------------------------------

    /** Changes to today's suggestion. Not saved. */
    val choices = MutableStateFlow(SuggestionChoices())
    fun choose(change: (SuggestionChoices) -> SuggestionChoices) {
        val today = calendarDay().epochDay
        choices.value = change(choices.value.takeIf { it.epochDay == today } ?: SuggestionChoices(today))
    }

    /** Lets the coach look at a metric that is already on, including the last two weeks. */
    fun setCoachUse(metric: HealthMetric, on: Boolean) {
        val id = store.value.selectedId
        work.launch {
            val saved = commit { it.update(id) { s ->
                require(!on || metric in s.health.consents) { "Turn on ${metric.label.lowercase()} first." }
                s.copy(coach = s.coach.copy(healthUse = if (on) s.coach.healthUse + metric else s.coach.healthUse - metric))
            } }
            if (saved && on) readHealth(id)
        }
    }
    fun hideInsight(id: String, untilDay: Long?) = edit { ActivityCoach.hide(it, id, untilDay) }
    fun showHiddenInsights() = edit { it.copy(coach = it.coach.copy(hidden = emptyList())) }
    fun setLoadTarget(exerciseId: String, weightKg: Double) = edit { ActivityCoach.setTarget(it, exerciseId, weightKg, nowMillis()) }
    fun setWeeklyGoal(days: Int) = edit { require(days in 1..7); it.copy(profile = it.profile.copy(days = days)) }

    // AI -----------------------------------------------------------------------------------------------------------

    fun generateGoalWorkout(customArchetype: String? = null) {
        if (busy.value) return
        busy.value = true
        val origin = store.value.selected
        val epoch = epochOf(origin.id)
        work.launch {
            try {
                val arch = customArchetype ?: origin.state.profile.goalArchetype
                var plan = emptyList<PlannedExercise>()
                if (coachAllowed(origin.id)) plan = try { route(origin.id).let { if (coachAllowed(origin.id)) it.workout(arch, Recovery.freshestMuscles(origin.state, 4), profileOf(origin.id)) else emptyList() } } catch (_: AiProblem) { emptyList() }
                val title = "$arch Focus"
                commitFor(origin.id, epoch) { state ->
                    // The same rules apply whoever wrote the plan; the phone's own generator is the fallback.
                    val safePlan = PlanPolicy.prepare(plan, state).ifEmpty { Training.generate(state, CheckIn(minutes = state.profile.minutes, focus = arch)).plan }
                    require(safePlan.isNotEmpty()) { "No exercises match your equipment and exclusions." }
                    val active = state.active
                    if (active != null && active.results.isNotEmpty()) {
                        val loggedIds = active.results.map { it.exerciseId }.toSet()
                        val combined = (active.plan.filter { it.exerciseId in loggedIds } + safePlan.filterNot { it.exerciseId in loggedIds }).take(30)
                        state.copy(sessions = state.sessions.map {
                            if (it.id == active.id) active.copy(title = title, plan = combined, programId = null, light = false,
                                currentExercise = active.currentExercise.coerceIn(combined.indices), revision = active.revision + 1) else it
                        })
                    } else state.copy(sessions = state.sessions.filterNot { it.id == active?.id } + Session(title = title, plan = safePlan))
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                error.value = "Could not generate a workout: ${e.message}"
            } finally {
                busy.value = false
            }
        }
    }

    /** Saves on the phone first. Photos leave it only when [shareForAnalysis] was chosen for this check-in. */
    fun logWeeklyCheckin(weekNumber: Int, weight: Double?, frontPhotoUri: String?, sidePhotoUri: String?, shareForAnalysis: Boolean = false, onSaved: () -> Unit = {}) {
        val origin = store.value.selected
        val epoch = epochOf(origin.id)
        checkinBusy.value = true
        work.launch {
            try {
                val unit = origin.state.profile.unit
                val record = WeeklyCheckinRecord(weekNumber = weekNumber, date = formatDate(nowMillis()),
                    weightLbs = weight?.let { if (unit == "kg") fromKg(it, "lb") else it }, frontPhotoUri = frontPhotoUri, sidePhotoUri = sidePhotoUri,
                    aiAnalysis = if (shareForAnalysis) "Saved on this phone. Waiting for AI analysis." else "Saved on this phone only.")
                val saved = commitFor(origin.id, epoch) { state ->
                    if (weight != null) require(weight.isFinite() && toKg(weight, unit) in 1.0..650.0) { "Enter a valid body weight." }
                    state.copy(weeklyCheckins = state.weeklyCheckins + record,
                        measurements = if (weight == null) state.measurements else state.measurements + Measurement(weightKg = toKg(weight, unit)))
                }
                // On failure the form stays open with its photos, so nothing has to be taken again.
                if (!saved) return@launch
                onSaved()
                if (!shareForAnalysis) return@launch
                val before = origin.state.weeklyCheckins.lastOrNull { it.frontPhotoUri != null }?.frontPhotoUri
                val analysis = try { route(origin.id).let { if (epochOf(origin.id) != epoch) null else it.checkin(record, before, profileOf(origin.id).goalArchetype) } } catch (_: AiProblem) { null }
                commitFor(origin.id, epoch) { state ->
                    state.copy(weeklyCheckins = state.weeklyCheckins.map {
                        if (it.id == record.id) it.copy(aiAnalysis = analysis ?: "Saved on this phone. AI analysis didn't finish because the assistant didn't answer.") else it
                    })
                }
            } finally {
                checkinBusy.value = false
            }
        }
    }

    fun ask(text: String, weekly: Boolean = false, planRequested: Boolean = false) {
        if (text.isBlank() || busy.value) return
        val wantsPlan = planRequested || Regex("(?i)\\b(workout|routine|plan)\\b").containsMatchIn(text) &&
            Regex("(?i)\\b(build|create|generate|make|modify|change|replace|adjust|propose)\\b").containsMatchIn(text)
        val origin = store.value.selected
        val epoch = epochOf(origin.id)
        busy.value = true
        proposal.value = null
        edit(origin.id) { it.copy(chats = (it.chats + ChatEntry("you", text)).takeLast(100)) }

        work.launch {
            try {
                var reply: String? = null
                if (OfflineCoach.isUrgent(text)) reply = OfflineCoach.URGENT_TEXT
                else if (!coachAllowed(origin.id)) reply = "The AI assistant is off for this profile, so your question stayed on this phone. Turn it on above to get an answer."
                else {
                    val route = try { route(origin.id) } catch (_: AiProblem) { null }
                    // Permission or the profile's data may have gone while connecting.
                    fun wanted() = epochOf(origin.id) == epoch && store.value.profiles.any { it.id == origin.id } && coachAllowed(origin.id)
                    if (route != null && wanted()) {
                        val p = profileOf(origin.id)
                        reply = try { route.chat(text, sendable(origin.state), p) } catch (_: AiProblem) { null }
                        if (wantsPlan && wanted()) {
                            val plan = try { route.workout(p.goalArchetype, Recovery.freshestMuscles(origin.state, 4), p) } catch (_: AiProblem) { emptyList() }
                            val changes = PlanPolicy.filter(plan, p).take(20).map { PlanChange(it.exerciseId, it.sets.coerceIn(1, 5), it.minReps, it.maxReps, it.seconds, it.restSeconds) }
                            if (changes.isNotEmpty() && epoch == epochOf(origin.id) && store.value.selectedId == origin.id) {
                                proposal.value = CoachReply(
                                    explanation = reply ?: "Review this proposed workout before applying it.",
                                    proposal = CoachProposal(origin.state.active?.id, origin.state.active?.revision ?: 0, text.take(500),
                                        title = "${p.goalArchetype} workout", replacePlan = true, changes = changes),
                                    provider = if (reply != null) "Gemini" else "Standard plan")
                                if (reply == null) reply = "The AI coach didn't answer, but a standard workout was prepared. Review it above before using it."
                            }
                        }
                    }
                }
                commitFor(origin.id, epoch) { state ->
                    state.copy(chats = (state.chats + ChatEntry("coach", reply ?: OfflineCoach.unavailable(state))).takeLast(100))
                }
            } finally {
                busy.value = false
            }
        }
    }

    fun askPostureFeedback(exercise: Exercise, obs: PoseObservation, videoUrl: String, onSpoken: ((String) -> Unit)? = null) {
        if (postureBusy.value) return
        postureBusy.value = true
        work.launch {
            try {
                val feedback = buildString {
                    append(obs.nextRepFeedback ?: "Form score ${obs.formScore}%: ${exercise.instructions.firstOrNull() ?: "Maintain neutral spine"}.")
                    append(" Next rep: control the descent and exhale on the exertion.")
                }
                livePostureFeedback.value = feedback
                onSpoken?.invoke(feedback)
            } finally {
                postureBusy.value = false
            }
        }
    }

    // Last on purpose: launched work starts immediately and needs every property above to exist.
    init {
        if (background) { FoodIndex.use(::openFoodCatalogue); work.launch(Dispatchers.Default) { FoodIndex.prepare() } }
        open()
        if (background) { work.launch { autoSync() }; work.launch { autoAnalyse() }; network.onConnected { work.launch { reconnected() } } }
    }
}
