package com.adhils.fitness.nutrition.integration

import com.adhils.fitness.nutrition.aggregation.DiaryDate
import com.adhils.fitness.nutrition.matching.FoodAlternative
import com.adhils.fitness.nutrition.matching.MatchMethod
import com.adhils.fitness.nutrition.matching.MatchWarning
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.portions.PortionSource
import kotlinx.serialization.Serializable

/** Version 1 of what the engine accepts. Use [RecognitionAdapter] to read JSON into it. */
@Serializable
data class RecognitionRequest(
    val requestId: String,
    val mealEntryId: String,
    val mealName: String,
    val items: List<RecognizedItem>,
    val schemaVersion: String = "1.0",
    val confidence: Double? = null,
    val calorieRange: AmountRange? = null,
    val model: String? = null,
    /** Analysis order for one meal entry. A late answer with a lower number is ignored. */
    val sequence: Long = 0,
)

@Serializable
data class AmountRange(val low: Double, val high: Double)

@Serializable
data class RecognizedItem(
    val id: String,
    val name: String,
    val alternateNames: List<String> = emptyList(),
    val quantity: Quantity? = null,
    val estimatedGrams: Double? = null,
    val gramsRange: AmountRange? = null,
    val preparation: String? = null,
    val state: PhysicalState = PhysicalState.UNKNOWN,
    val cuisine: String? = null,
    val brand: String? = null,
    val barcode: String? = null,
    val foodUid: String? = null,
    val ingredients: List<RecognizedIngredient> = emptyList(),
    /** Totals for the portion shown, as guessed by the AI. Always labelled as an estimate. */
    val aiNutrition: Map<Nutrient, Double> = emptyMap(),
    val calorieRange: AmountRange? = null,
    val confidence: Double? = null,
    /** Id of the dish this item is already part of. Such items are not counted again. */
    val componentOf: String? = null,
)

@Serializable
data class RecognizedIngredient(val name: String, val grams: Double? = null, val preparation: String? = null)

enum class ItemStatus { MATCHED, RECIPE_ESTIMATE, INGREDIENT_ESTIMATE, AI_ESTIMATE, USER_VALUE, NEEDS_INPUT }

enum class AnalysisStatus {
    /** Every item has energy and macros from records or recipes. */
    COMPLETE,
    /** Usable, but at least one item rests on AI numbers or lacks some values. */
    PARTIAL,
    /** At least one item has no usable calories. The rest is still valid. */
    NEEDS_INPUT,
}

@Serializable
data class PersonalizationInfo(val ruleId: String, val applied: Boolean, val message: String, val originalGrams: Double? = null, val personalGrams: Double? = null)

@Serializable
data class IngredientBreakdown(val name: String, val grams: Double?, val foodUid: String?, val matched: Boolean)

@Serializable
data class AnalyzedItem(
    val itemId: String,
    val name: String,
    val status: ItemStatus,
    val grams: Double?,
    val nutrition: NutrientProfile,
    val portionSource: PortionSource,
    val portionEstimated: Boolean,
    val matchMethod: MatchMethod,
    val matchScore: Double = 0.0,
    val foodUid: String? = null,
    val foodName: String? = null,
    val sourceVersion: String? = null,
    val quantity: Quantity? = null,
    val milliliters: Double? = null,
    val calorieRange: AmountRange? = null,
    val alternatives: List<FoodAlternative> = emptyList(),
    val ingredients: List<IngredientBreakdown> = emptyList(),
    val personalization: PersonalizationInfo? = null,
    val warnings: Set<MatchWarning> = emptySet(),
    val messages: List<String> = emptyList(),
) {
    val missing: List<Nutrient> get() = nutrition.missingPrimary
}

@Serializable
data class MealAnalysis(
    val requestId: String,
    val mealEntryId: String,
    val profileId: String,
    val mealName: String,
    val items: List<AnalyzedItem>,
    val totals: NutritionTotals,
    val status: AnalysisStatus,
    val calorieRange: AmountRange?,
    /** Items left out because their dish already contains them. */
    val mergedItemIds: List<String>,
    val catalogVersion: String,
    val sequence: Long,
    val engineVersion: String = NutritionEngine.VERSION,
    val messages: List<String> = emptyList(),
)

/** The host's view of the diary entry at the moment a result arrives. */
data class EntrySnapshot(
    val entryId: String,
    val profileId: String,
    val date: DiaryDate,
    val deleted: Boolean,
    val editedByUser: Boolean,
    val appliedRequestId: String? = null,
    val appliedSequence: Long = -1,
    /** The request the host started last for this entry. When set, answers to any other request are outdated. */
    val latestRequestId: String? = null,
)

enum class SkipReason { ENTRY_MISSING, ENTRY_DELETED, USER_EDITED, PROFILE_CHANGED, DUPLICATE, OUTDATED, NOTHING_USABLE }

sealed interface LogDecision {
    /** Replace the items of [entryId] in one write. [date] is the entry's own day, even after midnight. */
    data class Apply(val entryId: String, val date: DiaryDate, val items: List<NutrientProfile>, val sourceKey: String) : LogDecision
    data class Skip(val reason: SkipReason) : LogDecision
}

object LogPolicy {
    /** Decides whether a finished analysis may change the diary. It never creates a second entry. */
    fun decide(result: MealAnalysis, entry: EntrySnapshot?): LogDecision {
        fun skip(r: SkipReason) = LogDecision.Skip(r)
        if (entry == null || entry.entryId != result.mealEntryId) return skip(SkipReason.ENTRY_MISSING)
        if (entry.profileId != result.profileId) return skip(SkipReason.PROFILE_CHANGED)
        if (entry.deleted) return skip(SkipReason.ENTRY_DELETED)
        if (entry.editedByUser) return skip(SkipReason.USER_EDITED)
        if (entry.appliedRequestId == result.requestId) return skip(SkipReason.DUPLICATE)
        if (entry.latestRequestId != null && entry.latestRequestId != result.requestId) return skip(SkipReason.OUTDATED)
        // Without a latest request, an equal number cannot prove that this answer is newer.
        if (entry.latestRequestId == null && entry.appliedRequestId != null && result.sequence <= entry.appliedSequence) return skip(SkipReason.OUTDATED)
        if (result.totals[Nutrient.ENERGY] == null) return skip(SkipReason.NOTHING_USABLE)
        return LogDecision.Apply(entry.entryId, entry.date, result.items.map { it.nutrition }, "ai:${result.mealEntryId}")
    }
}
