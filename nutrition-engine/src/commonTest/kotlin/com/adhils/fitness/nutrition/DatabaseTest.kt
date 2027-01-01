package com.adhils.fitness.nutrition

import app.cash.sqldelight.db.SqlDriver
import com.adhils.fitness.nutrition.database.*
import com.adhils.fitness.nutrition.models.*
import kotlin.test.*

class DatabaseTest {
    private fun delta(vararg upserts: Food, base: String = "1", new: String = "2", deleted: List<String> = emptyList()) =
        CatalogDelta("test-core", base, new, upserts = upserts.map { CatalogEntry(it) }, deletedUids = deleted)

    @Test fun roundTripKeepsEverything() {
        val c = SqlFoodCatalog(TestData.catalogDriver())
        val rice = assertNotNull(c.byUid("test:rice-cooked"))
        assertEquals(TestData.riceCooked.portions, rice.portions); assertEquals(PhysicalState.COOKED, rice.state)
        near(130.0, rice.nutrition[Nutrient.ENERGY]); assertNull(rice.nutrition[Nutrient.SODIUM]); assertEquals("test:rice-cooked", rice.nutrition.values.getValue(Nutrient.ENERGY).source)
        assertEquals(3, c.byUid("test:biryani")!!.components.size); assertEquals("test-core@1", c.version)
        assertEquals("Synthetic", c.sources().single().attribution)
    }

    @Test fun updateReplacesWithoutDuplicates() {
        val d = TestData.catalogDriver(); val w = CatalogWriter(d)
        w.applyDelta(delta(TestData.riceCooked.copy(nutrition = profile(131.0, 2.5, 28.0, 0.5)), TestData.food("new", "Khachapuri", profile(270.0, 10.0, 30.0, 12.0)), deleted = listOf("test:burger")))
        val c = SqlFoodCatalog(d)
        near(131.0, c.byUid("test:rice-cooked")!!.nutrition[Nutrient.ENERGY]); assertNull(c.byUid("test:burger")); assertNotNull(c.byUid("test:new"))
        assertEquals(TestData.entries.size.toLong(), c.foodCount()); assertEquals("test-core@2", c.version); assertTrue(w.problems().isEmpty())
        assertEquals(1, c.byName("rice white cooked").size)
    }

    @Test fun failedUpdateRollsBackCompletely() {
        val d = TestData.catalogDriver(); val w = CatalogWriter(d)
        val impossible = TestData.food("bad", "Kilojoules read as calories", profile(3700.0, 0.0, 0.0, 100.0))
        assertFailsWith<IllegalArgumentException> { w.applyDelta(delta(TestData.riceCooked.copy(nutrition = profile(999.0 / 9, 1.0, 1.0, 1.0)), impossible)) }
        val c = SqlFoodCatalog(d)
        near(130.0, c.byUid("test:rice-cooked")!!.nutrition[Nutrient.ENERGY]); assertEquals("test-core@1", c.version); assertTrue(w.problems().isEmpty())
        assertFailsWith<IllegalStateException> { w.applyDelta(delta(base = "7", new = "8")) }
    }

    @Test fun interruptedImportLeavesNothingBehind() {
        val d = testDriver()
        assertFailsWith<IllegalStateException> {
            CatalogWriter(d).create("x", "1", listOf(TestData.source), sequence { yield(CatalogEntry(TestData.milk)); error("process stopped") })
        }
        assertEquals(0, Sql(d).count("SELECT COUNT(*) FROM sqlite_master WHERE name = 'food'"))
        CatalogWriter(d).create("x", "1", listOf(TestData.source), sequenceOf(CatalogEntry(TestData.milk)))
        assertEquals(1, SqlFoodCatalog(d).foodCount())
    }

    @Test fun damageIsDetected() {
        val d = TestData.catalogDriver()
        Sql(d).exec("DELETE FROM food WHERE uid = ?", "test:milk")
        assertTrue(CatalogWriter(d).problems().isNotEmpty())
        Sql(d).exec("UPDATE meta SET value = '99' WHERE key = 'schema_version'")
        assertFailsWith<CatalogException> { SqlFoodCatalog(d) }
    }

    @Test fun sha256KnownAnswers() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hex(ByteArray(0)))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hex("abc".encodeToByteArray()))
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", Sha256.hex(ByteArray(1_000_000) { 'a'.code.toByte() }))
    }

    /** Pack contents are separate databases. The bytes only stand for the file in the hash check. */
    private class FakeFiles : PackFiles {
        val bytes = mutableMapOf<String, ByteArray>(); val builders = mutableMapOf<String, () -> SqlDriver>()
        override fun read(fileName: String) = bytes.getValue(fileName)
        override fun open(fileName: String) = builders.getValue(fileName)()
        fun add(version: String, kcal: Double, catalogVersion: String = version): PackManifest {
            val name = "pack-$version.db"
            bytes[name] = "content $version".encodeToByteArray()
            builders[name] = { testDriver().also { CatalogWriter(it).create("extra", catalogVersion, listOf(TestData.source), sequenceOf(CatalogEntry(TestData.food("pierogi", "Pierogi", profile(kcal, 6.0, 30.0, 5.0))))) } }
            return PackManifest("extra", version, "Extra", name, Sha256.hex(bytes.getValue(name)), bytes.getValue(name).size.toLong(), 1, 1, "none", "Synthetic")
        }
    }

    @Test fun packInstallRollbackAndRejection() {
        val files = FakeFiles(); val registry = PackRegistry(testDriver(), files)
        val core = SqlFoodCatalog(TestData.catalogDriver())
        fun kcal() = registry.openAll(core).byUid("test:pierogi")?.nutrition?.get(Nutrient.ENERGY)
        assertNull(kcal())
        registry.install(files.add("1", 200.0), 1); near(200.0, kcal())
        registry.install(files.add("2", 210.0), 0); near(210.0, kcal())
        val damaged = files.add("3", 220.0); files.bytes[damaged.fileName] = "content X".encodeToByteArray()
        assertFailsWith<IllegalStateException> { registry.install(damaged, 3) }
        assertFailsWith<IllegalStateException> { registry.install(files.add("4", 220.0, catalogVersion = "9"), 4) }
        near(210.0, kcal())
        assertFailsWith<IllegalStateException> { registry.install(files.add("5", 1.0).copy(fileName = "pack.db"), 5) }
        assertTrue(registry.rollback("extra")); near(200.0, kcal()); assertFalse(registry.rollback("extra")); near(200.0, kcal())
        registry.uninstall("extra"); assertNull(kcal()); assertNotNull(core.byUid("test:milk"))
    }
}
