package com.adhils.fitness.nutrition.personalization

import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.nutrition.aggregation.DiaryDate
import com.adhils.fitness.nutrition.aggregation.LoggedMeal
import com.adhils.fitness.nutrition.aggregation.MealType
import com.adhils.fitness.nutrition.database.Sql
import com.adhils.fitness.nutrition.matching.TextNormalizer
import com.adhils.fitness.nutrition.models.UserMeasure
import com.adhils.fitness.nutrition.recipes.Recipe
import com.adhils.fitness.nutrition.recipes.RecipeCalculator
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Personal nutrition data, in its own database file. Catalogue updates never open this file.
 * The only way in is [forProfile], and every statement is bound to that profile.
 */
class PersonalStore(
    driver: SqlDriver,
    private val clock: () -> Long,
    @OptIn(ExperimentalUuidApi::class) private val newId: () -> String = { Uuid.random().toString() },
) {
    private val sql = Sql(driver)

    init {
        sql.exec("CREATE TABLE IF NOT EXISTS personal_meta(key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        val version = sql.one("SELECT value FROM personal_meta WHERE key = 'schema_version'") { it.getString(0) }
        check(version == null || version == "1") { "Personal data was written by a newer app version" }
        sql.transaction {
            sql.exec("""CREATE TABLE IF NOT EXISTS personal_doc(profile_id TEXT NOT NULL, kind TEXT NOT NULL, id TEXT NOT NULL,
                match_key TEXT, json TEXT, updated_at INTEGER NOT NULL, PRIMARY KEY(profile_id, kind, id))""")
            sql.exec("CREATE INDEX IF NOT EXISTS personal_doc_key ON personal_doc(profile_id, kind, match_key)")
            sql.exec("""CREATE TABLE IF NOT EXISTS recipe_version(profile_id TEXT NOT NULL, id TEXT NOT NULL, version INTEGER NOT NULL,
                match_key TEXT NOT NULL, json TEXT NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(profile_id, id, version))""")
            sql.exec("""CREATE TABLE IF NOT EXISTS meal_history(profile_id TEXT NOT NULL, entry_id TEXT NOT NULL, revision INTEGER NOT NULL,
                epoch_day INTEGER NOT NULL, match_key TEXT NOT NULL, json TEXT NOT NULL, PRIMARY KEY(profile_id, entry_id, revision))""")
            sql.exec("CREATE INDEX IF NOT EXISTS meal_history_day ON meal_history(profile_id, epoch_day)")
            sql.exec("INSERT OR IGNORE INTO personal_meta VALUES('schema_version', '1')")
        }
    }

    fun forProfile(profileId: String): ProfileNutrition {
        require(profileId.isNotBlank()) { "A profile is required" }
        return ProfileNutrition(profileId, sql, clock, newId)
    }
}

class ApprovalRequiredException : IllegalStateException("The user must approve before this is remembered")

/** One profile's view. Learning calls need `approvedByUser = true`, which the host sets only from a user action. */
class ProfileNutrition internal constructor(
    val profileId: String, private val sql: Sql, private val clock: () -> Long, private val newId: () -> String,
) {
    private val json = Json { ignoreUnknownKeys = true }

    // Recipes

    /** Stores a new version and keeps every older one, because logged meals may refer to them. */
    fun saveRecipe(recipe: Recipe, approvedByUser: Boolean): Recipe {
        approve(approvedByUser)
        // Throws for a recipe without usable ingredients, before anything is stored.
        RecipeCalculator.calculate(recipe)
        return sql.transaction {
            val latest = sql.count("SELECT COALESCE(MAX(version), 0) FROM recipe_version WHERE profile_id = ? AND id = ?", profileId, recipe.id).toInt()
            val stored = recipe.copy(version = latest + 1)
            writeVersion(stored)
            put(RECIPE, stored.id, key(stored.name), stored.version, Int.serializer())
            stored
        }
    }

    private fun writeVersion(r: Recipe) = sql.exec("INSERT OR IGNORE INTO recipe_version VALUES(?,?,?,?,?,?)",
        profileId, r.id, r.version, key(r.name), json.encodeToString(Recipe.serializer(), r), clock())

    fun recipes(): List<Recipe> = all(RECIPE, Int.serializer()).mapNotNull { (id, v) -> recipe(id, v) }
    fun recipe(id: String): Recipe? = get(RECIPE, id, Int.serializer())?.let { recipe(id, it) }

    /** Also finds versions of a deleted recipe, for showing old diary entries. */
    fun recipe(id: String, version: Int): Recipe? =
        sql.one("SELECT json FROM recipe_version WHERE profile_id = ? AND id = ? AND version = ?", profileId, id, version) { it.getString(0)!! }
            ?.let { json.decodeFromString(Recipe.serializer(), it) }

    fun duplicateRecipe(id: String, name: String, approvedByUser: Boolean): Recipe =
        saveRecipe(requireNotNull(recipe(id)) { "Recipe not found" }.duplicate(newId(), name), approvedByUser)

    fun setRecipeFavorite(id: String, favorite: Boolean): Recipe =
        saveRecipe(requireNotNull(recipe(id)) { "Recipe not found" }.copy(favorite = favorite), approvedByUser = true)

    /** Removes it from matching. Logged meals keep their own numbers. */
    fun deleteRecipe(id: String) = sql.transaction {
        remove(RECIPE, id)
        nameRules().filter { it.recipeId == id }.forEach { remove(NAME_RULE, it.id) }
    }

    fun recipeNamed(name: String): Recipe? {
        val key = key(name)
        return recipes().firstOrNull { r -> key(r.name) == key || r.aliases.any { key(it) == key } }
    }

    // Saved meals

    fun saveUsualMeal(name: String, items: List<SavedMealItem>, type: MealType? = null, favorite: Boolean = false, approvedByUser: Boolean): SavedMeal {
        approve(approvedByUser)
        require(name.isNotBlank() && items.isNotEmpty()) { "A saved meal needs a name and at least one item" }
        val existing = savedMeals().firstOrNull { key(it.name) == key(name) }
        return SavedMeal(existing?.id ?: newId(), name.trim(), items, type, favorite || existing?.favorite == true).also(::putMeal)
    }

    fun savedMeals(): List<SavedMeal> = all(MEAL, SavedMeal.serializer()).map { it.second }
    fun savedMealNamed(name: String): SavedMeal? = savedMeals().firstOrNull { key(it.name) == key(name) }
    fun setMealFavorite(id: String, favorite: Boolean) { get(MEAL, id, SavedMeal.serializer())?.let { putMeal(it.copy(favorite = favorite)) } }
    fun deleteSavedMeal(id: String) = remove(MEAL, id)
    private fun putMeal(m: SavedMeal) = put(MEAL, m.id, key(m.name), m, SavedMeal.serializer())

    /** A new diary entry from a saved meal. The host stores it. */
    fun logSavedMeal(id: String, entryId: String, date: DiaryDate, type: MealType): LoggedMeal {
        val m = requireNotNull(get(MEAL, id, SavedMeal.serializer())) { "Saved meal not found" }
        return LoggedMeal(entryId, profileId, date, type, m.name, m.items.map { it.nutrition })
    }

    /** "Log again" for a past entry. */
    fun logAgain(pastEntryId: String, entryId: String, date: DiaryDate, type: MealType? = null): LoggedMeal {
        val past = requireNotNull(history(pastEntryId)) { "Meal not found" }
        return past.copy(entryId = entryId, date = date, type = type ?: past.type, sourceKey = null, revision = 1, deleted = false)
    }

    // Learned rules and measures

    fun updatePersonalPortion(rule: PortionRule, approvedByUser: Boolean): PortionRule {
        approve(approvedByUser)
        val same = portionRules().firstOrNull { it.dishKey == rule.dishKey && it.unit == rule.unit }
        val stored = if (same != null) rule.copy(id = same.id) else rule
        put(PORTION, stored.id, stored.dishKey, stored, PortionRule.serializer())
        return stored
    }

    /** Builds the rule for "remember this portion". */
    fun portionRule(dishName: String, grams: Double, observedGrams: Double?, unit: com.adhils.fitness.nutrition.models.MeasureUnit?, mode: RuleMode) =
        PortionRule(newId(), key(dishName), dishName.trim(), grams, observedGrams, unit, mode)

    fun portionRules(): List<PortionRule> = all(PORTION, PortionRule.serializer()).map { it.second }

    fun rememberName(dishName: String, foodUid: String? = null, recipeId: String? = null, mode: RuleMode = RuleMode.APPLY, approvedByUser: Boolean): NameRule {
        approve(approvedByUser)
        val k = key(dishName)
        val rule = NameRule(nameRules().firstOrNull { it.dishKey == k }?.id ?: newId(), k, foodUid, recipeId, mode)
        put(NAME_RULE, rule.id, k, rule, NameRule.serializer())
        return rule
    }

    fun nameRules(): List<NameRule> = all(NAME_RULE, NameRule.serializer()).map { it.second }
    fun nameRule(dishName: String): NameRule? = key(dishName).let { k -> nameRules().firstOrNull { it.dishKey == k } }

    fun saveMeasure(measure: UserMeasure, approvedByUser: Boolean) {
        approve(approvedByUser)
        val stored = measure.copy(foodKey = measure.foodKey?.let { if (':' in it) it else key(it) })
        put(MEASURE, stored.id, stored.foodKey, stored, UserMeasure.serializer())
    }

    fun measures(): List<UserMeasure> = all(MEASURE, UserMeasure.serializer()).map { it.second }

    /** Forgets one learned rule or measure, whichever has this id. */
    fun forget(id: String) = sql.transaction { listOf(PORTION, NAME_RULE, MEASURE).forEach { remove(it, id) } }

    // History, used for suggestions only. The diary itself belongs to the host.

    fun recordMeal(meal: LoggedMeal) {
        require(meal.profileId == profileId) { "This meal belongs to another profile" }
        sql.exec("INSERT OR REPLACE INTO meal_history VALUES(?,?,?,?,?,?)", profileId, meal.entryId, meal.revision,
            meal.date.epochDay, key(meal.name), json.encodeToString(LoggedMeal.serializer(), meal))
    }

    fun history(entryId: String): LoggedMeal? = sql.one(
        "SELECT json FROM meal_history WHERE profile_id = ? AND entry_id = ? ORDER BY revision DESC LIMIT 1", profileId, entryId) { it.getString(0)!! }
        ?.let { json.decodeFromString(LoggedMeal.serializer(), it) }?.takeIf { !it.deleted }

    /** Past meals that share words with [name], most similar and most frequent first. */
    fun suggestSimilar(name: String, limit: Int = 5): List<MealSuggestion> {
        val wanted = TextNormalizer.tokens(name).toSet()
        if (wanted.isEmpty()) return emptyList()
        return sql.query("""SELECT match_key, COUNT(DISTINCT entry_id), MAX(epoch_day) FROM meal_history WHERE profile_id = ?
            GROUP BY match_key""", profileId) { Triple(it.getString(0)!!, it.getLong(1)!!.toInt(), it.getLong(2)!!) }
            .mapNotNull { (k, n, _) ->
                val have = k.split(' ').toSet()
                val similarity = wanted.intersect(have).size.toDouble() / wanted.union(have).size
                if (similarity < 0.5) return@mapNotNull null
                val id = sql.query("SELECT entry_id FROM meal_history WHERE profile_id = ? AND match_key = ? ORDER BY epoch_day DESC, revision DESC", profileId, k) { it.getString(0)!! }
                    .firstOrNull { history(it) != null } ?: return@mapNotNull null
                MealSuggestion(id, history(id)!!.name, n, similarity)
            }.sortedWith(compareByDescending<MealSuggestion> { it.similarity }.thenByDescending { it.timesLogged }.thenBy { it.name }).take(limit)
    }

    /** Deletes learned rules, measures and history. Recipes and saved meals go too when [includeSaved] is set. */
    fun clearPersonalizedHistory(includeSaved: Boolean = false) = sql.transaction {
        sql.exec("DELETE FROM meal_history WHERE profile_id = ?", profileId)
        val kinds = listOf(PORTION, NAME_RULE, MEASURE) + if (includeSaved) listOf(RECIPE, MEAL) else emptyList()
        for (kind in kinds) sql.exec("UPDATE personal_doc SET json = NULL, match_key = NULL, updated_at = MAX(?, updated_at + 1) WHERE profile_id = ? AND kind = ? AND json IS NOT NULL", clock(), profileId, kind)
        if (includeSaved) sql.exec("DELETE FROM recipe_version WHERE profile_id = ?", profileId)
    }

    // Sync support

    fun export(includeHistory: Boolean): PersonalExport = PersonalExport(
        profileId = profileId, exportedAt = clock(),
        recipes = sql.query("SELECT json FROM recipe_version WHERE profile_id = ? ORDER BY id, version", profileId) { json.decodeFromString(Recipe.serializer(), it.getString(0)!!) },
        documents = sql.query("SELECT kind, id, updated_at, json FROM personal_doc WHERE profile_id = ? ORDER BY kind, id", profileId) {
            PersonalDocument(it.getString(0)!!, it.getString(1)!!, it.getLong(2)!!, it.getString(3))
        },
        history = if (!includeHistory) emptyList() else sql.query("SELECT json FROM meal_history WHERE profile_id = ? ORDER BY entry_id, revision", profileId) {
            json.decodeFromString(LoggedMeal.serializer(), it.getString(0)!!)
        },
    )

    /**
     * Newest change per document wins. Refuses another profile's export. Errors never quote the content.
     * If both devices made a different recipe version with the same number, the newer one gets the next number.
     */
    fun import(data: PersonalExport) {
        require(data.formatVersion == 1) { "Unsupported export version" }
        require(data.profileId == profileId) { "This export belongs to another profile" }
        sql.transaction {
            data.recipes.forEach(::writeVersion)
            for (d in data.documents) {
                require(d.kind in KINDS) { "Unknown document kind" }
                val current = sql.one("SELECT updated_at FROM personal_doc WHERE profile_id = ? AND kind = ? AND id = ?", profileId, d.kind, d.id) { it.getLong(0)!! }
                if (current != null && d.updatedAt <= current) continue
                val text = if (d.kind == RECIPE && d.json != null) recipePointer(d, data.recipes) else d.json
                val matchKey = text?.let { matchKey(d.kind, it, d.id) }
                sql.exec("INSERT OR REPLACE INTO personal_doc VALUES(?,?,?,?,?,?)", profileId, d.kind, d.id, matchKey, text, d.updatedAt)
            }
            data.history.forEach(::recordMeal)
        }
    }

    /** Decoding here also rejects damaged documents before they are stored. */
    private fun matchKey(kind: String, text: String, id: String): String? = decoding {
        when (kind) {
            RECIPE -> recipe(id, json.decodeFromString(Int.serializer(), text))?.let { key(it.name) }
            MEAL -> key(json.decodeFromString(SavedMeal.serializer(), text).name)
            PORTION -> json.decodeFromString(PortionRule.serializer(), text).dishKey
            NAME_RULE -> json.decodeFromString(NameRule.serializer(), text).dishKey
            else -> json.decodeFromString(UserMeasure.serializer(), text).foodKey
        }
    }

    private fun recipePointer(d: PersonalDocument, recipes: List<Recipe>): String {
        val version = decoding { json.decodeFromString(Int.serializer(), d.json!!) }
        val incoming = requireNotNull(recipes.firstOrNull { it.id == d.id && it.version == version }) { "The export lacks a recipe version" }
        if (recipe(d.id, version) == incoming) return d.json!!
        val next = sql.count("SELECT MAX(version) FROM recipe_version WHERE profile_id = ? AND id = ?", profileId, d.id).toInt() + 1
        writeVersion(incoming.copy(version = next))
        return next.toString()
    }

    /** The JSON library quotes its input in error messages, which here would be personal data. */
    private fun <T> decoding(block: () -> T): T = try { block() } catch (_: IllegalArgumentException) { throw IllegalArgumentException("The export contains a damaged entry") }

    private fun key(name: String) = TextNormalizer.normalize(name)
    private fun approve(approved: Boolean) { if (!approved) throw ApprovalRequiredException() }

    private fun <T> put(kind: String, id: String, matchKey: String?, value: T, serializer: KSerializer<T>) =
        // Always later than the version it replaces, even when a synced change came from a clock that runs ahead.
        sql.exec("INSERT OR REPLACE INTO personal_doc VALUES(?,?,?,?,?,MAX(?, 1 + COALESCE((SELECT updated_at FROM personal_doc WHERE profile_id = ? AND kind = ? AND id = ?), 0)))",
            profileId, kind, id, matchKey, json.encodeToString(serializer, value), clock(), profileId, kind, id)

    private fun <T> get(kind: String, id: String, serializer: KSerializer<T>): T? =
        sql.one("SELECT json FROM personal_doc WHERE profile_id = ? AND kind = ? AND id = ? AND json IS NOT NULL", profileId, kind, id) { it.getString(0)!! }
            ?.let { json.decodeFromString(serializer, it) }

    private fun <T> all(kind: String, serializer: KSerializer<T>): List<Pair<String, T>> =
        sql.query("SELECT id, json FROM personal_doc WHERE profile_id = ? AND kind = ? AND json IS NOT NULL ORDER BY updated_at DESC, id", profileId, kind) {
            it.getString(0)!! to json.decodeFromString(serializer, it.getString(1)!!)
        }

    private fun remove(kind: String, id: String) =
        sql.exec("UPDATE personal_doc SET json = NULL, match_key = NULL, updated_at = MAX(?, updated_at + 1) WHERE profile_id = ? AND kind = ? AND id = ? AND json IS NOT NULL", clock(), profileId, kind, id)

    private companion object {
        const val RECIPE = "recipe"; const val MEAL = "meal"; const val PORTION = "portion"; const val NAME_RULE = "name"; const val MEASURE = "measure"
        val KINDS = setOf(RECIPE, MEAL, PORTION, NAME_RULE, MEASURE)
    }
}
