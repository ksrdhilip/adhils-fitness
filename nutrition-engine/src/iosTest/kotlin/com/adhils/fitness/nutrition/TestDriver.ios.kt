package com.adhils.fitness.nutrition

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseConfiguration

private var counter = 0
actual fun testDriver(): SqlDriver = NativeSqliteDriver(
    DatabaseConfiguration(name = "test-${counter++}", version = 1, create = {}, inMemory = true),
)
