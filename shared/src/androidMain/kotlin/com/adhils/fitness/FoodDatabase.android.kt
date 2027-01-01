package com.adhils.fitness

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import com.adhils.fitness.nutrition.database.HostSchema
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

actual object PlatformFoodDatabase {
    private fun installed() = PlatformStorage.appContext?.let { File(it.noBackupFilesDir, FOOD_DATABASE_FILE) }

    actual fun open(): SqlDriver? {
        val context = PlatformStorage.appContext ?: return null
        val target = installed() ?: return null
        if (!target.exists()) {
            // The final name appears only once the copy is complete.
            val part = File(target.parentFile, "$FOOD_DATABASE_FILE.part")
            context.assets.open(FOOD_DATABASE_ASSET).use { from -> FileOutputStream(part).use { to -> from.copyTo(to); to.fd.sync() } }
            if (!part.renameTo(target)) throw IOException("Could not install the food database")
        }
        target.parentFile?.listFiles().orEmpty().filter { it.name.startsWith("nutrition-core-") && !it.name.startsWith(FOOD_DATABASE_FILE) }.forEach { it.delete() }
        return AndroidSqliteDriver(HostSchema, context, target.path)
    }

    actual fun discard() { installed()?.let { f -> f.parentFile?.listFiles().orEmpty().filter { it.name.startsWith(FOOD_DATABASE_FILE) }.forEach { it.delete() } } }
}
