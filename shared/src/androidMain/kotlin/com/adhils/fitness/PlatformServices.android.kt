package com.adhils.fitness

import android.content.Context
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import com.adhils.fitness.core.HealthMetric
import com.adhils.fitness.core.HealthReading
import com.adhils.fitness.core.SnapshotStorage
import com.adhils.fitness.core.StoredSnapshot
import java.io.File

actual object PlatformSound {
    private var toneGenerator: ToneGenerator? = null

    private fun getToneGen(): ToneGenerator? {
        if (toneGenerator == null) {
            try {
                toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 95)
            } catch (_: Exception) {}
        }
        return toneGenerator
    }

    actual fun playCountdownBeep() {
        try {
            getToneGen()?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
        } catch (_: Exception) {}
    }

    actual fun playTimerFinishedChime() {
        try {
            getToneGen()?.startTone(ToneGenerator.TONE_PROP_BEEP2, 350)
        } catch (_: Exception) {}
    }
}

object AndroidLocalCrypto {
    private val MAGIC = "ADHLENC1".toByteArray(Charsets.UTF_8)
    private const val KEY_ALIAS = "adhils-local-storage-key"

    private fun getOrCreateKey(): javax.crypto.SecretKey? = runCatching {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? javax.crypto.SecretKey)
            ?: javax.crypto.KeyGenerator.getInstance(
                android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
                "AndroidKeyStore"
            ).apply {
                init(
                    android.security.keystore.KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                            android.security.keystore.KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build()
                )
            }.generateKey()
    }.getOrNull()

    /** Throws when the Keystore can't encrypt. Private data is never written unencrypted instead. */
    fun encryptBytes(plain: ByteArray): ByteArray {
        val key = getOrCreateKey() ?: throw java.io.IOException("This device's secure key storage is unavailable, so nothing was saved.")
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == 12) { "Unexpected GCM IV length" }
        cipher.updateAAD(MAGIC)
        return MAGIC + iv + cipher.doFinal(plain)
    }

    fun decryptBytes(blob: ByteArray): ByteArray {
        if (blob.size <= MAGIC.size + 12) return blob
        for (i in MAGIC.indices) {
            if (blob[i] != MAGIC[i]) return blob
        }
        val key = getOrCreateKey() ?: error("KeyStore unavailable for encrypted data")
        val iv = blob.copyOfRange(MAGIC.size, MAGIC.size + 12)
        val ciphertext = blob.copyOfRange(MAGIC.size + 12, blob.size)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        return cipher.doFinal(ciphertext)
    }

    fun readDecryptedFile(file: File): ByteArray = decryptBytes(file.readBytes())

    fun writeEncryptedFile(file: File, plain: ByteArray) {
        val encrypted = encryptBytes(plain)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            java.io.FileOutputStream(tmp).use { it.write(encrypted); it.fd.sync() }
            // A failed rename leaves the previous file untouched.
            if (!tmp.renameTo(file)) throw java.io.IOException("Could not replace ${file.name}")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}

