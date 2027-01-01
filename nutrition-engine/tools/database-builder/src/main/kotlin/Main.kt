package com.adhils.fitness.nutrition.builder

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.adhils.fitness.nutrition.database.*
import com.adhils.fitness.nutrition.matching.TextNormalizer
import com.adhils.fitness.nutrition.models.DataSource
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.io.File
import java.util.Properties

@Serializable data class UsdaManifest(val license: String, val attribution: String, val retrieved: String, val datasets: List<UsdaDataset>)
@Serializable data class UsdaDataset(val id: String, val name: String, val version: String, val url: String, val sha256: String, val bytes: Long)

private val json = Json { prettyPrint = true; encodeDefaults = true }

@OptIn(ExperimentalSerializationApi::class)
private inline fun <reified T> read(file: File): T = file.inputStream().use { Json.decodeFromStream<T>(it) }

fun main(args: Array<String>) {
    val root = File(args.firstOrNull() ?: ".").canonicalFile
    val version = args.getOrNull(1) ?: "1.0.0"
    val datasets = root.resolve("datasets")
    val usda = read<UsdaManifest>(datasets.resolve("manifests/usda.json"))
    val sources = usda.datasets.associate { it.id to DataSource(it.id, it.name, it.version, usda.license, usda.attribution, "https://fdc.nal.usda.gov/") }
    val recipeSource = DataSource(Templates.SOURCE, "ADhils recipe templates", version, "Project-authored",
        "Original recipe estimates calculated from USDA FoodData Central ingredients.", "")

    val import = UsdaImport(datasets.resolve("raw"), sources)
    val foods = import.load()
    val byFdc = foods.associateBy { it.fdc }

    val recipes = datasets.resolve("recipes").listFiles { f -> f.extension == "json" }.orEmpty().sorted().flatMap { file ->
        read<List<RecipeTemplate>>(file).map { Templates.toEntry(it, byFdc, version, regional = file.name.startsWith("indian")) }
    }
    require(recipes.map { it.food.uid }.toSet().size == recipes.size) { "Duplicate recipe ids" }

    val aliases = HashMap<String, MutableList<CatalogAlias>>()
    val owner = HashMap<String, String>()
    val clashes = ArrayList<String>()
    fun claim(alias: CatalogAlias, uid: String): Boolean {
        val key = TextNormalizer.normalize(alias.text)
        val previous = owner.putIfAbsent(key, uid) ?: return true
        if (previous != uid) clashes += "\"${alias.text}\": $previous and $uid"
        return previous == uid
    }
    val cleanRecipes = recipes.map { e -> e.copy(aliases = e.aliases.sortedBy { it.text != e.food.name }.filter { claim(it, e.food.uid) }) }
    for (file in datasets.resolve("aliases").listFiles { f -> f.extension == "json" }.orEmpty().sorted()) {
        for (g in read<List<AliasGroup>>(file)) {
            val uid = g.recipe?.let { "${Templates.SOURCE}:$it" } ?: (byFdc[g.fdc] ?: error("${file.name}: no usable USDA record ${g.fdc} (${g.names.first().text})")).food.uid
            g.names.map { CatalogAlias(it.text, it.lang, file.name.startsWith("indian")) }.filter { claim(it, uid) }
                .let { aliases.getOrPut(uid) { ArrayList() } += it }
        }
    }
    // The first claim wins, in file order. Any clash fails the build so that the order never decides silently.
    require(clashes.isEmpty()) { "A name may point at one food only:\n" + clashes.joinToString("\n") }

    val needed = aliases.keys + cleanRecipes.flatMap { e -> e.food.components.mapNotNull { it.foodUid } }
    fun entry(f: UsdaFood) = f.entry.copy(aliases = aliases[f.food.uid].orEmpty())
    val packs = foods.groupBy { f ->
        val n = f.food.name
        when {
            f.food.uid in needed -> "core"
            f.food.category.orEmpty().startsWith("baby") || f.food.category.orEmpty().startsWith("formula") || f.food.category == "human milk" -> "extended"
            f.group == 21 || f.group == 25 -> "restaurants"
            f.dataset != "usda-sr" -> "core"
            f.food.brand != null || f.group in setOf(3, 7, 8, 18, 19, 22, 23, 24) -> "extended"
            f.group in setOf(10, 13, 17) && (n.length > 60 || "imported" in n || "New Zealand" in n || "Australian" in n) -> "extended"
            else -> "core"
        }
    }
    val dist = datasets.resolve("dist").apply { mkdirs() }
    val allSources = sources.values + recipeSource
    val manifests = listOf(
        "core" to "Everyday foods, ingredients and recipe templates", "extended" to "More USDA records: branded, baby, baked and meat cuts", "restaurants" to "US chain and restaurant items (USDA, 2018 or older)",
    ).map { (id, title) ->
        val entries = packs[id].orEmpty().map(::entry) + if (id == "core") cleanRecipes.map { it.copy(aliases = it.aliases + aliases[it.food.uid].orEmpty()) } else emptyList()
        val used = entries.map { it.food.provider }.toSet()
        build(dist.resolve(if (id == "core") "nutrition-core.db" else "nutrition-$id-$version.db"), "nutrition-$id", version, title, allSources.filter { it.id in used }, entries)
    }
    val text = json.encodeToString(manifests)
    dist.resolve("packs.json").writeText(text)
    datasets.resolve("manifests/packs.json").writeText(text + "\n")
    manifests.forEach { println("${it.fileName}: ${it.foodCount} foods, ${it.sizeBytes / 1024} KiB, sha256 ${it.sha256}") }
    println("recipe templates: ${recipes.size}; alias names: ${owner.size}; skipped: ${import.skipped}")
    println("by source: " + foods.groupingBy { it.dataset }.eachCount())
}

private fun build(file: File, id: String, version: String, title: String, sources: List<DataSource>, entries: List<CatalogEntry>): PackManifest {
    file.delete()
    val driver = JdbcSqliteDriver("jdbc:sqlite:${file.path}", Properties())
    val writer = CatalogWriter(driver)
    writer.create(id, version, sources, entries.sortedBy { it.food.uid }.asSequence())
    writer.problems().let { require(it.isEmpty()) { "$id: $it" } }
    driver.execute(null, "PRAGMA user_version = 1", 0)
    driver.execute(null, "ANALYZE", 0)
    driver.execute(null, "VACUUM", 0)
    driver.close()
    val bytes = file.readBytes()
    return PackManifest(id, version, title, file.name, Sha256.hex(bytes), bytes.size.toLong(), entries.size.toLong(), CatalogSchema.VERSION,
        sources.map { it.license }.distinct().joinToString("; "), sources.map { it.attribution }.distinct().joinToString(" "))
}
