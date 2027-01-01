package com.adhils.fitness.nutrition.matching

/**
 * Shared by the database builder and the app, so stored keys and query keys always agree.
 * Changing any rule here requires rebuilding catalogues: bump [VERSION].
 */
object TextNormalizer {
    const val VERSION = 1
    private const val MAX_INPUT = 300

    private val folds: Map<Char, String> = buildMap {
        fun put(chars: String, to: String) = chars.forEach { put(it, to) }
        put("àáâãäåāăąạảấầẩẫậắằẳẵặ", "a"); put("çćčĉ", "c"); put("ďđð", "d")
        put("èéêëēĕėęěẹẻẽếềểễệ", "e"); put("ğĝģ", "g"); put("ìíîïīĭįıịỉĩ", "i"); put("ķ", "k")
        put("łĺľļ", "l"); put("ñńňņ", "n"); put("òóôõöøōŏőơọỏốồổỗộớờởỡợ", "o"); put("ŕřŗ", "r")
        put("śšşșŝ", "s"); put("ťţț", "t"); put("ùúûüūŭůűųưụủũứừửữự", "u"); put("ýÿỳỵỷỹ", "y"); put("źżž", "z")
        put("æ", "ae"); put("œ", "oe"); put("ß", "ss"); put("þ", "th")
    }
    private val stopWords = setOf("a", "an", "the", "of", "with", "and", "in", "or", "on", "to", "as", "ns", "for", "from", "style", "type")
    private val keepFinalS = setOf("haggis", "swiss", "gras", "molasses", "hummus", "couscous", "asparagus", "octopus", "citrus", "tapas", "gas", "bass", "schnapps", "las", "los", "les", "des")
    private val irregular = mapOf("leaves" to "leaf", "loaves" to "loaf", "halves" to "half", "calves" to "calf")
    private val combining = setOf(CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK)

    /** Words in order, folded and singular. Scripts other than Latin keep their vowel signs. */
    fun words(text: String): List<String> {
        val out = StringBuilder()
        for (c in text.take(MAX_INPUT).lowercase()) {
            when {
                c in '\u0300'..'\u036f' || c == '\u200b' || c == '\u200c' || c == '\u200d' || c == '\'' || c == '’' -> Unit
                folds.containsKey(c) -> out.append(folds[c])
                c.isLetterOrDigit() || c.category in combining -> out.append(c)
                c == '%' -> out.append(" percent ")
                else -> out.append(' ')
            }
        }
        return out.split(' ').filter { it.isNotEmpty() }.map(::singular)
    }

    fun tokens(text: String): List<String> = words(text).filterNot { it in stopWords }

    /**
     * The exact-match key. It keeps "with" and "in", because a hot dog in a bun is not a hot dog bun.
     * Falls back to all words when a name is made of stop words only.
     */
    fun normalize(text: String): String {
        val all = words(text)
        return all.filter { it !in stopWords || it == "with" || it == "in" }.ifEmpty { all }.joinToString(" ")
    }

    private fun singular(w: String): String = when {
        w in irregular -> irregular.getValue(w)
        w.length < 4 || w in keepFinalS || !w.endsWith('s') || w.last() !in 'a'..'z' -> w
        w.endsWith("ss") || w.endsWith("us") -> w
        w.endsWith("ies") && w.length > 4 -> w.dropLast(3) + "y"
        w.endsWith("oes") || w.endsWith("ches") || w.endsWith("shes") || w.endsWith("sses") || w.endsWith("xes") -> w.dropLast(2)
        else -> w.dropLast(1)
    }

    /**
     * Collapses common South Asian transliteration differences (dosai/thosa/dosa, vadai/wada).
     * Too coarse for general search: use it only against regional aliases, on whole names.
     */
    fun transliterationKey(text: String): String = tokens(text).joinToString(" ") { word ->
        var w = word
        for ((a, b) in listOf("zh" to "l", "th" to "t", "dh" to "d", "bh" to "b", "gh" to "g", "kh" to "k", "ph" to "p",
            "ch" to "c", "sh" to "s", "ee" to "i", "oo" to "u", "aa" to "a", "w" to "v", "ck" to "k", "q" to "k", "d" to "t")) w = w.replace(a, b)
        val collapsed = StringBuilder()
        for (c in w) if (collapsed.isEmpty() || collapsed.last() != c) collapsed.append(c)
        val trimmed = collapsed.toString().trimEnd('a', 'e', 'i', 'o', 'u', 'y', 'h')
        trimmed.ifEmpty { collapsed.toString() }
    }

    /** Bounded edit distance. Returns [limit] + 1 when the words are further apart. */
    fun editDistance(a: String, b: String, limit: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > limit) return limit + 1
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            var best = i
            for (j in 1..b.length) {
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                best = minOf(best, current[j])
            }
            if (best > limit) return limit + 1
            previous = current
        }
        return previous[b.length]
    }
}
