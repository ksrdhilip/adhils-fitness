package com.adhils.fitness.core

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
val AppJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
@OptIn(kotlin.uuid.ExperimentalUuidApi::class)
fun newId(): String = kotlin.uuid.Uuid.random().toString()


@Serializable data class Profile(
    val name: String = "", val goal: String = "Build muscle",
    val experience: String = "Beginner", val equipment: Set<String> = setOf("Dumbbells", "Bodyweight"),
    val days: Int = 3, val minutes: Int = 40, val unit: String = "lb",
    val excluded: Set<String> = emptySet(), val restrictions: String = "",
    val voice: Boolean = true, val experimentalCues: Boolean = true,
    val theme: String = "Light", val onboardingComplete: Boolean = false,
    val bodyWeight: Double? = null, val gymPreset: String = "Home Gym",
    val weightStep: Double = 2.5,
    val fitnessHabit: String = "",
    val rawExperience: String = "",
    val availableDumbbellWeights: List<Double> = emptyList(),
    val scheduleType: String = "days_per_week",
    val specificDays: Set<String> = emptySet(),
    val workoutPreviewEnabled: Boolean = true,
    val workoutPreviewTime: String = "9:00 AM",
    val healthSyncEnabled: Boolean = false,
    val gender: String = "",
    val birthDate: String = "",
    val heightCm: Double? = null,
    val bodyFatPercentage: Double? = null,
    val connectedWearable: String? = null,
    val healthPermissions: Map<String, Boolean> = emptyMap(),
    val goalArchetype: String = "Athletic Lean",
    val userSelfieUri: String? = null,
    val goalAvatarUri: String? = null,
    val backendUserId: String? = null,
    val backendHostUrl: String = "http://10.0.2.2:8000",
    /** Identity of the backend database this profile is registered with. */
    val backendServerId: String? = null,
    /** Equipment confirmed by the user for each place they train, keyed by gym preset. */
    val savedEquipment: Map<String, Set<String>> = emptyMap()
)

@Serializable data class WeeklyCheckinRecord(
    val id: String = newId(),
    val weekNumber: Int,
    val date: String,
    val weightLbs: Double? = null,
    val frontPhotoUri: String? = null,
    val sidePhotoUri: String? = null,
    val aiAnalysis: String? = null
)

@Serializable data class PhysiqueArchetype(
    val id: String,
    val name: String,
    val subtitle: String,
    val targetBodyFat: String,
    val description: String,
    val focusAreas: List<String> = emptyList(),
    val gender: String = "Male",
    val imageAssetKey: String = ""
)

val DEFAULT_MALE_ARCHETYPES = listOf(
    PhysiqueArchetype(
        id = "Athletic Lean",
        name = "Ectomorph (Athletic Lean)",
        subtitle = "Cut, Defined & High Metabolism",
        targetBodyFat = "9–12% Body Fat",
        description = "BodySpec Somatotype: Naturally lean frame with fast metabolism. Hypertrophy focus with chiseled abs, deltoid caps, and explosive agility.",
        focusAreas = listOf("Core & Obliques", "Lean Hypertrophy", "Deltoid Width", "Calisthenics"),
        gender = "Male",
        imageAssetKey = "physique_athletic_lean_dhilip"
    ),
    PhysiqueArchetype(
        id = "Mesomorph Athletic",
        name = "Mesomorph (V-Taper Athletic)",
        subtitle = "Naturally Athletic & Broad",
        targetBodyFat = "10–14% Body Fat",
        description = "BodySpec Somatotype: Naturally broad shoulders, narrow waist, and fast muscle response. Balanced V-taper, dense power, and athletic conditioning.",
        focusAreas = listOf("Deltoid Cap", "Lat V-Taper", "Core Armor", "Compound Power"),
        gender = "Male",
        imageAssetKey = "physique_functional_warrior_dhilip"
    ),
    PhysiqueArchetype(
        id = "Bulky & Muscular",
        name = "Endomorph (Heavy Power)",
        subtitle = "Dense Power & Heavy Compound Mass",
        targetBodyFat = "14–17% Body Fat",
        description = "BodySpec Somatotype: Naturally broad bone structure built to move heavy weight. Maximum compound mass, thick chest, and heavy squats.",
        focusAreas = listOf("Chest Thickness", "Upper Back & Lats", "Quad Power", "Heavy Presses"),
        gender = "Male",
        imageAssetKey = "physique_bulky_muscular_dhilip"
    ),
    PhysiqueArchetype(
        id = "Bodybuilder Sculpted",
        name = "Bodybuilder Sculpted",
        subtitle = "Aesthetic V-Taper & Peak Symmetry",
        targetBodyFat = "8–10% Body Fat",
        description = "BodySpec Aesthetic: Stage-ready peak symmetry. Deep muscle separation, peaked biceps, capped shoulders, and narrow waistline.",
        focusAreas = listOf("Lateral Deltoids", "Bicep Peak & Triceps", "Pecs & Upper Chest", "Deep Striations"),
        gender = "Male",
        imageAssetKey = "physique_bodybuilder_sculpted_dhilip"
    ),
    PhysiqueArchetype(
        id = "Functional Warrior",
        name = "Functional Warrior",
        subtitle = "Stamina & Calisthenic Power",
        targetBodyFat = "11–13% Body Fat",
        description = "BodySpec Hybrid: Pound-for-pound bodyweight mastery, rotational strength, bulletproof joints, and tireless stamina.",
        focusAreas = listOf("Posterior Chain", "Braced Core", "Shoulder Stability", "Full-Body Grip"),
        gender = "Male",
        imageAssetKey = "physique_functional_warrior_dhilip"
    )
)

