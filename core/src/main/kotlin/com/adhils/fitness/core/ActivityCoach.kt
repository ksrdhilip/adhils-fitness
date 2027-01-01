package com.adhils.fitness.core

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** A weight the user agreed to use next time. It ends once that exercise is logged again. */
@Serializable data class LoadTarget(val weightKg: Double, val setAt: Long)
/** [untilDay] is null when the user doesn't want to see this suggestion again. */
@Serializable data class HiddenInsight(val id: String, val untilDay: Long? = null)
/** The user's own coaching choices, per profile and on this phone only. */
@Serializable data class CoachState(
    val hidden: List<HiddenInsight> = emptyList(),
    val targets: Map<String, LoadTarget> = emptyMap(),
    /** Health metrics the user separately allowed the coach to look at. Seeing a reading in the app isn't enough. */
    val healthUse: Set<HealthMetric> = emptySet()
)

data class Evidence(val label: String, val value: String)
/** What the user may choose to do. Nothing is applied until they do. */
sealed interface InsightAction {
    data class SetLoad(val exerciseId: String, val currentKg: Double, val suggestedKg: Double) : InsightAction
    data class SetWeeklyGoal(val current: Int, val suggested: Int) : InsightAction
    data class TrainMuscle(val muscle: String) : InsightAction
    data object RestToday : InsightAction
}
data class Insight(
    val id: String, val title: String, val advice: String,
    /** Exactly which data was used, from which days, and where it came from. */
    val evidence: List<Evidence>, val fromDay: Long, val toDay: Long, val source: String,
    val action: InsightAction? = null, val caution: String? = null
)
/** [notAssessed] says what couldn't be judged and why, so silence is never mistaken for "all fine". */
data class CoachReport(val insights: List<Insight>, val hiddenCount: Int, val notAssessed: List<String>)

/**
 * Looks for practical patterns in logged training, and in health readings the user allowed.
 * Fixed rules on the phone: no network, no AI, no diagnosis, and no change to any plan.
 */
object ActivityCoach {
    private const val LOGGED = "Workouts you logged"
    private val majorMuscles = listOf("Quads", "Glutes", "Hamstrings", "Chest", "Back", "Shoulders", "Core")
    private class Trained(val day: Long, val session: Session) { val sets = session.results.filter { !it.warmup } }

    fun report(state: AppState, today: CalendarDay): CoachReport {
        val p = state.profile; val now = today.epochDay
        val sessions = state.sessions.mapNotNull { s -> s.finishedAt?.let { Trained(today.dayOf(it), s) } }
            .filter { it.sets.isNotEmpty() && it.day in (now - 55)..now }.sortedBy { it.session.finishedAt }
        val missing = mutableListOf<String>()
        val found = mutableListOf<Insight>()
        val note = p.restrictions.trim().takeIf { it.isNotEmpty() }?.let { "Your note “${it.take(80)}” isn't checked automatically. Skip this if it doesn't suit you." }

        // Worsening symptoms outweigh any reason to do more.
        val worse = BeginnerGym.recent(state).firstOrNull()?.let { last -> state.symptomReports.lastOrNull { it.sessionId == last.id && it.status == "worse" }?.let { last to it } }
        if (worse != null) found += Insight("symptoms", "Hold off on doing more",
            "You reported worse symptoms after your last gentle gym session. Follow your clinician's advice before training again. Other training suggestions are paused until you report a session without worsening.",
            listOf(Evidence("Your report", "Worse symptoms")), today.dayOf(worse.first.finishedAt!!), today.dayOf(worse.second.at), "Your next-day symptom report", InsightAction.RestToday)

        val restNeeded = if (worse == null) rest(sessions, now) else null
        restNeeded?.let { found += it }
        if (worse == null) {
            loads(state, sessions, now, note, restNeeded != null, found)
            schedule(p, sessions, now, missing)?.let { found += it }
            if (restNeeded == null) muscleGap(p, sessions, now, note, missing)?.let { found += it }
            effort(sessions, now)?.let { found += it }
        }
        if (sessions.isEmpty()) missing += "Training: no finished workouts with logged sets in the last 8 weeks."
        sleep(state, now, missing)?.let { found += it }
        steps(state, today, missing)?.let { found += it }

        val hidden = state.coach.hidden.filter { it.untilDay == null || it.untilDay > now }.map { it.id }.toSet()
        // A safety pause can't be hidden; it ends with a better report.
        val (shown, put) = found.partition { it.id !in hidden || it.id == "symptoms" }
        return CoachReport(shown, put.size, missing)
    }

