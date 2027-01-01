package com.adhils.fitness

import com.adhils.fitness.core.*
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** Why there was no AI answer, in terms the user can act on. */
class AiProblem(val kind: Kind) : Exception(kind.text) {
    enum class Kind(val text: String) {
        OFFLINE("There's no connection to the AI assistant right now."),
        SIGN_IN("The AI assistant didn't accept this phone's access code. Check it in Settings."),
        LIMIT("The AI assistant has reached its usage limit for now."),
        PHOTOS_OFF("Photo analysis is switched off on your AI service."),
        BUSY("The AI assistant is busy. It will be tried again."),
        REFUSED("The AI assistant couldn't use this request."),
        UNSUPPORTED("Your AI service doesn't support this yet. It needs an update."),
        /** For example while an iPhone is locked, when its protected files can't be opened. */
        UNREADABLE("The photo can't be opened right now."),
        WITHDRAWN("Not sent, because it is no longer wanted.")
    }
}
data class AiInfo(val gemini: Boolean, val photos: Boolean)
data class LabelReading(val name: String?, val basis: String, val servingGrams: Double?, val servingMl: Double?, val servingText: String?, val nutrients: Nutrients)
sealed interface LabelAnswer { data class Read(val value: LabelReading) : LabelAnswer; data class None(val reason: String) : LabelAnswer }
data class Product(val gtin: String, val name: String, val brand: String?, val servingGrams: Double?, val servingText: String?, val perVolume: Boolean, val per100: Nutrients, val source: String, val fdcId: String, val published: String?,
    val foodId: String? = fdcId.ifBlank { null }?.let { "usda-branded:$it" }, /** Shown with the values, for example a credit the source asks for. */ val note: String? = null)
data class AiIdea(val title: String, val why: String, val items: List<Pair<String, Double>>)

/** One way to reach AI. Every method throws [AiProblem] when there is no answer. */
interface AiRoute {
    suspend fun status(): AiInfo
    suspend fun food(requestId: String, photo: String, hints: List<String>, stillAllowed: () -> Boolean): FoodAnswer
    suspend fun label(requestId: String, photo: String): LabelAnswer
    suspend fun chat(message: String, history: List<Pair<String, String>>, profile: Profile): String?
    suspend fun workout(archetype: String, fresh: List<String>, profile: Profile): List<PlannedExercise>
    suspend fun ideas(remaining: Nutrients, foods: List<String>, avoid: String): List<AiIdea>
    suspend fun product(gtin: String): Product?
    suspend fun checkin(record: WeeklyCheckinRecord, previousPhoto: String?, archetype: String): String?
}

private fun json(build: JsonObjectBuilder.() -> Unit) = buildJsonObject(build).toString().encodeToByteArray()
private fun strings(list: List<String>) = JsonArray(list.map(::JsonPrimitive))
private fun JsonObject.str(n: String, max: Int = 120) = (this[n] as? JsonPrimitive)?.contentOrNull?.trim()?.take(max)?.ifEmpty { null }
private fun JsonObject.num(n: String, top: Double = 20000.0) = (this[n] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it in 0.0..top }

