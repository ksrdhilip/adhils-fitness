package com.adhils.fitness

import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.nutrition.database.openNutritionDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.*

@OptIn(ExperimentalForeignApi::class)
actual object PlatformFoodDatabase {
    private val files get() = NSFileManager.defaultManager
    private fun folder(): String? = (files.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path?.let { "$it/nutrition" }

    actual fun open(): SqlDriver? {
        val source = NSBundle.mainBundle.pathForResource(FOOD_DATABASE_ASSET.removeSuffix(".db"), "db") ?: return null
        val folder = folder() ?: return null; val target = "$folder/$FOOD_DATABASE_FILE"
        files.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
        // It can always be copied again from the app, so it doesn't belong in a backup.
        NSURL.fileURLWithPath(folder).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
        if (!files.fileExistsAtPath(target)) {
            // The final name appears only once the copy is complete.
            val part = "$target.part"; files.removeItemAtPath(part, null)
            if (!files.copyItemAtPath(source, toPath = part, error = null) || !files.moveItemAtPath(part, toPath = target, error = null)) return null
        }
        files.contentsOfDirectoryAtPath(folder, null)?.filterIsInstance<String>()?.filterNot { it.startsWith(FOOD_DATABASE_FILE) }?.forEach { files.removeItemAtPath("$folder/$it", null) }
        return openNutritionDatabase(FOOD_DATABASE_FILE, folder)
    }

    actual fun discard() {
        val folder = folder() ?: return
        files.contentsOfDirectoryAtPath(folder, null)?.filterIsInstance<String>()?.filter { it.startsWith(FOOD_DATABASE_FILE) }?.forEach { files.removeItemAtPath("$folder/$it", null) }
    }
}