    private fun rest(all: List<Trained>, now: Long): Insight? {
        val week = all.filter { it.day > now - 7 }
        val days = week.map { it.day }.toSet().size
        val sets = week.sumOf { it.sets.size }
        val before = all.filter { it.day in (now - 27)..(now - 7) }
        val usual = before.sumOf { it.sets.size } / 3.0
        val hard = week.flatMap { it.sets }.mapNotNull { it.rpe }
        val title = "Take an easier day"
        fun insight(advice: String, evidence: List<Evidence>, from: Long) = Insight("rest", title, advice, evidence, from, now, LOGGED, InsightAction.RestToday)
        if (days >= 6) return insight("You've trained on $days of the last 7 days. A rest day gives your muscles time to recover.",
            listOf(Evidence("Training days", "$days of 7"), Evidence("Working sets", "$sets")), now - 6)
        if (before.map { it.day }.toSet().size >= 4 && sets >= usual * 1.5 && sets - usual >= 15) return insight(
            "You did clearly more this week than you usually do. Consider a rest day, or a shorter session, before adding more.",
            listOf(Evidence("Working sets, last 7 days", "$sets"), Evidence("Usual week (3 weeks before)", formatDecimal(usual))), now - 27)
        if (hard.size >= 9 && hard.average() >= 9.0 && days >= 2) return insight(
            "Most of your recent sets were close to your limit. An easier session or a rest day can help you keep progressing.",
            listOf(Evidence("Average effort", "${formatDecimal(hard.average())} of 10"), Evidence("Sets with effort logged", "${hard.size} of $sets")), now - 6)
        return null
    }

    private fun loads(state: AppState, all: List<Trained>, now: Long, note: String?, tired: Boolean, out: MutableList<Insight>) {
        val p = state.profile
        fun weight(kg: Double) = "${formatDecimal(fromKg(kg, p.unit))} ${p.unit}"
        val normal = all.filterNot { it.session.reduced }
        for (id in normal.flatMap { t -> t.sets.map { it.exerciseId } }.distinct()) {
            val e = Catalog.byId[id] ?: continue
            if (e.timed || !PlanPolicy.allows(e, p) || Training.activeTarget(id, state) != null) continue
            val history = normal.mapNotNull { t -> t.sets.filter { it.exerciseId == id }.takeIf { it.isNotEmpty() }?.let { t.day to it } }
            val (lastDay, lastSets) = history.last()
            if (lastDay < now - 27) continue
            val used = lastSets.maxOf { it.weightKg }
            val next = Training.nextLoad(id, state)
            val evidence = history.takeLast(2).reversed().map { (day, sets) ->
                Evidence("${daysAgo(now - day)}, ${sets.size} set${if (sets.size == 1) "" else "s"}", sets.joinToString(", ") { "${it.reps} × ${weight(it.weightKg)}" + (it.rpe?.let { r -> " (effort $r)" } ?: "") })
            }
            val from = history.takeLast(2).first().first
            if (used > 0 && next.weightKg > used + 0.01) {
                if (!tired) out += Insight("load-up:$id", "Try a little more on ${e.name}", next.reason + " Keep the weight if your form or recovery isn't there yet.",
                    evidence, from, lastDay, LOGGED, InsightAction.SetLoad(id, used, next.weightKg), note)
            } else if (used > 0 && next.weightKg < used - 0.01) {
                out += Insight("load-down:$id", "Ease off on ${e.name}", next.reason, evidence, from, lastDay, LOGGED, InsightAction.SetLoad(id, used, next.weightKg), note)
            } else plateau(p, e, history, now, note)?.let { out += it }
        }
    }
    private fun plateau(p: Profile, e: Exercise, history: List<Pair<Long, List<SetResult>>>, now: Long, note: String?): Insight? {
        if (history.size < 5 || history.last().first - history.first().first < 21) return null
        fun best(part: List<Pair<Long, List<SetResult>>>) = part.maxOf { (_, sets) -> sets.maxOf { if (it.weightKg > 0) Recovery.estimate1RMKg(it.weightKg, it.reps) else it.reps.toDouble() } }
        val recent = best(history.takeLast(3)); val earlier = best(history.dropLast(3))
        if (recent > earlier * 1.01) return null
        val weighted = history.last().second.any { it.weightKg > 0 }
        fun show(v: Double) = if (weighted) "${formatDecimal(fromKg(v, p.unit))} ${p.unit}" else "${v.toInt()} reps"
        val change = when (p.goal) {
            "Get stronger" -> "try a few weeks of 4–6 reps with longer rests"
            "Build muscle" -> "try adding one set, or a few weeks in a different rep range"
            else -> "try a different rep range"
        }
        val other = Catalog.alternatives(e.id, p).firstOrNull { it.id !in BeginnerGym.specialIds && Recovery.extractMuscles(it).firstOrNull() == Recovery.extractMuscles(e).firstOrNull() }?.let { ", or swap in ${it.name.lowercase()} for a while" } ?: ""
        return Insight("plateau:${e.id}", "${e.name} has levelled off", "Your best sets haven't changed much. If you want to push it, $change$other.",
            listOf(Evidence(if (weighted) "Best estimated max, last 3 sessions" else "Best set, last 3 sessions", show(recent)), Evidence("Before that", show(earlier)), Evidence("Sessions compared", "${history.size}")),
            history.first().first, history.last().first, LOGGED, caution = note)
    }

