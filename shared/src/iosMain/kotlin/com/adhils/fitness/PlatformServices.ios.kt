package com.adhils.fitness

import androidx.compose.runtime.Composable
import com.adhils.fitness.core.HealthLog
import com.adhils.fitness.core.HealthMetric
import com.adhils.fitness.core.HealthReading
import com.adhils.fitness.core.SleepStages
import com.adhils.fitness.core.SnapshotStorage
import com.adhils.fitness.core.StoredSnapshot
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.AudioToolbox.AudioServicesPlaySystemSound
import platform.Foundation.*
import kotlinx.cinterop.readValue
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGRectZero
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGPoint
import platform.CoreGraphics.CGRect
import platform.QuartzCore.CAShapeLayer
import platform.QuartzCore.kCALineCapRound
import platform.QuartzCore.kCALineJoinRound
import platform.ImageIO.*
import platform.UIKit.UIBezierPath
import kotlinx.cinterop.CValue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIColor
import platform.UIKit.UIView
import platform.UIKit.UIImage
import platform.UIKit.UIImagePickerController
import platform.UIKit.UIImagePickerControllerDelegateProtocol
import platform.UIKit.UINavigationControllerDelegateProtocol
import platform.UIKit.UIImagePickerControllerOriginalImage
import platform.UIKit.UIImagePickerControllerSourceType
import platform.UIKit.UIImageJPEGRepresentation
import platform.UserNotifications.*
import platform.AVFoundation.*
import platform.Vision.*
import platform.HealthKit.*
import platform.CoreMedia.*
import platform.CoreVideo.*
import platform.WebKit.*
import platform.QuartzCore.CATransaction
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_queue_create
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.DISPATCH_QUEUE_PRIORITY_HIGH
import platform.posix.memcpy
import org.jetbrains.skia.Image
import androidx.compose.ui.interop.UIKitView
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign

actual object PlatformSound {
    actual fun playCountdownBeep() {
        // iOS System Sound 1052 (Short Beep / Navigation tick)
        AudioServicesPlaySystemSound(1052u)
    }

    actual fun playTimerFinishedChime() {
        // iOS System Sound 1057 (Tink / Completion alert)
        AudioServicesPlaySystemSound(1057u)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun excludeFromBackup(path: String) {
    try {
        NSURL.fileURLWithPath(path).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    } catch (_: Throwable) {}
}

private fun documentsPath(): String? =
    (NSFileManager.defaultManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path

/**
 * The app's container can move when it is updated, so a saved absolute path may be stale.
 * Check-in photos are always looked up by file name in the current container.
 */
private fun checkinPhotoPath(stored: String): String? {
    val name = stored.substringAfterLast('/')
    if (!stored.contains("/checkin_photos/") || !Regex("^[a-fA-F0-9-]+\\.jpg$").matches(name)) return null
    return documentsPath()?.let { "$it/checkin_photos/$name" }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toBytes(): ByteArray {
    val bytes = ByteArray(length.toInt())
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
    return bytes
}
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned { NSData.create(bytes = it.addressOf(0), length = size.toULong()) }

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
actual object PlatformStorage : SnapshotStorage, PhotoFiles {
    private const val NAME = "adhils-fitness-snapshot.json"
    private fun path(name: String) = (documentsPath() ?: error("App storage is unavailable")) + "/" + name

    private fun read(name: String): StoredSnapshot = try {
        val target = path(name)
        if (!NSFileManager.defaultManager.fileExistsAtPath(target)) StoredSnapshot.Missing
        else NSData.create(contentsOfFile = target)?.let { StoredSnapshot.Text(it.toBytes().decodeToString(throwOnInvalidSequence = true)) }
            ?: StoredSnapshot.Unreadable("the file could not be opened; the phone may be locked")
    } catch (e: Throwable) {
        StoredSnapshot.Unreadable(e.message ?: "unknown error")
    }
    private fun write(name: String, data: NSData) {
        val target = path(name)
        check(data.writeToFile(target, NSDataWritingFileProtectionComplete or NSDataWritingAtomic, null)) {
            "Your changes could not be saved to this phone."
        }
        excludeFromBackup(target)
    }
    private fun copy(from: String, to: String) {
        if (!NSFileManager.defaultManager.fileExistsAtPath(path(from))) return
        write(to, NSData.create(contentsOfFile = path(from)) ?: error("The saved data could not be copied."))
    }

    actual override fun load(): StoredSnapshot = read(NAME)
    actual override fun loadBackup(): StoredSnapshot = read("$NAME.last-good")
    actual override fun save(json: String) = write(NAME, json.encodeToByteArray().toNSData())
    actual override fun keepAsBackup() = copy(NAME, "$NAME.last-good")
    actual override fun setAsideDamaged() = copy(NAME, "$NAME.damaged-${(NSDate().timeIntervalSince1970 * 1000).toLong()}")

    actual override fun readPhoto(path: String): ByteArray? {
        val data = checkinPhotoPath(path)?.let { NSData.create(contentsOfFile = it) } ?: return null
        return if (data.length in 1uL..10_000_000uL) data.toBytes() else null
    }
    actual override fun deletePhoto(path: String): Boolean {
        val target = checkinPhotoPath(path) ?: return false
        val files = NSFileManager.defaultManager
        return !files.fileExistsAtPath(target) || files.removeItemAtPath(target, null)
    }
    override fun removeUnreferenced(keep: Set<String>) {
        val home = (NSFileManager.defaultManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path ?: return
        val files = NSFileManager.defaultManager
        // A set-aside damaged file may still refer to photos, so nothing is tidied while one exists.
        if ((files.contentsOfDirectoryAtPath(home, null) ?: return).any { ".damaged-" in it.toString() }) return
        val names = keep.map { it.substringAfterLast('/') }.toSet()
        files.contentsOfDirectoryAtPath("$home/checkin_photos", null).orEmpty().map { it.toString() }.filter { it !in names }.forEach { name ->
            val path = "$home/checkin_photos/$name"
            val changed = files.attributesOfItemAtPath(path, null)?.get(NSFileModificationDate) as? NSDate ?: return@forEach
            if (changed.timeIntervalSinceNow < -86_400.0) files.removeItemAtPath(path, null)
        }
    }
}

actual object PlatformVideoAsset {
    actual fun hasBundledVideo(fileName: String): Boolean {
        val path = NSBundle.mainBundle.pathForResource(fileName.removeSuffix(".mp4"), "mp4", "videos")
            ?: NSBundle.mainBundle.resourcePath?.let { "$it/videos/$fileName" }
        return path != null && NSFileManager.defaultManager.fileExistsAtPath(path)
    }
}

/** Redraws upright at no more than 2048 pixels, so files stay small and quick to show. */
@OptIn(ExperimentalForeignApi::class)
private fun sensibleSize(image: UIImage): UIImage {
    val (w, h) = image.size.useContents { (width * image.scale) to (height * image.scale) }
    val scale = minOf(1.0, 2048.0 / maxOf(w, h, 1.0))
    platform.UIKit.UIGraphicsBeginImageContextWithOptions(platform.CoreGraphics.CGSizeMake(w * scale, h * scale), true, 1.0)
    image.drawInRect(CGRectMake(0.0, 0.0, w * scale, h * scale))
    val result = platform.UIKit.UIGraphicsGetImageFromCurrentImageContext()
    platform.UIKit.UIGraphicsEndImageContext()
    return result ?: image
}

@OptIn(ExperimentalForeignApi::class)
private class CheckinPhotoDelegate(private val callback: (String?) -> Unit) : platform.darwin.NSObject(),
    UIImagePickerControllerDelegateProtocol, UINavigationControllerDelegateProtocol {
    override fun imagePickerController(picker: UIImagePickerController, didFinishPickingMediaWithInfo: Map<Any?, *>) {
        val image = didFinishPickingMediaWithInfo[UIImagePickerControllerOriginalImage] as? UIImage
        val data = image?.let { UIImageJPEGRepresentation(sensibleSize(it), 0.9) }
        val documents = (NSFileManager.defaultManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path
        val folder = documents?.let { "$it/checkin_photos" }
        if (folder != null) {
            NSFileManager.defaultManager.createDirectoryAtPath(folder, true, null, null)
            excludeFromBackup(folder)
        }
        val path = folder?.let { "$it/${NSUUID().UUIDString}.jpg" }
        val saved = if (data != null && path != null) {
            val ok = data.writeToFile(path, NSDataWritingFileProtectionComplete or NSDataWritingAtomic, null)
            if (ok) excludeFromBackup(path)
            ok
        } else false
        picker.dismissViewControllerAnimated(true, null)
        callback(if (saved) path else null)
        PlatformPhotoPicker.releaseDelegate()
    }
    override fun imagePickerControllerDidCancel(picker: UIImagePickerController) {
        picker.dismissViewControllerAnimated(true, null)
        callback(null)
        PlatformPhotoPicker.releaseDelegate()
    }
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformPhotoPicker {
    private var activeDelegate: CheckinPhotoDelegate? = null
    fun releaseDelegate() { activeDelegate = null }
    private fun show(camera: Boolean, onResult: (String?) -> Unit) {
        val source = if (camera) UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera else UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypePhotoLibrary
        if (!UIImagePickerController.isSourceTypeAvailable(source)) { onResult(null); return }
        val presenter = UIApplication.sharedApplication.keyWindow?.rootViewController
        if (presenter == null) { onResult(null); return }
        val picker = UIImagePickerController()
        val delegate = CheckinPhotoDelegate(onResult)
        activeDelegate = delegate
        picker.sourceType = source
        picker.delegate = delegate
        presenter.presentViewController(picker, true, null)
    }
    actual fun pickPhoto(onResult: (String?) -> Unit) = show(false, onResult)
    actual fun takePhoto(onResult: (String?) -> Unit) = show(true, onResult)
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    // On iOS navigation is controlled through UI screen buttons and swipe gestures
}

/** Apple Health, including what an Apple Watch or Garmin Connect has written there. Read-only. */
actual object PlatformHealth : HealthSource {
    private val store = HKHealthStore()
    actual override val storeName: String = "Apple Health"

    private fun quantity(metric: HealthMetric): HKQuantityType? = when (metric) {
        HealthMetric.STEPS -> HKQuantityTypeIdentifierStepCount
        HealthMetric.ACTIVE_CALORIES -> HKQuantityTypeIdentifierActiveEnergyBurned
        HealthMetric.HEART_RATE -> HKQuantityTypeIdentifierHeartRate
        HealthMetric.RESTING_HEART_RATE -> HKQuantityTypeIdentifierRestingHeartRate
        HealthMetric.SLEEP -> null
    }?.let { HKObjectType.quantityTypeForIdentifier(it) }
    private val sleepType get() = HKObjectType.categoryTypeForIdentifier(HKCategoryTypeIdentifierSleepAnalysis)
    private val perMinute get() = HKUnit.countUnit().unitDividedByUnit(HKUnit.minuteUnit())

    actual override fun request(metrics: Set<HealthMetric>, onResult: (Boolean) -> Unit) {
        val types = metrics.mapNotNull { if (it == HealthMetric.SLEEP) sleepType else quantity(it) }.toSet()
        if (!HKHealthStore.isHealthDataAvailable() || types.size != metrics.size) { onResult(false); return }
        // "success" only means the sheet was handled. Apple doesn't tell apps whether reading was refused.
        store.requestAuthorizationToShareTypes(null, types) { success, _ ->
            dispatch_async(dispatch_get_main_queue()) { onResult(success) }
        }
    }

    private fun date(ms: Long) = NSDate.dateWithTimeIntervalSince1970(ms / 1000.0)
    private fun millis(d: NSDate) = (d.timeIntervalSince1970 * 1000).toLong()

    /** Statistics queries merge overlapping sources such as a phone and a watch. */
    private suspend fun total(metric: HealthMetric, unit: HKUnit, day: Long, from: Long, now: Long): HealthReading? =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val type = quantity(metric)
            if (type == null) { cont.resume(null, null); return@suspendCancellableCoroutine }
            val predicate = HKQuery.predicateForSamplesWithStartDate(date(from), date(now), HKQueryOptionStrictStartDate)
            val query = HKStatisticsQuery(type, predicate, HKStatisticsOptionCumulativeSum or HKStatisticsOptionSeparateBySource) { _, stats, error ->
                val value = if (error == null) stats?.sumQuantity()?.doubleValueForUnit(unit) else null
                val sources = stats?.sources?.mapNotNull { (it as? HKSource)?.name }?.distinct()?.sorted()?.joinToString(", ")?.ifEmpty { null }
                cont.resume(value?.let { HealthReading(metric, day, it, from, now, sources) }, null)
            }
            cont.invokeOnCancellation { store.stopQuery(query) }
            store.executeQuery(query)
        }

    private suspend fun samples(type: HKSampleType?, from: Long, now: Long, limit: ULong): List<HKSample> =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            if (type == null) { cont.resume(emptyList(), null); return@suspendCancellableCoroutine }
            val query = HKSampleQuery(type, HKQuery.predicateForSamplesWithStartDate(date(from), date(now), HKQueryOptionNone), limit,
                listOf(NSSortDescriptor(key = "endDate", ascending = false))) { _, found, error ->
                cont.resume(if (error == null) found.orEmpty().filterIsInstance<HKSample>() else emptyList(), null)
            }
            cont.invokeOnCancellation { store.stopQuery(query) }
            store.executeQuery(query)
        }
    private fun byHand(s: HKSample): Boolean? = (s.metadata?.get(HKMetadataKeyWasUserEntered) as? NSNumber)?.boolValue

    private suspend fun latest(metric: HealthMetric, day: Long, from: Long, now: Long): HealthReading? =
        (samples(quantity(metric), from, now, 1uL).firstOrNull() as? HKQuantitySample)?.let { s ->
            HealthReading(metric, day, s.quantity.doubleValueForUnit(perMinute), millis(s.startDate), millis(s.endDate),
                s.sourceRevision.source.name, s.device?.name, byHand(s))
        }

    /** Uses one source, because adding a watch and a phone app together would count the same night twice. */
    private suspend fun sleep(day: Long, dayStart: Long, now: Long): HealthReading? {
        val night = samples(sleepType, dayStart - 6 * 3_600_000L, now, 0uL).filterIsInstance<HKCategorySample>()
        fun minutes(of: List<HKCategorySample>, vararg values: Long) =
            HealthLog.unionMinutes(of.filter { it.value in values }.map { millis(it.startDate) to millis(it.endDate) })
        // 0 in bed, 1 asleep (unspecified), 2 awake, 3 core, 4 deep, 5 REM. Time in bed is not sleep.
        val best = night.groupBy { it.sourceRevision.source.bundleIdentifier }.values
            .filter { group -> group.any { it.value in longArrayOf(1, 3, 4, 5) } }
            .maxByOrNull { group -> (if (group.any { it.value in longArrayOf(3, 4, 5) }) 10_000 else 0) + (minutes(group, 1, 3, 4, 5) ?: 0) } ?: return null
        val asleep = best.filter { it.value in longArrayOf(1, 3, 4, 5) }
        return HealthReading(HealthMetric.SLEEP, day, minutes(best, 1, 3, 4, 5)?.toDouble(), asleep.minOf { millis(it.startDate) }, asleep.maxOf { millis(it.endDate) },
            best.first().sourceRevision.source.name, best.firstNotNullOfOrNull { it.device?.name }, best.firstNotNullOfOrNull { byHand(it) },
            SleepStages(minutes(best, 2), minutes(best, 3), minutes(best, 4), minutes(best, 5), minutes(best, 1)))
    }

    actual override suspend fun read(metrics: Set<HealthMetric>, epochDay: Long, dayStart: Long, now: Long): List<HealthReading> {
        if (!HKHealthStore.isHealthDataAvailable()) return emptyList()
        return metrics.mapNotNull {
            when (it) {
                HealthMetric.STEPS -> total(it, HKUnit.countUnit(), epochDay, dayStart, now)
                HealthMetric.ACTIVE_CALORIES -> total(it, HKUnit.kilocalorieUnit(), epochDay, dayStart, now)
                HealthMetric.HEART_RATE, HealthMetric.RESTING_HEART_RATE -> latest(it, epochDay, dayStart, now)
                HealthMetric.SLEEP -> sleep(epochDay, dayStart, now)
            }
        }
    }
}

actual object PlatformNotification {
    actual fun checkPermission(onResult: (Boolean) -> Unit) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.getNotificationSettingsWithCompletionHandler { settings ->
            val status = settings?.authorizationStatus
            val granted = status == UNAuthorizationStatusAuthorized ||
                    status == UNAuthorizationStatusProvisional ||
                    status == UNAuthorizationStatusEphemeral
            dispatch_async(dispatch_get_main_queue()) {
                onResult(granted)
            }
        }
    }

    actual fun requestPermission(onResult: (Boolean) -> Unit) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        val options = UNAuthorizationOptionAlert or UNAuthorizationOptionSound or UNAuthorizationOptionBadge
        center.requestAuthorizationWithOptions(options) { granted, _ ->
            dispatch_async(dispatch_get_main_queue()) {
                onResult(granted)
            }
        }
    }

    private val reminderIds = listOf("adhils_workout_reminder") + (1..7).map { "adhils_workout_reminder_$it" }

    actual fun cancelReminder() {
        UNUserNotificationCenter.currentNotificationCenter().removePendingNotificationRequestsWithIdentifiers(reminderIds)
    }

    actual fun setFoodReminders(meals: Set<Int>, water: Set<Int>) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.removePendingNotificationRequestsWithIdentifiers((0 until 6).map { "adhils_meal_$it" } + (0 until 12).map { "adhils_water_$it" })
        fun add(id: String, title: String, body: String, minute: Int) {
            val content = UNMutableNotificationContent().apply { setTitle(title); setBody(body); setSound(UNNotificationSound.defaultSound()) }
            val time = NSDateComponents().apply { setHour((minute / 60).toLong()); setMinute((minute % 60).toLong()) }
            center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier(id, content, UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(time, repeats = true)), null)
        }
        meals.sorted().take(6).forEachIndexed { i, m -> add("adhils_meal_$i", "Meal reminder", "Log your meal while you remember it.", m) }
        water.sorted().take(12).forEachIndexed { i, m -> add("adhils_water_$i", "Water reminder", "Log a glass if you've had one.", m) }
    }

    actual fun setWindDown(minuteOfDay: Int?) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        center.removePendingNotificationRequestsWithIdentifiers(listOf("adhils_wind_down"))
        if (minuteOfDay == null) return
        val content = UNMutableNotificationContent().apply {
            setTitle("Time to wind down")
            setBody("Your evening reminder from ADhils Fitness.")
            setSound(UNNotificationSound.defaultSound())
        }
        val time = NSDateComponents().apply { setHour((minuteOfDay / 60).toLong()); setMinute((minuteOfDay % 60).toLong()) }
        center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier("adhils_wind_down", content,
            UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(time, repeats = true)), null)
    }

    actual fun scheduleReminder(hour: Int, minute: Int, daysOfWeek: Set<Int>) {
        cancelReminder()
        val center = UNUserNotificationCenter.currentNotificationCenter()
        daysOfWeek.filter { it in 1..7 }.forEach { day ->
            val content = UNMutableNotificationContent().apply {
                setTitle("Your suggestion for today is ready")
                setBody("Open ADhils Fitness to review today's workout or rest day.")
                setSound(UNNotificationSound.defaultSound())
            }
            val dateComponents = NSDateComponents().apply {
                // Apple counts from Sunday = 1.
                setWeekday((day % 7 + 1).toLong())
                setHour(hour.toLong())
                setMinute(minute.toLong())
            }
            val trigger = UNCalendarNotificationTrigger.triggerWithDateMatchingComponents(dateComponents, repeats = true)
            center.addNotificationRequest(UNNotificationRequest.requestWithIdentifier("adhils_workout_reminder_$day", content, trigger), null)
        }
    }

    actual fun sendTestNotification(title: String, message: String) {
        val center = UNUserNotificationCenter.currentNotificationCenter()
        val content = UNMutableNotificationContent().apply {
            setTitle(title.ifEmpty { "Your suggestion for today is ready" })
            setBody(message.ifEmpty { "Open ADhils Fitness to review today's workout or rest day." })
            setSound(UNNotificationSound.defaultSound())
        }

        val trigger = UNTimeIntervalNotificationTrigger.triggerWithTimeInterval(1.0, repeats = false)
        val request = UNNotificationRequest.requestWithIdentifier(
            "adhils_test_preview_" + NSDate().timeIntervalSince1970.toLong(),
            content,
            trigger
        )
        center.addNotificationRequest(request, null)
    }

    actual fun openNotificationSettings() {
        val settingsUrl = NSURL.URLWithString(UIApplicationOpenSettingsURLString)
        if (settingsUrl != null && UIApplication.sharedApplication.canOpenURL(settingsUrl)) {
            UIApplication.sharedApplication.openURL(settingsUrl, emptyMap<Any?, Any>(), null)
        }
    }
}

