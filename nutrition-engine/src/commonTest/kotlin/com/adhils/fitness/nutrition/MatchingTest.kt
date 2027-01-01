package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.database.SqlFoodCatalog
import com.adhils.fitness.nutrition.matching.*
import com.adhils.fitness.nutrition.models.PhysicalState
import kotlin.test.*

class MatchingTest {
    private val matcher = FoodMatcher(SqlFoodCatalog(TestData.catalogDriver()))
    private fun best(name: String, prep: String? = null, state: PhysicalState = PhysicalState.UNKNOWN, brand: String? = null) = matcher.match(FoodQuery(name, preparation = prep, state = state, brand = brand)).best
    private fun uid(name: String, prep: String? = null) = best(name, prep)?.food?.uid

    @Test fun normalization() {
        assertEquals("crepe with jalapeno", TextNormalizer.normalize("Crêpes with Jalapeños!"))
        assertEquals("இட்லி", TextNormalizer.normalize(" இட்லி "))
        assertEquals(TextNormalizer.normalize("jalapeño"), TextNormalizer.normalize("jalapen\u0303o"))
        assertEquals(TextNormalizer.transliterationKey("dosa"), TextNormalizer.transliterationKey("thosai"))
        assertEquals(TextNormalizer.transliterationKey("vadai"), TextNormalizer.transliterationKey("wada"))
        assertEquals("hummus", TextNormalizer.normalize("hummus")); assertEquals("berry", TextNormalizer.normalize("berries"))
    }

    @Test fun cookedAndRawNeverMix() {
        assertEquals("test:rice-cooked", uid("cooked rice")); assertEquals("test:rice-cooked", uid("rice"))
        assertEquals("test:rice-raw", best("rice", state = PhysicalState.RAW)?.food?.uid)
        assertEquals("test:chicken-grilled", uid("Grilled chicken breast")); assertEquals("test:chicken-fried", uid("chicken breast", "fried"))
        assertNotEquals("test:chicken-raw", uid("chicken breast"))
    }

    @Test fun differentProductsStayApart() {
        assertEquals("test:rice-flour", uid("rice flour"))
        assertEquals("test:almond-plain", uid("unsweetened almond milk")); assertEquals("test:almond-sweet", uid("sweetened almond milk"))
        assertEquals("test:milk", uid("whole milk")); assertEquals("test:milk-skim", uid("skimmed milk"))
        assertNull(uid("rice pudding")); assertNull(uid("chicken soup"))
    }

    @Test fun unknownFoodIsNotForced() {
        for (name in listOf("Khachapuri", "Mapo tofu", "Ethiopian doro wat", "chocolate", "xyzzy", "Chicken tagine with apricots", "🍕", "???")) assertNull(uid(name), name)
    }

    @Test fun aliasesScriptsAndSpelling() {
        assertEquals("test:idli", uid("இட்லி")); assertEquals("test:dosa", uid("தோசை")); assertEquals("test:dosa", uid("thosai")); assertEquals("test:idli", uid("Idly"))
        val typo = assertNotNull(best("chiken curry"))
        assertEquals("test:curry", typo.food.uid); assertTrue(MatchWarning.SPELLING_CORRECTED in typo.warnings)
    }

    @Test fun garnishesAreIgnoredButEnergyIsNot() {
        assertEquals("test:chicken-grilled", uid("Spicy grilled chicken with lemon and coriander")); assertEquals("test:dosa", uid("Dosa with curry leaves"))
        assertTrue(MatchWarning.EXTRA_DESCRIPTION in best("Dosa with mint")!!.warnings)
        for (name in listOf("Dosa with ghee", "Dosa with curry", "Grilled chicken with cheese")) assertNotEquals(MatchMethod.ALIAS, best(name)?.method, name)
    }

    @Test fun brandsAndBarcodes() {
        assertNotEquals("test:burger", uid("double burger"))
        assertEquals("test:burger", best("double burger", brand = "ExampleBurger")?.food?.uid)
        assertEquals("test:shake", matcher.match(FoodQuery("whatever", barcode = "012345678905")).best?.food?.uid)
        assertEquals("test:rice-raw", matcher.match(FoodQuery("x", foodUid = "test:rice-raw")).best?.food?.uid)
    }

    @Test fun gtinRules() {
        assertEquals("00012345678905", Gtin.normalize("012345678905")); assertEquals("00012345678905", Gtin.normalize("0012345678905"))
        assertNull(Gtin.normalize("012345678906")); assertNull(Gtin.normalize("123")); assertNull(Gtin.normalize("0000000000000")); assertNull(Gtin.normalize("01234567890a"))
        // Published example: UPC-E 04252614 is UPC-A 042100005264.
        assertEquals(Gtin.normalize("042100005264"), Gtin.expandUpcE("04252614"))
    }

    @Test fun searchBoxShowsRawFoodsToo() {
        val names = matcher.search("rice").map { it.food.uid }
        assertTrue("test:rice-raw" in names && "test:rice-cooked" in names)
        assertTrue(matcher.search("").isEmpty())
    }
}
