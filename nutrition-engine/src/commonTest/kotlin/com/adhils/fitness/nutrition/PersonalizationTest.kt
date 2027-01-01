package com.adhils.fitness.nutrition

import com.adhils.fitness.nutrition.aggregation.*
import com.adhils.fitness.nutrition.integration.ItemStatus
import com.adhils.fitness.nutrition.integration.RecognizedItem
import com.adhils.fitness.nutrition.matching.MatchMethod
import com.adhils.fitness.nutrition.models.*
import com.adhils.fitness.nutrition.nutrition.NutritionCalculator
import com.adhils.fitness.nutrition.personalization.*
import com.adhils.fitness.nutrition.portions.PortionSource
import com.adhils.fitness.nutrition.recipes.*
import kotlin.test.*

class PersonalizationTest {
    private val day = DiaryDate(2026, 3, 14)
    private val engine = TestData.engine()
    private fun rice(grams: Double?, name: String = "Rice") = TestData.request(RecognizedItem("i", name, quantity = Quantity(1.0, MeasureUnit.BOWL), estimatedGrams = grams))
    private fun coffee(sugar: Double) = Recipe("coffee", "Filter coffee", listOf(RecipeIngredient.from(TestData.milk, 100.0),
        RecipeIngredient("Sugar", sugar, profile(400.0, 0.0, 100.0, 0.0, 0.0)), RecipeIngredient.water(50.0)), servings = 1.0)

    @Test fun savedBreakfastLogsTheSameNumbers() {
        val p = TestData.store().forProfile("a")
        val saved = p.saveUsualMeal("My usual breakfast", listOf(SavedMealItem("Idli", NutritionCalculator.forGrams(TestData.idli, 120.0), 120.0)), MealType.BREAKFAST, approvedByUser = true)
        val meal = p.logSavedMeal(saved.id, "e9", day, MealType.BREAKFAST)
        near(156.0, meal.totals[Nutrient.ENERGY]); assertEquals("a", meal.profileId)
        // Saving under the same name updates it.
        p.saveUsualMeal("my usual BREAKFAST", saved.items + saved.items, approvedByUser = true); assertEquals(1, p.savedMeals().size)
    }

    @Test fun correctedRiceBowlAppliesOnlyWhereItFits() {
        val p = TestData.store().forProfile("a")
        p.updatePersonalPortion(p.portionRule("Rice", 220.0, observedGrams = 300.0, unit = MeasureUnit.BOWL, mode = RuleMode.APPLY), approvedByUser = true)
        val fit = engine.analyze(rice(310.0), p).items.single()
        near(220.0, fit.grams); near(286.0, fit.nutrition[Nutrient.ENERGY]); assertEquals(PortionSource.PERSONAL_RULE, fit.portionSource); assertTrue(fit.personalization!!.applied); near(310.0, fit.personalization!!.originalGrams)
        // A much smaller bowl, and a different dish, keep the AI's estimate.
        near(80.0, engine.analyze(rice(80.0), p).items.single().grams); assertNull(engine.analyze(rice(80.0), p).items.single().personalization)
        near(300.0, engine.analyze(rice(300.0, "Chicken curry"), p).items.single().grams)
    }

    @Test fun suggestionsDoNotChangeNumbers() {
        val p = TestData.store().forProfile("a")
        p.updatePersonalPortion(p.portionRule("Rice", 220.0, 300.0, MeasureUnit.BOWL, RuleMode.SUGGEST), true)
        val i = engine.analyze(rice(300.0), p).items.single()
        near(300.0, i.grams); assertFalse(i.personalization!!.applied); near(220.0, i.personalization!!.personalGrams)
    }

    @Test fun learningNeedsApproval() {
        val p = TestData.store().forProfile("a")
        assertFailsWith<ApprovalRequiredException> { p.saveRecipe(coffee(10.0), false) }
        assertFailsWith<ApprovalRequiredException> { p.updatePersonalPortion(p.portionRule("Rice", 1.0, null, null, RuleMode.APPLY), false) }
        assertFailsWith<ApprovalRequiredException> { p.rememberName("Coffee", recipeId = "x", approvedByUser = false) }
        assertTrue(p.recipes().isEmpty() && p.portionRules().isEmpty() && p.nameRules().isEmpty())
    }

    @Test fun customCoffeeVersionsKeepHistory() {
        val p = TestData.store().forProfile("a")
        val v1 = p.saveRecipe(coffee(10.0), true); p.rememberName("coffee", recipeId = "coffee", approvedByUser = true)
        val request = TestData.request(TestData.item("Coffee", 160.0))
        val before = engine.analyze(request, p); near(101.0, before.totals[Nutrient.ENERGY]); assertEquals(MatchMethod.PERSONAL_RECIPE, before.items.single().matchMethod); assertEquals(ItemStatus.RECIPE_ESTIMATE, before.items.single().status)
        val meal = LoggedMeal("e", "a", day, MealType.BREAKFAST, "Coffee", before.items.map { it.nutrition }); p.recordMeal(meal)
        val v2 = p.saveRecipe(coffee(0.0), true)
        assertEquals(1, v1.version); assertEquals(2, v2.version); assertEquals(2, p.recipe("coffee")!!.version)
        near(101.0, p.history("e")!!.totals[Nutrient.ENERGY]); near(101.0, RecipeCalculator.calculate(p.recipe("coffee", 1)!!).total[Nutrient.ENERGY])
        assertEquals("recipe:coffee@1", before.items.single().foodUid)
        // Editing the old entry still uses version 1.
        near(50.5, engine.changePortion(before, before.items.single().itemId, Quantity(80.0, MeasureUnit.GRAM), p).totals[Nutrient.ENERGY])
    }

