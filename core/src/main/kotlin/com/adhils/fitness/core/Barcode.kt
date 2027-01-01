package com.adhils.fitness.core

object Barcode {
    /** Digits only, with a valid check digit (GTIN-8, 12, 13 or 14). Null for anything else, such as a misread. */
    fun normal(code: String): String? {
        val d = code.filter { it in '0'..'9' }
        if (d.length !in setOf(8, 12, 13, 14)) return null
        val sum = d.dropLast(1).reversed().mapIndexed { i, c -> (c - '0') * (if (i % 2 == 0) 3 else 1) }.sum()
        return d.takeIf { (10 - sum % 10) % 10 == d.last() - '0' }
    }
    fun same(a: String?, b: String?) = a != null && b != null && a.trimStart('0') == b.trimStart('0')
}
