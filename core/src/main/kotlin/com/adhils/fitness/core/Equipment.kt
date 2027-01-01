package com.adhils.fitness.core

/** One vocabulary for equipment. Screens may show other labels, but stored values and matching use these. */
object Equipment {
    val options = listOf("Bodyweight", "Dumbbells", "Bench", "Bands", "Machines")
    private val aliases = mapOf(
        "resistance bands" to "Bands", "resistance band" to "Bands", "band" to "Bands",
        "flat / incline bench" to "Bench", "flat/incline bench" to "Bench", "benches" to "Bench",
        "dumbbell" to "Dumbbells", "machine" to "Machines", "body weight" to "Bodyweight"
    )
    // The catalog files these under "Bench", but their instructions also need dumbbells.
    private val benchAndDumbbells = setOf("bench-press", "incline-press", "chest-supported-row", "incline-curl")

    fun canonical(label: String): String {
        val key = label.trim().lowercase()
        return aliases[key] ?: options.firstOrNull { it.lowercase() == key } ?: label
    }
    /** Unknown labels (for example "Barbells") are kept, so nothing the user chose is lost. */
    fun normalize(labels: Set<String>): Set<String> = labels.map(::canonical).toSet()

    fun required(exercise: Exercise): Set<String> = when {
        exercise.equipment == "Bodyweight" -> emptySet()
        exercise.id in benchAndDumbbells -> setOf("Bench", "Dumbbells")
        else -> setOf(exercise.equipment)
    }
    fun has(exercise: Exercise, owned: Set<String>): Boolean = normalize(owned).containsAll(required(exercise))
}

/** The single compatibility rule for every source of workouts: generator, coach, backend, routines and swaps. */
object PlanPolicy {
    fun allows(exercise: Exercise, profile: Profile): Boolean =
        exercise.id !in profile.excluded && Equipment.has(exercise, profile.equipment)

    fun filter(plan: List<PlannedExercise>, profile: Profile): List<PlannedExercise> = plan.filter { item ->
        validPlan(item) && Catalog.byId[item.exerciseId]?.let { allows(it, profile) } == true
    }.distinctBy { it.exerciseId }.take(30)

    /** Filters an externally supplied plan and fills in loads from the user's own history. */
    fun prepare(plan: List<PlannedExercise>, state: AppState): List<PlannedExercise> = filter(plan, state.profile).map {
        if (it.weightKg > 0.0) it else it.copy(weightKg = Training.nextLoad(it.exerciseId, state).weightKg)
    }

    /** Parses a backend prescription. Timed exercises accept seconds, "30s", "30-45s" or "1 min". */
    fun prescription(exerciseId: String, sets: Int, target: String, targetSeconds: Int?, restSeconds: Int): PlannedExercise? {
        val exercise = Catalog.byId[exerciseId] ?: return null
        val numbers = Regex("\\d+").findAll(target).mapNotNull { it.value.toIntOrNull() }.toList()
        val base = PlannedExercise(exerciseId, sets = sets.coerceIn(1, 10), restSeconds = restSeconds.coerceIn(5, 600))
        if (exercise.timed) {
            val minutes = Regex("(?i)\\d\\s*min").containsMatchIn(target)
            val seconds = targetSeconds ?: numbers.maxOrNull()?.let { if (minutes) it * 60 else it }
            return base.copy(seconds = (seconds ?: 45).coerceIn(5, 3600))
        }
        // A duration for a repetition exercise is not a rep count, so keep the normal range.
        if (Regex("(?i)\\d\\s*(s|sec|secs|seconds|min|mins|minutes)\\b").containsMatchIn(target) || numbers.isEmpty()) return base
        val low = numbers.first().coerceIn(1, 100)
        return base.copy(minReps = low, maxReps = (numbers.getOrNull(1) ?: low).coerceIn(low, 100))
    }
}
