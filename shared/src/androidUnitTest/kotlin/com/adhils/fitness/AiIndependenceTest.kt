package com.adhils.fitness

import com.adhils.fitness.core.*
import kotlinx.coroutines.*
import kotlin.test.*

private const val AI = "https://ai.test"
private const val TOKEN = "synthetic-ai-access-code-0001"

/** Two unrelated servers behind one phone: a mocked AI service on the internet, and the home server. All data is synthetic. */
private class Internet(val home: FakeBackend) : BackendTransport, AiCredentials {
    enum class Ai { ONLINE, OFFLINE, LOSE_REPLY, PORTAL, BUSY, LIMIT, PHOTOS_OFF }
    var ai = Ai.ONLINE; var gate: CompletableDeferred<Unit>? = null; var homeKey = true
    val tokens = mutableMapOf<String, String>(); val calls = mutableListOf<Pair<String, String>>(); val authorizations = mutableListOf<Pair<String, String?>>()
    /** Each new request ID costs one analysis, as on the real service. */
    val analysed = mutableListOf<String>()
    var plate = SouthIndianPlate
    override fun apiKey() = if (homeKey) KEY else null
    override fun aiToken(origin: String) = tokens[origin]
    override fun saveAiToken(origin: String, value: String) { tokens[origin] = value }
    /** Public pages read, with the headers sent. */
    val pages = mutableListOf<Pair<String, Map<String, String>>>(); var page: HttpReply? = null
    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpReply? { pages += url to headers; gate?.await(); return page }
    override suspend fun post(url: String, contentType: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int): HttpReply? {
        if (!url.startsWith("https://ai")) return home.post(url, contentType, headers, body, timeoutMs)
        if (ai == Ai.OFFLINE) return null
        val path = url.substringAfter(".test"); val text = body.decodeToString()
        calls += path to text; authorizations += url to headers["Authorization"]
        if (ai == Ai.PORTAL) return HttpReply(200, "<html>Sign in to Gym Wi-Fi</html>".encodeToByteArray())
        if (headers["Authorization"] != "Bearer $TOKEN") return HttpReply(401, "{}".encodeToByteArray())
        if (path != "/v1/status") gate?.await()
        val photo = "name=\"photo\"" in text
        if (photo) when (ai) {
            Ai.LIMIT -> return HttpReply(429, "{}".encodeToByteArray())
            Ai.PHOTOS_OFF -> return HttpReply(503, """{"detail":"photos_disabled"}""".encodeToByteArray())
            Ai.BUSY -> return HttpReply(200, """{"status":"unavailable"}""".encodeToByteArray())
            else -> { val id = Regex("name=\"request_id\"\r\n\r\n([^\r]+)").find(text)!!.groupValues[1]; if (id !in analysed) analysed += id }
        }
        if (ai == Ai.LOSE_REPLY) return null
        return HttpReply(200, when (path) {
            "/v1/status" -> """{"service":"adhils-ai","version":1,"gemini":true,"photos":${ai != Ai.PHOTOS_OFF}}"""
            "/v1/food/analyze" -> plate
            "/v1/coach/chat" -> """{"reply":"cloud hi","source":"gemini"}"""
            "/v1/coach/workout" -> """{"plan":${home.plan}}"""
            "/v1/label/read" -> """{"status":"read","v":1,"name":"Oat bar","basis":"serving","serving_g":40,"nutrients":{"kcal":160,"protein_g":4,"carbs_g":26,"fat_g":5,"fiber_g":null}}"""
            "/v1/barcode/lookup" -> """{"status":"found","gtin":"00012345678905","name":"Test bar","brand":"Synthetic","serving_g":40,"basis":"100g","nutrients":{"kcal":400,"protein_g":10,"carbs_g":60,"fat_g":null},"source":"USDA FoodData Central Branded Foods","fdc_id":1}"""
            "/v1/nutrition/suggest" -> """{"status":"ok","suggestions":[{"title":"Idli plate","why":"Light","items":[{"name":"Idli","grams":120}]},{"title":"Mystery","why":"","items":[{"name":"zzz unknown","grams":100}]}]}"""
            else -> "{}"
        }.encodeToByteArray())
    }
    companion object {
        val SouthIndianPlate = """{"status":"estimated","v":2,"name":"South Indian lunch","portion":"1 plate","kcal":520,"kcal_low":420,"kcal_high":650,"model":"mock","items":[
            {"name":"Steamed white rice","portion":"1 cup","kcal":205,"kcal_low":170,"kcal_high":250,"quantity":1,"unit":"cup","grams":158,"grams_low":130,"grams_high":190,"matches":["cooked white rice"],"portion_uncertainty":"medium","ingredient_uncertainty":"low"},
            {"name":"Sambar","portion":"1 ladle","kcal":75,"kcal_low":50,"kcal_high":110,"quantity":1,"unit":"ladle","grams":100,"grams_low":80,"grams_high":130,"matches":["sambhar"],"portion_uncertainty":"medium","ingredient_uncertainty":"medium"},
            {"name":"Curd","portion":"1 katori","kcal":65,"kcal_low":50,"kcal_high":90,"quantity":1,"unit":"katori","grams":100,"matches":["plain yogurt"]},
            {"name":"House special side","portion":"some","kcal":175,"kcal_low":100,"kcal_high":220,"grams":60,"matches":[]}]}"""
    }
}