internal object AiJson {
    fun nutrients(o: JsonObject?) = if (o == null) Nutrients() else Nutrients(o.num("kcal"), o.num("protein_g"), o.num("carbs_g"), o.num("fat_g"), o.num("fiber_g"), o.num("sugar_g"), o.num("sat_fat_g"), o.num("sodium_mg", 100_000.0))
    fun ideasBody(remaining: Nutrients, foods: List<String>, avoid: String, user: String? = null) = json {
        user?.let { put("user_id", it) }
        putJsonObject("remaining") { put("kcal", remaining.kcal); put("protein_g", remaining.protein); put("carbs_g", remaining.carbs); put("fat_g", remaining.fat); put("fiber_g", remaining.fiber) }
        put("foods", strings(foods.take(20).map { it.take(60) })); put("avoid", avoid.take(200))
    }
    fun ideas(o: JsonObject): List<AiIdea> {
        if (o.str("status") != "ok") throw AiProblem(AiProblem.Kind.BUSY)
        return (o["suggestions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.take(3).mapNotNull { s ->
            val items = (s["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { i -> i.str("name", 80)?.let { n -> i.num("grams", 3000.0)?.takeIf { it > 0 }?.let { n to it } } }.take(12)
            s.str("title", 80)?.takeIf { items.isNotEmpty() }?.let { AiIdea(it, s.str("why", 200).orEmpty(), items) }
        }
    }
    fun label(o: JsonObject): LabelAnswer = when (o.str("status")) {
        "read" -> {
            val basis = o.str("basis"); val n = nutrients(o["nutrients"] as? JsonObject)
            if (basis !in setOf("100g", "100ml", "serving") || n == Nutrients()) LabelAnswer.None("The label couldn't be read completely.")
            else LabelAnswer.Read(LabelReading(o.str("name", 80), basis!!, o.num("serving_g", 5000.0)?.takeIf { it > 0 }, o.num("serving_ml", 5000.0)?.takeIf { it > 0 }, o.str("serving_text", 80), n))
        }
        "no_label" -> LabelAnswer.None("No nutrition label was found in the photo.")
        "unavailable" -> throw AiProblem(AiProblem.Kind.BUSY)
        else -> LabelAnswer.None("The label isn't clear enough to read. Try again closer and in better light.")
    }
    fun product(o: JsonObject, gtin: String): Product? = when (o.str("status")) {
        "found" -> {
            val same = o.str("gtin")?.trimStart('0') == gtin.trimStart('0')
            val n = nutrients(o["nutrients"] as? JsonObject); val name = o.str("name", 80)
            if (!same || name == null || n.kcal == null) null
            else Product(gtin, name, o.str("brand", 60), o.num("serving_g", 5000.0)?.takeIf { it > 0 } ?: o.num("serving_ml", 5000.0)?.takeIf { it > 0 }, o.str("serving_text", 80), o.str("basis") == "100ml", n,
                o.str("source") ?: "USDA FoodData Central", (o["fdc_id"] as? JsonPrimitive)?.contentOrNull.orEmpty(), o.str("published", 20))
        }
        "not_found" -> null
        else -> throw AiProblem(AiProblem.Kind.UNSUPPORTED)
    }
}

/**
 * The separate, internet-reachable AI service. It knows nothing about the home server: no registration, no shared key and no
 * user ID. Only what a request needs is sent, and never the profile's name.
 */
class CloudAi(private val transport: BackendTransport, private val photos: PhotoFiles, address: String, private val cpu: CoroutineContext = Dispatchers.Default) : AiRoute {
    private val origin = origin(address)

    private suspend fun call(path: String, timeoutMs: Int, contentType: String, body: ByteArray, stillAllowed: () -> Boolean = { true }): JsonObject {
        if (origin == null) throw AiProblem(AiProblem.Kind.OFFLINE)
        // Looked up by address, so a token can't be sent to a service it wasn't issued for.
        val token = transport.aiToken(origin)?.takeIf { it.isNotBlank() } ?: throw AiProblem(AiProblem.Kind.SIGN_IN)
        if (!stillAllowed()) throw AiProblem(AiProblem.Kind.WITHDRAWN)
        val r = transport.post("$origin$path", contentType, mapOf("Authorization" to "Bearer $token"), body, timeoutMs) ?: throw AiProblem(AiProblem.Kind.OFFLINE)
        if (r.status !in 200..299) throw AiProblem(when (r.status) {
            401 -> AiProblem.Kind.SIGN_IN; 429 -> AiProblem.Kind.LIMIT; 404, 405 -> AiProblem.Kind.UNSUPPORTED
            503 -> if ("photos_disabled" in r.body.decodeToString()) AiProblem.Kind.PHOTOS_OFF else AiProblem.Kind.BUSY
            // Only these are about the request itself. Anything else, such as a timeout, may go better next time.
            400, 413, 415, 422 -> AiProblem.Kind.REFUSED; in 300..399 -> AiProblem.Kind.OFFLINE; else -> AiProblem.Kind.BUSY
        })
        // A sign-in page of a public Wi-Fi also answers with 200, but never with this.
        return try { AppJson.parseToJsonElement(r.body.decodeToString()).jsonObject } catch (_: Exception) { throw AiProblem(AiProblem.Kind.OFFLINE) }
    }
    private suspend fun json(path: String, body: ByteArray, timeoutMs: Int = 40000) = call(path, timeoutMs, "application/json", body)
    private suspend fun read(path: String) = withContext(cpu) { runCatching { photos.readPhoto(path) }.getOrNull() }

    override suspend fun status(): AiInfo = json("/v1/status", "{}".encodeToByteArray(), 10000).let { o ->
        if (o.str("service") != "adhils-ai") throw AiProblem(AiProblem.Kind.OFFLINE)
        AiInfo((o["gemini"] as? JsonPrimitive)?.booleanOrNull == true, (o["photos"] as? JsonPrimitive)?.booleanOrNull == true)
    }
    override suspend fun food(requestId: String, photo: String, hints: List<String>, stillAllowed: () -> Boolean): FoodAnswer {
        val data = read(photo) ?: throw AiProblem(AiProblem.Kind.UNREADABLE)
        val form = Multipart().apply {
            field("request_id", requestId); field("consent_external_ai", "true")
            if (hints.isNotEmpty()) field("hints", strings(hints).toString())
            file("photo", "food.jpg", "image/jpeg", data)
        }
        val o = try { call("/v1/food/analyze", 90000, form.contentType, form.finish(), stillAllowed) } catch (e: AiProblem) { if (e.kind == AiProblem.Kind.REFUSED) return FoodAnswer.None("This photo couldn't be used.") else throw e }
        if (o.str("status") == "unavailable") throw AiProblem(AiProblem.Kind.BUSY)
        return BackendApi.parseFood(o)
    }
    override suspend fun label(requestId: String, photo: String): LabelAnswer {
        val data = read(photo) ?: return LabelAnswer.None("The photo couldn't be read.")
        val form = Multipart().apply { field("request_id", requestId); field("consent_external_ai", "true"); file("photo", "label.jpg", "image/jpeg", data) }
        return AiJson.label(call("/v1/label/read", 90000, form.contentType, form.finish()))
    }
    override suspend fun chat(message: String, history: List<Pair<String, String>>, profile: Profile): String? {
        val o = json("/v1/coach/chat", json {
            put("message", message.take(4000)); put("history", JsonArray(history.map { (role, text) -> buildJsonObject { put("role", role); put("text", text.take(2000)) } }))
            put("goal_archetype", profile.goalArchetype.take(80)); put("equipment", profile.gymPreset.take(80))
        })
        return if (o.str("source") == "gemini") o.str("reply", 8000) else null
    }
    override suspend fun workout(archetype: String, fresh: List<String>, profile: Profile): List<PlannedExercise> = BackendApi.parsePlan(json("/v1/coach/workout", json {
        put("archetype", archetype.take(80)); put("fresh_muscles", strings(fresh)); put("equipment", strings(profile.equipment.toList())); put("excluded", strings(profile.excluded.toList()))
    })).orEmpty()
    override suspend fun ideas(remaining: Nutrients, foods: List<String>, avoid: String) = AiJson.ideas(json("/v1/nutrition/suggest", AiJson.ideasBody(remaining, foods, avoid)))
    override suspend fun product(gtin: String) = AiJson.product(json("/v1/barcode/lookup", json { put("gtin", gtin) }, 15000), gtin)
    override suspend fun checkin(record: WeeklyCheckinRecord, previousPhoto: String?, archetype: String): String? {
        val front = record.frontPhotoUri ?: return null
        val form = Multipart().apply {
            field("request_id", record.id); field("consent_external_ai", "true"); field("archetype", archetype)
            listOf("front_photo" to front, "side_photo" to record.sidePhotoUri, "previous_photo" to previousPhoto).forEach { (name, path) -> if (path != null) read(path)?.let { file(name, "$name.jpg", "image/jpeg", it) } }
        }
        val o = call("/v1/checkin/analyze", 120000, form.contentType, form.finish())
        return if (o.str("status") == "ok") o.str("analysis", 4000) else null
    }

    companion object {
        /** HTTPS only, because the access token travels with each request. Plain HTTP is allowed to this device itself, for development. */
        fun origin(address: String): String? {
            val m = Regex("^(https?)://([A-Za-z0-9.-]+)(:\\d{1,5})?/?$").matchEntire(address.trim()) ?: return null
            val host = m.groupValues[2].lowercase()
            if (m.groupValues[1] == "http" && host != "localhost" && host != "127.0.0.1") return null
            return "${m.groupValues[1]}://$host${m.groupValues[3]}"
        }
    }
}

/** The older setup, where the home backend answers AI requests through its own secure channel. */
class HomeAi(private val api: BackendApi, private val host: String, private val userId: String, private val serverId: String?, private val photos: PhotoFiles, private val info: AiInfo) : AiRoute {
    private suspend fun json(path: String, body: ByteArray) = wrap { api.aiCall(host, serverId, path, "application/json", body) }
    private suspend fun <T> wrap(block: suspend () -> T): T = try { block() } catch (e: CancellationException) { throw e } catch (e: AiProblem) { throw e } catch (_: Exception) { throw AiProblem(AiProblem.Kind.OFFLINE) }
    override suspend fun status() = info
    override suspend fun food(requestId: String, photo: String, hints: List<String>, stillAllowed: () -> Boolean) = wrap { api.estimateFood(host, userId, serverId, requestId, photo, hints, stillAllowed) }
    override suspend fun label(requestId: String, photo: String): LabelAnswer {
        val data = runCatching { photos.readPhoto(photo) }.getOrNull() ?: return LabelAnswer.None("The photo couldn't be read.")
        val form = Multipart().apply { field("user_id", userId); field("request_id", requestId); field("consent_external_ai", "true"); file("photo", "label.jpg", "image/jpeg", data) }
        return AiJson.label(wrap { api.aiCall(host, serverId, "/api/v1/label/read", form.contentType, form.finish()) })
    }
    override suspend fun chat(message: String, history: List<Pair<String, String>>, profile: Profile) = api.chat(host, userId, serverId, message, history)
    override suspend fun workout(archetype: String, fresh: List<String>, profile: Profile) =
        api.generateWorkout(host, userId, serverId, archetype, fresh, profile.equipment.toList(), profile.excluded.toList()).orEmpty()
    override suspend fun ideas(remaining: Nutrients, foods: List<String>, avoid: String) = AiJson.ideas(json("/api/v1/nutrition/suggest", AiJson.ideasBody(remaining, foods, avoid, userId)))
    override suspend fun product(gtin: String) = AiJson.product(json("/api/v1/barcode/lookup", json { put("user_id", userId); put("gtin", gtin) }), gtin)
    override suspend fun checkin(record: WeeklyCheckinRecord, previousPhoto: String?, archetype: String) = api.sendCheckin(host, userId, serverId, record)
}
