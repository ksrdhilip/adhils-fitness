package com.adhils.fitness

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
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

actual object PlatformStorage {
    var appContext: Context? = null
    var storageDir: File? = null

    private fun getFile(): File? {
        val dir = storageDir ?: appContext?.filesDir ?: return null
        return File(dir, "adhils-fitness-snapshot.json")
    }

    actual fun loadSnapshot(): String? {
        val file = getFile() ?: return null
        return try {
            if (file.exists()) file.readText(Charsets.UTF_8) else null
        } catch (_: Exception) {
            null
        }
    }

    actual fun saveSnapshot(json: String) {
        val file = getFile() ?: return
        try {
            file.writeText(json, Charsets.UTF_8)
        } catch (_: Exception) {}
    }
}

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled, onBack = onBack)
}

actual object PlatformHealth {
    actual val platformName: String = "Samsung Health"
    actual val wearableName: String = "Galaxy Watch"
    actual val defaultWearableModel: String = "Galaxy Watch6"

    var onSyncWorkout: ((sessionId: String, calories: Int) -> Unit)? = null
    var onRequestAuthorization: (((Boolean) -> Unit) -> Unit)? = null

    actual fun requestAuthorization(onResult: (Boolean) -> Unit) {
        onRequestAuthorization?.invoke(onResult) ?: onResult(true)
    }

    actual fun syncWorkout(sessionId: String, calories: Int) {
        onSyncWorkout?.invoke(sessionId, calories)
    }
}

actual object PlatformNotification {
    var onCheckPermission: (((Boolean) -> Unit) -> Unit)? = null
    var onRequestPermission: (((Boolean) -> Unit) -> Unit)? = null
    var onScheduleReminder: ((hour: Int, minute: Int, daysOfWeek: Set<Int>) -> Unit)? = null
    var onSendTestNotification: ((title: String, message: String) -> Unit)? = null
    var onOpenSettings: (() -> Unit)? = null

    actual fun checkPermission(onResult: (Boolean) -> Unit) {
        onCheckPermission?.invoke(onResult) ?: onResult(true)
    }

    actual fun requestPermission(onResult: (Boolean) -> Unit) {
        onRequestPermission?.invoke(onResult) ?: onResult(true)
    }

    actual fun scheduleReminder(hour: Int, minute: Int, daysOfWeek: Set<Int>) {
        onScheduleReminder?.invoke(hour, minute, daysOfWeek)
    }

    actual fun sendTestNotification(title: String, message: String) {
        onSendTestNotification?.invoke(title, message)
    }

    actual fun openNotificationSettings() {
        onOpenSettings?.invoke()
    }
}

actual object PlatformImageLoader {
    actual suspend fun loadExerciseImage(exerciseId: String, url: String): androidx.compose.ui.graphics.ImageBitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val context = PlatformStorage.appContext

        // Check bundled assets first
        if (context != null) {
            val exIdClean = exerciseId.substringBefore("_")
            val frameIdx = if (exerciseId.contains("_")) exerciseId.substringAfterLast("_") else "0"
            val assetCandidates = listOf(
                "videos/thumbs/${exIdClean}_$frameIdx.jpg",
                "videos/thumbs/$exerciseId.jpg",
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
        val diskFile = if (cacheDir != null) File(cacheDir, "$exerciseId.jpg") else null

        if (diskFile != null && diskFile.exists() && diskFile.length() > 0) {
            try {
                val bitmap = android.graphics.BitmapFactory.decodeFile(diskFile.absolutePath)
                if (bitmap != null) return@withContext bitmap.asImageBitmap()
            } catch (_: Exception) {}
        }

        try {
            val bytes = java.net.URL(url).openStream().use { it.readBytes() }
            if (bytes.isNotEmpty()) {
                if (diskFile != null) {
                    try { diskFile.writeBytes(bytes) } catch (_: Exception) {}
                }
                val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) return@withContext bitmap.asImageBitmap()
            }
        } catch (_: Exception) {}
        null
    }

    actual suspend fun loadExerciseAnimation(exerciseId: String, url: String): List<ExerciseAnimationFrame>? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val context = PlatformStorage.appContext
        val baseDir = context?.cacheDir ?: PlatformStorage.storageDir ?: context?.filesDir
        val cacheDir = if (baseDir != null) File(baseDir, "exercise_gifs").apply { mkdirs() } else null
        val diskFile = if (cacheDir != null) File(cacheDir, "$exerciseId.gif") else null

        val bytes = if (diskFile != null && diskFile.exists() && diskFile.length() > 0) {
            try { diskFile.readBytes() } catch (_: Exception) { null }
        } else {
            try {
                val downloaded = java.net.URL(url).openStream().use { it.readBytes() }
                if (diskFile != null && downloaded.isNotEmpty()) {
                    try { diskFile.writeBytes(downloaded) } catch (_: Exception) {}
                }
                downloaded
            } catch (_: Exception) { null }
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
        onPoseDetected: (List<com.adhils.fitness.core.Joint>) -> Unit
    ) -> Unit)? = null
}

