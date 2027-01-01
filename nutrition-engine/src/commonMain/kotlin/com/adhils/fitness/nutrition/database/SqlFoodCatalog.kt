package com.adhils.fitness.nutrition.database

import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.nutrition.matching.TextNormalizer
import com.adhils.fitness.nutrition.models.*

class CatalogException(message: String) : IllegalStateException(message)

/** Confine one instance to one thread. Open a new instance after the catalogue file is updated. */
class SqlFoodCatalog(driver: SqlDriver) : FoodCatalog {
    private val sql = Sql(driver)
    private val sourceVersions: Map<String, DataSource>
    override val version: String

    init {
        val schema = meta("schema_version")?.toIntOrNull()
        if (schema != CatalogSchema.VERSION) throw CatalogException("Catalogue schema $schema is not supported")
        val rules = meta("normalizer_version")?.toIntOrNull()
        if (rules != TextNormalizer.VERSION) throw CatalogException("Catalogue was built with different name rules ($rules)")
        version = "${meta("catalog_id")}@${meta("catalog_version")}"
        sourceVersions = sources().associateBy { it.id }
    }

    /** A few thousand words, read once on the first search. Ranking would otherwise query each word separately. */
    private val weights: Map<String, Double> by lazy {
        sql.query("SELECT term, weight FROM vocab") { it.getString(0)!! to it.getDouble(1)!! }.toMap()
    }
    private val vocabulary: Map<Char, List<String>> by lazy { weights.keys.filter { it.length >= 4 }.groupBy { it[0] } }

    fun meta(key: String): String? = sql.one("SELECT value FROM meta WHERE key = ?", key) { it.getString(0)!! }

    override fun sources() = sql.query("SELECT id, name, version, license, attribution, url FROM source ORDER BY id") {
        DataSource(it.getString(0)!!, it.getString(1)!!, it.getString(2)!!, it.getString(3)!!, it.getString(4)!!, it.getString(5)!!)
    }

    fun foodCount(): Long = sql.count("SELECT COUNT(*) FROM food")

    override fun byUid(uid: String) = load("uid = ?", uid).firstOrNull()
    override fun byBarcode(gtin: String) = load("barcode = ?", gtin).firstOrNull()
    override fun byName(normalized: String) = load("norm = ? ORDER BY priority DESC, id LIMIT 20", normalized)
    override fun byAlias(normalized: String) = aliases("norm", normalized, true)
    override fun byTransliteration(key: String) = aliases("translit", key, false)

    private fun aliases(column: String, key: String, exact: Boolean): List<AliasHit> {
        val rows = sql.query("SELECT food_id, text, lang FROM alias WHERE $column = ? ORDER BY food_id LIMIT 20", key) {
            Triple(it.getLong(0)!!, it.getString(1)!!, it.getString(2))
        }.let { rows -> if (exact) rows.distinctBy { it.first } else rows }
        val foods = loadIds(rows.map { it.first })
        return rows.mapNotNull { (id, text, lang) -> foods[id]?.let { AliasHit(it, text, lang, exact) } }
    }

    override fun candidates(terms: Collection<String>, limit: Int): List<Food> {
        val wanted = terms.distinct().take(12)
        if (wanted.isEmpty()) return emptyList()
        val marks = wanted.joinToString(",") { "?" }
        val ids = sql.query(
            """SELECT t.food_id, SUM(v.weight) AS s FROM term t JOIN vocab v ON v.term = t.term JOIN food f ON f.id = t.food_id
               WHERE t.term IN ($marks) GROUP BY t.food_id ORDER BY s DESC, f.term_count, f.priority DESC, t.food_id LIMIT ?""",
            *wanted.toTypedArray(), limit,
        ) { it.getLong(0)!! }
        val foods = loadIds(ids, details = false)
        return ids.mapNotNull { foods[it] }
    }

    /** For a search box: foods with a name or alias in which every typed word starts a word. Closest names first. */
    fun startingWith(text: String, limit: Int): List<Food> {
        val key = TextNormalizer.normalize(text)
        val words = key.split(' ').filter { it.isNotEmpty() }.take(8)
        if (words.isEmpty()) return emptyList()
        // Normalized text holds no wildcard characters.
        val each = words.joinToString(" AND ") { "(n.norm LIKE ? OR n.norm LIKE ?)" }
        val ids = sql.query(
            """SELECT f.id, MIN(CASE WHEN n.norm = ? THEN 0 WHEN n.norm LIKE ? THEN 1 ELSE 2 END) AS fit
               FROM (SELECT id AS food_id, norm FROM food UNION ALL SELECT food_id, norm FROM alias) n JOIN food f ON f.id = n.food_id
               WHERE $each GROUP BY f.id ORDER BY fit, f.priority DESC, length(f.name), f.id LIMIT ?""",
            key, "$key%", *words.flatMap { listOf("$it%", "% $it%") }.toTypedArray(), limit,
        ) { it.getLong(0)!! }
        val foods = loadIds(ids)
        return ids.mapNotNull { foods[it] }
    }