    private fun schedule(p: Profile, all: List<Trained>, now: Long, missing: MutableList<String>): Insight? {
        val first = all.minOfOrNull { it.day } ?: return null
        if (now - first < 27) { missing += "Weekly routine: needs 4 weeks of workouts; your first in this period was ${daysAgo(now - first).lowercase()}."; return null }
        val days = all.filter { it.day > now - 28 }.map { it.day }.toSet().size
        val average = days / 4.0
        if (average >= p.days * 0.6) return null
        val target = average.roundToInt().coerceIn(1, 7)
        if (target >= p.days) return null
        val fixed = p.scheduleType == "specific_days"
        return Insight("schedule", "Make your weekly goal easier to reach",
            if (fixed) "Your chosen training days may not fit your weeks right now. You could pick fewer days in your profile, or do shorter sessions."
            else "A smaller goal you meet most weeks is easier to build on. You could also keep the goal and do shorter sessions.",
            listOf(Evidence("Training days, last 4 weeks", "$days"), Evidence("Average per week", formatDecimal(average)), Evidence("Your goal", "${p.days} a week")),
            now - 27, now, LOGGED, if (fixed) null else InsightAction.SetWeeklyGoal(p.days, target))
    }

    private fun muscleGap(p: Profile, all: List<Trained>, now: Long, note: String?, missing: MutableList<String>): Insight? {
        val recent = all.filter { it.day > now - 28 }
        if (recent.isEmpty()) return null
        if (recent.map { it.day }.toSet().size < 4) { missing += "Muscle balance: needs at least 4 training days in the last 4 weeks."; return null }
        val counts = majorMuscles.associateWith { m -> recent.sumOf { t -> t.sets.count { r -> Catalog.byId[r.exerciseId]?.let { m in Recovery.extractMuscles(it) } == true } } }
        // Muscles the user has no allowed exercise for are their choice, not a gap.
        val gap = counts.entries.filter { (m, n) -> n <= 1 && Catalog.exercises.any { it.id !in BeginnerGym.specialIds && it.pattern !in setOf("Warm-up", "Mobility") && PlanPolicy.allows(it, p) && Recovery.extractMuscles(it).firstOrNull() == m } }
            .minByOrNull { it.value } ?: return null
        val top = counts.maxByOrNull { it.value }!!
        if (top.value < 8) return null
        return Insight("muscle:${gap.key}", "Give ${gap.key.lowercase()} some attention", "You've logged very little work for this muscle group lately. Adding one exercise a week would even things out.",
            listOf(Evidence("${gap.key}, working sets", "${gap.value}"), Evidence("${top.key}, working sets", "${top.value}")), now - 27, now, LOGGED, InsightAction.TrainMuscle(gap.key), note)
    }

