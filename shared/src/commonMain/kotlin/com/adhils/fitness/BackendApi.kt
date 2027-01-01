package com.adhils.fitness

import com.adhils.fitness.core.*
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

class HttpReply(val status: Int, val body: ByteArray)

/** The only network operation a platform provides. It never sees private data in the clear. */
interface BackendTransport {
    fun apiKey(): String?
    /** Access token for the AI service at exactly this address. It is never the home server's key. */
    fun aiToken(origin: String): String? = null
    /** Returns null when nothing answered. */
    suspend fun post(url: String, contentType: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int): HttpReply?
    /** Reads a public page. No key or token is ever added. Returns null when nothing answered. */
    suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpReply? = null
}
interface PhotoFiles {
    fun readPhoto(path: String): ByteArray?
    /** True when the file no longer exists. */
    fun deletePhoto(path: String): Boolean
    /** Deletes older photo files that no saved entry uses, for example after the app was closed mid-way. */
    fun removeUnreferenced(keep: Set<String>) {}
}
/** [syncKinds] is null for a backend from before the diary could be synced. [photosActive] is null when it doesn't say. */
data class BackendStatus(val serverId: String, val geminiActive: Boolean, val faceswapActive: Boolean, val syncKinds: Set<String>? = null, val photosActive: Boolean? = null)
data class BackendUser(val userId: String, val serverId: String)
class BackendProblem(message: String) : Exception(message)

/**
 * Client for the user's own backend. Every request goes through [SecureChannel]: the backend proves it holds the
 * shared key before anything private is sent, and the key itself is never transmitted.
 */
class BackendApi(private val transport: BackendTransport, private val photos: PhotoFiles, private val cpu: CoroutineContext = Dispatchers.Default) {
    /** The separate AI service at [address]. It shares nothing with this backend except the phone's network code. */
    fun cloud(address: String): AiRoute = CloudAi(transport, photos, address, cpu)
    fun home(host: String, userId: String, serverId: String?, info: AiInfo): AiRoute = HomeAi(this, host, userId, serverId, photos, info)

    /** Asks Open Food Facts about one barcode. Nothing else is sent. Null when it doesn't have usable values. */
    suspend fun openFoodFacts(gtin: String): Product? {
        val url = PackagedFood.openRequest(gtin) ?: return null
        val r = transport.get(url, mapOf("User-Agent" to "NutritionDiary/1.0", "Accept" to "application/json"), 15000) ?: throw AiProblem(AiProblem.Kind.OFFLINE)
        if (r.status == 404) return null
        if (r.status !in 200..299) throw AiProblem(AiProblem.Kind.BUSY)
        return withContext(cpu) { PackagedFood.openProduct(r.body.decodeToString(), gtin) }
    }

    private class Reply(val status: Int, val body: ByteArray, val serverId: String) {
        val ok get() = status in 200..299
        fun json() = AppJson.parseToJsonElement(body.decodeToString()).jsonObject
    }