class AiIndependenceTest {
    private val crashes = mutableListOf<Throwable>()
    @AfterTest fun nothingCrashed() { crashes.firstOrNull()?.let { throw AssertionError("Uncaught in the app", it) } }
    private val storage = MemoryStorage(); private val home = FakeBackend(); private val net = Internet(home).apply { tokens[AI] = TOKEN }; private val network = FakeNetwork()
    private fun app() = FitnessViewModel(storage, storage, BackendApi(net, storage, Dispatchers.Unconfined), FakeHealth(), CoroutineScope(Dispatchers.Unconfined + SupervisorJob() + CoroutineExceptionHandler { _, e -> crashes += e }),
        background = false, network = network, credentials = net)
    /** A phone set up with its own AI service and both permissions. */
    private fun ready() = app().apply { setAiService(AI, TOKEN); allowCoach(true); allowFoodAnalysis(true); notice.value = null }
    private fun FitnessViewModel.state() = store.value.selected.state
    private fun FitnessViewModel.foods() = state().diary.food
    private fun FitnessViewModel.snap(name: String = "meal") { storage.photos += name; addFoodPhoto(store.value.selectedId, name) }
    private fun homeCalls() = home.paths.toList()

    @Test fun aiWorksWhileTheHomeServerIsUnreachable() {
        home.mode = FakeBackend.Mode.OFFLINE; net.homeKey = false // mobile data, gym Wi-Fi, a hotel: no home network and no home key
        val vm = ready(); vm.setSyncEnabled(true); vm.snap(); vm.ask("How do I squat?"); vm.generateGoalWorkout()
        assertEquals(PhotoStatus.ESTIMATED, vm.foods().single().photoStatus); assertEquals("cloud hi", vm.state().chats.last().text)
        assertEquals(AiStatus.State.AVAILABLE, vm.aiStatus.value.state); assertFalse(vm.backendActive.value); assertTrue(vm.state().active!!.plan.any { it.exerciseId == "plank" })
        assertTrue(SyncEngine.pending(vm.state()).isNotEmpty()); assertContains(vm.syncProgress.value.message!!, "Waiting"); assertNull(vm.state().profile.backendUserId); assertNull(vm.error.value)
    }
    @Test fun bothOnlineStayApart() {
        val vm = ready(); vm.setSyncEnabled(true); vm.snap(); vm.ask("PrivateQuestion")
        assertTrue(homeCalls().none { "/ai/" in it || "/food/" in it }); assertTrue(homeCalls().any { it.endsWith("/sync/push") })
        assertTrue(net.calls.none { KEY in it.second || "user_id" in it.second || "sync" in it.first })
        assertTrue(home.wire.none { TOKEN in it })
    }
    @Test fun aiNeedsNoRegistration() { val vm = ready(); vm.snap(); vm.ask("hi"); assertEquals(0, home.users); assertNull(vm.state().profile.backendServerId) }
    @Test fun syncWorksWhileAiIsDown() {
        net.ai = Internet.Ai.OFFLINE; val vm = ready(); vm.snap(); vm.bodyWeight(80.0); vm.setSyncEnabled(true)
        assertEquals("Everything is synced.", vm.syncProgress.value.message); assertEquals(PhotoStatus.WAITING, vm.foods().single().photoStatus); assertEquals(AiStatus.State.UNAVAILABLE, vm.aiStatus.value.state)
    }
    @Test fun aHangingSyncNeverHoldsUpAPhotoAndTheReverse() {
        val vm = ready(); home.gate = CompletableDeferred(); home.holdOn = "/pull"; vm.setSyncEnabled(true); assertTrue(vm.syncProgress.value.running)
        vm.snap(); assertEquals(PhotoStatus.ESTIMATED, vm.foods().single().photoStatus); home.gate!!.complete(Unit)
        net.gate = CompletableDeferred(); vm.snap("second"); vm.bodyWeight(81.0); vm.syncNow(); assertEquals("Everything is synced.", vm.syncProgress.value.message); net.gate!!.complete(Unit)
    }
    @Test fun aSignInPageIsNotAnAnswer() {
        net.ai = Internet.Ai.PORTAL; val vm = ready(); vm.snap(); assertEquals(PhotoStatus.WAITING, vm.foods().single().photoStatus); assertEquals(AiProblem.Kind.OFFLINE, vm.aiStatus.value.problem)
    }
    @Test fun offlineEverythingLocalWorksAndPhotosCatchUpOnceOnTheirOwnDay() {
        net.ai = Internet.Ai.OFFLINE; home.mode = FakeBackend.Mode.OFFLINE
        val vm = ready(); vm.snap(); vm.logGlass(250); vm.addFood("Oats", 300, 1.0); vm.saveHabit(null, "Walk", "Daily")
        assertEquals(FoodTotal(300, 2, false, 1), DiaryRules.total(vm.foods()))
        // Several days pass before there is a connection again.
        val taken = vm.foods().first().epochDay - 4; vm.edit { s -> s.copy(diary = s.diary.copy(food = s.diary.food.map { it.copy(epochDay = it.epochDay - 4, at = it.at - 4 * 86_400_000L) })) }
        net.ai = Internet.Ai.LOSE_REPLY; app(); net.ai = Internet.Ai.ONLINE; val later = app(); later.estimateWaitingFood(); app()
        val e = later.foods().single { it.photo != null }; assertEquals(taken, e.epochDay); assertEquals(PhotoStatus.ESTIMATED, e.photoStatus); assertEquals(1, net.analysed.size)
        assertEquals(2, later.foods().size)
    }
    @Test fun aMixedPlateIsWorkedOutFoodByFood() {
        val vm = ready(); vm.snap(); val e = vm.foods().single()
        assertEquals(listOf("Steamed white rice", "Sambar", "Curd", "House special side"), e.items.map { it.name })
        assertTrue(e.items.take(3).all { it.source in setOf(ValueSource.DATABASE, ValueSource.RECIPE) && it.foodId != null }); assertEquals(FoodIndex.VERSION, e.items[0].dataVersion)
        assertEquals(ValueSource.AI, e.items[3].source); assertEquals(175.0, e.items[3].nutrients.kcal); assertEquals(ValueSource.MIXED, e.source)
        assertEquals(e.items.sumOf { it.nutrients.kcal!! }.let { kotlin.math.round(it).toInt() }, e.kcal); assertTrue(e.kcal!! in e.range!!)
        // The unknown side has no protein value, so the total has none either.
        assertNull(e.nutrients.protein); assertEquals(1, DiaryRules.nutrients(vm.foods()).getValue(Nutrient.PROTEIN).missing)
    }
    @Test fun aCorrectedPortionCanBeRememberedForThatFoodOnly() {
        val vm = ready(); vm.snap(); val rice = vm.foods().single().items[0]
        vm.editItems(vm.foods().single().id, "Lunch", vm.foods().single().items.map { if (it.id == rice.id) it.copy(grams = 220.0, adjusted = true) else it }, 1.0); vm.rememberPortion(vm.foods().single().items[0])
        vm.snap("next"); val next = vm.foods().last(); assertEquals(220.0, next.items[0].grams); assertNotNull(next.items[0].usualPortion); assertEquals(100.0, next.items[1].grams)
        vm.forgetLearned(vm.state().memory.portions.single().id); vm.snap("third"); assertEquals(158.0, vm.foods().last().items[0].grams)
        val a = vm.store.value.selectedId; vm.selectProfile(a); vm.addProfile("B"); assertEquals(FoodMemory(), vm.state().memory)
    }
    @Test fun onlySavedMealNamesAreSentAsHintsNeverTheDiary() {
        val vm = ready(); vm.addFood("PrivateDiaryFood", 100, 1.0); vm.saveAsUsual(vm.foods().single().copy(name = "My filter coffee"), "My filter coffee", false); vm.snap()
        val sent = net.calls.single { it.first == "/v1/food/analyze" }.second; assertTrue("My filter coffee" in sent); assertFalse("PrivateDiaryFood" in sent)
    }
    @Test fun deletingEditingOrSwitchingDuringAnalysisIsRespected() {
        val vm = ready(); val a = vm.store.value.selectedId
        net.gate = CompletableDeferred(); vm.snap("gone"); vm.removeFood(vm.foods().single().id); net.gate!!.complete(Unit); assertTrue(vm.foods().isEmpty()); vm.forgetRemoved()
        net.gate = CompletableDeferred(); vm.snap("mine"); vm.editFood(vm.foods().single().id, "Typed", 111, 1.0); net.gate!!.complete(Unit); assertEquals(111, vm.foods().single().kcal); assertEquals(ValueSource.USER, vm.foods().single().valueSource)
        net.gate = CompletableDeferred(); vm.snap("late"); vm.addProfile("B"); net.gate!!.complete(Unit); assertTrue(vm.foods().isEmpty())
        vm.selectProfile(a); assertEquals(PhotoStatus.ESTIMATED, vm.foods().last().photoStatus)
        net.gate = CompletableDeferred(); vm.snap("removed"); vm.addProfile("C"); vm.removeProfile(a); net.gate!!.complete(Unit); assertTrue(vm.store.value.profiles.none { it.id == a }); assertFalse("late" in storage.photos)
    }
    @Test fun withdrawingConsentClearsTheQueue() {
        net.ai = Internet.Ai.OFFLINE; val vm = ready(); vm.snap(); vm.allowFoodAnalysis(false); net.ai = Internet.Ai.ONLINE; app().estimateWaitingFood()
        assertTrue(net.analysed.isEmpty()); assertEquals(PhotoStatus.KEPT, app().foods().single().photoStatus)
        val off = app(); off.allowCoach(false); net.calls.clear(); off.ask("secret question"); off.generateGoalWorkout(); off.askForIdeas(); assertTrue(net.calls.none { it.first != "/v1/status" }); assertContains(off.state().chats.last().text, "stayed on this phone")
    }
    @Test fun repeatedTapsAndRepliesLogOnce() {
        val vm = ready(); vm.snap(); repeat(3) { vm.estimateWaitingFood() }; assertEquals(1, net.analysed.size); assertEquals(1, vm.foods().size)
        val from = vm.foods().single(); repeat(3) { vm.logAgain(from, 1.0, "tap-1") }; assertEquals(2, vm.foods().size)
    }
    @Test fun limitsAndSwitchedOffPhotosKeepThePhotoWaiting() {
        for ((mode, kind) in listOf(Internet.Ai.LIMIT to AiProblem.Kind.LIMIT, Internet.Ai.PHOTOS_OFF to AiProblem.Kind.PHOTOS_OFF)) {
            net.ai = mode; val vm = ready(); vm.snap(); assertEquals(PhotoStatus.WAITING, vm.foods().last().photoStatus); assertEquals(kind, vm.aiStatus.value.problem); assertNull(vm.error.value) }
    }
    @Test fun aPhotoThatNeverWorksStopsBeingSent() {
        net.ai = Internet.Ai.BUSY; val vm = ready(); vm.snap(); repeat(40) { vm.estimateWaitingFood() }
        // An outage on the same day never takes the photo out of the queue.
        assertEquals(PhotoStatus.WAITING, vm.foods().single().photoStatus); net.calls.clear()
        vm.edit { s -> s.copy(diary = s.diary.copy(food = s.diary.food.map { it.copy(attempts = 0, at = it.at - 2 * 86_400_000L) })) }; repeat(40) { vm.estimateWaitingFood() }
        assertEquals(DiaryRules.MAX_ATTEMPTS, net.calls.count { it.first == "/v1/food/analyze" }); assertEquals(PhotoStatus.NO_ESTIMATE, vm.foods().single().photoStatus); assertNull(vm.foods().single().kcal)
    }
    @Test fun aPhotoThatCantBeOpenedForNowIsTriedAgain() {
        val vm = ready(); storage.photos -= "locked"; vm.addFoodPhoto(vm.store.value.selectedId, "locked"); assertEquals(PhotoStatus.WAITING, vm.foods().single().photoStatus); assertTrue(net.analysed.isEmpty())
        storage.photos += "locked"; vm.estimateWaitingFood(); assertEquals(PhotoStatus.ESTIMATED, vm.foods().single().photoStatus)
    }
    @Test fun anOutageIsNotAskedOncePerPhoto() {
        net.ai = Internet.Ai.OFFLINE; val vm = ready(); repeat(5) { vm.snap("p$it") }; net.ai = Internet.Ai.BUSY; net.calls.clear(); vm.estimateWaitingFood(); assertEquals(2, net.calls.count { it.first == "/v1/food/analyze" })
        net.ai = Internet.Ai.ONLINE; vm.estimateWaitingFood(); assertTrue(vm.foods().all { it.photoStatus == PhotoStatus.ESTIMATED })
    }
    @Test fun messagesFromBeforePermissionOrAboutSymptomsAreNeverSent() {
        val vm = app(); vm.setAiService(AI, TOKEN); vm.ask("KeptPrivate"); assertContains(vm.state().chats.last().text, "stayed on this phone")
        vm.edit { s -> s.copy(chats = s.chats.map { it.copy(at = it.at - 1000) }) }; vm.allowCoach(true); vm.ask("I have chest pain"); vm.ask("First"); vm.ask("Second")
        val sent = net.calls.filter { it.first == "/v1/coach/chat" }.map { it.second }; assertEquals(2, sent.size); assertTrue(sent.none { "KeptPrivate" in it || "chest pain" in it }); assertTrue("First" in sent[1])
    }
    @Test fun removingAProfileWhileItIsBeingCheckedIsQuiet() {
        val vm = app(); vm.addProfile("B"); home.helloGate = CompletableDeferred(); val b = vm.store.value.selectedId; vm.allowCoach(true); vm.checkBackend(); vm.ask("hi"); vm.syncProfileToBackend()
        vm.removeProfile(b); home.helloGate!!.complete(Unit); assertEquals(1, vm.store.value.profiles.size); assertFalse(vm.busy.value)
    }
    @Test fun turningOnAKindDuringASyncStillFetchesItsOlderRecords() {
        val first = ready(); first.addWater(250); home.kinds = SyncEngine.baseKinds.plus("water").joinToString(prefix = "[", postfix = "]") { "\"$it\"" }
        first.setSyncScope(SyncScope.WATER, true); first.setSyncEnabled(true); assertTrue(home.rows.keys.any { it.startsWith("water:") }); first.workout()
        // The same profile restored on a phone without the drink, with sync on for training only.
        first.edit { s -> s.copy(diary = Diary(), sync = SyncState(enabled = true)) }; first.syncNow(); assertTrue(first.state().sync.cursor > 0 && first.state().diary.water.isEmpty()); home.gate = CompletableDeferred(); home.holdOn = "/pull"; first.syncNow(); first.setSyncScope(SyncScope.WATER, true); home.gate!!.complete(Unit); first.syncNow()
        assertEquals(250, first.state().diary.water.single().ml)
    }
    private fun FitnessViewModel.workout() { startSuggestion(Session(plan = listOf(PlannedExercise("rdl"))), store.value.selectedId); saveSet(SetResult(exerciseId = "rdl", setIndex = 0, reps = 8)); finish() }
    @Test fun badAnswersAddNothing() {
        val vm = ready()
        for (bad in listOf("{}", """{"status":"unclear"}""", """{"status":"no_food"}""", """{"status":"estimated","v":2,"name":"X","kcal":100}""", """{"status":"estimated","v":2,"name":"X","kcal":-5,"kcal_low":-9,"kcal_high":0,"items":[]}""", """[1]""")) {
            net.plate = bad; vm.snap(); assertNull(vm.foods().last().kcal, bad); vm.removeFood(vm.foods().last().id); vm.forgetRemoved() }
    }
    @Test fun theAccessCodeOnlyGoesToItsOwnAddressAndOnlyOverHttps() {
        val vm = ready(); vm.setAiService("https://ai-other.test", null); vm.allowFoodAnalysis(true); vm.snap()
        assertTrue(net.authorizations.none { it.first.startsWith("https://ai-other") }); assertEquals(AiProblem.Kind.SIGN_IN, vm.aiStatus.value.problem)
        vm.setAiService("http://ai.test", null); assertContains(vm.error.value!!, "https://"); assertEquals("https://ai-other.test", vm.state().ai.serviceUrl)
        assertNull(CloudAi.origin("https://ai.test@evil.test")); assertNull(CloudAi.origin("http://192.168.1.5:8080")); assertNotNull(CloudAi.origin("http://localhost:8080"))
    }
    @Test fun movingToAnotherServiceAsksForPermissionAgain() { val vm = ready(); vm.setAiService("https://ai-other.test", TOKEN); assertNull(vm.state().ai.coachAllowedAt); assertNull(vm.state().diary.foodAnalysisAllowedAt) }
    @Test fun withoutAnAiAddressTheHomeBackendStillAnswers() {
        val vm = app(); vm.allowCoach(true); vm.allowFoodAnalysis(true); vm.snap(); vm.ask("hi")
        assertEquals(580, vm.foods().single().kcal); assertEquals("AI says hi", vm.state().chats.last().text); assertTrue(net.calls.isEmpty()); assertEquals(AiStatus.State.AVAILABLE, vm.aiStatus.value.state)
    }
    @Test fun diaryKindsSyncOnlyWhenChosenAndTotalsAreRebuilt() {
        val vm = ready(); vm.addFood("Oats", 320, 1.0); vm.logGlass(250); vm.snap(); vm.setSyncEnabled(true)
        assertTrue(home.rows.keys.none { it.startsWith("food:") || it.startsWith("water:") })
        home.kinds = """["profile","session","food"]"""; vm.checkBackend(); vm.setSyncScope(SyncScope.FOOD, true); vm.setSyncScope(SyncScope.WATER, true)
        assertEquals(2, home.rows.keys.count { it.startsWith("food:") }); assertTrue(home.rows.keys.none { it.startsWith("water:") }, "the server doesn't accept water yet"); assertTrue(home.rows.values.none { "meal" == it.first.payload || "\"photo\"" in it.first.payload.orEmpty() })
        val total = DiaryRules.total(vm.foods()); vm.syncNow(); assertEquals(total, DiaryRules.total(vm.foods()))
        vm.setSyncScope(SyncScope.FOOD, false); vm.syncNow(); assertTrue(home.rows.filterKeys { it.startsWith("food:") }.values.none { it.first.deleted })
    }
    @Test fun wifiOnlySyncWaitsButAiDoesNot() {
        val vm = ready(); vm.setSyncWifiOnly(true); network.limited = true; vm.bodyWeight(80.0); vm.setSyncEnabled(true); assertContains(vm.syncProgress.value.message!!, "Wi-Fi"); assertTrue(home.rows.isEmpty())
        vm.snap(); assertEquals(PhotoStatus.ESTIMATED, vm.foods().single().photoStatus); network.limited = false; vm.syncNow(); assertTrue(home.rows.isNotEmpty())
    }
    @Test fun labelsAndProductsAreShownForReviewAndNeverSavedByThemselves() {
        val vm = ready(); storage.photos += "label"; vm.readLabel("label"); val read = assertIs<FitnessViewModel.Scan.Label>(vm.labelResult.value).value
        assertEquals(160.0, read.nutrients.kcal); assertNull(read.nutrients.fiber); assertFalse("label" in storage.photos); assertTrue(vm.foods().isEmpty())
        vm.lookUpBarcode("012345678905"); val p = assertIs<FitnessViewModel.Scan.Found>(vm.labelResult.value).value; assertEquals("Test bar", p.name); assertNull(p.per100.fat); assertTrue(vm.foods().isEmpty())
        vm.lookUpBarcode("012345678900"); assertIs<FitnessViewModel.Scan.Failed>(vm.labelResult.value)
    }
    @Test fun openFoodFactsIsAskedOnlyWhenTheUserTapsAndGetsOnlyTheNumber() {
        val vm = app() // no AI service and no permissions at all
        home.mode = FakeBackend.Mode.OFFLINE; vm.lookUpBarcode("04252614")
        val missing = assertIs<FitnessViewModel.Scan.Failed>(vm.labelResult.value).gtin!!; assertEquals("042100005264", missing); assertTrue(net.pages.isEmpty())
        vm.lookUpOpenFoodFacts(missing); assertEquals(missing, assertIs<FitnessViewModel.Scan.Failed>(vm.labelResult.value).gtin, "offline: can be tried again")
        net.page = HttpReply(404, "{}".encodeToByteArray()); vm.lookUpOpenFoodFacts(missing); assertNull(assertIs<FitnessViewModel.Scan.Failed>(vm.labelResult.value).gtin)
        net.page = HttpReply(503, ByteArray(0)); vm.lookUpOpenFoodFacts(missing); assertNotNull(assertIs<FitnessViewModel.Scan.Failed>(vm.labelResult.value).gtin)
        net.page = HttpReply(200, """{"code":"0042100005264","product":{"code":"0042100005264","product_name":"Test soup","nutriments":{"energy-kcal_100g":50}}}""".encodeToByteArray()); vm.lookUpOpenFoodFacts(missing)
        assertEquals("Test soup", assertIs<FitnessViewModel.Scan.Found>(vm.labelResult.value).value.name); assertTrue(vm.foods().isEmpty())
        assertTrue(net.pages.all { (url, headers) -> url.startsWith("https://world.openfoodfacts.org/api/v2/product/0042100005264.json") && headers.keys == setOf("User-Agent", "Accept") && headers.values.none { "adhil" in it.lowercase() || TOKEN in it } })
        vm.labelResult.value = null; net.gate = CompletableDeferred(); vm.lookUpOpenFoodFacts(missing); vm.labelResult.value = null; net.gate!!.complete(Unit); assertNull(vm.labelResult.value, "closed before the answer came")
    }
    @Test fun aiMealIdeasGetTheirNumbersFromThePhone() {
        val vm = ready(); vm.askForIdeas(); val list = assertIs<FitnessViewModel.Ideas.Ready>(vm.ideas.value).list
        assertNotNull(list[0].nutrients.kcal); assertNull(list[1].nutrients.kcal)
    }
    @Test fun aPhotoCanBeKeptOutOfTheQueue() {
        net.ai = Internet.Ai.OFFLINE; val vm = ready(); storage.photos += "x"; vm.analyseNextPhoto = false; vm.addFoodPhoto(vm.store.value.selectedId, "x"); assertEquals(PhotoStatus.KEPT, vm.foods().single().photoStatus); assertTrue(vm.analyseNextPhoto)
        vm.snap(); vm.stopWaiting(vm.foods().last().id); net.ai = Internet.Ai.ONLINE; vm.estimateWaitingFood(); assertTrue(net.analysed.isEmpty())
    }
    @Test fun aFutureModelOnThePhoneNeedsNoConnection() {
        net.ai = Internet.Ai.OFFLINE; home.mode = FakeBackend.Mode.OFFLINE
        val local = object : LocalFoodRecognizer { override val available = true; override val name = "test model"; override suspend fun recognise(photo: String) = listOf(SeenFood("Idli", kcal = 120, quantity = 2.0, unit = "piece", grams = 80.0)) }
        val vm = FitnessViewModel(storage, storage, BackendApi(net, storage, Dispatchers.Unconfined), FakeHealth(), CoroutineScope(Dispatchers.Unconfined + SupervisorJob()), background = false, network = network, credentials = net, localFood = local)
        vm.allowFoodAnalysis(true); vm.snap(); assertEquals("test model", vm.foods().single().estimate!!.model); assertNotNull(vm.foods().single().kcal)
    }
}
