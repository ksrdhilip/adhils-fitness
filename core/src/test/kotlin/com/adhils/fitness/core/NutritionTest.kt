package com.adhils.fitness.core

import kotlin.math.abs
import kotlin.test.*

class NutritionTest {
    private val none = FoodMemory()
    private fun named(name: String) = assertNotNull(FoodIndex.match(listOf(name)), name)
    private fun close(a: Double?, b: Double, by: Double = .01) = assertTrue(a != null && abs(a - b) <= by, "$a is not $b")

    @Test fun theDataLoadsAndEveryRecordIsSane() {
        assertTrue(FoodIndex.all.size > 500); assertEquals(FoodIndex.all.size, FoodIndex.all.map { it.id }.toSet().size)
        for (r in FoodIndex.all) { assertTrue(r.per100.valid, r.id); assertTrue((r.per100.kcal ?: 0.0) <= 905, "${r.id} ${r.per100.kcal}"); assertTrue(r.portions.all { it.grams > 0 }, r.id) }
        val recipes = FoodIndex.all.filter { it.source == ValueSource.RECIPE }; assertTrue(recipes.size >= 60)
        for (r in recipes) { assertNotNull(r.per100.kcal, r.id); assertNotNull(r.per100.protein, r.id); assertTrue(r.portions.isNotEmpty(), r.id) }
    }
    @Test fun missingNutrientsStayMissing() {
        val gaps = FoodIndex.all.filter { it.source == ValueSource.DATABASE && Nutrient.entries.any { n -> it.per100[n] == null } }; assertTrue(gaps.isNotEmpty())
        val gap = gaps.first(); val n = Nutrient.entries.first { gap.per100[it] == null }
        assertNull(NutritionEngine.fromRecord(gap, 100.0).nutrients[n]); assertNull(NutritionMath.recipePer100(listOf(RecipeIngredient(gap.id, gap.name, 50.0, per100 = gap.per100)), 50.0)[n])
        assertNull(Nutrients.sum(listOf(Nutrients(kcal = 100.0, protein = 5.0), Nutrients(kcal = 50.0))).protein)
    }
    @Test fun indianDishesAreFoundInEnglishTamilAndOtherSpellings() {
        for (d in listOf("Idli", "Plain dosa", "Masala dosa", "Rava dosa", "Pongal", "Upma", "Medu vada", "Appam", "Idiyappam", "Puttu", "Poori", "Chapati", "Steamed white rice", "Brown rice", "Sambar rice", "Curd rice", "Lemon rice", "Tamarind rice",
            "Tomato rice", "Vegetable biryani", "Chicken biryani", "Mutton biryani", "Fried rice", "Parotta", "Roti", "Naan", "South Indian thali", "Sambar", "Rasam", "Dal", "Coconut chutney", "Tomato chutney", "Chicken curry", "Chicken 65", "Fish curry", "Fish fry",
            "Mutton curry", "Egg curry", "Paneer butter masala", "Vegetable poriyal", "Kootu", "Avial", "Chana masala", "Rajma", "Kurma", "Curd", "Filter coffee", "Chai", "Buttermilk", "Lassi", "Sundal", "Murukku", "Samosa", "Pakora", "Mixture", "Laddu", "Jalebi", "Gulab jamun", "Payasam"))
            assertNotNull(named(d).per100.kcal, d)
        for ((a, b) in listOf("dosai" to "Plain dosa", "vadai" to "Medu vada", "chappathi" to "Chapati", "puri" to "Poori", "இட்லி" to "Idli", "சாம்பார்" to "Sambar", "SAMBHAR" to "Sambar")) assertEquals(named(b).family, named(a).family, a)
        assertTrue(FoodIndex.search("இட்லி").isNotEmpty()); assertTrue(FoodIndex.search("bir chick").any { "biryani" in it.name.lowercase() }); assertTrue(FoodIndex.search("  ").isEmpty())
    }
    @Test fun plainFoodsUseMeasuredDataAndCookedForms() {
        for (n in listOf("banana", "egg", "rice")) named(n).let { r -> assertEquals(ValueSource.DATABASE, r.source, n); assertNotEquals("raw".takeIf { n == "rice" } ?: "-", r.state, n) }
        assertTrue(named("rice").per100.kcal!! < 200)
    }
    @Test fun aDoubtfulMatchIsNeverUsed() {
        assertNull(FoodIndex.match(listOf("mystery stew surprise"))); assertNull(FoodIndex.match(listOf("rice dumpling with unknown sauce")))
        val odd = NutritionEngine.item(SeenFood("rice", kcal = 900, grams = 100.0), none); assertEquals(ValueSource.AI, odd.source); assertEquals(900.0, odd.nutrients.kcal)
        val vague = NutritionEngine.item(SeenFood("rice", kcal = 200), none); assertEquals(ValueSource.AI, vague.source)
    }
    @Test fun householdMeasuresAreTheUsersOwnFirst() {
        val idli = named("Idli"); val one = assertNotNull(NutritionEngine.measureGrams(idli, "piece", none)); val two = NutritionEngine.item(SeenFood("Idli", kcal = 0, quantity = 2.0, unit = "pieces"), none)
        close(two.grams, one * 2, .1); close(two.nutrients.kcal, idli.per100.kcal!! * one * 2 / 100, .5)
        val mine = MemoryRules.measure(none, "Katori", 180.0); assertEquals(180.0, NutritionEngine.measureGrams(named("Sambar"), "katori", mine)); assertEquals(FoodMemory(), MemoryRules.measure(mine, "katori", null))
        assertFails { MemoryRules.measure(none, "bowl", 0.0) }; assertEquals(150.0, NutritionEngine.item(SeenFood("Sambar", kcal = 0, quantity = 150.0, unit = "g"), none).grams)
    }
    @Test fun aDrinkInMillilitresIsNeverLoggedAsOneGram() {
        val full = NutritionEngine.item(SeenFood("Milk", kcal = 150, quantity = 250.0, unit = "ml"), none); assertEquals(250.0, full.grams); assertTrue(full.nutrients.kcal!! in 80.0..200.0)
        for (odd in listOf(SeenFood("Milk", kcal = 150, unit = "ml"), SeenFood("Milk", kcal = 150, quantity = 1.0, unit = "ml"))) { val i = NutritionEngine.item(odd, none); assertEquals(ValueSource.AI, i.source); assertEquals(150.0, i.nutrients.kcal) }
    }
    @Test fun recipesCountWhatWentInAndTheCookedWeight() {
        val a = Nutrients(kcal = 360.0, protein = 7.0); val oil = Nutrients(kcal = 884.0, protein = 0.0)
        val dry = NutritionMath.recipePer100(listOf(RecipeIngredient(null, "rice", 100.0, per100 = a), RecipeIngredient(null, "oil", 10.0, "oil", oil)), 300.0); close(dry.kcal, (360 + 88.4) / 3, .01); close(dry.protein, 7.0 / 3)
        assertFails { NutritionMath.recipePer100(emptyList(), 0.0) }
        val home = FoodIndex.byId("recipe:chicken-biryani")!!; val out = FoodIndex.byId("recipe:chicken-biryani@restaurant")!!; assertEquals(home.family, out.family); assertTrue(out.per100.fat!! > home.per100.fat!!)
        assertEquals(out.id, FoodIndex.match(listOf("Chicken biryani"), "restaurant style")!!.id); assertEquals(home.id, FoodIndex.match(listOf("Chicken biryani"))!!.id)
    }
    @Test fun aDiaryEntryKeepsItsOwnNumbersWhenTheDataChanges() {
        val item = NutritionEngine.fromRecord(named("Idli"), 80.0); val d = DiaryRules.addItems(Diary(), "Idli", listOf(item), 1.0, 10, 1)
        val saved = AppJson.decodeFromString<Diary>(AppJson.encodeToString(Diary.serializer(), d)); val e = saved.food.single()
        assertEquals(item.per100, e.items.single().per100); assertEquals(FoodIndex.VERSION, e.items.single().dataVersion)
        val older = saved.copy(food = listOf(e.copy(items = listOf(e.items.single().copy(per100 = e.items.single().per100!! * .5, dataVersion = "older"))))); assertEquals(e.kcal, DiaryRules.total(older.food).kcal)
    }
    @Test fun correctionsAreLabelledAndPartialEntriesStayPartial() {
        val d = DiaryRules.addItems(Diary(), "Meal", listOf(NutritionEngine.fromRecord(named("rice"), 150.0)), 1.0, 10, 1, "m"); assertEquals(ValueSource.DATABASE, d.food.single().valueSource); assertNotNull(d.food.single().nutrients.protein)
        val typed = DiaryRules.editFood(d, "m", "Meal", 400, 1.0, 2).food.single(); assertEquals(ValueSource.CORRECTED, typed.valueSource); assertNull(typed.nutrients.protein); assertEquals(400, typed.kcal)
        val both = DiaryRules.addFood(d, "Snack", 100, 1.0, 10, 3); val t = DiaryRules.nutrients(both.food); assertEquals(1, t.getValue(Nutrient.PROTEIN).missing); assertEquals(0, t.getValue(Nutrient.KCAL).missing); assertNotNull(t.getValue(Nutrient.PROTEIN).value)
        assertEquals(1, DiaryRules.addItems(d, "Again", d.food[0].items, 1.0, 10, 1, "m").food.size); assertFails { DiaryRules.addItems(d, "None", emptyList(), 1.0, 10, 1) }
        assertFails { DiaryRules.addItems(d, "?", listOf(FoodItem(name = "?", source = ValueSource.USER)), 1.0, 10, 1) }
        val half = DiaryRules.logAgain(d, d.food[0], 0.5, 11, 5, "n").food.last(); assertEquals(11, half.epochDay); assertEquals(d.food[0].items, half.items)
    }
    @Test fun aSavedRecipeIsUsedOnlyWhereTheUserSaidSo() {
        val est = FoodEstimate("Chicken curry", "1 bowl", 300, 200, 400, emptyList(), "m", 1); val e = DiaryRules.addItems(Diary(), "Chicken curry", listOf(NutritionEngine.fromRecord(named("Chicken curry"), 200.0)), 1.0, 10, 1).food[0].copy(estimate = est)
        val quiet = MemoryRules.save(none, MemoryRules.fromEntry(e, "My homemade curry", 5)); val seen = SeenFood("Chicken curry", kcal = 300, grams = 200.0)
        assertTrue(NutritionEngine.item(seen, quiet).foodId!!.startsWith("recipe:") || NutritionEngine.item(seen, quiet).foodId!!.startsWith("usda"))
        val used = MemoryRules.save(none, MemoryRules.fromEntry(e, "My homemade curry", 5, useForPhotos = true)); assertTrue(NutritionEngine.item(seen, used).foodId!!.startsWith("mine:"))
        assertFalse(NutritionEngine.item(SeenFood("Mutton curry", kcal = 300, grams = 200.0), used).foodId.orEmpty().startsWith("mine:"))
        assertTrue(MemoryRules.forget(used, used.foods[0].id).foods.isEmpty()); assertFails { MemoryRules.save(none, MyFood(name = "x", items = emptyList(), updatedAt = 1)) }
        val recipe = MyFood(name = "Dal pot", kind = MyFoodKind.RECIPE, items = listOf(NutritionEngine.fromRecord(named("Dal"), 800.0)), servings = 4.0, yieldGrams = 800.0, updatedAt = 1); close(recipe.nutrients.kcal, recipe.record()!!.per100.kcal!! * 2, .1)
    }
    @Test fun targetsAreTheUsersAndHaveSaneLimits() {
        assertTrue(NutritionSettings().targets.isEmpty()); assertFails { NutritionRules.target(NutritionSettings(), Nutrient.KCAL, 600.0) }; assertFails { NutritionRules.target(NutritionSettings(), Nutrient.PROTEIN, Double.NaN) }
        var s = AppState(nutrition = NutritionRules.target(NutritionSettings(), Nutrient.PROTEIN, 100.0), diary = DiaryRules.addFood(Diary(), "Calories only", 200, 1.0, 10, 1))
        assertNull(NutritionCoach.remaining(s, 10).protein); assertContains(NutritionCoach.progress(s, 10).single(), "incomplete"); s = s.copy(diary = Diary()); assertEquals(100.0, NutritionCoach.remaining(s, 10).protein)
        assertFails { NutritionCoach.plan(s) }
    }
    @Test fun trendsAverageLoggedDaysOnly() {
        val d = DiaryRules.addFood(DiaryRules.addFood(Diary(), "A", 100, 1.0, 5, 1), "B", 300, 1.0, 9, 2); val t = NutritionCoach.trend(d, Nutrient.KCAL, 10, 7)
        assertEquals(7, t.days.size); assertEquals(2, t.logged); assertEquals(200.0, t.average); assertNull(t.days.last().value); assertEquals(1, NutritionCoach.trend(d, Nutrient.KCAL, 10, 3).logged)
    }
    @Test fun suggestionsAndPlansComeFromTheUsersFoods() {
        val item = NutritionEngine.fromRecord(named("Idli"), 120.0); val d = DiaryRules.addItems(Diary(), "My breakfast", listOf(item), 1.0, 9, 1)
        val s = AppState(diary = d, nutrition = NutritionSettings(targets = mapOf(Nutrient.KCAL to 2000.0, Nutrient.PROTEIN to 90.0))); assertEquals("My breakfast", NutritionCoach.suggest(s, 10).single().name)
        repeat(4) { round -> val plan = NutritionCoach.plan(s, round); assertEquals(4, plan.meals.size); assertTrue(plan.totals.kcal!! in 1300.0..2800.0, "${plan.totals.kcal}"); assertEquals(4, plan.meals.map { it.idea.name }.toSet().size) }
        assertTrue(NutritionCoach.suggest(AppState(), 10).isEmpty()); assertTrue(NutritionCoach.weekly(AppState(), 10).isEmpty()); assertTrue(NutritionCoach.weekly(s, 10).isNotEmpty())
    }
    @Test fun labelsThatDontAddUpAreFlagged() {
        assertNull(NutritionEngine.labelProblem(Nutrients(400.0, 10.0, 60.0, 13.0))); assertNull(NutritionEngine.labelProblem(Nutrients(400.0)))
        for (bad in listOf(Nutrients(400.0, 50.0, 50.0, 50.0), Nutrients(40.0, 10.0, 60.0, 13.0), Nutrients(400.0, 10.0, 60.0, 13.0, sugar = 70.0))) assertNotNull(NutritionEngine.labelProblem(bad))
        assertEquals("012345678905", Barcode.normal("0 12345-67890 5")); assertNull(Barcode.normal("012345678900")); assertNull(Barcode.normal("hello")); assertTrue(Barcode.same("012345678905", "12345678905"))
    }
    @Test fun olderFilesOpenWithTheirMeaningUnchanged() {
        val old = """{"version":1,"selectedId":"a","profiles":[{"id":"a","state":{"profile":{"name":"Old"},"sync":{"enabled":true,"cursor":7,"entries":{"profile":{"rev":1,"hash":"h"}}},"diary":{"foodAnalysisAllowedAt":3,
            "water":[{"id":"w","at":1,"epochDay":1,"ml":250}],"food":[{"id":"f","at":1,"epochDay":1,"name":"Rice","kcalPerServing":580,"servings":0.5,"photo":"p","photoStatus":"ESTIMATED","estimate":{"name":"Rice","portion":"1 bowl","kcal":580,"low":450,"high":720,"model":"m","estimatedAt":1}},
            {"id":"g","at":2,"epochDay":1,"name":"Soup","kcalPerServing":100}]}}}]}"""
        val s = SnapshotGuard.decode(old).selected.state; assertEquals(390, DiaryRules.total(s.diary.food).kcal); assertTrue(s.diary.food[0].estimated); assertEquals(450..720, s.diary.food[0].range); assertEquals(ValueSource.USER, s.diary.food[1].valueSource)
        assertEquals(setOf(SyncScope.TRAINING), s.sync.scopes); assertNull(s.ai.coachAllowedAt); assertEquals("", s.ai.serviceUrl); assertEquals(7, s.sync.cursor); assertEquals(s, SnapshotGuard.decode(AppJson.encodeToString(ProfileStore.serializer(), SnapshotGuard.decode(old))).selected.state)
    }
}

