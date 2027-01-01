package com.adhils.fitness.core

/** Rule-based text used when no AI answered. It must never read like an answer to the question. */
object OfflineCoach {
    private val urgent = listOf(
        Regex("(?i)\\bchest\\b.{0,25}\\b(pain|pains|tight|tightness|pressure|hurts?|hurting)\\b"),
        Regex("(?i)\\b(pain|tightness|pressure)\\b.{0,15}\\bchest\\b"),
        Regex("(?i)\\b(faint|fainted|fainting|passed out|passing out|blacked out|dizzy|dizziness|lightheaded|light-headed)\\b"),
        Regex("(?i)\\b(can'?t|cannot|trouble|difficulty|short(ness)? of)\\s*(breath|breathe|breathing)\\b"),
        Regex("(?i)\\b(numb|numbness|slurred|palpitations)\\b")
    )
    fun isUrgent(message: String) = urgent.any { it.containsMatchIn(message) }

    const val URGENT_TEXT = "Stop exercising now. Chest pain, trouble breathing, fainting, dizziness or sudden numbness can be serious. " +
        "If you have any of these now, call your local emergency number or get medical help. This app can't assess symptoms, and I haven't suggested a workout."

    fun unavailable(state: AppState, now: Long = nowMillis()): String =
        "The AI coach isn't available right now, so I can't answer that question. Your workouts, logging and daily suggestion still work. " +
            "From your logged sets only, your most recovered muscle groups are ${Recovery.freshestMuscles(state, 4, now).joinToString(", ")}."
}