    /** @param expectedServer refuses to send anything to a backend with a different database. */
    private suspend fun call(baseUrl: String, method: String, path: String, expectedServer: String?, timeoutMs: Int,
        contentType: String = "application/json", body: ByteArray = ByteArray(0), stillAllowed: () -> Boolean = { true }): Reply {
        val base = baseUrl.trim().trimEnd('/')
        if (!isAllowedAddress(base)) throw BackendProblem("Use HTTPS, or a private address on your home network.")
        val key = transport.apiKey()?.takeIf { it.length >= 32 } ?: throw BackendProblem("Add your backend access key in Settings first.")
        val nonce = Sha256.hash((newId() + newId()).encodeToByteArray()).toHex()
        val hello = transport.post("$base/api/v1/secure/hello", "application/json", emptyMap(),
            """{"v":1,"client_nonce":"$nonce"}""".encodeToByteArray(), 4000) ?: throw BackendProblem("Your backend can't be reached from this network.")
        if (hello.status == 404 || hello.status == 401 || hello.status == 405) throw BackendProblem("This backend is out of date or isn't yours. Update and restart it, then try again.")
        if (hello.status != 200) throw BackendProblem("Your backend isn't ready (error ${hello.status}).")
        val greeting = try { AppJson.decodeFromString<SecureHello>(hello.body.decodeToString()) } catch (_: Exception) { throw UnverifiedServerException() }
        val channel = SecureChannel(key, nonce, greeting)
        if (expectedServer != null && expectedServer != channel.serverId) throw DifferentBackendException()
        val sealed = withContext(cpu) { channel.seal(SecureRequestHead(method, path, contentType), body) }
        if (!stillAllowed()) throw BackendProblem("Not sent, because it is no longer wanted.")
        val reply = transport.post("$base/api/v1/secure/call", "application/octet-stream", mapOf("X-Secure-Session" to greeting.session), sealed, timeoutMs)
            ?: throw BackendProblem("The connection to your backend was lost.")
        if (reply.status != 200) throw BackendProblem("Your backend rejected the request (error ${reply.status}).")
        val (head, content) = withContext(cpu) { channel.open(reply.body) }
        return Reply(head.status, content, channel.serverId)
    }
    private suspend fun <T> orNull(block: suspend () -> T?): T? = try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    private fun JsonObject.text(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    /** Throws [BackendProblem], [UnverifiedServerException] with a message suitable for the user. */
    suspend fun connect(baseUrl: String): BackendStatus {
        val r = call(baseUrl, "GET", "/health", null, 6000)
        if (!r.ok) throw BackendProblem("Your backend isn't healthy (error ${r.status}).")
        val o = r.json()
        return BackendStatus(r.serverId, o["gemini_active"]?.jsonPrimitive?.booleanOrNull == true, o["faceswap_active"]?.jsonPrimitive?.booleanOrNull == true,
            (o["sync_kinds"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet(), (o["photos_active"] as? JsonPrimitive)?.booleanOrNull)
    }

    /** Passing the known user ID makes this repeatable: the backend updates that user instead of adding another. */
    suspend fun register(baseUrl: String, name: String, archetype: String, equipment: String, userId: String?, expectedServer: String?): BackendUser? = orNull {
        val form = Multipart().apply {
            field("name", name); field("archetype", archetype); field("equipment", equipment)
            if (!userId.isNullOrBlank()) field("user_id", userId)
        }
        val r = call(baseUrl, "POST", "/api/v1/user/onboard", expectedServer, 10000, form.contentType, form.finish())
        if (r.ok) r.json().text("user_id")?.let { BackendUser(it, r.serverId) } else null
    }

    suspend fun generateWorkout(baseUrl: String, userId: String, expectedServer: String?, archetype: String, freshMuscles: List<String>,
        equipment: List<String>, excluded: List<String>): List<PlannedExercise>? = orNull {
        val body = buildJsonObject {
            put("user_id", userId); put("archetype", archetype)
            put("fresh_muscles", JsonArray(freshMuscles.map(::JsonPrimitive)))
            put("equipment", JsonArray(equipment.map(::JsonPrimitive)))
            put("excluded", JsonArray(excluded.map(::JsonPrimitive)))
        }.toString().encodeToByteArray()
        val r = call(baseUrl, "POST", "/api/v1/ai/generate-workout", expectedServer, 30000, body = body)
        if (!r.ok) null else parsePlan(r.json())
    }

    /** Null when no AI answered, so a canned sentence is never shown as coaching. */
    suspend fun chat(baseUrl: String, userId: String, expectedServer: String?, message: String, history: List<Pair<String, String>>): String? = orNull {
        val body = buildJsonObject {
            put("user_id", userId); put("message", message)
            put("history", JsonArray(history.map { (role, text) -> buildJsonObject { put("role", role); put("text", text) } }))
        }.toString().encodeToByteArray()
        val r = call(baseUrl, "POST", "/api/v1/ai/chat", expectedServer, 30000, body = body)
        if (!r.ok) null else r.json().let { if (it.text("source") == "gemini") it.text("reply") else null }
    }

    /** Uploads photos. Only call this after the user has agreed for this check-in. */
    suspend fun sendCheckin(baseUrl: String, userId: String, expectedServer: String?, record: WeeklyCheckinRecord): String? = orNull {
        val form = Multipart().apply {
            field("user_id", userId); field("week_number", record.weekNumber.toString()); field("client_checkin_id", record.id)
            field("consent_external_ai", "true")
            record.weightLbs?.let { field("weight_lbs", it.toString()) }
            listOf("front_photo" to record.frontPhotoUri, "side_photo" to record.sidePhotoUri).forEach { (name, path) ->
                if (path != null) file(name, "$name.jpg", "image/jpeg", withContext(cpu) { photos.readPhoto(path) } ?: throw BackendProblem("A check-in photo could not be read."))
            }
        }
        // Photo analysis is slow, and the check-in ID makes a repeat safe.
        val r = call(baseUrl, "POST", "/api/v1/progress/checkin", expectedServer, 120000, form.contentType, form.finish())
        if (r.ok) r.json().text("ai_analysis") else null
    }

    /** Sends one food photo. Only call this while the user allows it. Throws when there was no answer, so the caller can try again. */
    suspend fun estimateFood(baseUrl: String, userId: String, expectedServer: String?, requestId: String, photo: String, hints: List<String> = emptyList(), stillAllowed: () -> Boolean): FoodAnswer {
        val data = withContext(cpu) { runCatching { photos.readPhoto(photo) }.getOrNull() } ?: throw AiProblem(AiProblem.Kind.UNREADABLE)
        val form = Multipart().apply {
            field("user_id", userId); field("request_id", requestId); field("consent_external_ai", "true")
            if (hints.isNotEmpty()) field("hints", JsonArray(hints.map(::JsonPrimitive)).toString())
            file("photo", "food.jpg", "image/jpeg", data)
        }
        val r = call(baseUrl, "POST", "/api/v1/food/estimate", expectedServer, 90000, form.contentType, form.finish(), stillAllowed)
        if (r.status == 404 && "Unknown user" in r.body.decodeToString()) return FoodAnswer.None("Your backend doesn't know this profile. Tap Sync Profile in Settings, then try again.")
        if (r.status == 404 || r.status == 405) return FoodAnswer.None("Your backend doesn't support food photos yet. Update and restart it.")
        // Busy or broken for now: the entry keeps waiting.
        if (r.status == 429) throw AiProblem(AiProblem.Kind.LIMIT)
        if (r.status >= 500) throw AiProblem(AiProblem.Kind.BUSY)
        if (r.status in setOf(400, 413, 415, 422)) return FoodAnswer.None("Your backend couldn't use this photo.")
        if (!r.ok) throw AiProblem(AiProblem.Kind.BUSY)
        val answer = r.json()
        if (answer.text("status") == "unavailable") throw AiProblem(AiProblem.Kind.BUSY)
        return parseFood(answer)
    }

    /** One JSON or form request to an AI route of the home backend, for the older setup without a separate AI service. */
    suspend fun aiCall(baseUrl: String, expectedServer: String?, path: String, contentType: String, body: ByteArray, stillAllowed: () -> Boolean = { true }): JsonObject {
        val r = call(baseUrl, "POST", path, expectedServer, 90000, contentType, body, stillAllowed)
        if (r.status == 404 || r.status == 405) throw AiProblem(AiProblem.Kind.UNSUPPORTED)
        if (r.status == 429) throw AiProblem(AiProblem.Kind.LIMIT)
        if (!r.ok) throw AiProblem(if (r.status >= 500) AiProblem.Kind.BUSY else AiProblem.Kind.REFUSED)
        return r.json()
    }

    suspend fun pull(baseUrl: String, userId: String, expectedServer: String, cursor: Long): SyncPullResponse {
        val r = call(baseUrl, "POST", "/api/v1/sync/pull", expectedServer, 30000,
            body = buildJsonObject { put("user_id", userId); put("cursor", cursor) }.toString().encodeToByteArray())
        if (!r.ok) throw BackendProblem("Your backend couldn't send its changes (error ${r.status}).")
        return AppJson.decodeFromString(r.body.decodeToString())
    }
    suspend fun push(baseUrl: String, userId: String, expectedServer: String, changes: List<SyncChange>): SyncPushResponse {
        val r = call(baseUrl, "POST", "/api/v1/sync/push", expectedServer, 30000, body = AppJson.encodeToString(SyncPushRequest(userId, changes)).encodeToByteArray())
        if (!r.ok) throw BackendProblem("Your backend couldn't accept your changes (error ${r.status}).")
        return AppJson.decodeFromString(r.body.decodeToString())
    }
    suspend fun deleteUserData(baseUrl: String, userId: String, expectedServer: String) {
        val r = call(baseUrl, "DELETE", "/api/v1/user/$userId", expectedServer, 15000)
        if (!r.ok && r.status != 404) throw BackendProblem("Your backend couldn't delete the data (error ${r.status}).")
    }

    companion object {
        fun parsePlan(json: JsonObject): List<PlannedExercise>? = (json["plan"] as? JsonArray)?.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            fun text(name: String) = (o[name] as? JsonPrimitive)?.contentOrNull
            PlanPolicy.prescription(text("exerciseId") ?: return@mapNotNull null, text("targetSets")?.toIntOrNull() ?: 3,
                text("targetReps").orEmpty(), text("targetSeconds")?.toIntOrNull(), text("restSeconds")?.toIntOrNull() ?: 45)
        }?.takeIf { it.isNotEmpty() }

        fun parseFood(o: JsonObject, now: Long = nowMillis()): FoodAnswer {
            fun JsonObject.str(n: String) = (this[n] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            fun JsonObject.num(n: String) = (this[n] as? JsonPrimitive)?.intOrNull
            return when (o.str("status")) {
                "estimated" -> {
                    val parts = (o["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { FoodPart(it.str("name").take(80), it.str("portion").take(80), it.num("kcal") ?: -1) }
                    val kcal = o.num("kcal"); val low = o.num("kcal_low"); val high = o.num("kcal_high")
                    // A missing number makes the whole estimate unusable; nothing is filled in.
                    if (kcal == null || low == null || high == null || o.str("name").isEmpty() || parts.any { it.kcal < 0 }) FoodAnswer.None("The analysis was incomplete, so nothing was added.")
                    else FoodAnswer.Estimate(FoodEstimate(o.str("name").take(80), o.str("portion").take(80).ifEmpty { "1 serving" }, kcal, low, high, parts, o.str("model").take(60).ifEmpty { "unknown model" }, now,
                        if ((o["v"] as? JsonPrimitive)?.intOrNull == 2) parseSeen(o) else emptyList()))
                }
                "unclear" -> FoodAnswer.None("The photo isn't clear enough to tell what the food is.")
                "no_food" -> FoodAnswer.None("No food was recognised in the photo.")
                else -> FoodAnswer.None("The analysis didn't return a usable estimate.")
            }
        }

        /** The service already checked these. They are checked again here, and anything odd is dropped rather than repaired. */
        private fun parseSeen(o: JsonObject): List<SeenFood> { return (o["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.take(20).map { i ->
            fun str(n: String, max: Int = 80) = (i[n] as? JsonPrimitive)?.contentOrNull?.trim()?.take(max)?.ifEmpty { null }
            fun num(n: String, top: Double) = (i[n] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it in 0.0..top }
            val grams = num("grams", 5000.0)?.takeIf { it > 0 }
            val a = num("grams_low", 5000.0); val b = num("grams_high", 5000.0); val fits = grams != null && a != null && b != null && grams in a..b
            // Without usable calories for every food, the whole answer is used as one total instead.
            val kcal = num("kcal", 9999.0)?.toInt() ?: return emptyList(); val low = num("kcal_low", 9999.0)?.toInt(); val high = num("kcal_high", 19998.0)?.toInt()
            val range = low != null && high != null && kcal in low..high
            SeenFood(str("name").orEmpty(), str("portion").orEmpty(), kcal, low.takeIf { range }, high.takeIf { range }, num("quantity", 5000.0)?.takeIf { it > 0 }, str("unit", 40), grams,
                a.takeIf { fits }, b.takeIf { fits }, str("preparation"), (i["matches"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.take(80)?.ifEmpty { null } }.take(5),
                str("portion_uncertainty", 10), str("ingredient_uncertainty", 10),
                Nutrients(protein = num("protein_g", 1000.0), carbs = num("carbs_g", 2000.0), fat = num("fat_g", 1000.0), fiber = num("fiber_g", 500.0), sugar = num("sugar_g", 2000.0), sodiumMg = num("sodium_mg", 50000.0)))
        } }

        /** HTTPS anywhere, or HTTP to this device or a private address. */
        fun isAllowedAddress(url: String): Boolean {
            val match = Regex("^(https?)://([A-Za-z0-9.-]+)(:\\d{1,5})?$").matchEntire(url) ?: return false
            if (match.groupValues[1] == "https") return true
            val host = match.groupValues[2].lowercase()
            if (host == "localhost" || host.endsWith(".local")) return true
            val p = host.split('.').map { it.toIntOrNull() ?: return false }
            if (p.size != 4 || p.any { it !in 0..255 }) return false
            return p[0] == 127 || p[0] == 10 || (p[0] == 192 && p[1] == 168) || (p[0] == 172 && p[1] in 16..31)
        }
    }
}
sealed interface FoodAnswer {
    data class Estimate(val value: FoodEstimate) : FoodAnswer
    /** The backend answered, but there is no usable estimate. */
    data class None(val reason: String) : FoodAnswer
}
class DifferentBackendException : Exception("This backend has a different database from the one this profile uses, so nothing was sent.")

/** Builds a multipart body in memory. */
class Multipart {
    private val boundary = "adhils-${newId()}"
    private val parts = mutableListOf<ByteArray>()
    val contentType = "multipart/form-data; boundary=$boundary"
    private fun clean(value: String) = value.replace("\r", "").replace("\n", " ").replace("\"", "'").replace(boundary, "")
    fun field(name: String, value: String) {
        parts += "--$boundary\r\nContent-Disposition: form-data; name=\"${clean(name)}\"\r\n\r\n${clean(value)}\r\n".encodeToByteArray()
    }
    fun file(name: String, fileName: String, type: String, data: ByteArray) {
        parts += "--$boundary\r\nContent-Disposition: form-data; name=\"${clean(name)}\"; filename=\"${clean(fileName)}\"\r\nContent-Type: $type\r\n\r\n".encodeToByteArray()
        parts += data
        parts += "\r\n".encodeToByteArray()
    }
    fun finish(): ByteArray {
        parts += "--$boundary--\r\n".encodeToByteArray()
        val out = ByteArray(parts.sumOf { it.size }); var at = 0
        parts.forEach { it.copyInto(out, at); at += it.size }
        return out
    }
}
