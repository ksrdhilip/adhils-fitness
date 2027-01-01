package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.aggregation.*
import com.adhils.fitness.nutrition.database.*
import com.adhils.fitness.nutrition.integration.*
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.personalization.*
import com.adhils.fitness.nutrition.portions.*
import com.adhils.fitness.nutrition.providers.*
import com.adhils.fitness.nutrition.recipes.*
import kotlin.test.*

/** One test for each defect found in the independent review. */
class ReviewRegressionTest {
    private val day = DiaryDate(2026, 3, 11)
    private val engine = TestData.engine()
    private fun me() = TestData.store().forProfile("a")
    private val drink = TestData.food("drink", "Lemonade", profile(40.0, 0.0, 10.0, 0.0, 0.0), category = "beverage").copy(basis = NutritionBasis.PER_100_ML)
    private fun withDrink() = NutritionEngine(SqlFoodCatalog(TestData.catalogDriver().also {
        CatalogWriter(it).applyDelta(CatalogDelta("test-core", "1", "2", upserts = listOf(CatalogEntry(drink))))
    }))
    private fun kcal(a: MealAnalysis) = a.totals[Nutrient.ENERGY]

    @Test fun anAnalysisCanOnlyBeEditedByItsProfile() {
        val store = TestData.store(); val a = engine.analyze(TestData.request(TestData.item("Cooked rice", 100.0)), store.forProfile("a"))
        assertFailsWith<IllegalArgumentException> { engine.changePortion(a, "Cooked rice", Quantity(1.0, MeasureUnit.CUP), store.forProfile("b")) }
        assertFailsWith<IllegalArgumentException> { engine.changeFood(a, "Cooked rice", "test:milk", store.forProfile("b")) }
    }

    @Test fun onePieceIsNotTheWholePie() {
        val pie = TestData.food("pie", "Pie, apple", profile(260.0, 2.0, 37.0, 12.0), portions = listOf(FoodPortion(MeasureUnit.PIECE, 1200.0, "medium pie"), FoodPortion(MeasureUnit.SLICE, 125.0, "slice")))
        fun grams(q: Quantity) = (PortionResolver.resolve(q, pie) as PortionResult.Resolved).portion.grams
        near(125.0, grams(Quantity(1.0, MeasureUnit.PIECE))); near(1200.0, grams(Quantity(1.0, MeasureUnit.PIECE, "whole pie")))
        assertIs<PortionResult.Unresolved>(PortionResolver.resolve(Quantity(1.0, MeasureUnit.PIECE), pie.copy(portions = pie.portions.take(1))))
    }

    @Test fun separateSidesAreKept() {
        val r = engine.analyze(TestData.request(TestData.item("Chicken biryani", 350.0), TestData.item("Onion raita", 150.0).copy(aiNutrition = mapOf(Nutrient.ENERGY to 90.0)), TestData.item("Chicken curry", 200.0), name = "Chicken biryani"), me())
        assertEquals(3, r.items.size); near(595.0 + 90 + 240, kcal(r))
    }

    @Test fun drinksWithoutDensityNeverThrow() {
        val e = withDrink(); val p = me()
        val byWeight = e.analyze(TestData.request(RecognizedItem("d", "Lemonade", quantity = Quantity(250.0, MeasureUnit.GRAM)), TestData.item("Cooked rice", 100.0)), p)
        assertEquals(AnalysisStatus.NEEDS_INPUT, byWeight.status); near(130.0, kcal(byWeight))
        near(100.0, kcal(e.analyze(TestData.request(RecognizedItem("d", "Lemonade", quantity = Quantity(250.0, MeasureUnit.MILLILITER))), p)))
        assertEquals(AnalysisStatus.NEEDS_INPUT, e.changeFood(e.analyze(TestData.request(TestData.item("Cooked rice", 100.0)), p), "Cooked rice", "test:drink", p).status)
        val mixed = RecognizedItem("m", "Mystery", ingredients = listOf(RecognizedIngredient("lemonade", 100.0), RecognizedIngredient("cooked rice", 100.0)))
        assertEquals(ItemStatus.NEEDS_INPUT, e.analyze(TestData.request(mixed), p).items.single().status)
    }

    @Test fun emptyRecipesAreRefused() {
        val p = me(); assertFails { p.saveRecipe(Recipe("r", "Rice", emptyList()), true) }; assertTrue(p.recipes().isEmpty())
    }

    @Test fun extremeNestingIsRejected() {
        assertIs<ParseOutcome.Invalid>(RecognitionAdapter.parse("[".repeat(200_000), "r", "e"))
        assertIs<ParseOutcome.Ok>(RecognitionAdapter.parse("""{"items":[{"name":"Rice \" [[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[[["}]}""", "r", "e"))
    }

