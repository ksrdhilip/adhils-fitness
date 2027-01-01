package com.adhils.fitness

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun RealisticExerciseMotionPlayer(
    exerciseId: String,
    modifier: Modifier = Modifier,
    showThumbnails: Boolean = true,
    showSpeedBadge: Boolean = true,
    speed: Float = 1.0f,
    onFrameSelected: ((Int) -> Unit)? = null
) {
    var isPlaying by remember(exerciseId) { mutableStateOf(true) }
    var currentSpeed by remember(exerciseId, speed) { mutableStateOf(speed) }
    var selectedAngle by remember(exerciseId) { mutableStateOf(ExerciseViewAngle.FRONT) }
    val singleView = !ExerciseImageLoader.hasSideView(exerciseId)

    val videoUrl = remember(exerciseId, selectedAngle) { ExerciseImageLoader.getVideoUrl(exerciseId, selectedAngle) }
    val hasVideo = remember(exerciseId, selectedAngle) { ExerciseImageLoader.hasVideo(exerciseId) }

    // Fallback keyframe images for current active angle
    var frame0 by remember(exerciseId, selectedAngle) { mutableStateOf(ExerciseImageLoader.getCachedFrame(exerciseId, 0, selectedAngle)) }
    var frame1 by remember(exerciseId, selectedAngle) { mutableStateOf(ExerciseImageLoader.getCachedFrame(exerciseId, 1, selectedAngle)) }
    var fallbackKeyframe by remember(exerciseId, selectedAngle) { mutableIntStateOf(0) }
    var inspectingKeyframe by remember(exerciseId, selectedAngle) { mutableStateOf<Int?>(null) }

    // Asynchronously load thumbnails for active angle
    LaunchedEffect(exerciseId, selectedAngle) {
        frame0 = ExerciseImageLoader.loadExerciseFrame(exerciseId, 0, selectedAngle)
        frame1 = ExerciseImageLoader.loadExerciseFrame(exerciseId, 1, selectedAngle)
    }

    // Fallback loop when only keyframes are available (and not video)
    LaunchedEffect(exerciseId, isPlaying, currentSpeed, hasVideo, selectedAngle) {
        if (!hasVideo && isPlaying) {
            val keyframeDuration = (750 / currentSpeed).toLong().coerceIn(375, 1500)
            while (true) {
                delay(keyframeDuration)
                fallbackKeyframe = if (fallbackKeyframe == 0) 1 else 0
            }
        }
    }

    val effectiveThumb0 = frame0
    val effectiveThumb1 = frame1 ?: frame0

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(290.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF14151C))
            .clickable {
                if (inspectingKeyframe != null) {
                    inspectingKeyframe = null
                    isPlaying = true
                } else {
                    isPlaying = !isPlaying
                }
            },
        contentAlignment = Alignment.Center
    ) {
        // 1. Poster / base image
        val posterBitmap = frame0 ?: frame1
        if (posterBitmap != null) {
            Image(
                bitmap = posterBitmap,
                contentDescription = "Exercise Poster",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }

        // 2. Hardware-accelerated native looping video player (Fitbod quality)
        if (hasVideo && inspectingKeyframe == null) {
            PlatformVideoPlayer(
                videoUrl = videoUrl,
                modifier = Modifier.fillMaxSize(),
                isPlaying = isPlaying,
                speed = currentSpeed,
                contentDescription = "AI-generated exercise demonstration"
            )
        } else if (inspectingKeyframe != null) {
            // Inspect specific pose
            val inspectBitmap = if (inspectingKeyframe == 0) frame0 else (frame1 ?: frame0)
            if (inspectBitmap != null) {
                Image(
                    bitmap = inspectBitmap,
                    contentDescription = if (inspectingKeyframe == 0) "Start Position" else "Peak Position",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else if (!hasVideo && frame0 == null) {
            Text(
                "Follow the written setup and movement instructions below. No verified demonstration is available for this variation.",
                modifier = Modifier.align(Alignment.Center).padding(20.dp),
                color = Color.White
            )
        }

        Surface(
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 10.dp, top = 48.dp),
            shape = RoundedCornerShape(6.dp),
            color = Color.Black.copy(alpha = 0.65f)
        ) {
            Text(
                "AI DEMO",
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFE5E5EA),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        // 3. Dual-Angle In-Video Overlays when in BOTH mode
        if (!singleView && selectedAngle == ExerciseViewAngle.BOTH && inspectingKeyframe == null) {
            // Subtle center divider hairline
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(1.dp)
                    .align(Alignment.Center)
                    .background(Color(0x442A2B36))
            )
            // Left view label: FRONT
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 48.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0x55FFFFFF))
            ) {
                Text(
                    "FRONT",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE5E5EA),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
            // Right view label: SIDE
            Surface(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(start = 64.dp, top = 48.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0x55FFFFFF))
            ) {
                Text(
                    "SIDE",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE5E5EA),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        } else if (!singleView && selectedAngle == ExerciseViewAngle.FRONT && inspectingKeyframe == null) {
            // Single view badge: FRONT VIEW
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 48.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0x55FFFFFF))
            ) {
                Text(
                    "FRONT VIEW",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE5E5EA),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        } else if (!singleView && selectedAngle == ExerciseViewAngle.SIDE && inspectingKeyframe == null) {
            // Single view badge: SIDE VIEW
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 10.dp, top = 48.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0x55FFFFFF))
            ) {
                Text(
                    "SIDE VIEW",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE5E5EA),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
            }
        }

        // 4. Center Pause / Resume Icon Indicator
        if (!isPlaying) {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.55f),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                modifier = Modifier.size(54.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.Default.PlayArrow,
                        contentDescription = "Resume Video",
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
        }

        // 5. Top Angle Switcher Segmented Pill (Both / Front / Side)
        if (!singleView) Surface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 10.dp),
            shape = RoundedCornerShape(16.dp),
            color = Color.Black.copy(alpha = 0.70f),
            border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0x44FFFFFF))
        ) {
            Row(
                modifier = Modifier.padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(ExerciseViewAngle.FRONT, ExerciseViewAngle.SIDE).forEach { angle ->
                    val isSelected = selectedAngle == angle
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) Color(0xFFFF2D55) else Color.Transparent,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selectedAngle = angle
                                inspectingKeyframe = null
                                isPlaying = true
                            }
                    ) {
                        Text(
                            text = angle.shortLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                            color = if (isSelected) Color.White else Color(0xFF8E8E93),
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // 6. Left angle / position thumbnails (Start and Peak contraction)
        if (showThumbnails && (effectiveThumb0 != null || effectiveThumb1 != null)) {
            val isStartSelected = (inspectingKeyframe == 0)
            val isFinishSelected = (inspectingKeyframe == 1)

            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Thumbnail 0 (Start Position)
                Surface(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            inspectingKeyframe = 0
                            isPlaying = false
                            onFrameSelected?.invoke(0)
                        },
                    shape = RoundedCornerShape(8.dp),
                    border = if (isStartSelected) androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFFF2D55))
                             else androidx.compose.foundation.BorderStroke(1.dp, Color(0x66FFFFFF)),
                    color = Color.Black.copy(alpha = 0.6f)
                ) {
                    if (effectiveThumb0 != null) {
                        Image(
                            bitmap = effectiveThumb0,
                            contentDescription = "Start Position",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // Thumbnail 1 (Peak Contraction / Finish Position)
                Surface(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            inspectingKeyframe = 1
                            isPlaying = false
                            onFrameSelected?.invoke(1)
                        },
                    shape = RoundedCornerShape(8.dp),
                    border = if (isFinishSelected) androidx.compose.foundation.BorderStroke(2.dp, Color(0xFFFF2D55))
                             else androidx.compose.foundation.BorderStroke(1.dp, Color(0x66FFFFFF)),
                    color = Color.Black.copy(alpha = 0.6f)
                ) {
                    if (effectiveThumb1 != null) {
                        Image(
                            bitmap = effectiveThumb1,
                            contentDescription = "Finish Position",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        // 7. Bottom right playback speed indicator pill
        if (showSpeedBadge) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = 12.dp)
                    .clickable {
                        currentSpeed = when {
                            currentSpeed < 0.9f -> 1.0f
                            currentSpeed < 1.1f -> 1.25f
                            currentSpeed < 1.4f -> 1.5f
                            else -> 0.75f
                        }
                    },
                shape = RoundedCornerShape(12.dp),
                color = Color.Black.copy(alpha = 0.65f),
                border = androidx.compose.foundation.BorderStroke(0.5.dp, Color(0x44FFFFFF))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        "${currentSpeed}x",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontSize = 11.sp
                    )
                }
            }
        }
    }
}