class DiarySyncTest {
    private fun sync(start: AppState, server: FakeSyncServer): AppState {
        var s = start
        do { val page = server.pull(s.sync.cursor); s = SyncEngine.afterPull(s, page) } while (page.more)
        while (SyncEngine.pending(s).isNotEmpty()) { val b = SyncEngine.pending(s).take(2); s = SyncEngine.afterPush(s, b, server.push(b)) }
        return s
    }
    private val everything = SyncState(enabled = true, scopes = SyncScope.entries.toSet())
    private fun full(): AppState {
        var d = DiaryRules.addWater(DiaryRules.addFood(Diary(), "Oats", 300, 1.5, 10, 1), 250, 10, 2); d = DiaryRules.saveSleep(d, SleepLog(10, 1365, 390, 20, "Okay", 3))
        d = DiaryRules.saveHabit(d, null, "Walk", "Daily"); d = DiaryRules.toggleHabit(d, d.habits[0].id, 10); d = DiaryRules.addPhoto(d.copy(foodAnalysisAllowedAt = 1), "waiting", "/secret/checkin_photos/a.jpg", 10, 4)
        d = DiaryRules.addItems(d, "Idli", listOf(NutritionEngine.fromRecord(FoodIndex.match(listOf("Idli"))!!, 80.0)), 1.0, 10, 5)
        val item = d.food.last().items[0].copy(unit = "piece", quantity = 2.0); return AppState(diary = d, memory = MemoryRules.learn(MemoryRules.save(FoodMemory(), MemoryRules.fromEntry(d.food.last(), "My idli", 6)), item, 7), sync = everything)
    }

