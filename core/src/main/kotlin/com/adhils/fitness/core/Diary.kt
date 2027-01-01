package com.adhils.fitness.core

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

@Serializable data class WaterEntry(val id: String = newId(), val at: Long, val epochDay: Long, val ml: Int)

/** Where a photo entry stands. Only an entry with calories counts towards a total. */
@Serializable enum class PhotoStatus {
    /** Kept on the phone. The user hasn't asked for an estimate. */ KEPT,
    /** An estimate was asked for and hasn't been answered yet, for example while offline. */ WAITING,
    ESTIMATED,
    /** An answer came back without a usable estimate. [FoodEntry.problem] says why. */ NO_ESTIMATE
}
@Serializable data class FoodPart(val name: String, val portion: String, val kcal: Int)
/** Exactly what the analysis returned, kept even after the user edits the entry. */
@Serializable data class FoodEstimate(
    val name: String, val portion: String, val kcal: Int, val low: Int, val high: Int,
    val parts: List<FoodPart> = emptyList(), val model: String, val estimatedAt: Long,
    /** Everything the analysis said about each food. Empty for answers from older backends. */
    val seen: List<SeenFood> = emptyList()
)
@Serializable data class FoodEntry(
    val id: String = newId(), val at: Long, val epochDay: Long, val name: String = "",
    /** Null means unknown. It is never replaced by zero or a guess. */
    val kcalPerServing: Int? = null, val servings: Double = 1.0,
    val photo: String? = null, val photoStatus: PhotoStatus? = null, val problem: String? = null,
    val estimate: FoodEstimate? = null, val editedAt: Long? = null,
    /** The foods in one serving. Empty for entries typed as a single number. */
    val items: List<FoodItem> = emptyList(),
    /** Other nutrients in one serving. Calories live in [kcalPerServing] only. */
    val macros: Nutrients? = null,
    /** Null in entries saved before sources were recorded. */
    val source: ValueSource? = null,
    /** Times the service answered without a result, so one bad photo isn't sent for ever. */
    val attempts: Int = 0,
    /** The saved meal this was logged from. */
    val fromMeal: String? = null
) {
    val kcal: Int? get() = kcalPerServing?.let { (it * servings).roundToInt() }
    /** The calories came from a photo and the user hasn't replaced them. */
    val estimated: Boolean get() = estimate != null && if (source == null) kcalPerServing == estimate.kcal else source != ValueSource.USER && source != ValueSource.CORRECTED
    val perServing: Nutrients get() = (macros ?: Nutrients()).copy(kcal = kcalPerServing?.toDouble())
    val nutrients: Nutrients get() = perServing * servings
    val valueSource: ValueSource get() = source ?: if (estimated) ValueSource.AI else if (estimate != null) ValueSource.CORRECTED else ValueSource.USER
    /** Plausible calories for one serving, when the portion or ingredients were uncertain. */
    val range: IntRange? get() {
        if (!estimated) return null
        if (items.isEmpty()) return estimate?.let { it.low..it.high }
        if (items.none { it.low != null && it.high != null && !it.adjusted }) return null
        fun edge(pick: (FoodItem) -> Int?) = items.sumOf { i -> (pick(i).takeIf { !i.adjusted } ?: i.nutrients.kcal?.roundToInt() ?: 0) }
        return edge { it.low }..edge { it.high }
    }
}
/** One night, filed under the day of waking. Always the user's own estimate, so it never has stages. */
@Serializable data class SleepLog(val epochDay: Long, val bedMinute: Int, val wakeMinute: Int, val awakeMinutes: Int, val feeling: String, val savedAt: Long) {
    val inBed: Int get() = (wakeMinute - bedMinute + 1440) % 1440
    val asleep: Int get() = inBed - awakeMinutes
}
@Serializable data class Habit(val id: String = newId(), val name: String, val repeat: String = "Daily", val doneDays: Set<Long> = emptySet())
@Serializable data class WindDown(val enabled: Boolean = false, val minute: Int = 21 * 60 + 45)