actual object PlatformStorage : SnapshotStorage, PhotoFiles {
    var appContext: Context? = null
    var storageDir: File? = null
    private const val NAME = "adhils-fitness-snapshot.json"

    private fun file(name: String): File =
        File(storageDir ?: appContext?.filesDir ?: throw java.io.IOException("App storage is unavailable"), name)

    private fun read(name: String): StoredSnapshot = try {
        val target = file(name)
        if (!target.exists()) StoredSnapshot.Missing
        else StoredSnapshot.Text(AndroidLocalCrypto.readDecryptedFile(target).toString(Charsets.UTF_8))
    } catch (e: Exception) {
        StoredSnapshot.Unreadable(e.message ?: e.javaClass.simpleName)
    }

    actual override fun load(): StoredSnapshot = when (val found = read(NAME)) {
        StoredSnapshot.Missing -> if (loadBackup() == StoredSnapshot.Missing) legacyDatabase() else found
        else -> found
    }
    actual override fun loadBackup(): StoredSnapshot = read("$NAME.last-good")

    actual override fun save(json: String) = AndroidLocalCrypto.writeEncryptedFile(file(NAME), json.toByteArray(Charsets.UTF_8))

    actual override fun keepAsBackup() = copy(file(NAME), file("$NAME.last-good"))

    actual override fun setAsideDamaged() {
        val source = file(NAME)
        if (source.exists()) copy(source, file("$NAME.damaged-${System.currentTimeMillis()}"))
    }
    private fun copy(source: File, target: File) {
        if (!source.exists()) return
        val tmp = File(target.parentFile, "${target.name}.tmp")
        try {
            java.io.FileOutputStream(tmp).use { out -> source.inputStream().use { it.copyTo(out) }; out.fd.sync() }
            if (!tmp.renameTo(target)) throw java.io.IOException("Could not write ${target.name}")
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /** Version 0.1.x kept everything in a Room table. It is only read here; the database stays as it is. */
    private fun legacyDatabase(): StoredSnapshot {
        val db = appContext?.getDatabasePath("adhils-fitness.db")?.takeIf { it.exists() } ?: return StoredSnapshot.Missing
        return try {
            android.database.sqlite.SQLiteDatabase.openDatabase(db.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use { open ->
                val hasTable = open.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_snapshot'", null).use { it.moveToFirst() }
                val stored = if (!hasTable) null else open.rawQuery("SELECT json FROM app_snapshot WHERE id=1", null).use { if (it.moveToFirst()) it.getString(0) else null }
                when {
                    stored == null -> StoredSnapshot.Missing
                    stored.trimStart().startsWith("{") -> StoredSnapshot.Text(stored)
                    else -> StoredSnapshot.Text(AndroidLocalCrypto.decryptBytes(android.util.Base64.decode(stored, android.util.Base64.NO_WRAP)).toString(Charsets.UTF_8))
                }
            }
        } catch (e: Exception) {
            StoredSnapshot.Unreadable(e.message ?: "older database")
        }
    }

    private fun photo(path: String): File? {
        val folder = File(appContext?.filesDir ?: return null, "checkin_photos").canonicalFile
        return File(path.removePrefix("file://")).canonicalFile.takeIf { it.parentFile == folder }
    }
    actual override fun readPhoto(path: String): ByteArray? =
        photo(path)?.takeIf { it.isFile && it.length() in 1..10_000_000 }?.let { AndroidLocalCrypto.readDecryptedFile(it) }
    actual override fun deletePhoto(path: String): Boolean = photo(path)?.let { !it.exists() || it.delete() } ?: false
    override fun removeUnreferenced(keep: Set<String>) {
        // A set-aside damaged file may still refer to photos, so nothing is tidied while one exists.
        val home = appContext?.filesDir ?: return
        if ((home.list() ?: return).any { ".damaged-" in it }) return
        val names = keep.map { it.substringAfterLast('/') }.toSet(); val dayAgo = System.currentTimeMillis() - 86_400_000L
        File(home, "checkin_photos").listFiles().orEmpty().filter { it.isFile && it.name !in names && it.lastModified() < dayAgo }.forEach { it.delete() }
    }
}

actual object PlatformVideoAsset {
    actual fun hasBundledVideo(fileName: String): Boolean {
        val context = PlatformStorage.appContext ?: return false
        return runCatching {
            context.assets.open("videos/$fileName").use { }
            true
        }.getOrDefault(false)
    }
}

actual object PlatformPhotoPicker {
    var onPick: (((String?) -> Unit) -> Unit)? = null
    var onTake: (((String?) -> Unit) -> Unit)? = null
    actual fun pickPhoto(onResult: (String?) -> Unit) { onPick?.invoke(onResult) ?: onResult(null) }
    actual fun takePhoto(onResult: (String?) -> Unit) { onTake?.invoke(onResult) ?: onResult(null) }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

/** Health Connect lives in the app module, which registers itself here. */
actual object PlatformHealth : HealthSource {
    var delegate: HealthSource? = null
    actual override val storeName: String = "Health Connect"
    actual override fun request(metrics: Set<HealthMetric>, onResult: (Boolean) -> Unit) { delegate?.request(metrics, onResult) ?: onResult(false) }
    actual override suspend fun read(metrics: Set<HealthMetric>, epochDay: Long, dayStart: Long, now: Long): List<HealthReading> =
        delegate?.read(metrics, epochDay, dayStart, now).orEmpty()
}

actual object PlatformNotification {
    var onCheckPermission: (((Boolean) -> Unit) -> Unit)? = null
    var onRequestPermission: (((Boolean) -> Unit) -> Unit)? = null
    var onScheduleReminder: ((hour: Int, minute: Int, daysOfWeek: Set<Int>) -> Unit)? = null
    var onCancelReminder: (() -> Unit)? = null
    var onSendTestNotification: ((title: String, message: String) -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null

    actual fun checkPermission(onResult: (Boolean) -> Unit) {
        onCheckPermission?.invoke(onResult) ?: onResult(false)
    }

    actual fun requestPermission(onResult: (Boolean) -> Unit) {
        onRequestPermission?.invoke(onResult) ?: onResult(false)
    }

    actual fun scheduleReminder(hour: Int, minute: Int, daysOfWeek: Set<Int>) {
        onScheduleReminder?.invoke(hour, minute, daysOfWeek)
    }

    actual fun cancelReminder() { onCancelReminder?.invoke() }
    var onSetFoodReminders: ((Set<Int>, Set<Int>) -> Unit)? = null
    actual fun setFoodReminders(meals: Set<Int>, water: Set<Int>) { onSetFoodReminders?.invoke(meals, water) }
    var onSetWindDown: ((Int?) -> Unit)? = null
    actual fun setWindDown(minuteOfDay: Int?) { onSetWindDown?.invoke(minuteOfDay) }

    actual fun sendTestNotification(title: String, message: String) {
        onSendTestNotification?.invoke(title, message)
    }

    actual fun openNotificationSettings() {
        onOpenSettings?.invoke()
    }
}

actual object PlatformImageLoader {
    private val SAFE_CACHE_KEY = Regex("^[a-zA-Z0-9_-]{1,80}$")
    private const val MAX_DOWNLOAD_BYTES = 10 * 1024 * 1024

    private fun safeCacheName(raw: String): String? {
        val cleaned = raw.removeSuffix(".jpg").removeSuffix(".gif").removePrefix("physiques/").removePrefix("videos/thumbs/")
        return cleaned.takeIf { SAFE_CACHE_KEY.matches(it) }
    }

    private fun isAllowedLocalFile(context: Context?, candidate: File): Boolean {
        val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return false
        val allowedRoots = listOfNotNull(
            context?.filesDir?.let { runCatching { it.canonicalFile }.getOrNull() },
            context?.cacheDir?.let { runCatching { it.canonicalFile }.getOrNull() },
            PlatformStorage.storageDir?.let { runCatching { it.canonicalFile }.getOrNull() }
        )
        return allowedRoots.any { root -> canonical.path.startsWith(root.path + File.separator) }
    }

    private fun readBoundedHttpsBytes(urlString: String): ByteArray? {
        val url = runCatching { java.net.URL(urlString) }.getOrNull() ?: return null
        if (url.protocol != "https") return null
        val conn = (url.openConnection() as? java.net.HttpURLConnection) ?: return null
        return try {
            conn.connectTimeout = 5000
            conn.readTimeout = 10000
            conn.instanceFollowRedirects = false
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var total = 0
                while (true) {
                    val read = input.read(chunk)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_DOWNLOAD_BYTES) return null
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            }
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    actual suspend fun loadExerciseImage(exerciseId: String, url: String): androidx.compose.ui.graphics.ImageBitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val context = PlatformStorage.appContext

        // Check direct local file path (e.g. checkin photos or saved avatar) within app-private directories
        if (exerciseId.startsWith("/") || exerciseId.startsWith("file://")) {
            val cleanPath = exerciseId.removePrefix("file://")
            val file = File(cleanPath)
            if (isAllowedLocalFile(context, file) && file.exists() && file.length() in 1..MAX_DOWNLOAD_BYTES.toLong()) {
                try {
                    val bytes = AndroidLocalCrypto.readDecryptedFile(file)
                    val options = android.graphics.BitmapFactory.Options()
                    if (url == "thumb") {
                        options.inJustDecodeBounds = true
                        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                        options.inJustDecodeBounds = false
                        options.inSampleSize = Integer.highestOneBit((minOf(options.outWidth, options.outHeight) / 256).coerceAtLeast(1))
                    }
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    if (bitmap != null) return@withContext bitmap.asImageBitmap()
                } catch (_: Exception) {}
            }
            return@withContext null
        }

        val safeKey = safeCacheName(exerciseId) ?: return@withContext null

        // Check bundled assets first
        if (context != null) {
            val exIdClean = safeKey.substringBefore("_")
            val frameIdx = if (safeKey.contains("_")) safeKey.substringAfterLast("_") else "0"
            val assetCandidates = listOf(
                "physiques/$safeKey.jpg",
                "physiques/$safeKey",
                "videos/thumbs/$safeKey.jpg",
                "videos/thumbs/${exIdClean}_$frameIdx.jpg",
                "videos/thumbs/${exIdClean}_0.jpg"
            )
            for (assetPath in assetCandidates) {
                try {
                    context.assets.open(assetPath).use { input ->
                        val bitmap = android.graphics.BitmapFactory.decodeStream(input)
                        if (bitmap != null) return@withContext bitmap.asImageBitmap()
                    }
                } catch (_: Exception) {}
            }
        }

        val baseDir = context?.cacheDir ?: PlatformStorage.storageDir ?: context?.filesDir
        val cacheDir = if (baseDir != null) File(baseDir, "exercise_thumbs").apply { mkdirs() } else null
        val diskFile = if (cacheDir != null) File(cacheDir, "$safeKey.jpg") else null

        if (diskFile != null && diskFile.exists() && diskFile.length() > 0) {
            try {
                val bitmap = android.graphics.BitmapFactory.decodeFile(diskFile.absolutePath)
                if (bitmap != null) return@withContext bitmap.asImageBitmap()
            } catch (_: Exception) {}
        }

        val targetUrl = if (url.isNotBlank() && url.startsWith("https://")) {
            url
        } else if (safeKey.startsWith("physique_")) {
            "https://raw.githubusercontent.com/ksrdhilip/adhils-fitness/main/videos/thumbs/physiques/$safeKey.jpg"
        } else ""
        if (targetUrl.isNotBlank()) {
            try {
                val bytes = readBoundedHttpsBytes(targetUrl)
                if (bytes != null && bytes.isNotEmpty()) {
                    if (diskFile != null) {
                        try { diskFile.writeBytes(bytes) } catch (_: Exception) {}
                    }
                    val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bitmap != null) return@withContext bitmap.asImageBitmap()
                }
            } catch (_: Exception) {}
        }
        null
    }

    actual suspend fun loadExerciseAnimation(exerciseId: String, url: String): List<ExerciseAnimationFrame>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val safeKey = safeCacheName(exerciseId) ?: return@withContext null
        val context = PlatformStorage.appContext
        val baseDir = context?.cacheDir ?: PlatformStorage.storageDir ?: context?.filesDir
        val cacheDir = if (baseDir != null) File(baseDir, "exercise_gifs").apply { mkdirs() } else null
        val diskFile = if (cacheDir != null) File(cacheDir, "$safeKey.gif") else null

        val bytes = if (diskFile != null && diskFile.exists() && diskFile.length() > 0) {
            try { diskFile.readBytes() } catch (_: Exception) { null }
        } else {
            val downloaded = readBoundedHttpsBytes(url)
            if (diskFile != null && downloaded != null && downloaded.isNotEmpty()) {
                try { diskFile.writeBytes(downloaded) } catch (_: Exception) {}
            }
            downloaded
        } ?: return@withContext null

        try {
            @Suppress("DEPRECATION")
            val movie = android.graphics.Movie.decodeByteArray(bytes, 0, bytes.size)
            if (movie != null && movie.duration() > 0) {
                val duration = movie.duration()
                val stepMs = 100
                val frameCount = (duration / stepMs).coerceIn(4, 30)
                val width = movie.width().coerceAtLeast(1)
                val height = movie.height().coerceAtLeast(1)
                val result = mutableListOf<ExerciseAnimationFrame>()
                for (i in 0 until frameCount) {
                    val t = i * stepMs
                    movie.setTime(t)
                    val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(bitmap)
                    movie.draw(canvas, 0f, 0f)
                    result.add(ExerciseAnimationFrame(bitmap.asImageBitmap(), stepMs.toLong()))
                }
                if (result.isNotEmpty()) return@withContext result
            }
        } catch (_: Exception) {}
        null
    }
}

object PlatformCameraBridge {
    var onRenderCameraPreview: (@Composable (
        modifier: androidx.compose.ui.Modifier,
        isFrontCamera: Boolean,
        onPermissionGranted: (Boolean) -> Unit,
        onPoseDetected: (List<com.adhils.fitness.core.Joint>, Float) -> Unit
    ) -> Unit)? = null
}

@Composable
actual fun PlatformCameraPreview(
    modifier: androidx.compose.ui.Modifier,
    isFrontCamera: Boolean,
    onPermissionGranted: (Boolean) -> Unit,
    onPoseDetected: (List<com.adhils.fitness.core.Joint>, Float) -> Unit
) {
    val render = PlatformCameraBridge.onRenderCameraPreview
    if (render != null) {
        render(modifier, isFrontCamera, onPermissionGranted, onPoseDetected)
    } else {
        androidx.compose.foundation.layout.Box(
            modifier = modifier.background(androidx.compose.ui.graphics.Color(0xFF141416)),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            androidx.compose.material3.Text(
                text = "● CAMERA LIVE",
                color = androidx.compose.ui.graphics.Color(0xFF34C759)
            )
        }
    }
}

actual val isNativeCameraOverlaySupported: Boolean = false

actual object PlatformScreen {
    var onSetKeepScreenOn: ((Boolean) -> Unit)? = null
    actual fun setKeepScreenOn(enabled: Boolean) {
        onSetKeepScreenOn?.invoke(enabled)
    }
}

@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun PlatformWebView(
    url: String,
    modifier: androidx.compose.ui.Modifier,
    onUrlChange: ((String) -> Unit)?
) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mediaPlaybackRequiresUserGesture = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                webChromeClient = android.webkit.WebChromeClient()
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                        val newUrl = request?.url?.toString() ?: return true
                        if (newUrl.startsWith("https://")) {
                            onUrlChange?.invoke(newUrl)
                            return false
                        }
                        return true
                    }
                    override fun onPageFinished(view: android.webkit.WebView?, finishedUrl: String?) {
                        if (!finishedUrl.isNullOrBlank()) {
                            onUrlChange?.invoke(finishedUrl)
                        }
                    }
                }
                if (url.startsWith("https://")) {
                    loadUrl(url)
                }
            }
        },
        update = { webView ->
            if (url.startsWith("https://") && webView.url != url && !webView.url.isNullOrBlank() == false) {
                webView.loadUrl(url)
            }
        },
        onRelease = { it.destroy() },
        modifier = modifier
    )
}

