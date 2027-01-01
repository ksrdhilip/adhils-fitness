package com.adhils.fitness.nutrition.builder

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.adhils.fitness.nutrition.database.SqlFoodCatalog
import com.adhils.fitness.nutrition.matching.FoodMatcher
import com.adhils.fitness.nutrition.matching.FoodQuery
import com.adhils.fitness.nutrition.models.Nutrient
import java.io.File
import java.util.Properties

/** Prints the match for each `name<TAB>preparation` line, for reviewing matching quality by eye. */
object MatchNames {
    @JvmStatic fun main(args: Array<String>) {
        val catalog = SqlFoodCatalog(JdbcSqliteDriver("jdbc:sqlite:file:${File(args[0]).path}?mode=ro", Properties()))
        val matcher = FoodMatcher(catalog)
        File(args[1]).readLines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            val cells = line.split('\t'); val name = cells[0]; val prep = cells.getOrElse(1) { "" }
            val r = matcher.match(FoodQuery(name, preparation = prep.ifBlank { null }))
            val b = r.best
            println(listOf(name, prep, b?.food?.name ?: "NO MATCH", b?.food?.nutrition?.get(Nutrient.ENERGY)?.toInt() ?: "", b?.method ?: "", b?.score?.let { "%.2f".format(it) } ?: "",
                b?.warnings?.joinToString(",").orEmpty(), if (b == null) r.alternatives.take(2).joinToString(" | ") { it.name } else "").joinToString("\t"))
        }
    }
}