    @Test fun aLateAnswerNeverReplacesANewerOne() {
        val late = engine.analyze(TestData.request(TestData.item("Cooked rice", 100.0), id = "req-1"), me())
        val applied = EntrySnapshot("entry-1", "a", day, deleted = false, editedByUser = false, appliedRequestId = "req-2", appliedSequence = 0)
        assertEquals(SkipReason.OUTDATED, assertIs<LogDecision.Skip>(LogPolicy.decide(late, applied)).reason)
        assertEquals(SkipReason.OUTDATED, assertIs<LogDecision.Skip>(LogPolicy.decide(late, applied.copy(appliedRequestId = null, appliedSequence = -1, latestRequestId = "req-2"))).reason)
        assertIs<LogDecision.Apply>(LogPolicy.decide(late.copy(requestId = "req-3"), applied.copy(latestRequestId = "req-3")))
    }

    @Test fun deletingAMealDoesNotRevealItsDuplicate() {
        fun meal(id: String, kcal: Double, revision: Int, deleted: Boolean = false) = LoggedMeal(id, "a", day, MealType.LUNCH, "m", listOf(profile(kcal, 1.0, 1.0, 1.0)), sourceKey = "ai:x", revision = revision, deleted = deleted)
        assertNull(DiaryAggregator.day(listOf(meal("e1", 100.0, 1), meal("e1", 100.0, 2, deleted = true), meal("e2", 100.0, 1)), "a", day).totals[Nutrient.ENERGY])
        near(250.0, DiaryAggregator.day(listOf(meal("e1", 100.0, 1), meal("e2", 250.0, 2)), "a", day).totals[Nutrient.ENERGY])
        val blank = DiaryAggregator.day(listOf(meal("e1", 1.0, 1).copy(items = emptyList())), "a", day, listOf(NutrientTarget(Nutrient.ENERGY, 2000.0))).progress.single()
        assertNull(blank.consumed); assertFalse(blank.complete)
    }

    @Test fun importErrorsDoNotQuoteContent() {
        val p = me(); val bad = PersonalExport(profileId = "a", exportedAt = 1, documents = listOf(PersonalDocument("meal", "m", 5, """{"name":"Secret breakfast","items":12}""")))
        val error = assertFailsWith<IllegalArgumentException> { p.import(bad) }
        assertFalse("Secret" in error.toString()); assertNull(error.cause); assertTrue(p.savedMeals().isEmpty())
    }

    private fun rice(grams: Double) = Recipe("bowl", "Bowl", listOf(RecipeIngredient.from(TestData.riceCooked, grams)))

    @Test fun parallelRecipeVersionsBothSurvive() {
        var now = 10L; fun device() = PersonalStore(testDriver(), { now }, { "x" }).forProfile("a")
        val one = device(); val two = device()
        one.saveRecipe(rice(100.0), true); two.import(one.export(false))
        now = 20; one.saveRecipe(rice(300.0), true); now = 30; two.saveRecipe(rice(150.0), true)
        one.import(two.export(false))
        near(195.0, RecipeCalculator.calculate(one.recipe("bowl")!!).total[Nutrient.ENERGY]); near(390.0, RecipeCalculator.calculate(one.recipe("bowl", 2)!!).total[Nutrient.ENERGY])
        val again = one.export(false); one.import(two.export(false)); assertEquals(again.recipes, one.export(false).recipes)
    }

    @Test fun aForgottenRuleStaysForgottenWhenAClockRunsAhead() {
        val ahead = PersonalStore(testDriver(), { 1_000_000 }, { "x" }).forProfile("a"); val p = me()
        val rule = ahead.updatePersonalPortion(ahead.portionRule("Rice", 220.0, 300.0, MeasureUnit.BOWL, RuleMode.APPLY), true)
        val export = ahead.export(false); p.import(export); p.forget(rule.id); p.import(export); assertTrue(p.portionRules().isEmpty())
    }

    @Test fun portionRulesCountBowls() {
        val p = me(); p.updatePersonalPortion(p.portionRule("Rice", 220.0, 300.0, MeasureUnit.BOWL, RuleMode.APPLY), true)
        fun grams(count: Double, ai: Double?) = engine.analyze(TestData.request(RecognizedItem("i", "Rice", quantity = Quantity(count, MeasureUnit.BOWL), estimatedGrams = ai)), p).items.single().grams
        near(440.0, grams(2.0, null)); near(440.0, grams(2.0, 600.0)); near(110.0, grams(0.5, 150.0))
    }

    @Test fun aWeighedAmountBeatsTheEstimate() {
        val i = engine.analyze(TestData.request(RecognizedItem("i", "Cooked rice", quantity = Quantity(200.0, MeasureUnit.GRAM, estimated = false), estimatedGrams = 150.0)), me()).items.single()
        near(200.0, i.grams); assertFalse(i.portionEstimated)
    }