class AndroidLoopingVideoView(context: Context) : FrameLayout(context), TextureView.SurfaceTextureListener {
    private val textureView = TextureView(context)
    private var mediaPlayer: MediaPlayer? = null
    private var surface: Surface? = null
    private var isSurfaceAvailable = false
    private var videoWidth = 0
    private var videoHeight = 0

    private var currentUrl: String? = null
    private var isPlayingState = true
    private var playbackSpeed = 1.0f

    init {
        setBackgroundColor(android.graphics.Color.parseColor("#14151C"))
        textureView.surfaceTextureListener = this
        addView(
            textureView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
    }

    override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        surface = Surface(surfaceTexture)
        isSurfaceAvailable = true
        mediaPlayer?.setSurface(surface)
        adjustAspectRatio(width, height)
        if (mediaPlayer != null && isPlayingState) {
            try { mediaPlayer?.start() } catch (_: Throwable) {}
        }
    }

    override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
        adjustAspectRatio(width, height)
    }

    override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
        isSurfaceAvailable = false
        mediaPlayer?.setSurface(null)
        surface?.release()
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {}

    fun setVideoSource(url: String, isPlaying: Boolean, speed: Float) {
        isPlayingState = isPlaying
        playbackSpeed = speed

        if (currentUrl == url && mediaPlayer != null) {
            updatePlayback()
            return
        }
        currentUrl = url
        initMediaPlayer(url)
    }

    private fun initMediaPlayer(url: String) {
        cleanupPlayer()

        val mp = MediaPlayer()
        mediaPlayer = mp
        mp.isLooping = true
        mp.setVolume(0f, 0f)

        try {
            val fileName = url.substringAfterLast("/").substringBefore("?")
            var dataSourceSet = false

            // 1. Try playing directly from APK assets via AssetFileDescriptor (instant, 0 disk I/O)
            try {
                val afd = context.assets.openFd("videos/$fileName")
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                dataSourceSet = true
            } catch (_: Throwable) {}

            // Fallback for angle variants: if _front.mp4 or _side.mp4 asset is missing, fallback to master dual video .mp4
            if (!dataSourceSet && (fileName.contains("_front.mp4") || fileName.contains("_side.mp4"))) {
                val baseName = fileName.replace("_front.mp4", ".mp4").replace("_side.mp4", ".mp4")
                try {
                    val afd = context.assets.openFd("videos/$baseName")
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    afd.close()
                    dataSourceSet = true
                } catch (_: Throwable) {}
            }

            // 2. Try playing from local file or cache
            if (!dataSourceSet) {
                val cacheDir = File(context.cacheDir, "exercise_videos")
                val localFile = File(cacheDir, fileName)
                if (localFile.exists() && localFile.length() > 0) {
                    mp.setDataSource(localFile.absolutePath)
                    dataSourceSet = true
                } else if (url.startsWith("/")) {
                    mp.setDataSource(url)
                    dataSourceSet = true
                }
            }

            // 3. Unpack asset to cache if openFd wasn't possible (e.g. compressed asset)
            if (!dataSourceSet) {
                try {
                    val cacheDir = File(context.cacheDir, "exercise_videos").apply { mkdirs() }
                    val localFile = File(cacheDir, fileName)
                    context.assets.open("videos/$fileName").use { input ->
                        localFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    if (localFile.exists() && localFile.length() > 0) {
                        mp.setDataSource(localFile.absolutePath)
                        dataSourceSet = true
                    }
                } catch (_: Throwable) {}
            }

            // 4. Fallback: remote URL
            if (!dataSourceSet) {
                mp.setDataSource(context, android.net.Uri.parse(url))
            }

            mp.setOnVideoSizeChangedListener { _, w, h ->
                videoWidth = w
                videoHeight = h
                if (width > 0 && height > 0) {
                    adjustAspectRatio(width, height)
                }
            }

            mp.setOnPreparedListener { player ->
                if (isSurfaceAvailable && surface != null) {
                    player.setSurface(surface)
                }
                updatePlayback()
            }

            mp.setOnErrorListener { _, _, _ ->
                true // suppress error crash
            }

            mp.prepareAsync()
        } catch (_: Throwable) {
            cleanupPlayer()
        }
    }

    private fun updatePlayback() {
        val mp = mediaPlayer ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val params = mp.playbackParams
                params.speed = playbackSpeed
                mp.playbackParams = params
            }
            if (isPlayingState) {
                mp.start()
            } else {
                mp.pause()
            }
        } catch (_: Throwable) {}
    }

    private fun adjustAspectRatio(viewWidth: Int, viewHeight: Int) {
        if (videoWidth == 0 || videoHeight == 0 || viewWidth == 0 || viewHeight == 0) return

        val viewRatio = viewWidth.toFloat() / viewHeight
        val videoRatio = videoWidth.toFloat() / videoHeight

        val scaleX: Float
        val scaleY: Float

        if (viewRatio > videoRatio) {
            scaleX = videoRatio / viewRatio
            scaleY = 1.0f
        } else {
            scaleX = 1.0f
            scaleY = viewRatio / videoRatio
        }

        val pivotX = viewWidth / 2f
        val pivotY = viewHeight / 2f

        val matrix = Matrix()
        matrix.setScale(scaleX, scaleY, pivotX, pivotY)
        textureView.setTransform(matrix)
    }

    fun cleanup() {
        cleanupPlayer()
        surface?.release()
        surface = null
    }

    private fun cleanupPlayer() {
        try {
            mediaPlayer?.stop()
            mediaPlayer?.reset()
            mediaPlayer?.release()
        } catch (_: Throwable) {}
        mediaPlayer = null
    }
}

