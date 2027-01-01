package com.adhils.fitness.core

/** The device's calendar, passed in so that rules stay testable and use the user's own time zone. */
data class CalendarDay(val epochDay: Long, val weekday: String, val dayOf: (Long) -> Long)

enum class DailyKind { RESUME, DONE, REST, RECOVERY, WORKOUT }
data class DailySuggestion(
    val kind: DailyKind, val title: String, val reasons: List<String>,
    /** Set for RECOVERY and WORKOUT. Nothing starts until the user says so. */
    val session: Session? = null, val check: CheckIn? = null,
    val cautions: List<String> = emptyList()
)

/** Suggests what to do today from logged history, goals and settings. It is not medical advice and needs no network. */
object DailyPlanner {
    private val week = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")

    fun suggest(state: AppState, today: CalendarDay, now: Long = nowMillis(), check: CheckIn? = null): DailySuggestion {
        val p = state.profile
        state.active?.takeIf { it.results.isNotEmpty() }?.let {
            return DailySuggestion(DailyKind.RESUME, "Finish ${it.title}", listOf("You have ${it.results.size} logged sets in a workout that isn't finished."))
        }
        val finished = state.sessions.filter { it.finishedAt != null && it.results.isNotEmpty() }
        val trained = finished.map { today.dayOf(it.finishedAt!!) }.toSet()
        val decision = state.dailyDecision?.takeIf { it.epochDay == today.epochDay }?.choice
        val cautions = cautions(state)
        if (today.epochDay in trained && decision != "train")
            return DailySuggestion(DailyKind.DONE, "Today's workout is done", listOf("Recover, eat and sleep well. Your next suggestion is ready tomorrow."))
        if (decision == "rest") return DailySuggestion(DailyKind.REST, "Rest day", listOf("You chose to rest today."), cautions = cautions)

        val worse = BeginnerGym.recent(state).firstOrNull()?.let { last -> state.symptomReports.lastOrNull { it.sessionId == last.id }?.status == "worse" } == true
        if (worse && decision != "train") return DailySuggestion(DailyKind.REST, "Rest day",
            listOf("You reported worse symptoms after your last gentle gym session. Follow your clinician's advice before training again."), cautions = cautions)

        if (decision != "train") restReason(p, trained, today)?.let { return DailySuggestion(DailyKind.REST, "Rest day", listOf(it), cautions = cautions) }

        val recovery = Recovery.calculate(state, now)
        val level = recovery.associate { it.muscle to it.recoveryPercent }
        val average = recovery.map { it.recoveryPercent }.average()
        if (check == null && average < 60 && decision != "train") {
            val mobility = CheckIn(energy = 2, minutes = minOf(20, p.minutes), focus = "Core & Mobility")
            return workout(state, mobility, DailyKind.RECOVERY,
                listOf("Most muscle groups are still recovering (${average.toInt()}% on average), so this is short and easy."), cautions)
        }
        val chosen = check ?: CheckIn(minutes = p.minutes, focus = focusFor(p, level))
        val reasons = buildList {
            add("Goal: ${p.goal}. Planned for ${chosen.minutes} minutes with: ${ownedLabel(p)}.")
            if (check == null) add(when (chosen.focus) {
                "Full Body" -> "Full body, because you train up to 3 days a week and nothing is still recovering."
                "Freshest Muscles (Auto)" -> "Chosen from your most recovered muscles: ${Recovery.freshestMuscles(state, 3, now).joinToString(", ")}."
                else -> "${chosen.focus.substringBefore(" (")}, because those muscles are the most recovered as a group."
            })
            val tired = recovery.filter { it.recoveryPercent < 60 }.map { it.muscle }
            if (tired.isNotEmpty()) add("Still recovering: ${tired.joinToString(", ")}.")
            if (p.excluded.isNotEmpty()) add("${p.excluded.size} excluded exercise${if (p.excluded.size == 1) " is" else "s are"} left out.")
        }
        return workout(state, chosen, DailyKind.WORKOUT, reasons, cautions)
    }

    private fun workout(state: AppState, check: CheckIn, kind: DailyKind, reasons: List<String>, cautions: List<String>): DailySuggestion =
        runCatching { Training.generate(state, check) }.fold(
            { DailySuggestion(kind, it.title, reasons, it, check, cautions) },
            { DailySuggestion(DailyKind.REST, "No matching workout", listOf("No exercises match your equipment and exclusions. Review them in your profile."), cautions = cautions) }
        )

    private fun restReason(p: Profile, trained: Set<Long>, today: CalendarDay): String? {
        if (p.scheduleType == "specific_days" && p.specificDays.isNotEmpty() && today.weekday !in p.specificDays) {
            val start = week.indexOf(today.weekday)
            val next = (1..7).map { week[(start + it) % 7] }.first { it in p.specificDays }
            return "${today.weekday} isn't one of your training days. Next up: $next."
        }
        val lastSeven = trained.count { it in (today.epochDay - 6)..today.epochDay }
        if (lastSeven >= p.days) return "You've trained on $lastSeven of the last 7 days, which meets your goal of ${p.days}."
        val yesterday = today.epochDay - 1 in trained
        if (yesterday && p.experience == "Beginner" && p.days <= 4) return "You trained yesterday. A day between sessions helps while you're building up."
        if (yesterday && today.epochDay - 2 in trained && p.days <= 5) return "You trained the last two days. A rest day helps you recover."
        return null
    }

    private fun focusFor(p: Profile, level: Map<String, Int>): String {
        fun avg(vararg m: String) = m.map { level[it] ?: 100 }.average()
        if (p.days <= 3) return if (level.values.any { it < 60 }) "Freshest Muscles (Auto)" else "Full Body"
        val options = if (p.days == 4) listOf("Upper Body" to avg("Chest", "Back", "Shoulders", "Biceps", "Triceps"), "Lower Body" to avg("Quads", "Glutes", "Hamstrings", "Calves"))
        else listOf("Push (Chest & Shoulders)" to avg("Chest", "Shoulders", "Triceps"), "Pull (Back & Biceps)" to avg("Back", "Biceps"),
            "Lower Body" to avg("Quads", "Glutes", "Hamstrings", "Calves"))
        return options.maxBy { it.second }.first
    }

    fun ownedLabel(p: Profile): String = Equipment.normalize(p.equipment).filter { it in Equipment.options }.let { owned ->
        if (owned.all { it == "Bodyweight" }) "bodyweight only" else owned.filterNot { it == "Bodyweight" }.joinToString(", ").lowercase()
    }
    /** Free text can't be turned into safe exercise choices, so say plainly that it was not applied. */
    fun cautions(state: AppState): List<String> = buildList {
        val note = state.profile.restrictions.trim()
        if (note.isNotEmpty()) add("Your note “${note.take(120)}” is not applied automatically. Check each exercise, swap what doesn't suit you, or exclude it in your profile.")
    }

    /** Swaps one exercise in a suggestion before it starts. */
    fun swap(session: Session, oldId: String, newId: String, state: AppState): Session {
        require(PlanPolicy.allows(Catalog.get(newId), state.profile)) { "That exercise doesn't match your equipment or exclusions." }
        return Training.replace(session, oldId, newId, state.profile).let { s ->
            s.copy(plan = s.plan.map { if (it.exerciseId == newId) it.copy(weightKg = Training.nextLoad(newId, state).weightKg) else it })
        }
    }
    /** Steps that no longer apply, for example after the exercise was excluded, are skipped. */
    fun applySwaps(session: Session, swaps: List<Pair<String, String>>, state: AppState): Session =
        swaps.fold(session) { s, (old, new) -> runCatching { swap(s, old, new, state) }.getOrDefault(s) }

    /** Applies the user's choices for today. Today's hero card and the Workout tab both use this, so they always agree. */
    fun plan(state: AppState, today: CalendarDay, choices: SuggestionChoices, now: Long = nowMillis()): PlannedDay {
        val c = if (choices.epochDay == today.epochDay) choices else SuggestionChoices(today.epochDay)
        val planned = if (c.noGym) state.copy(profile = state.profile.copy(equipment = setOf("Bodyweight"))) else state
        val base = suggest(planned, today, now)
        val check = base.check
        val suggestion = if (!c.changed || check == null) base else suggest(planned, today, now, check.copy(minutes = c.minutes ?: check.minutes, focus = c.focus ?: check.focus,
            targetMuscles = setOfNotNull(c.muscle.takeIf { c.focus == null }), feeling = c.feeling, energy = if (c.feeling == "Tired") 2 else 3))
        return PlannedDay(suggestion, suggestion.session?.let { applySwaps(it, c.swaps, planned) }, planned, c)
    }
}

/** What the user changed about today's suggestion. Not saved; it starts again each day. */
data class SuggestionChoices(val epochDay: Long = 0, val minutes: Int? = null, val focus: String? = null, val feeling: String = "Good",
    val noGym: Boolean = false, val muscle: String? = null, val swaps: List<Pair<String, String>> = emptyList()) {
    val changed get() = muscle != null || minutes != null || focus != null || feeling != "Good"
}
data class PlannedDay(val suggestion: DailySuggestion, val session: Session?, val state: AppState, val choices: SuggestionChoices)