    @Test fun correctedValuesScaleWithThePortion() {
        val p = me(); val a = engine.correctNutrition(engine.analyze(TestData.request(TestData.item("Cooked rice", 200.0)), p), "Cooked rice", mapOf(Nutrient.ENERGY to 400.0))
        val b = engine.changePortion(a, "Cooked rice", Quantity(100.0, MeasureUnit.GRAM), p).items.single()
        near(200.0, b.nutrition[Nutrient.ENERGY]); near(2.5, b.nutrition[Nutrient.PROTEIN]); assertEquals(ItemStatus.USER_VALUE, b.status)
    }

    @Test fun anUncountedIngredientMakesTheSumALowerLimit() {
        val r = engine.analyze(TestData.request(RecognizedItem("x", "Grandma's special", ingredients = listOf(RecognizedIngredient("cooked rice", 192.0), RecognizedIngredient("zzgrub", 8.0)))), me())
        assertEquals(AnalysisStatus.PARTIAL, r.status); assertEquals(1, r.totals.values.getValue(Nutrient.ENERGY).missing); near(0.0, r.totals.completeness(Nutrient.ENERGY))
    }

    @Test fun labelEnergyLines() {
        fun kcal(vararg l: LabelLine) = LabelNormalizer.normalize(NutritionLabel("x", LabelBasis.PER_100_G, l.toList()), "u").food!!.nutrition[Nutrient.ENERGY]
        near(250.0, kcal(LabelLine("Calories", 250.0, ""), LabelLine("Calories from fat", 90.0, ""))); near(100.0, kcal(LabelLine("Energy (kJ)", 418.4, "")))
        val can = LabelNormalizer.normalize(NutritionLabel("Cola", LabelBasis.PER_100_ML, listOf(LabelLine("Energy", 42.0, "kcal")), servingMilliliters = 330.0, servingsPerPackage = 2.0), "u").food!!
        near(330.0, (PortionResolver.resolve(Quantity(1.0, MeasureUnit.SERVING), can) as PortionResult.Resolved).portion.milliliters); near(660.0, can.portions[1].milliliters)
    }

    @Test fun numbersWithThousandsAndWords() {
        near(1000.0, QuantityParser.parse("1,000 g")!!.amount); near(1250.5, QuantityParser.parse("1,250.5 g")!!.amount); near(2.5, QuantityParser.parse("2,5 g")!!.amount)
        val q = QuantityParser.parse("two and a half cups rice")!!; near(2.5, q.amount); assertEquals(MeasureUnit.CUP, q.unit)
    }

    @Test fun catalogueWritesCheckSourcesAndReplaceReissuedBarcodes() {
        val d = TestData.catalogDriver(); val w = CatalogWriter(d)
        fun delta(f: Food) = CatalogDelta("test-core", "1", "2", upserts = listOf(CatalogEntry(f)))
        assertFailsWith<IllegalArgumentException> { w.applyDelta(delta(TestData.milk.copy(provider = "nobody"))) }; assertEquals("test-core@1", SqlFoodCatalog(d).version)
        w.applyDelta(delta(TestData.shake.copy(uid = "test:shake-2"))); val c = SqlFoodCatalog(d)
        assertEquals("test:shake-2", c.byBarcode("00012345678905")?.uid); assertNull(c.byUid("test:shake")); assertTrue(w.problems().isEmpty())
    }

    @Test fun providersCheckCountryAndBarcode() {
        val off = """{"code":"012345678905","product":{"product_name":"Example muesli","countries_tags":["en:france"],"nutriments":{"energy-kcal_100g":370,"proteins_100g":11,"carbohydrates_100g":56,"fat_100g":8,"fiber_100g":12}}}"""
        near(68.0, OpenFoodFactsProvider.parse(off, "012345678905")!!.food.nutrition[Nutrient.CARBOHYDRATE]); near(56.0, OpenFoodFactsProvider.parse(off.replace("en:france", "en:united-states"))!!.food.nutrition[Nutrient.CARBOHYDRATE])
        assertNull(OpenFoodFactsProvider.parse(off, "042100005264"))
        val fdc = """{"foods":[{"fdcId":1,"description":"X","gtinUpc":"042100005264","foodNutrients":[{"nutrientNumber":"208","unitName":"KCAL","value":1}]}]}"""
        assertNull(FoodDataCentralProvider.parse(fdc, "012345678905")); assertNotNull(FoodDataCentralProvider.parse(fdc, "042100005264"))
    }

    @Test fun idsStayUniqueAndAlternativesAreNotSynonyms() {
        val r = assertIs<ParseOutcome.Ok>(RecognitionAdapter.parse("""{"items":[{"id":"a-2","name":"Rice"},{"id":"a","name":"Milk"},{"id":"a","name":"Khachapuri","alternatives":["Chicken curry"],"nutrition":{"calories":300}}]}""", "r", "e")).request
        assertEquals(3, r.items.map { it.id }.toSet().size); assertEquals("a-2", r.items[0].id); assertEquals(ItemStatus.AI_ESTIMATE, engine.analyze(r, me()).items[2].status)
    }
}