@Serializable data class Diary(
    val water: List<WaterEntry> = emptyList(), val food: List<FoodEntry> = emptyList(),
    val sleep: List<SleepLog> = emptyList(), val habits: List<Habit> = emptyList(),
    val windDown: WindDown = WindDown(),
    /** When the user agreed to send food photos for analysis. Null means they are never sent. */
    val foodAnalysisAllowedAt: Long? = null
) {
    fun waterOn(day: Long) = water.filter { it.epochDay == day }.sortedBy { it.at }
    fun foodOn(day: Long) = food.filter { it.epochDay == day }.sortedBy { it.at }
    fun sleepOn(day: Long) = sleep.firstOrNull { it.epochDay == day }
    val photos: Set<String> get() = food.mapNotNull { it.photo }.toSet()
}
/** [kcal] is null when no entry has a value. [unknown] counts entries that are left out of the total. */
/** [value] is null when nothing with this nutrient is logged. [missing] counts entries whose amount isn't known. */
data class NutrientTotal(val value: Double?, val missing: Int)
data class FoodTotal(val kcal: Int?, val entries: Int, val includesEstimates: Boolean, val unknown: Int)

object DiaryRules {
    val glasses = listOf(200, 250, 500)
    val repeats = listOf("Daily", "Weekdays", "Training days")
    private val weekend = setOf("Saturday", "Sunday")

    fun total(entries: List<FoodEntry>): FoodTotal {
        val known = entries.mapNotNull { it.kcal }
        return FoodTotal(if (known.isEmpty()) null else known.sum(), entries.size, entries.any { it.estimated }, entries.count { it.kcal == null })
    }

    /** Adds up what is known and says how many entries are left out. Unknown is never zero. */
    fun nutrients(entries: List<FoodEntry>): Map<Nutrient, NutrientTotal> = Nutrient.entries.associateWith { n ->
        val known = entries.mapNotNull { if (n == Nutrient.KCAL) it.kcal?.toDouble() else it.nutrients[n] }
        NutrientTotal(if (known.isEmpty()) null else known.sum(), entries.size - known.size)
    }

    fun addWater(d: Diary, ml: Int, day: Long, now: Long, id: String = newId()): Diary {
        require(ml in 1..5000) { "Enter an amount from 1 to 5000 mL." }
        return d.copy(water = d.water + WaterEntry(id = id, at = now, epochDay = day, ml = ml))
    }
    fun editWater(d: Diary, id: String, ml: Int): Diary {
        require(ml in 1..5000) { "Enter an amount from 1 to 5000 mL." }
        return d.copy(water = d.water.map { if (it.id == id) it.copy(ml = ml) else it })
    }

