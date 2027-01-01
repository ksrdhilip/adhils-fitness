package com.adhils.fitness.nutrition.database

import com.adhils.fitness.nutrition.models.DataSource
import com.adhils.fitness.nutrition.models.Food

data class AliasHit(val food: Food, val alias: String, val language: String?, val exact: Boolean)

/** Read side of a nutrition catalogue. Holds no personal data. */
interface FoodCatalog {
    fun byUid(uid: String): Food?
    fun byBarcode(gtin: String): Food?
    fun byName(normalized: String): List<Food>
    fun byAlias(normalized: String): List<AliasHit>
    /** One hit per matching alias, so a food may appear more than once. */
    fun byTransliteration(key: String): List<AliasHit>
    /** Foods sharing at least one term, best term overlap first. */
    fun candidates(terms: Collection<String>, limit: Int): List<Food>
    /** Inverse document frequency. Null when the term is not in the catalogue. */
    fun termWeight(term: String): Double?
    fun similarTerms(term: String): List<String>
    fun sources(): List<DataSource>
    val version: String
}

/** Earlier catalogues win when two hold the same uid or barcode. */
class CompositeCatalog(private val parts: List<FoodCatalog>) : FoodCatalog {
    init { require(parts.isNotEmpty()) }
    override fun byUid(uid: String) = parts.firstNotNullOfOrNull { it.byUid(uid) }
    override fun byBarcode(gtin: String) = parts.firstNotNullOfOrNull { it.byBarcode(gtin) }
    override fun byName(normalized: String) = parts.flatMap { it.byName(normalized) }.distinctBy { it.uid }
    override fun byAlias(normalized: String) = parts.flatMap { it.byAlias(normalized) }.distinctBy { it.food.uid }
    override fun byTransliteration(key: String) = parts.flatMap { it.byTransliteration(key) }
    override fun candidates(terms: Collection<String>, limit: Int) =
        parts.flatMap { it.candidates(terms, limit) }.distinctBy { it.uid }
    override fun termWeight(term: String) = parts.mapNotNull { it.termWeight(term) }.minOrNull()
    override fun similarTerms(term: String) = parts.flatMap { it.similarTerms(term) }.distinct()
    override fun sources() = parts.flatMap { it.sources() }.distinctBy { it.id to it.version }
    override val version get() = parts.joinToString("+") { it.version }
}
