package com.adhils.fitness.nutrition.database

import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.nutrition.matching.FoodTraits
import com.adhils.fitness.nutrition.matching.TextNormalizer
import com.adhils.fitness.nutrition.models.*
import kotlinx.serialization.Serializable
import kotlin.math.ln

@Serializable
data class CatalogAlias(val text: String, val lang: String? = null, val regional: Boolean = false)

@Serializable
data class CatalogEntry(val food: Food, val aliases: List<CatalogAlias> = emptyList(), val priority: Int = 0)

/** An incremental update. [baseVersion] must equal the installed version, so steps cannot be skipped. */
@Serializable
data class CatalogDelta(
    val catalogId: String,
    val baseVersion: String,
    val newVersion: String,
    val sources: List<DataSource> = emptyList(),
    val upserts: List<CatalogEntry> = emptyList(),
    val deletedUids: List<String> = emptyList(),
)

data class CatalogProblem(val message: String)

/** Creates catalogues and applies updates. Every public change is one transaction. */
class CatalogWriter(driver: SqlDriver) {
    private val sql = Sql(driver)

    fun create(catalogId: String, version: String, sources: List<DataSource>, entries: Sequence<CatalogEntry>) = sql.transaction {
        CatalogSchema.statements.forEach { sql.exec(it) }
        setMeta("schema_version", CatalogSchema.VERSION.toString())
        setMeta("normalizer_version", TextNormalizer.VERSION.toString())
        setMeta("catalog_id", catalogId)
        setMeta("catalog_version", version)
        sources.forEach(::putSource)
        entries.forEach(::putEntry)
        finish()
    }

    /** On any invalid record, or if the process stops midway, the catalogue stays at its old version. */
    fun applyDelta(delta: CatalogDelta) = sql.transaction {
        check(meta("catalog_id") == delta.catalogId) { "Update is for a different catalogue" }
        check(meta("catalog_version") == delta.baseVersion) { "Update does not apply to version ${meta("catalog_version")}" }
        delta.sources.forEach(::putSource)
        delta.deletedUids.forEach(::delete)
        delta.upserts.forEach(::putEntry)
        setMeta("catalog_version", delta.newVersion)
        finish()
    }

    /** Adds or replaces single records, for a local cache of online lookups. */
    fun upsert(source: DataSource, entries: List<CatalogEntry>) = sql.transaction {
        putSource(source)
        entries.forEach(::putEntry)
        finish()
    }

    /** Empty when the catalogue is sound. */
    fun problems(): List<CatalogProblem> = buildList {
        fun add(message: String) { add(CatalogProblem(message)) }
        if (meta("schema_version") != CatalogSchema.VERSION.toString()) { add("Unsupported schema"); return@buildList }
        sql.one("PRAGMA integrity_check") { it.getString(0) }?.let { if (it != "ok") add("SQLite integrity: $it") }
        if (sql.count("SELECT COUNT(*) FROM food").toString() != meta("food_count")) add("Food count does not match the manifest")
        if (sql.count("SELECT COUNT(*) FROM nutrient").toString() != meta("nutrient_count")) add("Nutrient count does not match the manifest")
        for (table in listOf("nutrient", "portion", "component", "alias", "term")) {
            val orphans = sql.count("SELECT COUNT(*) FROM $table WHERE food_id NOT IN (SELECT id FROM food)")
            if (orphans > 0) add("$orphans orphan rows in $table")
        }
        if (sql.count("SELECT COUNT(*) FROM food WHERE source_id NOT IN (SELECT id FROM source)") > 0) add("Food without a source")
    }

    private fun putSource(s: DataSource) = sql.exec("INSERT OR REPLACE INTO source VALUES(?,?,?,?,?,?)",
        s.id, s.name, s.version, s.license, s.attribution, s.url)

    private fun delete(uid: String) {
        val id = sql.one("SELECT id FROM food WHERE uid = ?", uid) { it.getLong(0)!! } ?: return
        for (table in listOf("nutrient", "portion", "component", "alias", "term")) sql.exec("DELETE FROM $table WHERE food_id = ?", id)
        sql.exec("DELETE FROM food WHERE id = ?", id)
    }

