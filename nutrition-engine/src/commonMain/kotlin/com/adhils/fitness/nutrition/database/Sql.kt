package com.adhils.fitness.nutrition.database

import app.cash.sqldelight.TransacterImpl
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement

/** Thin helper over SQLDelight's runtime driver. All values are bound, never concatenated. */
class Sql(val driver: SqlDriver) {
    private val transacter = object : TransacterImpl(driver) {}

    fun exec(sql: String, vararg args: Any?) {
        driver.execute(null, sql, args.size) { bindAll(args) }.value
    }

    fun <T> query(sql: String, vararg args: Any?, row: (SqlCursor) -> T): List<T> =
        driver.executeQuery(null, sql, { cursor ->
            val out = ArrayList<T>()
            while (cursor.next().value) out += row(cursor)
            QueryResult.Value(out)
        }, args.size) { bindAll(args) }.value

    fun <T> one(sql: String, vararg args: Any?, row: (SqlCursor) -> T): T? = query(sql, *args, row = row).firstOrNull()

    fun count(sql: String, vararg args: Any?): Long = one(sql, *args) { it.getLong(0) ?: 0 } ?: 0

    /** Any exception rolls the whole block back. */
    fun <T> transaction(block: () -> T): T = transacter.transactionWithResult { block() }

    private fun SqlPreparedStatement.bindAll(args: Array<out Any?>) = args.forEachIndexed { i, a ->
        when (a) {
            null -> bindString(i, null)
            is String -> bindString(i, a)
            is Long -> bindLong(i, a)
            is Int -> bindLong(i, a.toLong())
            is Double -> bindDouble(i, a)
            is Boolean -> bindLong(i, if (a) 1 else 0)
            else -> error("Unsupported bind type")
        }
    }
}