    private fun check(name: String, kcal: Int, servings: Double) {
        require(name.isNotBlank() && name.length <= 80) { "Enter a food name." }
        require(kcal in 0..9999) { "Enter calories from 0 to 9999." }
        require(servings.isFinite() && servings in 0.01..99.0) { "Enter a portion from 0.01 to 99." }
    }
    fun addFood(d: Diary, name: String, kcal: Int, servings: Double, day: Long, now: Long, id: String = newId()): Diary {
        check(name, kcal, servings)
        return d.copy(food = d.food + FoodEntry(id = id, at = now, epochDay = day, name = name.trim(), kcalPerServing = kcal, servings = servings, source = ValueSource.USER))
    }
    /** Calories from the items, or null when none of them has any. An item without calories makes the entry unknown, not smaller. */
    private fun FoodEntry.withItems(items: List<FoodItem>): FoodEntry {
        require(items.size <= 40) { "An entry can have up to 40 foods." }
        require(items.all { it.nutrients.valid }) { "Check the amounts." }
        val sum = Nutrients.sum(items.map { it.nutrients }); val kcal = sum.kcal?.roundToInt()
        require(kcal == null || kcal in 0..9999) { "Calories must be from 0 to 9999 per serving." }
        return copy(items = items, kcalPerServing = kcal, macros = sum.copy(kcal = null), source = NutritionMath.source(items))
    }
    fun addItems(d: Diary, name: String, items: List<FoodItem>, servings: Double, day: Long, now: Long, id: String = newId(), fromMeal: String? = null): Diary {
        require(items.isNotEmpty()) { "Add at least one food." }
        val e = FoodEntry(id = id, at = now, epochDay = day, name = name.trim().ifEmpty { items.first().name }.take(80), servings = servings, fromMeal = fromMeal).withItems(items)
        check(e.name, requireNotNull(e.kcalPerServing) { "The calories of one food aren't known. Add them first." }, servings)
        // A repeated tap or a late duplicate carries the same ID.
        return if (d.food.any { it.id == id }) d else d.copy(food = d.food + e)
    }
    /** Replaces the foods in an entry. Everything the user touched stays theirs. */
    fun editItems(d: Diary, id: String, name: String, items: List<FoodItem>, servings: Double, now: Long): Diary {
        require(items.isNotEmpty()) { "Add at least one food." }
        return d.copy(food = d.food.map { old -> if (old.id != id) old else {
            val e = old.withItems(items)
            check(name, requireNotNull(e.kcalPerServing) { "The calories of one food aren't known. Add them first." }, servings)
            e.copy(name = name.trim(), servings = servings, editedAt = now, problem = null, photoStatus = if (old.photoStatus == PhotoStatus.WAITING) PhotoStatus.KEPT else old.photoStatus)
        } })
    }
    /** Types over the totals of one serving. The foods stay listed, but no longer set the numbers. */
    fun editTotals(d: Diary, id: String, name: String, kcal: Int, macros: Nutrients, servings: Double, now: Long): Diary {
        check(name, kcal, servings); require(macros.valid) { "Check the amounts." }
        return d.copy(food = d.food.map { old -> if (old.id != id) old else {
            val changed = old.kcalPerServing != kcal || (old.macros ?: Nutrients()) != macros.copy(kcal = null)
            old.copy(name = name.trim(), kcalPerServing = kcal, servings = servings, editedAt = now, problem = null, macros = macros.copy(kcal = null).takeIf { it != Nutrients() },
                items = if (changed) emptyList() else old.items,
                source = if (!changed) old.source else if (old.estimate != null || old.items.isNotEmpty()) ValueSource.CORRECTED else ValueSource.USER,
                photoStatus = if (old.photoStatus == PhotoStatus.WAITING) PhotoStatus.KEPT else old.photoStatus)
        } })
    }
    /** Logs a copy with today's date, including where its numbers came from. */
    fun logAgain(d: Diary, from: FoodEntry, servings: Double, day: Long, now: Long, id: String = newId()): Diary {
        check(from.name, requireNotNull(from.kcalPerServing) { "This entry has no calories to copy." }, servings)
        return if (d.food.any { it.id == id }) d else d.copy(food = d.food + FoodEntry(id = id, at = now, epochDay = day, name = from.name, kcalPerServing = from.kcalPerServing, servings = servings,
            items = from.items, macros = from.macros, source = from.valueSource, fromMeal = from.fromMeal))
    }
    /** The user's correction always wins, including over an estimate that arrives afterwards. */
    fun editFood(d: Diary, id: String, name: String, kcal: Int, servings: Double, now: Long): Diary {
        val old = d.food.firstOrNull { it.id == id } ?: return d
        // Macros worked out for other calories would be wrong for the new number, so they become unknown.
        return editTotals(d, id, name, kcal, if (old.kcalPerServing == kcal) old.macros ?: Nutrients() else Nutrients(), servings, now)
    }
    fun addPhoto(d: Diary, id: String, path: String, day: Long, now: Long, analyse: Boolean = true): Diary = d.copy(food = d.food + FoodEntry(id = id, at = now, epochDay = day, photo = path,
        photoStatus = if (analyse && d.foodAnalysisAllowedAt != null) PhotoStatus.WAITING else PhotoStatus.KEPT))
    /** The user decided not to have this photo analysed after all. */
    fun stopWaiting(d: Diary, id: String): Diary = d.copy(food = d.food.map { if (it.id == id && it.photoStatus == PhotoStatus.WAITING) it.copy(photoStatus = PhotoStatus.KEPT) else it })
    const val MAX_ATTEMPTS = 20
    private const val GIVE_UP_AFTER = 24 * 3_600_000L
    /** No result this time. Only after many tries over more than a day does the user have to decide, so an outage costs nothing. */
    fun missed(d: Diary, id: String, now: Long): Diary = d.copy(food = d.food.map { if (it.id != id || it.photoStatus != PhotoStatus.WAITING) it
        else if (it.attempts + 1 >= MAX_ATTEMPTS && now - it.at >= GIVE_UP_AFTER) it.copy(attempts = 0, photoStatus = PhotoStatus.NO_ESTIMATE, problem = "The photo couldn't be analysed after several tries.") else it.copy(attempts = it.attempts + 1) })

    /** Returns a removed entry. If photo analysis was turned off meanwhile, it no longer waits to be sent. */
    fun putBack(d: Diary, entry: FoodEntry): Diary = if (d.food.any { it.id == entry.id }) d else d.copy(food = d.food +
        if (entry.photoStatus == PhotoStatus.WAITING && d.foodAnalysisAllowedAt == null) entry.copy(photoStatus = PhotoStatus.KEPT) else entry)

