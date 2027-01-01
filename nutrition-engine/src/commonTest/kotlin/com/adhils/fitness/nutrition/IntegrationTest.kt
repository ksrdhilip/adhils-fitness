package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.aggregation.DiaryDate
import com.adhils.fitness.nutrition.integration.*
import com.adhils.fitness.nutrition.matching.MatchMethod
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.portions.PortionSource
import kotlin.test.*

class IntegrationTest {
    private val engine = TestData.engine()
    private val me = TestData.store().forProfile("a")
    private fun parse(json: String) = assertIs<ParseOutcome.Ok>(RecognitionAdapter.parse(json, "r1", "e1")).request

    @Test fun briefExampleEndToEnd() {
        val r = engine.analyze(parse("""{"mealName":"Chicken rice bowl","items":[{"name":"Grilled chicken","estimatedGrams":150,"preparation":"grilled"},
            {"name":"Cooked rice","estimatedGrams":200},{"name":"Mixed vegetables","estimatedGrams":100}]}"""), me)
        // 1.5x160 + 2x130 + 60
        near(560.0, r.totals[Nutrient.ENERGY]); near(45.0 + 5 + 3, r.totals[Nutrient.PROTEIN]); assertEquals(AnalysisStatus.COMPLETE, r.status)
        assertEquals(listOf("test:chicken-grilled", "test:rice-cooked", "test:veg"), r.items.map { it.foodUid }); assertTrue(r.items.all { it.portionEstimated })
        assertEquals("test-core@1", r.catalogVersion); assertNull(r.calorieRange)
    }

    @Test fun snakeCaseFencesAndSynonyms() {
        val r = parse("```json\n{\"schema_version\":\"1.0\",\"meal\":{\"meal_name\":\"Breakfast\",\"foods\":[{\"food_name\":\"Idli\",\"quantity\":{\"amount\":3,\"unit\":\"idli\"},\"nutrition\":{\"calories\":200,\"protein_g\":6}},{\"name\":\"Milk\",\"quantity\":\"1 tumbler\"}]}}\n```")
        assertEquals("Breakfast", r.mealName)
        val a = engine.analyze(r, me); near(120.0, a.items[0].grams); near(156.0, a.items[0].nutrition[Nutrient.ENERGY]); assertEquals(PortionSource.HOUSEHOLD_DEFAULT, a.items[1].portionSource)
    }

    @Test fun invalidResponsesNeverThrow() {
        for (bad in listOf("", "null", "[]", "not json", "{", "{}", """{"items":[]}""", """{"items":[{}]}""", """{"items":"x"}""", """{"schemaVersion":"9","items":[{"name":"rice"}]}"""))
            assertIs<ParseOutcome.Invalid>(RecognitionAdapter.parse(bad, "r", "e"), bad)
        assertIs<ParseOutcome.Invalid>(RecognitionAdapter.parse("""{"items":[{"name":"rice"}]}"""))
        val ok = assertIs<ParseOutcome.Ok>(RecognitionAdapter.parse("""{"items":[{"name":"rice","grams":-5,"calories":1e99,"confidence":"high"},{"name":"  "},7]}""", "r", "e"))
        assertEquals(1, ok.request.items.size); assertNull(ok.request.items[0].estimatedGrams); assertTrue(ok.request.items[0].aiNutrition.isEmpty()); assertEquals(4, ok.notes.size)
        assertEquals(AnalysisStatus.NEEDS_INPUT, engine.analyze(ok.request, me).status)
    }

    @Test fun mixedRecordsAndAiValues() {
        val r = engine.analyze(parse("""{"mealName":"Lunch","items":[{"name":"Cooked rice","grams":100},{"name":"Khachapuri","grams":120,"nutrition":{"calories":330,"protein":12}}]}"""), me)
        near(460.0, r.totals[Nutrient.ENERGY]); assertEquals(AnalysisStatus.PARTIAL, r.status)
        val ai = r.items[1]; assertEquals(ItemStatus.AI_ESTIMATE, ai.status); assertEquals(ValueKind.AI_ESTIMATE, ai.nutrition.values.getValue(Nutrient.ENERGY).kind)
        assertEquals(listOf(Nutrient.CARBOHYDRATE, Nutrient.FAT, Nutrient.FIBER), ai.missing); assertEquals(1, r.totals.values.getValue(Nutrient.FAT).missing); assertTrue(r.totals.values.getValue(Nutrient.ENERGY).estimated)
    }

    @Test fun unknownDishFromWeighedIngredients() {
        val item = RecognizedItem("x", "Grandma's special", estimatedGrams = 320.0, ingredients = listOf(RecognizedIngredient("cooked rice", 200.0), RecognizedIngredient("grilled chicken breast", 120.0)), aiNutrition = mapOf(Nutrient.ENERGY to 999.0))
        val r = engine.analyze(TestData.request(item), me).items.single()
        assertEquals(ItemStatus.INGREDIENT_ESTIMATE, r.status); near(260.0 + 192, r.nutrition[Nutrient.ENERGY]); assertEquals(MatchMethod.INGREDIENTS, r.matchMethod)
        // Half unidentified by weight: the ingredient sum would be too low, so the AI total is kept.
        val poor = item.copy(ingredients = listOf(RecognizedIngredient("cooked rice", 160.0), RecognizedIngredient("zzgrub", 160.0), RecognizedIngredient("oil", 1.0)))
        assertEquals(ItemStatus.AI_ESTIMATE, engine.analyze(TestData.request(poor), me).items.single().status)
    }