val DEFAULT_FEMALE_ARCHETYPES = listOf(
    PhysiqueArchetype(
        id = "Hourglass",
        name = "Hourglass (Curved & Toned)",
        subtitle = "Balanced Proportions & Sculpted Waist",
        targetBodyFat = "18–22% Body Fat",
        description = "BodySpec Shape: Proportional bust and hips with a clearly defined waist. Emphasizes core tightening, glute shape, and overall symmetry.",
        focusAreas = listOf("Core Taper", "Glute Activation", "Shoulder Balance", "Full-Body Tone"),
        gender = "Female",
        imageAssetKey = "physique_female_hourglass"
    ),
    PhysiqueArchetype(
        id = "Pear",
        name = "Pear (Lower-Body Power)",
        subtitle = "Athletic Glutes & Sleek Upper Frame",
        targetBodyFat = "20–24% Body Fat",
        description = "BodySpec Shape: Strong athletic hips and thighs with a sleek upper frame. Subcutaneous lower-body metabolic advantage.",
        focusAreas = listOf("Posterior Chain", "Glute Hypertrophy", "Lat Rows & Posture", "Squat Volume"),
        gender = "Female",
        imageAssetKey = "physique_female_pear"
    ),
    PhysiqueArchetype(
        id = "Rectangle",
        name = "Rectangle (Athletic Straight)",
        subtitle = "Long, Lean & High Conditioning",
        targetBodyFat = "17–21% Body Fat",
        description = "BodySpec Shape: Even athletic silhouette with long lean lines, common among runners and athletic women. Oblique shaping and glute building.",
        focusAreas = listOf("Oblique & Waist Taper", "Glute Building", "Lean Muscle Density", "HIIT Stamina"),
        gender = "Female",
        imageAssetKey = "physique_female_rectangle"
    ),
    PhysiqueArchetype(
        id = "Inverted Triangle",
        name = "Inverted Triangle (Swimmer Frame)",
        subtitle = "Athletic Shoulders & Strong Back",
        targetBodyFat = "18–22% Body Fat",
        description = "BodySpec Shape: Broad athletic shoulders and upper back with tapered hips. Balances lower body with compound leg training.",
        focusAreas = listOf("Squats & Deadlifts", "Hip Thrusts", "Glute Volume", "Core Bracing"),
        gender = "Female",
        imageAssetKey = "physique_female_inverted_triangle"
    ),
    PhysiqueArchetype(
        id = "Apple",
        name = "Apple (Core Power)",
        subtitle = "Fuller Torso & Core Strength",
        targetBodyFat = "22–26% Body Fat",
        description = "BodySpec Shape: Strong upper frame with slender limbs. Prioritizes cardiovascular conditioning, visceral fat reduction, and full-body strength.",
        focusAreas = listOf("Metabolic Conditioning", "Full-Body Compounds", "Visceral Fat Reduction", "Endurance"),
        gender = "Female",
        imageAssetKey = "physique_female_apple"
    )
)

