package com.adhils.fitness.core

/** An opt-in return-to-gym plan. Existing workouts and profile settings stay intact. */
object BeginnerGym {
    const val title = "Beginner gym · gentle full body"
    const val PROGRAM_ID = "beginner-gym"
    val specialIds = setOf("easy-walk", "supported-chest-press", "seated-hammer-curl",
        "high-bench-sit-to-stand", "supported-calf-raise", "seated-breathing")
    private const val day = 24L * 60 * 60 * 1000
    private val strengthIds = listOf(
        "supported-chest-press", "chest-supported-row", "seated-hammer-curl",
        "high-bench-sit-to-stand", "bridge", "supported-calf-raise"
    )

    /** Sessions saved before program IDs existed are recognised by title. */
    fun isProgram(session: Session) = session.programId == PROGRAM_ID || (session.programId == null && session.title == title)
    /** Routines saved earlier carry no ID, but only this program pairs these two exercises. */
    fun isProgram(routine: SavedRoutine) = routine.programId == PROGRAM_ID ||
        routine.plan.map { it.exerciseId }.containsAll(listOf("easy-walk", "seated-breathing"))

    fun recent(state: AppState) = state.sessions.filter { isProgram(it) && it.finishedAt != null }
        .sortedByDescending { it.finishedAt }

    fun unavailableReason(state: AppState, now: Long = nowMillis()): String? {
        if (state.active != null) return "Finish or discard the active workout first."
        val recent = recent(state)
        val last = recent.firstOrNull() ?: return null
        if (state.symptomReports.lastOrNull { it.sessionId == last.id }?.status == "worse")
            return "Symptoms worsened after the last session. Pause and follow your PT or clinician's advice."
        if (now - (last.finishedAt ?: now) < 2 * day)
            return "Keep at least one full recovery day between sessions."
        if (recent.count { (it.finishedAt ?: 0) >= now - 7 * day } >= 2)
            return "You have completed two gentle gym sessions in the past seven days."
        return null
    }

    fun generate(state: AppState, now: Long = nowMillis()): Session {
        require(unavailableReason(state, now) == null) { unavailableReason(state, now) ?: "Not ready" }
        val available = strengthIds.filterNot { it in state.profile.excluded }
        require(available.isNotEmpty()) { "All beginner exercises are excluded." }
        val goodSessions = recent(state).take(2).takeWhile { session ->
            state.symptomReports.any { it.sessionId == session.id && it.status == "well" } &&
                available.all { id ->
                    session.results.any { it.exerciseId == id && it.reps >= 8 && (it.rpe ?: 10) in 3..4 }
                }
        }.size
        val reps = (8 + goodSessions).coerceAtMost(10)
        val plan = listOf(PlannedExercise("easy-walk", 1, seconds = 360, restSeconds = 60)) +
            available.map { id ->
                val last = recent(state).firstOrNull()?.results?.firstOrNull { it.exerciseId == id }
                PlannedExercise(id, sets = 1, minReps = reps, maxReps = 10,
                    weightKg = if ((last?.rpe ?: 10) in 3..4 && state.symptomReports.any { it.sessionId == recent(state).first().id && it.status == "well" }) last!!.weightKg else 0.0,
                    seconds = 45, restSeconds = 90)
            } + PlannedExercise("seated-breathing", 1, seconds = 240, restSeconds = 60)
        return Session(title = title, plan = plan, programId = PROGRAM_ID)
    }
}
