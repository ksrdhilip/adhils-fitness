package com.adhils.fitness

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.util.UUID
import androidx.core.content.FileProvider
import androidx.health.connect.client.PermissionController

class MainActivity : ComponentActivity() {
    // Outlives screen recreation. A second copy could save older data over newer sets.
    private val vm: FitnessViewModel by viewModels()
    private var healthPermissionResult: (() -> Unit)? = null
    private val requestHealthPermissions = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        healthPermissionResult?.invoke()
        healthPermissionResult = null
    }
    private var notificationPermissionResult: ((Boolean) -> Unit)? = null
    private val requestNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationPermissionResult?.invoke(AndroidWorkoutNotificationManager.hasNotificationPermission(applicationContext))
        notificationPermissionResult = null
    }
    private var barcodeResult: ((String?) -> Unit)? = null
    private val scanBarcode = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { found -> barcodeResult?.invoke(found.contents); barcodeResult = null }
    private var photoResult: ((String?) -> Unit)? = null
    private var pendingCameraFile: File? = null
    /** Gives the photo to whoever asked. After Android rebuilt the screen only a food photo's owner is still known. */
    private fun wanted() = photoResult != null || vm.foodPhotoFor != null
    private fun deliver(path: String?) {
        val waiting = photoResult; val profile = vm.foodPhotoFor
        photoResult = null
        if (waiting != null) waiting(path) else if (profile != null) { vm.foodPhotoFor = null; if (path != null) vm.addFoodPhoto(profile, path) }
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val path = runCatching {
            // Without anyone waiting nothing would refer to the copy.
            if (uri == null || !wanted()) return@runCatching null
            val file = File(filesDir, "checkin_photos/${UUID.randomUUID()}.jpg")
            file.parentFile?.mkdirs()
            AndroidLocalCrypto.writeEncryptedFile(file, PhotoImport.jpeg { contentResolver.openInputStream(uri) } ?: return@runCatching null)
            file.absolutePath
        }.getOrNull()
        if (path == null && uri != null) vm.error.value = "That picture couldn't be opened."
        deliver(path)
    }
    private val requestCameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) openCamera() else {
            vm.error.value = "Allow camera access for ADhils Fitness in your phone's settings, or choose a photo from your library."
            deliver(null)
        }
    }
    private fun openCamera() {
        val file = File(filesDir, "checkin_photos/$CAPTURE_PREFIX${UUID.randomUUID()}.jpg")
        file.parentFile?.mkdirs()
        pendingCameraFile = file
        runCatching { takePhoto.launch(FileProvider.getUriForFile(this, "$packageName.fileprovider", file)) }.onFailure {
            pendingCameraFile = null
            vm.error.value = "No camera app could be opened."
            deliver(null)
        }
    }
    private val takePhoto: androidx.activity.result.ActivityResultLauncher<android.net.Uri> = registerForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val capture = pendingCameraFile
        val path = runCatching {
            val taken = capture?.takeIf { saved && wanted() && it.isFile && it.length() > 0 } ?: return@runCatching null
            val file = File(taken.parentFile, taken.name.removePrefix(CAPTURE_PREFIX))
            AndroidLocalCrypto.writeEncryptedFile(file, PhotoImport.jpeg { taken.inputStream() } ?: return@runCatching null)
            file.absolutePath
        }.getOrNull()
        // The camera app wrote this one unencrypted.
        capture?.delete()
        pendingCameraFile = null
        deliver(path)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingCameraFile = savedInstanceState?.getString("capture")?.let(::File)
        savedFoodPhotoFor = savedInstanceState?.getString("food_photo_for")
        // On a normal launch no camera is open, so any capture still here was abandoned.
        if (savedInstanceState == null) File(filesDir, "checkin_photos").listFiles { f -> f.name.startsWith(CAPTURE_PREFIX) }?.forEach { it.delete() }
        PlatformStorage.appContext = applicationContext
        PlatformHealth.delegate = HealthConnectReader(applicationContext) { permissions, onDone ->
            healthPermissionResult = onDone
            requestHealthPermissions.launch(permissions)
        }
        // Only once storage is ready, because this creates the view model.
        savedFoodPhotoFor?.let { if (vm.foodPhotoFor == null) vm.foodPhotoFor = it }
        PlatformPhotoPicker.onPick = { callback -> photoResult = callback; pickPhoto.launch("image/*") }
        PlatformPhotoPicker.onTake = { callback ->
            photoResult = callback
            // The app declares the camera permission, so Android refuses to open the camera app without it.
            if (checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED) openCamera()
            else requestCameraPermission.launch(android.Manifest.permission.CAMERA)
        }
        AndroidWorkoutNotificationManager.createNotificationChannel(applicationContext)

        PlatformNotification.onCheckPermission = { callback ->
            callback(AndroidWorkoutNotificationManager.hasNotificationPermission(applicationContext))
        }
        PlatformNotification.onRequestPermission = { callback ->
            val granted = AndroidWorkoutNotificationManager.hasNotificationPermission(applicationContext)
            if (granted || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) callback(granted)
            else {
                notificationPermissionResult = callback
                requestNotificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        PlatformNotification.onScheduleReminder = { hour, minute, days ->
            AndroidWorkoutNotificationManager.saveReminder(applicationContext, hour, minute, days)
        }
        PlatformNotification.onCancelReminder = { AndroidWorkoutNotificationManager.clearReminder(applicationContext) }
        PlatformNotification.onSetWindDown = { AndroidWorkoutNotificationManager.setWindDown(applicationContext, it) }
        PlatformNotification.onSetFoodReminders = { meals, water -> AndroidWorkoutNotificationManager.setFoodReminders(applicationContext, meals, water) }
        PlatformBarcodeScanner.onScan = { callback ->
            barcodeResult = callback
            scanBarcode.launch(com.journeyapps.barcodescanner.ScanOptions().setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.PRODUCT_CODE_TYPES).setPrompt("Point the camera at the product's barcode").setBeepEnabled(false).setOrientationLocked(false))
        }
        PlatformNotification.onSendTestNotification = { title, message ->
            AndroidWorkoutNotificationManager.sendWorkoutPreviewNotification(
                context = applicationContext,
                title = title,
                message = message
            )
        }
        PlatformNotification.onOpenSettings = {
            AndroidWorkoutNotificationManager.openNotificationSettings(applicationContext)
        }

        PlatformScreen.onSetKeepScreenOn = { enabled ->
            runOnUiThread {
                if (enabled) {
                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        PlatformCameraBridge.onRenderCameraPreview = { modifier, isFront, onPerm, onPose ->
            AndroidCameraPreview(modifier, isFront, onPerm, onPose)
        }

        enableEdgeToEdge()
        setContent {
            FitnessApp(vm)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingCameraFile?.let { outState.putString("capture", it.path) }
        vm.foodPhotoFor?.let { outState.putString("food_photo_for", it) }
    }

    private var savedFoodPhotoFor: String? = null

    private companion object { const val CAPTURE_PREFIX = "capture-" }
}