    @Test fun nothingNewSyncsUntilChosen() {
        val s = full().copy(sync = SyncState(enabled = true)); assertEquals(setOf("profile"), SyncEngine.records(s).keys)
        val water = SyncEngine.setScope(s, SyncScope.WATER, true); assertEquals(setOf("profile", "water"), SyncEngine.records(water).keys.map { it.substringBefore(':') }.toSet())
    }
    @Test fun aSecondCopyRebuildsTheSameTotalsWithoutPhotosOrDoubles() {
        val server = FakeSyncServer(); val a = sync(full(), server); assertFalse(server.rows.values.any { "secret" in it.first.payload.orEmpty() || "waiting" in it.first.key })
        val b = sync(sync(AppState(sync = everything), server), server); assertEquals(DiaryRules.total(a.diary.food.filter { it.kcal != null }), DiaryRules.total(b.diary.food)); assertEquals(a.diary.water, b.diary.water); assertEquals(a.diary.sleep, b.diary.sleep)
        assertEquals(a.diary.habits, b.diary.habits); assertEquals(a.memory.foods, b.memory.foods); assertEquals(a.memory.portions, b.memory.portions); assertTrue(b.sync.conflicts.none { it.key != "profile" })
    }
    @Test fun turningAKindOffNeverDeletesAndTurningItOnCatchesUp() {
        val server = FakeSyncServer(); val a = sync(full(), server); val off = sync(SyncEngine.setScope(a, SyncScope.WATER, false).let { it.copy(diary = it.diary.copy(water = emptyList())) }, server)
        assertTrue(server.rows.filterKeys { it.startsWith("water:") }.values.none { it.first.deleted })
        val phone = sync(AppState(sync = SyncState(enabled = true)), server); assertTrue(phone.diary.water.isEmpty() && phone.sync.conflicts.isEmpty()); assertEquals(1, sync(SyncEngine.setScope(phone, SyncScope.WATER, true), server).diary.water.size); assertTrue(off.diary.water.isEmpty())
    }
    @Test fun twoEditsOfOneMealAreKeptForTheUser() {
        val server = FakeSyncServer(); val base = sync(full(), server); val id = base.diary.food[0].id
        sync(base.copy(diary = DiaryRules.editFood(base.diary, id, "Oats", 500, 1.0, 9)), server); val mine = sync(base.copy(diary = DiaryRules.editFood(base.diary, id, "Oats", 700, 1.0, 9)), server)
        assertEquals("food:$id", mine.sync.conflicts.single().key); assertEquals(700, mine.diary.food.first { it.id == id }.kcal); assertContains(SyncEngine.describe("food:$id", mine, mine.sync.conflicts.single()), "500")
        assertEquals(500, sync(SyncEngine.resolve(mine, "food:$id", false), server).diary.food.first { it.id == id }.kcal)
    }
    @Test fun aSyncedCorrectionKeepsThePhotoOnThisPhone() {
        val e = full().diary.food[0].copy(photo = "/x/a.jpg", photoStatus = PhotoStatus.ESTIMATED); val server = FakeSyncServer(); val a = sync(AppState(diary = Diary(food = listOf(e)), sync = everything), server)
        sync(sync(AppState(sync = everything), server).let { it.copy(diary = DiaryRules.editFood(it.diary, e.id, "Oats", 111, 1.0, 9)) }, server); val back = sync(a, server); assertEquals(111, back.diary.food[0].kcal); assertEquals("/x/a.jpg", back.diary.food[0].photo)
    }
    @Test fun olderServersAreOnlyOfferedWhatTheyAccept() = assertEquals(setOf("profile"), SyncEngine.pending(full(), SyncEngine.baseKinds).map { it.key }.toSet())
    @Test fun badDiaryRecordsAreHeld() {
        for (bad in listOf("food:z" to """{"id":"z","at":1,"epochDay":1,"name":"x","kcalPerServing":-5}""", "water:z" to """{"id":"z","at":1,"epochDay":1,"ml":0}""", "food:z" to """{"id":"other","at":1,"epochDay":1}"""))
            SyncEngine.afterPull(AppState(sync = everything), SyncPullResponse(listOf(SyncRecord(bad.first, 1, "h", payload = bad.second)), 1)).let { assertEquals(Diary(), it.diary); assertEquals(1, it.sync.conflicts.size) }
    }
    @Test fun mealsStayOnTheDayTheyWereEatenAcrossMidnight() {
        val late = DiaryRules.addPhoto(Diary(foodAnalysisAllowedAt = 1), "p", "a.jpg", 100, 1); val done = DiaryRules.applyEstimate(late, "p", FoodEstimate("Rice", "1", 200, 100, 300, emptyList(), "m", 99_999_999))
        assertEquals(200, DiaryRules.total(done.foodOn(100)).kcal); assertTrue(done.foodOn(101).isEmpty()); assertEquals(100, DiaryRules.editFood(done, "p", "Rice", 150, 1.0, 5).food[0].epochDay)
    }
}