    private fun putEntry(e: CatalogEntry) {
        val f = e.food
        validate(f)
        require(sql.count("SELECT COUNT(*) FROM source WHERE id = ?", f.provider) == 1L) { "${f.uid}: unknown source ${f.provider}" }
        delete(f.uid)
        // A reissued product keeps its barcode under a new id. The newer record replaces the older one.
        f.barcode?.let { code -> sql.query("SELECT uid FROM food WHERE barcode = ?", code) { it.getString(0)!! }.forEach(::delete) }
        val terms = (FoodTraits.indexTerms(f.name) + listOfNotNull(f.brand).flatMap { TextNormalizer.tokens(it) } +
            e.aliases.flatMap { FoodTraits.indexTerms(it.text) }).distinct()
        sql.exec("""INSERT INTO food(uid,name,norm,source_id,record_id,source_version,basis,category,cuisine,state,preparation,brand,
            country,barcode,density,quality,notes,priority,term_count) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            f.uid, f.name, TextNormalizer.normalize(f.name), f.provider, f.providerRecordId, f.providerVersion, f.basis.ordinal,
            f.category, f.cuisine, f.state.ordinal, f.preparation, f.brand, f.country, f.barcode, f.densityGramsPerMl,
            f.quality.ordinal, f.notes, e.priority, FoodTraits.indexTerms(f.name).size)
        val id = sql.one("SELECT id FROM food WHERE uid = ?", f.uid) { it.getLong(0)!! }!!
        f.nutrition.values.forEach { (n, v) -> sql.exec("INSERT INTO nutrient VALUES(?,?,?,?)", id, n.code, v.amount, v.kind.ordinal) }
        f.portions.forEachIndexed { i, p -> sql.exec("INSERT INTO portion VALUES(?,?,?,?,?,?,?,?)", id, i, p.unit.name, p.amount, p.grams, p.milliliters, p.label, p.estimated) }
        f.components.forEachIndexed { i, c -> sql.exec("INSERT INTO component VALUES(?,?,?,?,?)", id, i, c.name, c.gramsPer100, c.foodUid) }
        e.aliases.forEach { a ->
            sql.exec("INSERT OR IGNORE INTO alias VALUES(?,?,?,?,?)", TextNormalizer.normalize(a.text), id, a.text, a.lang,
                if (a.regional && a.text.all { it.code < 0x250 }) TextNormalizer.transliterationKey(a.text) else null)
        }
        terms.forEach { sql.exec("INSERT OR IGNORE INTO term VALUES(?,?)", it, id) }
    }

    private fun validate(f: Food) {
        require(f.uid.isNotBlank() && f.name.isNotBlank() && f.name.length <= 500) { "Food needs an id and a name" }
        require(f.densityGramsPerMl == null || f.densityGramsPerMl in 0.02..3.0) { "${f.uid}: impossible density" }
        if (f.basis == NutritionBasis.PER_100_G) {
            val n = f.nutrition
            // Pure fat is about 900 kcal per 100 g. Above that a unit was misread, usually kJ as kcal.
            require((n[Nutrient.ENERGY] ?: 0.0) <= 930.0) { "${f.uid}: impossible energy ${n[Nutrient.ENERGY]}" }
            for (x in listOf(Nutrient.PROTEIN, Nutrient.FAT, Nutrient.CARBOHYDRATE, Nutrient.FIBER)) {
                require((n[x] ?: 0.0) <= 100.5) { "${f.uid}: impossible ${x.label}" }
            }
            val macros = listOf(Nutrient.PROTEIN, Nutrient.FAT, Nutrient.CARBOHYDRATE).sumOf { n[it] ?: 0.0 }
            require(macros <= 106.0) { "${f.uid}: macros add up to $macros g per 100 g" }
        }
    }

    private fun finish() {
        val total = sql.count("SELECT COUNT(*) FROM food").toDouble()
        sql.exec("DELETE FROM vocab")
        sql.query("SELECT term, COUNT(*) FROM term GROUP BY term") { it.getString(0)!! to it.getLong(1)!! }
            .forEach { (term, n) -> sql.exec("INSERT INTO vocab VALUES(?,?)", term, ln(1.0 + total / n)) }
        setMeta("food_count", total.toLong().toString())
        setMeta("nutrient_count", sql.count("SELECT COUNT(*) FROM nutrient").toString())
    }

    private fun meta(key: String) = sql.one("SELECT value FROM meta WHERE key = ?", key) { it.getString(0)!! }
    private fun setMeta(key: String, value: String) = sql.exec("INSERT OR REPLACE INTO meta VALUES(?,?)", key, value)
}