@Composable
actual fun PlatformVideoPlayer(
    videoUrl: String,
    modifier: androidx.compose.ui.Modifier,
    isPlaying: Boolean,
    speed: Float,
    contentDescription: String?
) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            AndroidLoopingVideoView(ctx).apply {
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
    private fun manager() = PlatformStorage.appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
    actual override fun metered(): Boolean? = runCatching { manager()?.let { m -> if (m.activeNetwork == null) null else m.isActiveNetworkMetered } }.getOrNull()
    actual override fun onConnected(callback: () -> Unit) {
        runCatching { manager()?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = callback()
        }) }
    }
}
actual object PlatformBarcodeScanner {
    var onScan: (((String?) -> Unit) -> Unit)? = null
    actual val available: Boolean get() = onScan != null
    actual fun scan(onResult: (String?) -> Unit) { onScan?.invoke(onResult) ?: onResult(null) }
}

actual object PlatformBackendClient : BackendTransport, AiCredentials {
    actual val defaultHostUrl: String = "http://10.0.2.2:8000"

    private fun secret(name: String = "key"): String? {
        val context = PlatformStorage.appContext ?: return null
        val encoded = context.getSharedPreferences("backend_auth", Context.MODE_PRIVATE).getString(name, null) ?: return null
        return runCatching {
            val bytes = android.util.Base64.decode(encoded, android.util.Base64.NO_WRAP)
            val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = store.getKey("adhils-backend-key", null) as javax.crypto.SecretKey
            val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, javax.crypto.spec.GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    actual fun hasApiKey(): Boolean = !secret().isNullOrBlank()

    /** One entry per address, so a code is only ever read back for the service it was entered for. */
    private fun aiName(origin: String) = "ai:" + com.adhils.fitness.core.Sha256.hash(origin.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    actual override fun aiToken(origin: String): String? = secret(aiName(origin))
    actual override fun saveAiToken(origin: String, value: String) {
        require(value.isEmpty() || (value.length in 16..512 && value.all { it.code in 33..126 })) { "That doesn't look like an access code." }
        save(aiName(origin), value)
    }
    actual fun saveApiKey(value: String) {
        require(value.isBlank() || value.length >= 32) { "Backend key must be at least 32 characters" }
        save("key", value)
    }
    private fun save(name: String, value: String) {
        val context = PlatformStorage.appContext ?: error("App context unavailable")
        if (value.isBlank()) {
            context.getSharedPreferences("backend_auth", Context.MODE_PRIVATE).edit().remove(name).apply()
            return
        }
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = (store.getKey("adhils-backend-key", null) as? javax.crypto.SecretKey)
            ?: javax.crypto.KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
                init(android.security.keystore.KeyGenParameterSpec.Builder("adhils-backend-key",
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            }.generateKey()
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key)
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        context.getSharedPreferences("backend_auth", Context.MODE_PRIVATE).edit()
            .putString(name, android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)).apply()
    }

    actual override fun apiKey(): String? = secret()

    actual override suspend fun post(url: String, contentType: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int): HttpReply? =
        send(url, headers + ("Content-Type" to contentType), body, timeoutMs)
    actual override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int): HttpReply? = send(url, headers, null, timeoutMs)

    private suspend fun send(url: String, headers: Map<String, String>, body: ByteArray?, timeoutMs: Int): HttpReply? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var conn: java.net.HttpURLConnection? = null
            try {
                conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                    connectTimeout = minOf(timeoutMs, 5000)
                    readTimeout = timeoutMs
                    instanceFollowRedirects = false
                    requestMethod = if (body == null) "GET" else "POST"
                    if (body != null) { doOutput = true; setFixedLengthStreamingMode(body.size) }
                    headers.forEach { (name, value) -> setRequestProperty(name, value) }
                }
                if (body != null) conn.outputStream.use { it.write(body) }
                val status = conn.responseCode
                val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                val out = java.io.ByteArrayOutputStream()
                stream?.use { input ->
                    val chunk = ByteArray(16384)
                    while (true) {
                        val n = input.read(chunk)
                        if (n <= 0) break
                        if (out.size() + n > 16_000_000) return@withContext null
                        out.write(chunk, 0, n)
                    }
                }
                HttpReply(status, out.toByteArray())
            } catch (_: java.io.IOException) {
                null
            } finally {
                conn?.disconnect()
            }
        }
}
