package com.adhils.fitness

import androidx.compose.runtime.Composable
import com.adhils.fitness.core.HealthMetric
import com.adhils.fitness.core.HealthReading
import com.adhils.fitness.core.SnapshotStorage
import com.adhils.fitness.core.StoredSnapshot

expect object PlatformSound {
    fun playCountdownBeep()
    fun playTimerFinishedChime()
}

expect object PlatformStorage : SnapshotStorage, PhotoFiles {
    override fun load(): StoredSnapshot
    override fun loadBackup(): StoredSnapshot
    override fun save(json: String)
    override fun keepAsBackup()
    override fun setAsideDamaged()
    override fun readPhoto(path: String): ByteArray?
    override fun deletePhoto(path: String): Boolean
}

expect object PlatformPhotoPicker {
    fun pickPhoto(onResult: (String?) -> Unit)
    fun takePhoto(onResult: (String?) -> Unit)
}

@Composable
expect fun PlatformBackHandler(enabled: Boolean = true, onBack: () -> Unit)

/** Read-only access to the phone's health store. */
interface HealthSource {
    /** Name of the store the user will see, for example "Apple Health". */
    val storeName: String
    /** Asks for exactly these metrics. False means the store is missing or access was refused; iOS can't report a refusal. */
    fun request(metrics: Set<HealthMetric>, onResult: (Boolean) -> Unit)
    /** Readings for the local day starting at [dayStart]. Metrics without data are left out, never returned as zero. */
    suspend fun read(metrics: Set<HealthMetric>, epochDay: Long, dayStart: Long, now: Long): List<HealthReading>
}
expect object PlatformHealth : HealthSource {
    override val storeName: String
    override fun request(metrics: Set<HealthMetric>, onResult: (Boolean) -> Unit)
    override suspend fun read(metrics: Set<HealthMetric>, epochDay: Long, dayStart: Long, now: Long): List<HealthReading>
}

expect object PlatformNotification {
    fun checkPermission(onResult: (Boolean) -> Unit)
    fun requestPermission(onResult: (Boolean) -> Unit)
    /** Days use 1 for Monday to 7 for Sunday. */
    fun scheduleReminder(hour: Int, minute: Int, daysOfWeek: Set<Int>)
    fun cancelReminder()
    /** Daily reminders at these minutes of the day, for meals or water. An empty set turns that kind off. */
    fun setFoodReminders(meals: Set<Int>, water: Set<Int>)
    /** A separate evening reminder. Null turns it off. */
    fun setWindDown(minuteOfDay: Int?)
    fun sendTestNotification(title: String, message: String)
    fun openNotificationSettings()
}

data class ExerciseAnimationFrame(
    val bitmap: androidx.compose.ui.graphics.ImageBitmap,
    val durationMs: Long = 100L
)

expect object PlatformImageLoader {
    suspend fun loadExerciseImage(exerciseId: String, url: String): androidx.compose.ui.graphics.ImageBitmap?
    suspend fun loadExerciseAnimation(exerciseId: String, url: String): List<ExerciseAnimationFrame>?
}

@Composable
expect fun PlatformCameraPreview(
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    isFrontCamera: Boolean = true,
    onPermissionGranted: (Boolean) -> Unit = {},
    /** Joints and the width/height ratio of the analysed image. An empty list means nobody is tracked. */
    onPoseDetected: (List<com.adhils.fitness.core.Joint>, Float) -> Unit = { _, _ -> }
)

expect val isNativeCameraOverlaySupported: Boolean

expect object PlatformScreen {
    fun setKeepScreenOn(enabled: Boolean)
}

@Composable
expect fun PlatformWebView(
    url: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    onUrlChange: ((String) -> Unit)? = null
)

@Composable
expect fun PlatformVideoPlayer(
    videoUrl: String,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    isPlaying: Boolean = true,
    speed: Float = 1.0f,
    contentDescription: String? = null
)

expect object PlatformVideoAsset {
    fun hasBundledVideo(fileName: String): Boolean
}

interface NetworkInfo {
    /** True on mobile data or another connection the phone counts as limited. Null when it isn't known or there is no connection. */
    fun metered(): Boolean?
    /** Calls back whenever a usable connection appears. */
    fun onConnected(callback: () -> Unit)
}
expect object PlatformNetwork : NetworkInfo {
    override fun metered(): Boolean?
    override fun onConnected(callback: () -> Unit)
}

expect object PlatformBarcodeScanner {
    val available: Boolean
    /** Null when the user closed the scanner or the camera can't be used. Pictures never leave the phone. */
    fun scan(onResult: (String?) -> Unit)
}

interface AiCredentials {
    /** Stored encrypted or file-protected on this device, for one address only. A blank value removes it. */
    fun saveAiToken(origin: String, value: String)
}
expect object PlatformBackendClient : BackendTransport, AiCredentials {
    override fun aiToken(origin: String): String?
    override fun saveAiToken(origin: String, value: String)
    val defaultHostUrl: String
    fun saveApiKey(value: String)
    fun hasApiKey(): Boolean
    override fun apiKey(): String?
    override suspend fun post(url: String, contentType: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int): HttpReply?
    override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpReply?
}