@Composable
actual fun PlatformCameraPreview(
    modifier: androidx.compose.ui.Modifier,
    isFrontCamera: Boolean,
    onPermissionGranted: (Boolean) -> Unit,
    onPoseDetected: (List<com.adhils.fitness.core.Joint>) -> Unit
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
                settings.mediaPlaybackRequiresUserGesture = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                webChromeClient = android.webkit.WebChromeClient()
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                        val newUrl = request?.url?.toString() ?: return false
                        if (newUrl.startsWith("http://") || newUrl.startsWith("https://")) {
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
                loadUrl(url)
            }
        },
        update = { webView ->
            if (webView.url != url && !webView.url.isNullOrBlank() == false) {
                webView.loadUrl(url)
            }
        },
        onRelease = { it.destroy() },
        modifier = modifier
    )
}

@Composable
actual fun PlatformVideoPlayer(
    videoUrl: String,
    modifier: androidx.compose.ui.Modifier,
    isPlaying: Boolean,
    speed: Float,
    contentDescription: String?
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val fileName = videoUrl.substringAfterLast("/").substringBefore("?")
    val cacheDir = java.io.File(context.cacheDir, "exercise_videos")
    val localFile = java.io.File(cacheDir, fileName)

    var activePath by androidx.compose.runtime.remember(videoUrl) {
        val initialPath = if (localFile.exists() && localFile.length() > 0) localFile.absolutePath else null
        androidx.compose.runtime.mutableStateOf<String?>(initialPath)
    }

    androidx.compose.runtime.LaunchedEffect(videoUrl) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            // 1. Try unpacking from bundled assets
            try {
                context.assets.open("videos/$fileName").use { input ->
                    val assetLength = input.available().toLong()
                    if (!localFile.exists() || localFile.length() != assetLength) {
                        cacheDir.mkdirs()
                        val tempFile = java.io.File(cacheDir, "$fileName.tmp")
                        tempFile.outputStream().use { output -> input.copyTo(output) }
                        tempFile.renameTo(localFile)
                    }
                }
            } catch (_: Exception) {}

            // 2. If available locally on disk, use it
            if (localFile.exists() && localFile.length() > 0) {
                activePath = localFile.absolutePath
            } else if (videoUrl.startsWith("http://") || videoUrl.startsWith("https://")) {
                // 3. Fallback download
                try {
                    cacheDir.mkdirs()
                    val connection = java.net.URL(videoUrl).openConnection()
                    connection.connectTimeout = 8000
                    connection.readTimeout = 8000
                    val tempFile = java.io.File(cacheDir, "$fileName.tmp")
                    connection.getInputStream().use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    if (tempFile.renameTo(localFile)) {
                        activePath = localFile.absolutePath
                    }
                } catch (_: Exception) {}
            }
        }
    }

    val uriToPlay = androidx.compose.runtime.remember(videoUrl, activePath) {
        val pathStr = activePath
        if (!pathStr.isNullOrBlank()) {
            android.net.Uri.fromFile(java.io.File(pathStr))
        } else if (videoUrl.startsWith("/")) {
            android.net.Uri.fromFile(java.io.File(videoUrl))
        } else {
            android.net.Uri.parse(videoUrl)
        }
    }

    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.widget.VideoView(ctx).apply {
                setBackgroundColor(android.graphics.Color.parseColor("#14151C"))
                tag = uriToPlay
                setVideoURI(uriToPlay)
                setOnPreparedListener { mp ->
                    mp.isLooping = true
                    mp.setVolume(0f, 0f)
                    try {
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                            val params = mp.playbackParams
                            params.speed = speed
                            mp.playbackParams = params
                        }
                    } catch (_: Exception) {}
                    if (isPlaying) {
                        start()
                    } else {
                        pause()
                    }
                }
                setOnCompletionListener { mp ->
                    mp.start()
                }
                setOnErrorListener { _, _, _ -> true }
            }
        },
        update = { videoView ->
            if (videoView.tag != uriToPlay) {
                videoView.tag = uriToPlay
                videoView.setVideoURI(uriToPlay)
            }
            if (isPlaying) {
                if (!videoView.isPlaying) {
                    videoView.start()
                }
            } else {
                if (videoView.isPlaying) {
                    videoView.pause()
                }
            }
        },
        onRelease = { videoView ->
            videoView.stopPlayback()
        },
        modifier = modifier
    )
}
