package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.database.SqlFoodCatalog
import com.adhils.fitness.nutrition.database.openNutritionDatabase
import com.adhils.fitness.nutrition.matching.FoodMatcher
import com.adhils.fitness.nutrition.matching.FoodQuery
import com.adhils.fitness.nutrition.personalization.PersonalStore
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.*
import kotlin.time.measureTime

@OptIn(ExperimentalForeignApi::class)
class IosCatalogTest {
    private val files = NSFileManager.defaultManager

    @Test fun opensTheBuiltCatalogueFromAFile() {
        val built = NSProcessInfo.processInfo.environment["NUTRITION_DB"] as? String
        if (built == null || !files.fileExistsAtPath(built)) { println("SKIPPED: run tools/build-catalog.sh first"); return }
        val name = "core-${NSUUID().UUIDString}.db"
        val dir = NSTemporaryDirectory()
        assertTrue(files.copyItemAtPath(built, dir + name, null))
        val driver = openNutritionDatabase(name, dir)
        try {
            val matcher = FoodMatcher(SqlFoodCatalog(driver))
            assertEquals("Idli", matcher.match(FoodQuery("இட்லி")).best?.food?.name)
            val times = List(50) { measureTime { matcher.match(FoodQuery("spaghetti with meat sauce")) } }.sorted()
            println("PERF ios-simulator (debug build) match median=${times[25]}")
        } finally { driver.close(); files.removeItemAtPath(dir + name, null) }
    }

    @Test fun personalDataSurvivesReopening() {
        val name = "me-${NSUUID().UUIDString}.db"; val dir = NSTemporaryDirectory()
        openNutritionDatabase(name, dir).also { PersonalStore(it, { 1 }).forProfile("a").rememberName("Rice", foodUid = "test:x", approvedByUser = true) }.close()
        val again = openNutritionDatabase(name, dir)
        assertEquals("test:x", PersonalStore(again, { 2 }).forProfile("a").nameRule("rice")?.foodUid)
        again.close(); files.removeItemAtPath(dir + name, null)
    }
}