    /** Only entries still waiting may change, and only while the user allows photo analysis. */
    fun applyEstimate(d: Diary, id: String, estimate: FoodEstimate, memory: FoodMemory = FoodMemory()): Diary {
        val usable = estimate.name.isNotBlank() && estimate.kcal in 0..9999 && estimate.low in 0..estimate.kcal && estimate.high in estimate.kcal..19998
        if (!usable) return failPhoto(d, id, "The analysis didn't return a usable estimate.")
        val items = estimate.seen.map { NutritionEngine.item(it, memory) }
        return d.copy(food = d.food.map { if (it.id != id || it.photoStatus != PhotoStatus.WAITING) it else {
            val e = it.copy(name = estimate.name.trim().take(80), servings = 1.0, photoStatus = PhotoStatus.ESTIMATED, estimate = estimate, problem = null, attempts = 0)
            val worked = if (items.isEmpty()) null else runCatching { e.withItems(items) }.getOrNull()?.takeIf { w -> w.kcalPerServing != null }
            worked ?: e.copy(kcalPerServing = estimate.kcal, source = ValueSource.AI)
        } })
    }
    fun failPhoto(d: Diary, id: String, problem: String): Diary = d.copy(food = d.food.map {
        if (it.id == id && it.photoStatus == PhotoStatus.WAITING) it.copy(photoStatus = PhotoStatus.NO_ESTIMATE, problem = problem.take(200), attempts = 0) else it })
    fun retryPhoto(d: Diary, id: String): Diary {
        require(d.foodAnalysisAllowedAt != null) { "Allow photo estimates first." }
        return d.copy(food = d.food.map { if (it.id == id && it.photo != null && it.kcalPerServing == null) it.copy(photoStatus = PhotoStatus.WAITING, problem = null, attempts = 0) else it })
    }
    /** Withdrawing permission also takes back anything that hasn't been sent. */
    fun allowAnalysis(d: Diary, allowed: Boolean, now: Long): Diary = if (allowed) d.copy(foodAnalysisAllowedAt = d.foodAnalysisAllowedAt ?: now)
        else d.copy(foodAnalysisAllowedAt = null, food = d.food.map { if (it.photoStatus == PhotoStatus.WAITING) it.copy(photoStatus = PhotoStatus.KEPT) else it })
    fun waiting(d: Diary) = if (d.foodAnalysisAllowedAt == null) emptyList() else d.food.filter { it.photoStatus == PhotoStatus.WAITING && it.photo != null }

    /** Recent named foods to log again, most recent first. */
    fun savedMeals(d: Diary): List<FoodEntry> = d.food.filter { it.kcalPerServing != null && it.name.isNotBlank() }
        .sortedByDescending { it.at }.distinctBy { it.name.lowercase() to it.kcalPerServing }.take(12)

    fun saveSleep(d: Diary, log: SleepLog): Diary {
        require(log.bedMinute in 0..1439 && log.wakeMinute in 0..1439) { "Check your times." }
        require(log.inBed > 0 && log.awakeMinutes in 0 until log.inBed) { "Awake time must be less than time in bed." }
        return d.copy(sleep = d.sleep.filterNot { it.epochDay == log.epochDay } + log)
    }
    fun saveHabit(d: Diary, id: String?, name: String, repeat: String): Diary {
        require(name.isNotBlank() && name.length <= 60) { "Enter a habit name." }
        require(repeat in repeats) { "Choose how often." }
        if (id == null) { require(d.habits.size < 30) { "You can keep up to 30 habits." }; return d.copy(habits = d.habits + Habit(name = name.trim(), repeat = repeat)) }
        return d.copy(habits = d.habits.map { if (it.id == id) it.copy(name = name.trim(), repeat = repeat) else it })
    }
    fun toggleHabit(d: Diary, id: String, day: Long): Diary = d.copy(habits = d.habits.map {
        if (it.id != id) it else it.copy(doneDays = if (day in it.doneDays) it.doneDays - day else it.doneDays + day) })
    fun habitsFor(d: Diary, weekday: String, profile: Profile): List<Habit> = d.habits.filter {
        when (it.repeat) {
            "Weekdays" -> weekday !in weekend
            "Training days" -> profile.scheduleType != "specific_days" || profile.specificDays.isEmpty() || weekday in profile.specificDays
            else -> true
        }
    }
}
