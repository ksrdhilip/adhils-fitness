package com.adhils.fitness.nutrition.database

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import co.touchlab.sqliter.DatabaseConfiguration

/**
 * Opens an existing or new SQLite file in [directory]. Tables are managed by this module, not by
 * SQLDelight's schema callbacks, so none are registered here.
 */
fun openNutritionDatabase(fileName: String, directory: String): SqlDriver = NativeSqliteDriver(
    DatabaseConfiguration(
        name = fileName, version = 1, create = {}, upgrade = { _, _, _ -> },
        extendedConfig = DatabaseConfiguration.Extended(basePath = directory),
    ),
)