actual object PlatformImageLoader {
    private val SAFE_CACHE_KEY = Regex("^[a-zA-Z0-9_-]{1,80}$")
    private const val MAX_DOWNLOAD_BYTES: ULong = 10_000_000uL

    private fun safeCacheName(raw: String): String? {
        val cleaned = raw.removeSuffix(".jpg").removeSuffix(".gif").removePrefix("physiques/").removePrefix("videos/thumbs/")
        return cleaned.takeIf { SAFE_CACHE_KEY.matches(it) }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun canonicalizePath(path: String): String? =
        NSURL.fileURLWithPath(path).URLByStandardizingPath?.URLByResolvingSymlinksInPath?.path

    @OptIn(ExperimentalForeignApi::class)
    private fun isAllowedLocalFile(fileManager: NSFileManager, candidatePath: String): Boolean {
        val canonical = canonicalizePath(candidatePath) ?: return false
        val docs = (fileManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path?.let(::canonicalizePath)
        val caches = (fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path?.let(::canonicalizePath)
        return (docs != null && canonical.startsWith("$docs/")) || (caches != null && canonical.startsWith("$caches/"))
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    actual suspend fun loadExerciseImage(exerciseId: String, url: String): androidx.compose.ui.graphics.ImageBitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val fileManager = NSFileManager.defaultManager

        // 0. Check direct local file path (e.g. checkin photo or local storage) restricted to app container
        if (exerciseId.startsWith("/") || exerciseId.startsWith("file://")) {
            val cleanPath = exerciseId.removePrefix("file://").let { checkinPhotoPath(it) ?: it }
            val canonical = canonicalizePath(cleanPath)
            if (canonical != null && isAllowedLocalFile(fileManager, canonical) && fileManager.fileExistsAtPath(canonical)) {
                val data = NSData.create(contentsOfFile = canonical)
                if (data != null && data.length in 1uL..MAX_DOWNLOAD_BYTES) {
                    val bytes = ByteArray(data.length.toInt())
                    bytes.usePinned { pinned ->
                        memcpy(pinned.addressOf(0), data.bytes, data.length)
                    }
                    try {
                        return@withContext Image.makeFromEncoded(bytes).toComposeImageBitmap()
                    } catch (_: Throwable) {}
                }
            }
            return@withContext null
        }

        val cleanId = safeCacheName(exerciseId) ?: return@withContext null
        val exIdClean = cleanId.substringBefore("_")
        val frameIdx = if (cleanId.contains("_")) cleanId.substringAfterLast("_") else "0"

        val bundleCandidates = listOfNotNull(
            // Inside videos/thumbs/physiques (bundled within videos resource)
            NSBundle.mainBundle.resourcePath?.let { "$it/videos/thumbs/physiques/$cleanId.jpg" },
            NSBundle.mainBundle.bundlePath.let { "$it/videos/thumbs/physiques/$cleanId.jpg" },
            NSBundle.mainBundle.pathForResource(cleanId, "jpg", "videos/thumbs/physiques"),
            // Inside videos/physiques
            NSBundle.mainBundle.resourcePath?.let { "$it/videos/physiques/$cleanId.jpg" },
            NSBundle.mainBundle.bundlePath.let { "$it/videos/physiques/$cleanId.jpg" },
            NSBundle.mainBundle.pathForResource(cleanId, "jpg", "videos/physiques"),
            // Inside physiques
            NSBundle.mainBundle.resourcePath?.let { "$it/physiques/$cleanId.jpg" },
            NSBundle.mainBundle.bundlePath.let { "$it/physiques/$cleanId.jpg" },
            NSBundle.mainBundle.pathForResource(cleanId, "jpg", "physiques"),
            // Inside videos/thumbs
            NSBundle.mainBundle.resourcePath?.let { "$it/videos/thumbs/$cleanId.jpg" },
            NSBundle.mainBundle.bundlePath.let { "$it/videos/thumbs/$cleanId.jpg" },
            NSBundle.mainBundle.resourcePath?.let { "$it/videos/thumbs/${exIdClean}_$frameIdx.jpg" },
            NSBundle.mainBundle.bundlePath.let { "$it/videos/thumbs/${exIdClean}_$frameIdx.jpg" },
            NSBundle.mainBundle.pathForResource(cleanId, "jpg", "videos/thumbs"),
            NSBundle.mainBundle.pathForResource("${exIdClean}_$frameIdx", "jpg", "videos/thumbs"),
            // Root bundle
            NSBundle.mainBundle.pathForResource(cleanId, "jpg"),
            NSBundle.mainBundle.resourcePath?.let { "$it/$cleanId.jpg" },
            NSBundle.mainBundle.bundlePath.let { "$it/$cleanId.jpg" }
        )
        for (bundlePath in bundleCandidates) {
            if (fileManager.fileExistsAtPath(bundlePath)) {
                val bundleData = NSData.create(contentsOfFile = bundlePath)
                if (bundleData != null && bundleData.length in 1uL..MAX_DOWNLOAD_BYTES) {
                    val bytes = ByteArray(bundleData.length.toInt())
                    bytes.usePinned { pinned ->
                        memcpy(pinned.addressOf(0), bundleData.bytes, bundleData.length)
                    }
                    try {
                        return@withContext Image.makeFromEncoded(bytes).toComposeImageBitmap()
                    } catch (_: Throwable) {}
                }
            }
        }

        val urls = fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val cacheDir = (urls.firstOrNull() as? NSURL)?.URLByAppendingPathComponent("exercise_thumbs")
        if (cacheDir != null && cacheDir.path != null) {
            fileManager.createDirectoryAtPath(cacheDir.path!!, true, null, null)
        }
        val fileUrl = cacheDir?.URLByAppendingPathComponent("$cleanId.jpg")

        // Try reading cached file
        if (fileUrl != null && fileManager.fileExistsAtPath(fileUrl.path ?: "")) {
            val data = NSData.create(contentsOfURL = fileUrl)
            if (data != null && data.length in 1uL..MAX_DOWNLOAD_BYTES) {
                val bytes = ByteArray(data.length.toInt())
                bytes.usePinned { pinned ->
                    memcpy(pinned.addressOf(0), data.bytes, data.length)
                }
                try {
                    return@withContext Image.makeFromEncoded(bytes).toComposeImageBitmap()
                } catch (_: Throwable) {}
            }
        }

        // Fetch over network if valid HTTPS URL
        val targetUrl = if (url.isNotBlank() && url.startsWith("https://")) {
            url
        } else if (cleanId.startsWith("physique_")) {
            "https://raw.githubusercontent.com/ksrdhilip/adhils-fitness/main/videos/thumbs/physiques/$cleanId.jpg"
        } else ""
        if (targetUrl.isNotBlank()) {
            try {
                val nsUrl = NSURL.URLWithString(targetUrl) ?: return@withContext null
                if (nsUrl.scheme != "https") return@withContext null
                val data = NSData.create(contentsOfURL = nsUrl) ?: return@withContext null
                if (data.length !in 1uL..MAX_DOWNLOAD_BYTES) return@withContext null
                if (fileUrl != null) {
                    data.writeToURL(fileUrl, true)
                }
                val bytes = ByteArray(data.length.toInt())
                bytes.usePinned { pinned ->
                    memcpy(pinned.addressOf(0), data.bytes, data.length)
                }
                return@withContext Image.makeFromEncoded(bytes).toComposeImageBitmap()
            } catch (_: Throwable) {}
        }
        null
    }

    @OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
    actual suspend fun loadExerciseAnimation(exerciseId: String, url: String): List<ExerciseAnimationFrame>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        val cleanId = safeCacheName(exerciseId) ?: return@withContext null
        val fileManager = NSFileManager.defaultManager
        val urls = fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val cacheDir = (urls.firstOrNull() as? NSURL)?.URLByAppendingPathComponent("exercise_gifs")
        if (cacheDir != null && cacheDir.path != null) {
            fileManager.createDirectoryAtPath(cacheDir.path!!, true, null, null)
        }
        val fileUrl = cacheDir?.URLByAppendingPathComponent("$cleanId.gif")

        var data: NSData? = null
        if (fileUrl != null && fileManager.fileExistsAtPath(fileUrl.path ?: "")) {
            data = NSData.create(contentsOfURL = fileUrl)
        }
        if (data == null || data.length == 0uL) {
            try {
                val nsUrl = NSURL.URLWithString(url) ?: return@withContext null
                if (nsUrl.scheme != "https") return@withContext null
                val fetched = NSData.create(contentsOfURL = nsUrl) ?: return@withContext null
                if (fetched.length !in 1uL..MAX_DOWNLOAD_BYTES) return@withContext null
                if (fileUrl != null) {
                    fetched.writeToURL(fileUrl, true)
                }
                data = fetched
            } catch (_: Throwable) {
                return@withContext null
            }
        }
        if (data.length !in 1uL..MAX_DOWNLOAD_BYTES) return@withContext null
        val cfData: platform.CoreFoundation.CFDataRef = platform.Foundation.CFBridgingRetain(data)!!.reinterpret()
        val source = CGImageSourceCreateWithData(cfData, null)
        platform.CoreFoundation.CFRelease(cfData)
        if (source == null) return@withContext null

        val count = CGImageSourceGetCount(source).toInt()
        if (count <= 0) {
            platform.CoreFoundation.CFRelease(source)
            return@withContext null
        }

        val result = mutableListOf<ExerciseAnimationFrame>()
        try {
            for (i in 0 until count.coerceAtMost(60)) {
                val cgImage = CGImageSourceCreateImageAtIndex(source, i.toULong(), null) ?: continue
                val uiImage = platform.UIKit.UIImage.imageWithCGImage(cgImage)
                val pngData = platform.UIKit.UIImageJPEGRepresentation(uiImage, 0.85)
                    ?: platform.UIKit.UIImagePNGRepresentation(uiImage)
                if (pngData != null && pngData.length > 0uL) {
                    val bytes = ByteArray(pngData.length.toInt())
                    bytes.usePinned { pinned ->
                        memcpy(pinned.addressOf(0), pngData.bytes, pngData.length)
                    }
                    try {
                        val bitmap = Image.makeFromEncoded(bytes).toComposeImageBitmap()
                        result.add(ExerciseAnimationFrame(bitmap, 100L))
                    } catch (_: Throwable) {}
                }
            }
        } finally {
            platform.CoreFoundation.CFRelease(source)
        }
        if (result.isNotEmpty()) result else null
    }
}

@OptIn(ExperimentalForeignApi::class)
private class IOSCameraPreviewView : UIView(CGRectZero.readValue()) {
    var previewLayer: AVCaptureVideoPreviewLayer? = null

    val skeletonLayer = CAShapeLayer().apply {
        strokeColor = UIColor.colorWithRed(0.0, green = 0.898, blue = 0.608, alpha = 0.95).CGColor // Mint: #00E59B
        fillColor = UIColor.clearColor.CGColor
        lineWidth = 3.5
        lineCap = kCALineCapRound
        lineJoin = kCALineJoinRound
    }

    val jointLayer = CAShapeLayer().apply {
        strokeColor = UIColor.colorWithRed(0.0, green = 0.898, blue = 0.608, alpha = 0.95).CGColor
        fillColor = UIColor.whiteColor.CGColor
        lineWidth = 2.0
    }

    init {
        backgroundColor = UIColor.blackColor
        clipsToBounds = true
        layer.addSublayer(skeletonLayer)
        layer.addSublayer(jointLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        previewLayer?.frame = bounds
        skeletonLayer.frame = bounds
        jointLayer.frame = bounds
        CATransaction.commit()
    }

    fun updateSkeleton(joints: List<com.adhils.fitness.core.Joint>) {
        if (joints.size <= 28) {
            CATransaction.begin()
            CATransaction.setDisableActions(true)
            skeletonLayer.path = null
            jointLayer.path = null
            CATransaction.commit()
            return
        }

        val w = bounds.useContents { size.width }
        val h = bounds.useContents { size.height }
        if (w <= 0.0 || h <= 0.0) return

        // 4:3 native camera aspect ratio (640x480 -> 3:4 portrait = 0.75)
        val rCam = 480.0 / 640.0
        val rScreen = w / h
        val scaledWidth: Double
        val scaledHeight: Double
        val cropX: Double
        val cropY: Double

        if (rScreen < rCam) {
            scaledWidth = h * rCam
            scaledHeight = h
            cropX = (scaledWidth - w) / 2.0
            cropY = 0.0
        } else {
            scaledWidth = w
            scaledHeight = w / rCam
            cropX = 0.0
            cropY = (scaledHeight - h) / 2.0
        }

        fun pt(j: com.adhils.fitness.core.Joint): CValue<CGPoint> {
            val px = j.x.toDouble() * scaledWidth - cropX
            val py = j.y.toDouble() * scaledHeight - cropY
            return CGPointMake(px, py)
        }

        val bonePath = UIBezierPath.bezierPath()
        val edges = listOf(
            11 to 12, // Shoulders
            11 to 13, 13 to 15, // Left Arm
            12 to 14, 14 to 16, // Right Arm
            11 to 23, 12 to 24, // Torso
            23 to 24, // Hips
            23 to 25, 25 to 27, // Left Leg
            24 to 26, 26 to 28  // Right Leg
        )

        for ((a, b) in edges) {
            val ja = joints[a]
            val jb = joints[b]
            if (ja.visibility > 0.25f && jb.visibility > 0.25f) {
                bonePath.moveToPoint(pt(ja))
                bonePath.addLineToPoint(pt(jb))
            }
        }

        val dotPath = UIBezierPath.bezierPath()
        val trackedIndices = listOf(11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)
        val radius = 4.0
        for (idx in trackedIndices) {
            val j = joints[idx]
            if (j.visibility > 0.25f) {
                val p = pt(j)
                val px = p.useContents { x }
                val py = p.useContents { y }
                val circle = UIBezierPath.bezierPathWithOvalInRect(
                    CGRectMake(px - radius, py - radius, radius * 2.0, radius * 2.0)
                )
                dotPath.appendPath(circle)
            }
        }

        CATransaction.begin()
        CATransaction.setDisableActions(true)
        skeletonLayer.path = bonePath.CGPath
        jointLayer.path = dotPath.CGPath
        CATransaction.commit()
    }
}

private const val TRACKING_ENABLED = true

@OptIn(ExperimentalForeignApi::class)
private class IOSCameraManager(
    val onPoseDetected: (List<com.adhils.fitness.core.Joint>, Float) -> Unit
) : platform.darwin.NSObject(), AVCaptureVideoDataOutputSampleBufferDelegateProtocol {

    val previewView = IOSCameraPreviewView()
    private val captureSession = AVCaptureSession()
    private val videoDataOutput = AVCaptureVideoDataOutput()

    // 3 Decoupled Queues (Production Architecture):
    // 1. sessionQueue: Camera hardware configuration & start/stop running
    private val sessionQueue = dispatch_queue_create("com.adhils.fitness.session_queue", null)
    // 2. cameraQueue: High-speed frame delivery delegate queue (returns in < 0.1ms)
    private val cameraQueue = dispatch_queue_create("com.adhils.fitness.camera_queue", null)
    // 3. visionQueue: Dedicated serial queue for Vision inference on Neural Engine
    private val visionQueue = dispatch_queue_create("com.adhils.fitness.vision_queue", null)

    private var previewLayer: AVCaptureVideoPreviewLayer? = null
    private var currentInput: AVCaptureDeviceInput? = null
    private var isFrontCamera: Boolean = true

    // Persistent Vision sequence request handler (Apple best practice for video stream)
    private val sequenceHandler = VNSequenceRequestHandler()
    private val bodyPoseRequest = VNDetectHumanBodyPoseRequest()

    // Thread-safe buffer drop flag (zero-latency adaptive pipeline)
    @kotlin.concurrent.Volatile
    private var isProcessingFrame: Boolean = false

    // Temporal smoothing cache
    private var previousJoints: List<com.adhils.fitness.core.Joint>? = null

    init {
        // Use 640x480 VGA (exact same lightweight resolution used by Android CameraX)
        // Eliminates memory bandwidth bottleneck and runs Vision in ~4ms on Apple Neural Engine
        if (captureSession.canSetSessionPreset(AVCaptureSessionPreset640x480)) {
            captureSession.sessionPreset = AVCaptureSessionPreset640x480
        } else if (captureSession.canSetSessionPreset(AVCaptureSessionPreset1280x720)) {
            captureSession.sessionPreset = AVCaptureSessionPreset1280x720
        } else if (captureSession.canSetSessionPreset(AVCaptureSessionPresetHigh)) {
            captureSession.sessionPreset = AVCaptureSessionPresetHigh
        }

        val layer = AVCaptureVideoPreviewLayer.layerWithSession(captureSession).apply {
            videoGravity = AVLayerVideoGravityResizeAspectFill
        }
        previewLayer = layer
        previewView.previewLayer = layer
        // Insert camera preview below the hardware-accelerated skeleton overlay layers
        previewView.layer.insertSublayer(layer, atIndex = 0u)

        if (TRACKING_ENABLED) {
            videoDataOutput.alwaysDiscardsLateVideoFrames = true
            videoDataOutput.setSampleBufferDelegate(this, cameraQueue)
            if (captureSession.canAddOutput(videoDataOutput)) {
                captureSession.addOutput(videoDataOutput)
            }
        }
    }

    fun configure(isFront: Boolean) {
        isFrontCamera = isFront
        dispatch_async(sessionQueue) {
            try {
                val position = if (isFront) AVCaptureDevicePositionFront else AVCaptureDevicePositionBack
                val device = AVCaptureDeviceDiscoverySession.discoverySessionWithDeviceTypes(
                    deviceTypes = listOf(
                        AVCaptureDeviceTypeBuiltInWideAngleCamera,
                        AVCaptureDeviceTypeBuiltInTrueDepthCamera
                    ),
                    mediaType = AVMediaTypeVideo,
                    position = position
                ).devices.firstOrNull() as? AVCaptureDevice
                    ?: AVCaptureDevice.defaultDeviceWithDeviceType(
                        deviceType = AVCaptureDeviceTypeBuiltInWideAngleCamera,
                        mediaType = AVMediaTypeVideo,
                        position = position
                    )
                    ?: AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)
                    ?: return@dispatch_async

                captureSession.beginConfiguration()
                try {
                    currentInput?.let { captureSession.removeInput(it) }
                    val input = AVCaptureDeviceInput.deviceInputWithDevice(device, null) as? AVCaptureDeviceInput
                    if (input != null && captureSession.canAddInput(input)) {
                        captureSession.addInput(input)
                        currentInput = input
                    }
                } finally {
                    captureSession.commitConfiguration()
                }

                // Configure preview layer orientation on the main queue
                dispatch_async(dispatch_get_main_queue()) {
                    val prevConn = previewLayer?.connection
                    if (prevConn != null && prevConn.isVideoOrientationSupported()) {
                        prevConn.videoOrientation = AVCaptureVideoOrientationPortrait
                    }
                }
            } catch (_: Throwable) {}
        }
    }

    fun start() {
        dispatch_async(sessionQueue) {
            try {
                if (!captureSession.running) {
                    captureSession.startRunning()
                }
            } catch (_: Throwable) {}
        }
    }

    fun stop() {
        dispatch_async(sessionQueue) {
            try {
                if (captureSession.running) {
                    captureSession.stopRunning()
                }
            } catch (_: Throwable) {}
        }
        dispatch_async(dispatch_get_main_queue()) {
            previewView.updateSkeleton(emptyList())
        }
    }

    override fun captureOutput(
        output: AVCaptureOutput,
        didOutputSampleBuffer: CMSampleBufferRef?,
        fromConnection: AVCaptureConnection
    ) {
        if (!TRACKING_ENABLED || didOutputSampleBuffer == null) return

        // Drop incoming frames immediately while inference is running (zero-latency adaptive pipeline)
        if (isProcessingFrame) return

        val pixelBuffer = CMSampleBufferGetImageBuffer(didOutputSampleBuffer) ?: return

        isProcessingFrame = true
        platform.CoreVideo.CVPixelBufferRetain(pixelBuffer)

        val front = isFrontCamera
        dispatch_async(visionQueue) {
            try {
                processVisionFrame(pixelBuffer, front)
            } finally {
                platform.CoreVideo.CVPixelBufferRelease(pixelBuffer)
                isProcessingFrame = false
            }
        }
    }

    private fun processVisionFrame(pixelBuffer: CVImageBufferRef, isFront: Boolean) {
        try {
            val bufW = CVPixelBufferGetWidth(pixelBuffer).toDouble()
            val bufH = CVPixelBufferGetHeight(pixelBuffer).toDouble()

            // Pass native sensor orientation as zero-cost metadata directly to Vision:
            // Native sensor is landscape (bufW > bufH):
            // Back camera in portrait = 6u (kCGImagePropertyOrientationRight)
            // Front camera in portrait = 5u (kCGImagePropertyOrientationLeftMirrored)
            val orientation: UInt = if (bufW <= bufH) {
                1u // Upright
            } else {
                if (isFront) 5u else 6u
            }

            // Portrait analysis swaps the sides of a landscape sensor buffer.
            val uprightRatio = (minOf(bufW, bufH) / maxOf(bufW, bufH)).toFloat()

            val success = sequenceHandler.performRequests(
                requests = listOf(bodyPoseRequest),
                onCVPixelBuffer = pixelBuffer,
                orientation = orientation,
                error = null
            )
            if (!success) {
                dispatch_async(dispatch_get_main_queue()) {
                    previewView.updateSkeleton(emptyList())
                    onPoseDetected(emptyList(), 1f)
                }
                return
            }

            val observation = bodyPoseRequest.results?.firstOrNull() as? VNHumanBodyPoseObservation
            if (observation != null) {
                val joints = MutableList(33) { com.adhils.fitness.core.Joint(0f, 0f, 0f) }
                val prevList = previousJoints

                fun addJoint(name: VNHumanBodyPoseObservationJointName, index: Int) {
                    try {
                        val pt = observation.recognizedPointForJointName(name, null)
                        if (pt != null && pt.confidence > 0.15f) {
                            val targetX = pt.x.toFloat()
                            val targetY = (1.0 - pt.y).toFloat()
                            val confidence = pt.confidence.toFloat()

                            // Responsive EMA smoothing: 80% new position, 20% previous position
                            val prev = prevList?.getOrNull(index)
                            val finalX = if (prev != null && prev.visibility > 0.15f) prev.x * 0.2f + targetX * 0.8f else targetX
                            val finalY = if (prev != null && prev.visibility > 0.15f) prev.y * 0.2f + targetY * 0.8f else targetY

                            joints[index] = com.adhils.fitness.core.Joint(finalX, finalY, confidence)
                        }
                    } catch (_: Throwable) {}
                }

                addJoint(VNHumanBodyPoseObservationJointNameNose, 0)
                addJoint(VNHumanBodyPoseObservationJointNameLeftEye, 2)
                addJoint(VNHumanBodyPoseObservationJointNameRightEye, 5)
                addJoint(VNHumanBodyPoseObservationJointNameLeftEar, 7)
                addJoint(VNHumanBodyPoseObservationJointNameRightEar, 8)
                addJoint(VNHumanBodyPoseObservationJointNameLeftShoulder, 11)
                addJoint(VNHumanBodyPoseObservationJointNameRightShoulder, 12)
                addJoint(VNHumanBodyPoseObservationJointNameLeftElbow, 13)
                addJoint(VNHumanBodyPoseObservationJointNameRightElbow, 14)
                addJoint(VNHumanBodyPoseObservationJointNameLeftWrist, 15)
                addJoint(VNHumanBodyPoseObservationJointNameRightWrist, 16)
                addJoint(VNHumanBodyPoseObservationJointNameLeftHip, 23)
                addJoint(VNHumanBodyPoseObservationJointNameRightHip, 24)
                addJoint(VNHumanBodyPoseObservationJointNameLeftKnee, 25)
                addJoint(VNHumanBodyPoseObservationJointNameRightKnee, 26)
                addJoint(VNHumanBodyPoseObservationJointNameLeftAnkle, 27)
                addJoint(VNHumanBodyPoseObservationJointNameRightAnkle, 28)

                previousJoints = joints
                dispatch_async(dispatch_get_main_queue()) {
                    previewView.updateSkeleton(joints)
                    onPoseDetected(joints, uprightRatio)
                }
            } else {
                previousJoints = null
                dispatch_async(dispatch_get_main_queue()) {
                    previewView.updateSkeleton(emptyList())
                    onPoseDetected(emptyList(), 1f)
                }
            }
        } catch (_: Throwable) {
            dispatch_async(dispatch_get_main_queue()) {
                previewView.updateSkeleton(emptyList())
                onPoseDetected(emptyList(), 1f)
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun PlatformCameraPreview(
    modifier: Modifier,
    isFrontCamera: Boolean,
    onPermissionGranted: (Boolean) -> Unit,
    onPoseDetected: (List<com.adhils.fitness.core.Joint>, Float) -> Unit
) {
    var hasPermission by remember { mutableStateOf(false) }
    var checkedPermission by remember { mutableStateOf(false) }
    var isSimulator by remember { mutableStateOf(false) }

    val currentOnPoseDetected by rememberUpdatedState(onPoseDetected)
    val manager = remember {
        IOSCameraManager { joints, ratio ->
            currentOnPoseDetected(joints, ratio)
        }
    }

    LaunchedEffect(Unit) {
        val hasCameraHardware = AVCaptureDeviceDiscoverySession.discoverySessionWithDeviceTypes(
            deviceTypes = listOf(AVCaptureDeviceTypeBuiltInWideAngleCamera),
            mediaType = AVMediaTypeVideo,
            position = AVCaptureDevicePositionUnspecified
        ).devices.isNotEmpty()

        if (!hasCameraHardware) {
            isSimulator = true
            hasPermission = true
            checkedPermission = true
            onPermissionGranted(true)
            return@LaunchedEffect
        }

        val status = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)
        if (status == AVAuthorizationStatusAuthorized) {
            hasPermission = true
            checkedPermission = true
            onPermissionGranted(true)
        } else if (status == AVAuthorizationStatusNotDetermined) {
            AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted ->
                dispatch_async(dispatch_get_main_queue()) {
                    hasPermission = granted
                    checkedPermission = true
                    onPermissionGranted(granted)
                }
            }
        } else {
            hasPermission = false
            checkedPermission = true
            onPermissionGranted(false)
        }
    }

    LaunchedEffect(isFrontCamera, hasPermission, isSimulator) {
        if (hasPermission && !isSimulator) {
            manager.configure(isFrontCamera)
            manager.start()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            manager.stop()
        }
    }

    when {
        isSimulator -> {
            Box(
                modifier = modifier.background(Color(0xFF141416)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "📷 Simulator Viewfinder · Real AVFoundation active on physical device",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF8E8E93),
                    textAlign = TextAlign.Center
                )
            }
        }
        !hasPermission && checkedPermission -> {
            Box(
                modifier = modifier.background(Color(0xFF1C1D24)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = "📷 Camera Access Required",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "ADhils Fitness requires camera access to track your body posture and count reps in real time.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF8E8E93),
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = {
                            val url = NSURL.URLWithString(UIApplicationOpenSettingsURLString)
                            if (url != null && UIApplication.sharedApplication.canOpenURL(url)) {
                                UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>(), null)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF2D55))
                    ) {
                        Text("Enable in Settings")
                    }
                }
            }
        }
        hasPermission -> {
            UIKitView(
                factory = { manager.previewView },
                modifier = modifier,
                background = Color.Black
            )
        }
        else -> {
            Box(modifier = modifier.background(Color(0xFF141416)))
        }
    }
}

actual val isNativeCameraOverlaySupported: Boolean = true

actual object PlatformScreen {
    actual fun setKeepScreenOn(enabled: Boolean) {
        dispatch_async(dispatch_get_main_queue()) {
            UIApplication.sharedApplication.idleTimerDisabled = enabled
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun PlatformWebView(
    url: String,
    modifier: Modifier,
    onUrlChange: ((String) -> Unit)?
) {
    UIKitView(
        factory = {
            val config = WKWebViewConfiguration().apply {
                allowsInlineMediaPlayback = true
            }
            WKWebView(frame = platform.CoreGraphics.CGRectZero.readValue(), configuration = config).apply {
                val nsUrl = NSURL.URLWithString(url)
                if (nsUrl != null && nsUrl.scheme == "https") {
                    loadRequest(NSURLRequest.requestWithURL(nsUrl))
                }
            }
        },
        update = { webView ->
            val nsUrl = NSURL.URLWithString(url)
            if (nsUrl != null && nsUrl.scheme == "https" && webView.URL?.absoluteString != url) {
                webView.loadRequest(NSURLRequest.requestWithURL(nsUrl))
            }
        },
        modifier = modifier
    )
}

@OptIn(ExperimentalForeignApi::class)
private class IOSLoopingVideoView : UIView(frame = platform.CoreGraphics.CGRectZero.readValue()) {
    private var queuePlayer: AVQueuePlayer? = null
    private var playerLooper: AVPlayerLooper? = null
    private val playerLayer = AVPlayerLayer()
    private var loadedUrl: String? = null
    private var isPlayingState: Boolean = true
    private var playbackSpeed: Float = 1.0f

    init {
        backgroundColor = UIColor.colorWithRed(0.078, green = 0.082, blue = 0.110, alpha = 1.0)
        clipsToBounds = true
        playerLayer.videoGravity = AVLayerVideoGravityResizeAspect
        layer.addSublayer(playerLayer)
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        playerLayer.frame = bounds
        CATransaction.commit()
    }

    fun setVideoSource(url: String, isPlaying: Boolean, speed: Float) {
        isPlayingState = isPlaying
        playbackSpeed = speed

        if (loadedUrl == url && queuePlayer != null) {
            updatePlayback()
            return
        }
        loadedUrl = url

        // Clean up previous player
        queuePlayer?.pause()
        queuePlayer?.removeAllItems()
        playerLooper = null
        queuePlayer = null
        playerLayer.player = null

        val resolvedUrl = resolveVideoUrl(url)
        val playerItem = AVPlayerItem(uRL = resolvedUrl)
        val newPlayer = AVQueuePlayer(playerItem = playerItem)
        newPlayer.muted = true
        playerLayer.player = newPlayer
        playerLooper = AVPlayerLooper.playerLooperWithPlayer(newPlayer, playerItem)
        queuePlayer = newPlayer

        updatePlayback()
    }

    private fun updatePlayback() {
        val player = queuePlayer ?: return
        if (isPlayingState) {
            player.play()
            player.rate = playbackSpeed
        } else {
            player.pause()
        }
    }

    fun cleanup() {
        queuePlayer?.pause()
        queuePlayer?.removeAllItems()
        playerLooper = null
        queuePlayer = null
        playerLayer.player = null
        loadedUrl = null
    }

    private fun resolveVideoUrl(rawUrl: String): NSURL {
        val fileManager = NSFileManager.defaultManager
        val rawFilename = rawUrl.substringAfterLast("/").substringBefore("?")
        val filename = rawFilename.takeIf { Regex("^[a-zA-Z0-9._-]{1,80}$").matches(it) } ?: "press.mp4"
        val baseName = filename.removeSuffix(".mp4")

        val cacheUrls = fileManager.URLsForDirectory(NSCachesDirectory, NSUserDomainMask)
        val cacheRoot = (cacheUrls.firstOrNull() as? NSURL)?.path
        val docUrls = fileManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask)
        val docRoot = (docUrls.firstOrNull() as? NSURL)?.path

        // 1. Direct local file path (restricted to app bundle, documents, or caches)
        if (rawUrl.startsWith("/") || rawUrl.startsWith("file://")) {
            val clean = rawUrl.removePrefix("file://")
            val canonical = NSURL.fileURLWithPath(clean).URLByStandardizingPath?.URLByResolvingSymlinksInPath?.path
            val bundleRoot = NSBundle.mainBundle.bundlePath
            if (canonical != null && (
                canonical.startsWith("$bundleRoot/") ||
                (cacheRoot != null && canonical.startsWith("$cacheRoot/")) ||
                (docRoot != null && canonical.startsWith("$docRoot/"))
            )) {
                return NSURL.fileURLWithPath(canonical)
            }
            return NSURL()
        }

        val cacheDir = cacheRoot?.let { "$it/exercise_videos" }

        // 2. Check main app bundle (embedded inside iOS app target for 100% offline playback)
        val bundlePath = NSBundle.mainBundle.pathForResource(baseName, "mp4")
            ?: NSBundle.mainBundle.pathForResource(baseName, "mp4", "videos")
            ?: NSBundle.mainBundle.resourcePath?.let { "$it/videos/$filename" }
            ?: NSBundle.mainBundle.resourcePath?.let { "$it/$filename" }
        if (bundlePath != null && fileManager.fileExistsAtPath(bundlePath)) {
            if (cacheDir != null && fileManager.fileExistsAtPath("$cacheDir/$filename")) {
                try { fileManager.removeItemAtPath("$cacheDir/$filename", null) } catch (_: Throwable) {}
            }
            return NSURL.fileURLWithPath(bundlePath)
        }

        // 3. Check local app cache: Caches/exercise_videos/$filename
        if (cacheDir != null) {
            val cachedFilePath = "$cacheDir/$filename"
            if (fileManager.fileExistsAtPath(cachedFilePath)) {
                return NSURL.fileURLWithPath(cachedFilePath)
            }

            // Not yet cached on device: trigger background download to cache for next time (HTTPS only, bounded size)
            val remoteUrl = NSURL.URLWithString(rawUrl)
            if (remoteUrl != null && remoteUrl.scheme == "https") {
                dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
                    try {
                        fileManager.createDirectoryAtPath(cacheDir, withIntermediateDirectories = true, attributes = null, error = null)
                        val data = NSData.dataWithContentsOfURL(remoteUrl)
                        if (data != null && data.length in 1uL..25_000_000uL) {
                            data.writeToFile(cachedFilePath, atomically = true)
                        }
                    } catch (_: Throwable) {}
                }
                return remoteUrl
            }
        }

        val parsed = NSURL.URLWithString(rawUrl)
        return if (parsed != null && parsed.scheme == "https") parsed else NSURL()
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun PlatformVideoPlayer(
    videoUrl: String,
    modifier: Modifier,
    isPlaying: Boolean,
    speed: Float,
    contentDescription: String?
) {
    UIKitView(
        factory = {
            IOSLoopingVideoView().apply {
                setVideoSource(videoUrl, isPlaying, speed)
            }
        },
        update = { view ->
            view.setVideoSource(videoUrl, isPlaying, speed)
        },
        onRelease = { view ->
            view.cleanup()
        },
        modifier = modifier
    )
}

actual object PlatformNetwork : NetworkInfo {
    // Written on the main queue only.
    private var connected = false
    private var expensive: Boolean? = null
    private var listener: (() -> Unit)? = null
    private val monitor by lazy {
        platform.Network.nw_path_monitor_create().also { m ->
            platform.Network.nw_path_monitor_set_queue(m, dispatch_get_main_queue())
            platform.Network.nw_path_monitor_set_update_handler(m) { path ->
                val now = platform.Network.nw_path_get_status(path) == platform.Network.nw_path_status_satisfied
                expensive = if (now) platform.Network.nw_path_is_expensive(path) || platform.Network.nw_path_is_constrained(path) else null
                val came = now && !connected
                connected = now
                if (came) listener?.invoke()
            }
            platform.Network.nw_path_monitor_start(m)
        }
    }
    actual override fun metered(): Boolean? { monitor; return expensive }
    actual override fun onConnected(callback: () -> Unit) { listener = callback; monitor }
}

/** Reads the code from one photo with Apple's own detector. The photo is deleted straight away. */
@OptIn(ExperimentalForeignApi::class)
actual object PlatformBarcodeScanner {
    actual val available: Boolean get() = UIImagePickerController.isSourceTypeAvailable(UIImagePickerControllerSourceType.UIImagePickerControllerSourceTypeCamera)
    actual fun scan(onResult: (String?) -> Unit) = PlatformPhotoPicker.takePhoto { path ->
        if (path == null) onResult(null) else dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            val code = runCatching {
                val data = PlatformStorage.readPhoto(path)!!.toNSData()
                val request = VNDetectBarcodesRequest()
                VNImageRequestHandler(data, emptyMap<Any?, Any>()).performRequests(listOf(request), null)
                request.results.orEmpty().firstNotNullOfOrNull { (it as? VNBarcodeObservation)?.payloadStringValue?.let(PackagedFood::barcode) }
            }.getOrNull()
            PlatformStorage.deletePhoto(path)
            dispatch_async(dispatch_get_main_queue()) { onResult(code ?: "") }
        }
    }
}

/** Refuses redirects, so an access code or request body is never passed on to another address. Android does the same. */
private class NoRedirects : platform.darwin.NSObject(), NSURLSessionTaskDelegateProtocol {
    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, willPerformHTTPRedirection: NSHTTPURLResponse, newRequest: NSURLRequest, completionHandler: (NSURLRequest?) -> Unit) = completionHandler(null)
}

@OptIn(ExperimentalForeignApi::class)
actual object PlatformBackendClient : BackendTransport, AiCredentials {
    private val session by lazy { NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.ephemeralSessionConfiguration, NoRedirects(), null) }
    actual val defaultHostUrl: String = "http://127.0.0.1:8000"

    private fun secretPath(name: String = "backend-credential"): String {
        val documents = (NSFileManager.defaultManager.URLsForDirectory(NSDocumentDirectory, NSUserDomainMask).firstOrNull() as? NSURL)?.path
            ?: error("Documents directory unavailable")
        return "$documents/$name"
    }

    private fun secret(name: String = "backend-credential"): String? {
        val data = NSData.create(contentsOfFile = secretPath(name)) ?: return null
        if (data.length == 0uL) return null
        val bytes = ByteArray(data.length.toInt())
        bytes.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
        return bytes.decodeToString()
    }

    actual fun hasApiKey(): Boolean = !secret().isNullOrBlank()

    /** One file per address, so a code is only ever read back for the service it was entered for. */
    private fun aiName(origin: String) = "ai-credential-" + com.adhils.fitness.core.Sha256.hash(origin.encodeToByteArray()).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }.take(32)
    actual override fun aiToken(origin: String): String? = secret(aiName(origin))
    actual override fun saveAiToken(origin: String, value: String) {
        require(value.isEmpty() || (value.length in 16..512 && value.all { it.code in 33..126 })) { "That doesn't look like an access code." }
        save(aiName(origin), value)
    }
    actual fun saveApiKey(value: String) {
        require(value.isBlank() || value.length >= 32) { "Backend key must be at least 32 characters" }
        save("backend-credential", value)
    }
    private fun save(name: String, value: String) {
        val path = secretPath(name)
        if (value.isBlank()) {
            NSFileManager.defaultManager.removeItemAtPath(path, null)
            return
        }
        val data = NSString.create(string = value).dataUsingEncoding(NSUTF8StringEncoding)
            ?: error("Could not encode backend key")
        check(data.writeToFile(path, NSDataWritingFileProtectionComplete or NSDataWritingAtomic, null)) {
            "Could not save backend key"
        }
        excludeFromBackup(path)
    }

    actual override fun apiKey(): String? = secret()

    actual override suspend fun post(url: String, contentType: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int): HttpReply? =
        send(url, headers + ("Content-Type" to contentType), body, timeoutMs)
    actual override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpReply? = send(url, headers, null, timeoutMs)

    private suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?, timeoutMs: Int): HttpReply? =
        kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val nsUrl = NSURL.URLWithString(url)
            if (nsUrl == null) {
                cont.resume(null, null)
                return@suspendCancellableCoroutine
            }
            val request = NSMutableURLRequest.requestWithURL(nsUrl).apply {
                setHTTPMethod(if (body == null) "GET" else "POST")
                setTimeoutInterval(timeoutMs / 1000.0)
                headers.forEach { (name, value) -> setValue(value, forHTTPHeaderField = name) }
                if (body != null) setHTTPBody(body.toNSData())
            }
            val task = session.dataTaskWithRequest(request) { data, response, _ ->
                val status = (response as? NSHTTPURLResponse)?.statusCode?.toInt()
                val reply = if (status == null || (data?.length ?: 0uL) > 16_000_000uL) null
                    else HttpReply(status, data?.toBytes() ?: ByteArray(0))
                cont.resume(reply, null)
            }
            cont.invokeOnCancellation { task.cancel() }
            task.resume()
        }
}