    private fun effort(all: List<Trained>, now: Long): Insight? {
        val sets = all.filter { it.day > now - 14 }.flatMap { it.sets }
        val logged = sets.count { it.rpe != null }
        if (sets.size < 9 || logged * 2 >= sets.size) return null
        return Insight("effort", "Log how hard your sets feel", "Weights only go up when effort is logged, because the app won't guess it. Tap “Add effort” after a set.",
            listOf(Evidence("Sets with effort", "$logged of ${sets.size}")), now - 13, now, LOGGED)
    }

    private fun readings(state: AppState, metric: HealthMetric, missing: MutableList<String>): List<HealthReading>? {
        if (metric !in state.coach.healthUse) { missing += "${metric.label}: not used, because you haven't allowed it for coaching."; return null }
        // Several manual and imported values for a day are never added together; the imported one is used.
        return state.health.readings.filter { it.metric == metric && it.value != null }.sortedBy { it.manual }.distinctBy { it.epochDay }
    }
    private fun origin(used: List<HealthReading>) = used.map { if (it.manual) "entered by you" else it.source ?: "unknown source" }.distinct().sorted().joinToString(", ")

    private fun sleep(state: AppState, now: Long, missing: MutableList<String>): Insight? {
        val nights = (readings(state, HealthMetric.SLEEP, missing) ?: return null).filter { it.epochDay in (now - 6)..now }
        if (nights.size < 4) { missing += "Sleep: only ${nights.size} of the last 7 nights have data."; return null }
        val average = nights.map { it.value!! }.average()
        if (average >= 390) return null
        fun time(m: Double) = "${m.toInt() / 60}h ${m.toInt() % 60}m"
        return Insight("sleep", "Short nights this week", "Recorded sleep was under 6½ hours on average. If that matches how you feel, an earlier evening or an easier session today may help. Wearable sleep is an estimate.",
            listOf(Evidence("Average recorded sleep", time(average)), Evidence("Nights with data", "${nights.size} of 7")), now - 6, now, "Sleep readings: ${origin(nights)}", InsightAction.RestToday)
    }
    private fun steps(state: AppState, today: CalendarDay, missing: MutableList<String>): Insight? {
        val now = today.epochDay
        // Only whole days count: a reading taken at noon isn't that day's total. Today is never complete.
        val full = (readings(state, HealthMetric.STEPS, missing) ?: return null).filter { it.epochDay < now && it.end != null && today.dayOf(it.end) > it.epochDay }
        val week = full.filter { it.epochDay >= now - 7 }; val before = full.filter { it.epochDay in (now - 14)..(now - 8) }
        if (week.size < 5 || before.size < 5) { missing += "Steps: needs 5 full days in each of the last 2 weeks; there are ${week.size} and ${before.size}."; return null }
        val a = week.map { it.value!! }.average(); val b = before.map { it.value!! }.average()
        if (b < 2000 || a > b * 0.7) return null
        return Insight("steps", "You've been moving less", "Your daily steps dropped compared with the week before. If nothing planned explains it, a 10-minute walk is an easy way back.",
            listOf(Evidence("Average steps, last 7 days", "${a.roundToInt()} (${week.size} days)"), Evidence("The 7 days before", "${b.roundToInt()} (${before.size} days)")), now - 14, now - 1, "Step readings: ${origin(week + before)}")
    }

    fun daysAgo(n: Long) = when (n) { 0L -> "Today"; 1L -> "Yesterday"; else -> "$n days ago" }

    fun hide(state: AppState, id: String, untilDay: Long?) =
        state.copy(coach = state.coach.copy(hidden = state.coach.hidden.filterNot { it.id == id } + HiddenInsight(id, untilDay)))
    fun setTarget(state: AppState, exerciseId: String, weightKg: Double, now: Long): AppState {
        require(Catalog.byId.containsKey(exerciseId) && weightKg.isFinite() && weightKg in 0.0..500.0) { "Enter a valid weight." }
        return state.copy(coach = state.coach.copy(targets = state.coach.targets + (exerciseId to LoadTarget(weightKg, now))))
    }
}
