package com.adhils.fitness.nutrition.portions

import com.adhils.fitness.nutrition.matching.TextNormalizer
import com.adhils.fitness.nutrition.models.MeasureUnit
import com.adhils.fitness.nutrition.models.Quantity

/** Reads "1 1/2 cups", "half plate", "three-quarters cup", "2 idlis" and "a spoon of ghee". */
object QuantityParser {
    private val vulgar = mapOf(
        '½' to 0.5, '⅓' to 1.0 / 3, '⅔' to 2.0 / 3, '¼' to 0.25, '¾' to 0.75,
        '⅕' to 0.2, '⅛' to 0.125, '⅜' to 0.375, '⅝' to 0.625, '⅞' to 0.875,
    )
    private val words = mapOf(
        "a" to 1.0, "an" to 1.0, "one" to 1.0, "two" to 2.0, "three" to 3.0, "four" to 4.0, "five" to 5.0,
        "six" to 6.0, "seven" to 7.0, "eight" to 8.0, "nine" to 9.0, "ten" to 10.0, "dozen" to 12.0,
        "half" to 0.5, "quarter" to 0.25, "third" to 1.0 / 3, "full" to 1.0,
    )
    private val multiWord = listOf(
        "three quarters" to 0.75, "three quarter" to 0.75, "one and a half" to 1.5, "one half" to 0.5,
        "one quarter" to 0.25, "two thirds" to 2.0 / 3, "one third" to 1.0 / 3, "half a" to 0.5,
        "quarter of a" to 0.25, "half of a" to 0.5,
    )
    private val number = Regex("""^(\d+)\s+(\d+)/(\d+)|^(\d+)/(\d+)|^(\d{1,3}(?:,\d{3})+(?:\.\d+)?|\d+(?:[.,]\d+)?)(?![\d,.]*\d)""")

    fun parse(text: String): Quantity? {
        var rest = text.trim().lowercase().replace('-', ' ').replace('⁄', '/').replace(Regex("\\s+"), " ")
        if (rest.isEmpty() || rest.length > 200) return null
        var amount: Double? = null

        val phrase = multiWord.firstOrNull { rest == it.first || rest.startsWith(it.first + " ") }
        if (phrase != null) {
            amount = phrase.second
            rest = rest.removePrefix(phrase.first).trim()
        } else {
            number.find(rest)?.let { m ->
                val g = m.groupValues
                amount = when {
                    g[1].isNotEmpty() -> fraction(g[2], g[3])?.plus(g[1].toDouble())
                    g[4].isNotEmpty() -> fraction(g[4], g[5])
                    Regex("""\d{1,3}(,\d{3})+(\.\d+)?""").matches(g[6]) -> g[6].replace(",", "").toDoubleOrNull()
                    else -> g[6].replace(',', '.').toDoubleOrNull()
                } ?: return null
                rest = rest.substring(m.range.last + 1).trim()
            }
            rest.firstOrNull()?.let { vulgar[it] }?.let {
                amount = (amount ?: 0.0) + it
                rest = rest.drop(1).trim()
            }
            if (amount == null) {
                val first = rest.substringBefore(' ')
                words[first]?.let { amount = it; rest = rest.removePrefix(first).trim() }
                for ((tail, extra) in listOf("and a half" to 0.5, "and a quarter" to 0.25)) {
                    if (amount != null && (rest == tail || rest.startsWith("$tail "))) { amount = amount!! + extra; rest = rest.removePrefix(tail).trim() }
                }
                if (amount != null && rest.startsWith("a ")) rest = rest.drop(2)
            }
        }
        val value = amount ?: return null
        if (!value.isFinite() || value <= 0.0) return null
        if (rest.isEmpty()) return Quantity(value, MeasureUnit.SERVING)

        // Longest unit phrase first, so "fl oz" is not read as an unknown "fl".
        val parts = rest.split(' ')
        for (n in minOf(2, parts.size) downTo 1) {
            val unit = MeasureUnit.parse(parts.take(n).joinToString(" ")) ?: continue
            val label = parts.drop(n).dropWhile { it == "of" }.joinToString(" ").ifBlank { null }
            return Quantity(value, unit, label)
        }
        val label = TextNormalizer.normalize(rest.removePrefix("of ")).ifBlank { return null }
        return Quantity(value, MeasureUnit.PIECE, label)
    }

    private fun fraction(top: String, bottom: String): Double? {
        val b = bottom.toDoubleOrNull() ?: return null
        return if (b == 0.0) null else top.toDouble() / b
    }
}