val DEFAULT_ARCHETYPES = DEFAULT_MALE_ARCHETYPES + DEFAULT_FEMALE_ARCHETYPES

fun getArchetypesForGender(gender: String): List<PhysiqueArchetype> {
    return if (gender.equals("Female", ignoreCase = true)) {
        DEFAULT_FEMALE_ARCHETYPES
    } else {
        DEFAULT_MALE_ARCHETYPES
    }
}

fun getArchetypeById(id: String): PhysiqueArchetype {
    val clean = id.trim().lowercase()
    return DEFAULT_ARCHETYPES.find {
        it.id.lowercase() == clean || it.name.lowercase().contains(clean) || clean.contains(it.id.lowercase())
    } ?: DEFAULT_MALE_ARCHETYPES.first()
}
@Serializable data class Exercise(
    val id: String, val name: String, val pattern: String, val equipment: String,
    val muscles: String, val instructions: List<String>, val breathing: String,
    val camera: String? = null, val view: String = "Side", val timed: Boolean = false,
    val perHand: Boolean = false
) {
    val effectiveCamera: String get() = camera ?: when (pattern) {
        "Squat" -> "squat"
        "Hinge" -> "rdl"
        "Push" -> if (equipment == "Bodyweight" && "pushup" in id) "pushup" else "press"
        "Pull" -> if ("curl" in id) "curl" else "pull"
        "Carry" -> "plank"
        "Core" -> if (id == "plank") "plank" else if (timed) "timed" else "pushup"
        "Warm-up", "Mobility" -> if (timed) "timed" else "squat"
        "Accessory" -> when {
            timed -> "timed"
            "curl" in id -> "curl"
            "raise" in id || "press" in id || "shrug" in id || "extension" in id || "pushdown" in id || "dip" in id || "kickback" in id -> "press"
            "calf" in id -> "timed"
            else -> "squat"
        }
        else -> if (timed) "timed" else "squat"
    }
    /** Movements the pose engine was written for. Everything else uses manual counting. */
    val autoCounted: Boolean get() = timed || id in setOf(
        "goblet-squat", "bodyweight-squat", "rdl", "press", "pushup", "curl", "hammer-curl"
    )
}
@Serializable data class PlannedExercise(
    val exerciseId: String, val sets: Int = 3, val minReps: Int = 8, val maxReps: Int = 12,
    val weightKg: Double = 0.0, val seconds: Int = 45, val restSeconds: Int = 45,
    val supersetGroup: String? = null
)
// Sync leaves out defaults, and "now" is one, so times are marked to be sent always. Otherwise a record saved in the
// same millisecond it was made would lose its time and look changed a moment later.
@OptIn(ExperimentalSerializationApi::class) @Serializable data class SetResult(
    val id: String = newId(), val exerciseId: String, val setIndex: Int,
    val reps: Int = 0, val weightKg: Double = 0.0, val seconds: Int = 0,
    val rpe: Int? = null, val warmup: Boolean = false, val notes: String = "",
    @EncodeDefault val savedAt: Long = nowMillis(), val observations: List<String> = emptyList(),
    val setType: String = "Working"
)
@OptIn(ExperimentalSerializationApi::class) @Serializable data class Session(
    val id: String = newId(), val title: String = "Full Body",
    @EncodeDefault val startedAt: Long = nowMillis(), val finishedAt: Long? = null,
    val plan: List<PlannedExercise> = emptyList(), val results: List<SetResult> = emptyList(),
    val currentExercise: Int = 0, val revision: Int = 0, val restUntil: Long = 0,
    /** Set for structured programs such as the gentle gym plan, so rules never depend on the title. */
    val programId: String? = null,
    /** A deliberately reduced session. It must not lower later loads. */
    val light: Boolean = false
)
/** Older saves have no flag, only the title suffix. */
val Session.reduced: Boolean get() = light || programId != null || title == BeginnerGym.title || title.endsWith(" · Light")
@OptIn(ExperimentalSerializationApi::class) @Serializable data class Measurement(@EncodeDefault val at: Long = nowMillis(), val weightKg: Double)
@OptIn(ExperimentalSerializationApi::class) @Serializable data class SymptomReport(val sessionId: String, val status: String, @EncodeDefault val at: Long = nowMillis())
@Serializable data class ChatEntry(val role: String, val text: String, val at: Long = nowMillis())
@Serializable data class SavedRoutine(val id: String = newId(), val name: String, val plan: List<PlannedExercise>,
    val programId: String? = null)