    @Test fun dishAndIngredientsAreNotCountedTwice() {
        val dish = TestData.item("Chicken biryani", 350.0); val rice = TestData.item("Basmati rice", 220.0); val chicken = TestData.item("Chicken pieces", 110.0)
        val r = engine.analyze(TestData.request(dish, rice, chicken, name = "Chicken biryani"), me)
        near(595.0, r.totals[Nutrient.ENERGY]); assertEquals(2, r.mergedItemIds.size); assertEquals(3, r.items.single().ingredients.size)
        // A real side dish stays, even next to a dish with the meal's name.
        val side = engine.analyze(TestData.request(dish, TestData.item("Milk", 200.0), TestData.item("Idli", 80.0), name = "Chicken biryani"), me); assertEquals(3, side.items.size)
        val explicit = engine.analyze(TestData.request(dish, rice.copy(componentOf = dish.id)), me); assertEquals(1, explicit.items.size)
        val loop = engine.analyze(TestData.request(dish.copy(componentOf = rice.id), rice.copy(componentOf = dish.id)), me); assertEquals(2, loop.items.size)
    }

    @Test fun rangesComeOnlyFromTheResponse() {
        val r = engine.analyze(TestData.request(TestData.item("Cooked rice", 200.0).copy(gramsRange = AmountRange(150.0, 250.0)), TestData.item("Milk", 100.0)), me)
        near(195.0 + 61, r.calorieRange!!.low); near(325.0 + 61, r.calorieRange!!.high)
    }

    @Test fun editsRecalculate() {
        val a = engine.analyze(TestData.request(TestData.item("Cooked rice", 200.0), TestData.item("Khachapuri", 100.0).copy(aiNutrition = mapOf(Nutrient.ENERGY to 270.0))), me)
        val b = engine.changePortion(a, "Cooked rice", Quantity(0.5, MeasureUnit.CUP, estimated = false), me); near(104.0 + 270, b.totals[Nutrient.ENERGY])
        near(260.0 + 135, engine.changePortion(a, "Khachapuri", Quantity(50.0, MeasureUnit.GRAM, estimated = false), me).totals[Nutrient.ENERGY])
        near(320.0 + 270, engine.changeFood(a, "Cooked rice", "test:chicken-grilled", me).totals[Nutrient.ENERGY])
        val c = engine.correctNutrition(a, "Khachapuri", mapOf(Nutrient.ENERGY to 300.0)); near(560.0, c.totals[Nutrient.ENERGY]); assertEquals(ValueKind.USER_CORRECTED, c.items[1].nutrition.values.getValue(Nutrient.ENERGY).kind)
        near(270.0, engine.removeItem(a, "Cooked rice").totals[Nutrient.ENERGY])
        val bad = engine.changePortion(a, "Cooked rice", Quantity(-1.0, MeasureUnit.CUP), me); near(530.0, bad.totals[Nutrient.ENERGY])
    }

    @Test fun logDecisions() {
        val result = engine.analyze(TestData.request(TestData.item("Cooked rice", 100.0), sequence = 2), me)
        val entry = EntrySnapshot("entry-1", "a", DiaryDate(2026, 3, 11), deleted = false, editedByUser = false)
        fun skip(e: EntrySnapshot?) = assertIs<LogDecision.Skip>(LogPolicy.decide(result, e)).reason
        val apply = assertIs<LogDecision.Apply>(LogPolicy.decide(result, entry))
        // The entry's own day is used, so finishing after midnight does not move the meal.
        assertEquals(DiaryDate(2026, 3, 11), apply.date); assertEquals("entry-1", apply.entryId)
        assertEquals(SkipReason.ENTRY_MISSING, skip(null)); assertEquals(SkipReason.ENTRY_DELETED, skip(entry.copy(deleted = true))); assertEquals(SkipReason.USER_EDITED, skip(entry.copy(editedByUser = true)))
        assertEquals(SkipReason.PROFILE_CHANGED, skip(entry.copy(profileId = "b"))); assertEquals(SkipReason.DUPLICATE, skip(entry.copy(appliedRequestId = "req-1"))); assertEquals(SkipReason.OUTDATED, skip(entry.copy(appliedRequestId = "newer", appliedSequence = 3)))
        val empty = engine.analyze(TestData.request(TestData.item("zzz")), me); assertEquals(SkipReason.NOTHING_USABLE, assertIs<LogDecision.Skip>(LogPolicy.decide(empty, entry)).reason)
    }
}