    @Test fun identicalNamesInTwoProfilesStaySeparate() {
        val store = TestData.store(); val a = store.forProfile("a"); val b = store.forProfile("b")
        a.saveRecipe(coffee(10.0), true); b.saveRecipe(coffee(0.0), true)
        a.rememberName("Coffee", recipeId = "coffee", approvedByUser = true); b.rememberName("Coffee", recipeId = "coffee", approvedByUser = true)
        val r = TestData.request(TestData.item("Coffee", 160.0))
        near(101.0, engine.analyze(r, a).totals[Nutrient.ENERGY]); near(61.0 * 160 / 150, engine.analyze(r, b).totals[Nutrient.ENERGY])
        a.clearPersonalizedHistory(includeSaved = true)
        assertTrue(a.recipes().isEmpty()); assertEquals(1, b.recipes().size); assertEquals(1, b.nameRules().size)
        assertFailsWith<IllegalArgumentException> { a.recordMeal(LoggedMeal("e", "b", day, MealType.LUNCH, "x", emptyList())) }
        assertFailsWith<IllegalArgumentException> { a.import(b.export(true)) }
        assertFailsWith<IllegalArgumentException> { store.forProfile(" ") }
    }

    @Test fun anUnlinkedRecipeIsOfferedNotApplied() {
        val p = TestData.store().forProfile("a")
        p.saveRecipe(Recipe("c", "Chicken curry", listOf(RecipeIngredient.from(TestData.chickenRaw, 100.0))), true)
        val i = engine.analyze(TestData.request(TestData.item("Chicken curry", 100.0)), p).items.single()
        assertEquals("test:curry", i.foodUid); assertEquals("recipe:c@1", i.alternatives.first().foodUid)
    }

    @Test fun forgettingAndDeleting() {
        val p = TestData.store().forProfile("a")
        val rule = p.updatePersonalPortion(p.portionRule("Rice", 220.0, 300.0, MeasureUnit.BOWL, RuleMode.APPLY), true)
        p.forget(rule.id); near(300.0, engine.analyze(rice(300.0), p).items.single().grams); assertTrue(p.portionRules().isEmpty())
        p.saveRecipe(coffee(5.0), true); p.rememberName("kaapi", recipeId = "coffee", approvedByUser = true)
        p.deleteRecipe("coffee"); assertNull(p.recipe("coffee")); assertTrue(p.nameRules().isEmpty()); assertNotNull(p.recipe("coffee", 1))
    }

    @Test fun similarMealsAndLogAgain() {
        val p = TestData.store().forProfile("a")
        for ((i, n) in listOf("Chicken rice bowl", "Chicken rice bowl", "Masala dosa").withIndex())
            p.recordMeal(LoggedMeal("e$i", "a", day.plusDays(i), MealType.LUNCH, n, listOf(profile(500.0, 1.0, 1.0, 1.0)), sourceKey = "ai:e$i"))
        val s = p.suggestSimilar("chicken rice"); assertEquals("Chicken rice bowl", s.single().name); assertEquals(2, s.single().timesLogged); assertEquals("e1", s.single().entryId)
        val again = p.logAgain("e1", "new", day.plusDays(9)); assertNull(again.sourceKey); near(500.0, again.totals[Nutrient.ENERGY]); assertEquals("new", again.entryId)
    }

    @Test fun exportMovesOneProfileAndKeepsDeletions() {
        val a = TestData.store().forProfile("a"); a.saveRecipe(coffee(10.0), true)
        val rule = a.updatePersonalPortion(a.portionRule("Rice", 220.0, 300.0, MeasureUnit.BOWL, RuleMode.APPLY), true)
        val other = TestData.store().forProfile("a"); other.import(a.export(true))
        assertEquals(1, other.recipes().size); assertEquals(1, other.portionRules().size)
        a.forget(rule.id); other.import(a.export(false)); assertTrue(other.portionRules().isEmpty())
        val stale = a.export(false).let { it.copy(documents = it.documents.map { d -> d.copy(updatedAt = 0, json = null) }) }
        other.import(stale); assertEquals(1, other.recipes().size)
    }

    @Test fun catalogueUpdatesDoNotTouchPersonalData() {
        val personalDriver = testDriver(); val p = TestData.store(personalDriver).forProfile("a")
        p.saveRecipe(Recipe("bowl", "My rice bowl", listOf(RecipeIngredient.from(TestData.riceCooked, 200.0))), true)
        val d = TestData.catalogDriver()
        com.adhils.fitness.nutrition.database.CatalogWriter(d).applyDelta(com.adhils.fitness.nutrition.database.CatalogDelta("test-core", "1", "2",
            upserts = listOf(com.adhils.fitness.nutrition.database.CatalogEntry(TestData.riceCooked.copy(nutrition = profile(100.0, 1.0, 1.0, 1.0))))))
        near(260.0, RecipeCalculator.calculate(TestData.store(personalDriver).forProfile("a").recipe("bowl")!!).total[Nutrient.ENERGY])
    }
}