    override fun termWeight(term: String) = weights[term]

    override fun similarTerms(term: String): List<String> {
        if (term.length < 4) return emptyList()
        val limit = if (term.length >= 8) 2 else 1
        // The first letter must agree. This keeps lookups fast and avoids "rice" for "mice".
        return vocabulary[term[0]].orEmpty()
            .mapNotNull { w -> TextNormalizer.editDistance(term, w, limit).takeIf { it <= limit }?.let { w to it } }
            .sortedWith(compareBy({ it.second }, { it.first })).take(3).map { it.first }
    }

    private fun load(where: String, arg: String): List<Food> {
        val ids = sql.query("SELECT id FROM food WHERE $where", arg) { it.getLong(0)!! }
        val foods = loadIds(ids)
        return ids.mapNotNull { foods[it] }
    }

    /** [details] false skips portions and recipe parts, which ranking does not need. Call [byUid] for the full record. */
    private fun loadIds(ids: List<Long>, details: Boolean = true): Map<Long, Food> {
        if (ids.isEmpty()) return emptyMap()
        // Ids come from this database as integers, so inlining them is safe and avoids bind limits.
        val list = ids.joinToString(",")
        val nutrients = HashMap<Long, MutableList<Triple<Nutrient, Double, ValueKind>>>()
        val codes = if (details) "" else " AND code IN (203,204,205,208,291)"
        sql.query("SELECT food_id, code, amount, kind FROM nutrient WHERE food_id IN ($list)$codes") { c ->
            Nutrient.fromCode(c.getLong(1)!!.toInt())?.let { n ->
                nutrients.getOrPut(c.getLong(0)!!) { ArrayList() } += Triple(n, c.getDouble(2)!!, kinds[c.getLong(3)!!.toInt()])
            }
        }
        val portions = HashMap<Long, MutableList<FoodPortion>>()
        val parts = HashMap<Long, MutableList<FoodComponent>>()
        if (details) {
            sql.query("SELECT food_id, unit, amount, grams, label, estimated, ml FROM portion WHERE food_id IN ($list) ORDER BY food_id, seq") { c ->
                portions.getOrPut(c.getLong(0)!!) { ArrayList() } += FoodPortion(MeasureUnit.valueOf(c.getString(1)!!),
                    c.getDouble(3), c.getString(4)!!, c.getLong(5) == 1L, c.getDouble(2)!!, c.getDouble(6))
            }
            sql.query("SELECT food_id, name, grams, food_uid FROM component WHERE food_id IN ($list) ORDER BY food_id, seq") { c ->
                parts.getOrPut(c.getLong(0)!!) { ArrayList() } += FoodComponent(c.getString(1)!!, c.getDouble(2)!!, c.getString(3))
            }
        }
        return sql.query(
            """SELECT id, uid, name, source_id, record_id, source_version, basis, category, cuisine, state, preparation,
               brand, country, barcode, density, quality, notes FROM food WHERE id IN ($list)""",
        ) { c -> c.getLong(0)!! to food(c, nutrients, portions, parts) }.toMap()
    }

    private fun food(
        c: SqlCursor, nutrients: Map<Long, List<Triple<Nutrient, Double, ValueKind>>>,
        portions: Map<Long, List<FoodPortion>>, parts: Map<Long, List<FoodComponent>>,
    ): Food {
        val id = c.getLong(0)!!
        val uid = c.getString(1)!!
        return Food(
            uid = uid, name = c.getString(2)!!,
            nutrition = NutrientProfile(nutrients[id].orEmpty().associate { (n, a, k) -> n to NutrientAmount(a, k, uid) }),
            provider = c.getString(3)!!, providerRecordId = c.getString(4)!!, providerVersion = c.getString(5)!!,
            basis = NutritionBasis.entries[c.getLong(6)!!.toInt()], category = c.getString(7), cuisine = c.getString(8),
            state = PhysicalState.entries[c.getLong(9)!!.toInt()], preparation = c.getString(10), brand = c.getString(11),
            country = c.getString(12), barcode = c.getString(13), densityGramsPerMl = c.getDouble(14),
            portions = portions[id].orEmpty(), components = parts[id].orEmpty(),
            quality = DataQuality.entries[c.getLong(15)!!.toInt()], notes = c.getString(16),
        )
    }

    private companion object { val kinds = ValueKind.entries }
}