/** The user's own answer for one calendar day: "rest" or "train". */
@Serializable data class DailyDecision(val epochDay: Long, val choice: String)
/**
 * How this profile reaches AI. It is separate from the sync server. An empty address means the older setup, where the
 * home backend answers AI requests as well.
 */
@Serializable data class AiSettings(
    val serviceUrl: String = "",
    /** When the user agreed to send questions and training details to the AI coach. Null means never sent. Photos have their own permission. */
    val coachAllowedAt: Long? = null
)
@Serializable data class AppState(
    val schemaVersion: Int = 1, val profile: Profile = Profile(),
    val sessions: List<Session> = emptyList(), val measurements: List<Measurement> = emptyList(),
    val chats: List<ChatEntry> = emptyList(), val routines: List<SavedRoutine> = emptyList(),
    val videos: Map<String, String> = emptyMap(),
    val weeklyCheckins: List<WeeklyCheckinRecord> = emptyList(),
    val symptomReports: List<SymptomReport> = emptyList(),
    val dailyDecision: DailyDecision? = null,
    val sync: SyncState = SyncState(),
    val health: HealthState = HealthState(),
    val coach: CoachState = CoachState(),
    /** Food, water, sleep diary and habits. Kept on this phone unless the user turns on sync for each kind. */
    val diary: Diary = Diary(),
    val ai: AiSettings = AiSettings(),
    val memory: FoodMemory = FoodMemory(),
    val nutrition: NutritionSettings = NutritionSettings()
) {
    val active: Session? get() = sessions.firstOrNull { it.finishedAt == null }
    fun validated(): AppState {
        require(schemaVersion == 1) { "Unsupported backup version" }
        require(profile.days in 1..7 && profile.minutes in 10..120)
        require(profile.unit in setOf("kg", "lb"))
        require(sessions.size <= 20000 && sessions.count { it.finishedAt == null } <= 1)
        require(sessions.map { it.id }.distinct().size == sessions.size)
        require(sessions.all { session ->
            session.plan.isNotEmpty() && session.plan.size <= 30 &&
            session.currentExercise in session.plan.indices &&
            session.plan.map { it.exerciseId }.distinct().size == session.plan.size &&
            session.plan.all { validPlanValues(it) } &&
            session.results.all { it.exerciseId in session.plan.map { p -> p.exerciseId } && validSet(it) } &&
            session.results.map { it.exerciseId to it.setIndex }.distinct().size == session.results.size
        }) { "Backup contains invalid workout data" }
        require(measurements.all { it.weightKg.isFinite() && it.weightKg in 1.0..650.0 })
        require(routines.all { it.plan.isNotEmpty() && it.plan.all(::validPlanValues) })
        require(symptomReports.all { it.status in setOf("well", "worse") && sessions.any { s -> s.id == it.sessionId && s.finishedAt != null } })
        return this
    }
}
/** New plans may only use catalog exercises. */
fun validPlan(p: PlannedExercise) = Catalog.byId.containsKey(p.exerciseId) && validPlanValues(p)
/** Saved history may refer to an exercise that has since left the catalog; that must not reject the whole store. */
fun validPlanValues(p: PlannedExercise) = p.exerciseId.isNotBlank() && p.sets in 1..10 &&
    p.minReps in 1..100 && p.maxReps in p.minReps..100 && p.weightKg.isFinite() && p.weightKg in 0.0..500.0 &&
    p.seconds in 5..3600 && p.restSeconds in 5..600
fun validSet(s: SetResult) = s.setIndex in 0..9 && s.reps in 0..100 && s.seconds in 0..3600 &&
    s.weightKg.isFinite() && s.weightKg in 0.0..500.0 && (s.rpe == null || s.rpe in 1..10) && s.notes.length <= 2000
fun toKg(value: Double, unit: String) = if (unit == "lb") value / 2.2046226218 else value
fun fromKg(value: Double, unit: String) = if (unit == "lb") value * 2.2046226218 else value
