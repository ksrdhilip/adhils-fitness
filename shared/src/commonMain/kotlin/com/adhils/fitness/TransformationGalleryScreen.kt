package com.adhils.fitness

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import com.adhils.fitness.core.*

/**
 * Transformation Gallery & Weekly Photo Check-in Screen.
 * Displays:
 * 1. Current Shape vs. Goal Shape interactive visual comparison.
 * 2. Weekly transformation photo check-ins with weight delta and AI coach vision insights.
 * 3. Log Weekly Photo Check-in modal connecting to Google Gemini Pro vision engine.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TransformationGalleryView(
    state: AppState,
    vm: FitnessViewModel,
    onOpenCheckinDialog: () -> Unit = {}
) {
    val p = state.profile
    val checkins = state.weeklyCheckins
    val checkinBusy by vm.checkinBusy.collectAsState()
    val geminiActive by vm.geminiActive.collectAsState()

    var showCheckinModal by rememberSaveable { mutableStateOf(false) }
    var selectedWeekIndex by remember(checkins.size) { mutableIntStateOf((checkins.size - 1).coerceAtLeast(0)) }

    val currentRecord = checkins.getOrNull(selectedWeekIndex)
    val baselineRecord = checkins.firstOrNull()

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Goal Archetype Target Banner
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF161722),
            border = BorderStroke(1.dp, Color(0xFFFF2D55).copy(alpha = 0.4f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color(0xFFFF2D55).copy(alpha = 0.15f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("🎯", fontSize = 22.sp)
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "LOCKED DREAM PHYSIQUE",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFF2D55),
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = p.goalArchetype,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = when (p.goalArchetype) {
                            "Athletic Lean" -> "Target: 10–12% Body Fat · Chiseled Core & Speed"
                            "Bulky & Muscular" -> "Target: 14–16% Body Fat · Maximum Density & Power"
                            "Bodybuilder Sculpted" -> "Target: 8–10% Body Fat · Peak Symmetry & V-Taper"
                            "Functional Warrior" -> "Target: 11–13% Body Fat · Stamina & Joint Armor"
                            else -> "Target: Sculpted Athletic Physique"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF9E9EA7)
                    )
                }
            }
        }

        // 2. Interactive Current Shape vs Goal Shape Split Slider Hero
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF12131A),
            border = BorderStroke(1.dp, Color(0xFF262838)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "TRANSFORMATION MATRIX",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF00E676),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = if (currentRecord != null) "Week ${currentRecord.weekNumber} vs. Goal Target" else "Baseline vs. Goal Target",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (geminiActive) Color(0xFF00E676).copy(alpha = 0.15f) else Color(0xFF2A2B3D)
                    ) {
                        Text(
                            text = if (geminiActive) "AI ready" else "On this phone",
                            color = if (geminiActive) Color(0xFF00E676) else Color(0xFF9E9EA7),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                // Interactive Split Comparison Visual Card with Realistic Human Body Likeness
                var splitRatio by remember { mutableFloatStateOf(0.5f) }

                val baselineKey = remember(p.gender) { ExerciseImageLoader.getBaselineKey(p.gender) }
                var baselineBitmap by remember(baselineKey) { mutableStateOf(ExerciseImageLoader.getCachedPhysique(baselineKey)) }
                LaunchedEffect(baselineKey) {
                    if (baselineBitmap == null) {
                        baselineBitmap = ExerciseImageLoader.loadPhysiqueBitmap(baselineKey)
                    }
                }

                // The user's own photo when there is one. An illustration is always labelled as an example.
                var currentPhoto by remember(currentRecord?.frontPhotoUri) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
                LaunchedEffect(currentRecord?.frontPhotoUri) { currentPhoto = currentRecord?.frontPhotoUri?.let { PlatformImageLoader.loadExerciseImage(it, "") } }

                val goalKey = remember(p.goalArchetype, p.gender) { ExerciseImageLoader.getPhysiqueKey(p.goalArchetype, p.gender) }
                var goalBitmap by remember(goalKey) { mutableStateOf(ExerciseImageLoader.getCachedPhysique(goalKey)) }
                LaunchedEffect(goalKey) {
                    goalBitmap = ExerciseImageLoader.loadPhysiqueBitmap(goalKey)
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF090A0F))
                ) {
                    // Left & Right Split Layout
                    Row(Modifier.fillMaxSize()) {
                        // Left Side: Current Physical Progress (Realistic Baseline Likeness)
                        Box(
                            modifier = Modifier
                                .weight(splitRatio.coerceIn(0.1f, 0.9f))
                                .fillMaxHeight()
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF1E202C), Color(0xFF111218))
                                    )
                                )
                                .padding(10.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.Black.copy(alpha = 0.75f)
                                ) {
                                    Text(
                                        text = if (currentPhoto != null) "YOUR WEEK ${currentRecord?.weekNumber}" else "EXAMPLE, NOT YOU",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }

                                // Realistic human body photo with user's face swapped
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(vertical = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val shown = currentPhoto ?: baselineBitmap
                                    if (shown != null) {
                                        Image(
                                            bitmap = shown,
                                            contentDescription = if (currentPhoto != null) "Your front check-in photo" else "Example physique image",
                                            contentScale = ContentScale.Crop,
                                            alignment = Alignment.TopCenter,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(8.dp))
                                        )
                                    } else {
                                        // Stylized physique silhouette illustration fallback
                                        Canvas(modifier = Modifier.size(90.dp, 120.dp)) {
                                            val cx = size.width / 2f
                                            val cy = size.height / 2f
                                            drawCircle(Color(0xFFFFB300), radius = 16f, center = Offset(cx, cy - 35f))
                                            drawRoundRect(
                                                color = Color(0xFF4A4E69),
                                                topLeft = Offset(cx - 20f, cy - 15f),
                                                size = androidx.compose.ui.geometry.Size(40f, 48f),
                                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f)
                                            )
                                            drawLine(Color(0xFF4A4E69), Offset(cx - 10f, cy + 33f), Offset(cx - 10f, cy + 60f), strokeWidth = 7f)
                                            drawLine(Color(0xFF4A4E69), Offset(cx + 10f, cy + 33f), Offset(cx + 10f, cy + 60f), strokeWidth = 7f)
                                        }
                                    }
                                }

                                Text(
                                    text = currentRecord?.weightLbs?.let { "$it lbs" } ?: p.bodyWeight?.let { "$it ${p.unit}" } ?: "Baseline logged",
                                    color = Color(0xFFD1D1D6),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Right Side: Locked Goal Avatar Target (Realistic Target Physique)
                        Box(
                            modifier = Modifier
                                .weight((1f - splitRatio).coerceIn(0.1f, 0.9f))
                                .fillMaxHeight()
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF1A1726), Color(0xFF261220))
                                    )
                                )
                                .padding(10.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween,
                                horizontalAlignment = Alignment.End
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFFFF2D55).copy(alpha = 0.9f)
                                ) {
                                    Text(
                                        text = "GOAL EXAMPLE",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        maxLines = 1
                                    )
                                }

                                // Realistic goal physique avatar with peak muscular definition
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                        .padding(vertical = 4.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (goalBitmap != null) {
                                        Image(
                                            bitmap = goalBitmap!!,
                                            contentDescription = "Realistic Goal Physique: ${p.goalArchetype}",
                                            contentScale = ContentScale.Crop,
                                            alignment = Alignment.TopCenter,
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .clip(RoundedCornerShape(8.dp))
                                        )
                                    } else {
                                        Canvas(modifier = Modifier.size(90.dp, 120.dp)) {
                                            val cx = size.width / 2f
                                            val cy = size.height / 2f
                                            drawCircle(Color(0xFFFFB300), radius = 18f, center = Offset(cx, cy - 35f))
                                            drawRoundRect(
                                                color = Color(0xFFFF2D55),
                                                topLeft = Offset(cx - 24f, cy - 15f),
                                                size = androidx.compose.ui.geometry.Size(48f, 50f),
                                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(10f, 10f)
                                            )
                                            drawLine(Color(0xFFFF2D55), Offset(cx - 12f, cy + 35f), Offset(cx - 12f, cy + 62f), strokeWidth = 8f)
                                            drawLine(Color(0xFFFF2D55), Offset(cx + 12f, cy + 35f), Offset(cx + 12f, cy + 62f), strokeWidth = 8f)
                                        }
                                    }
                                }

                                Text(
                                    text = p.goalArchetype,
                                    color = Color(0xFFFF6482),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Divider handle
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .width(3.dp)
                            .align(Alignment.Center)
                            .background(Color.White)
                    )
                }

                // Slider control to compare Current vs Goal
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(if (currentPhoto != null) "Your photo" else "Example", style = MaterialTheme.typography.labelSmall, color = Color(0xFF8E8E93))
                    Slider(
                        value = splitRatio,
                        onValueChange = { splitRatio = it },
                        modifier = Modifier.weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFFF2D55),
                            activeTrackColor = Color(0xFFFF2D55),
                            inactiveTrackColor = Color(0xFF2A2B3D)
                        )
                    )
                    Text("Goal Target", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF2D55), fontWeight = FontWeight.Bold)
                }

                // AI Coach Multimodal Vision Feedback
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1A1C27),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("🤖", fontSize = 16.sp)
                            Text(
                                text = "CHECK-IN NOTES",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF00E676),
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Text(
                            text = currentRecord?.aiAnalysis
                                ?: "Log your first photo check-in to start comparing weeks.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color(0xFFE0E0E6),
                            lineHeight = 20.sp
                        )
                    }
                }

                // 2B. BodySpec Target Dream Physique (Gender matched to registered profile)
                val userGender = if (p.gender.equals("Female", ignoreCase = true)) "Female" else "Male"
                val availableArchetypes = remember(userGender) { getArchetypesForGender(userGender) }
                val activeArchetype = availableArchetypes.find {
                    it.id.equals(p.goalArchetype, ignoreCase = true) || it.name.equals(p.goalArchetype, ignoreCase = true)
                } ?: availableArchetypes.first()

                var showAllBodyTypesModal by remember { mutableStateOf(false) }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF14151E),
                    border = BorderStroke(1.dp, Color(0xFF232535)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // Section Header with "All Body Types" Action
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = "BODY SPEC DREAM PHYSIQUE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF2D55),
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = "Active Goal Target",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                            }

                            // "All Body Types" button
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFFFF2D55).copy(alpha = 0.15f),
                                border = BorderStroke(1.dp, Color(0xFFFF2D55).copy(alpha = 0.4f)),
                                modifier = Modifier.clickable { showAllBodyTypesModal = true }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Tune,
                                        contentDescription = null,
                                        tint = Color(0xFFFF2D55),
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "All Body Types",
                                        color = Color(0xFFFF2D55),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        // Active Locked Dream Physique Card (tapping opens popup too)
                        val activeArchKey = activeArchetype.imageAssetKey.ifBlank {
                            ExerciseImageLoader.getPhysiqueKey(activeArchetype.id, userGender)
                        }
                        var activeArchBitmap by remember(activeArchKey) {
                            mutableStateOf(ExerciseImageLoader.getCachedPhysique(activeArchKey))
                        }
                        LaunchedEffect(activeArchKey) {
                            if (activeArchBitmap == null) {
                                activeArchBitmap = ExerciseImageLoader.loadPhysiqueBitmap(activeArchKey)
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF1F1D2B),
                            border = BorderStroke(2.dp, Color(0xFFFF2D55)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAllBodyTypesModal = true }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Realistic Human Body Thumbnail with Dhilip's face swapped
                                Box(
                                    modifier = Modifier
                                        .size(80.dp, 108.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF090A0F)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (activeArchBitmap != null) {
                                        Image(
                                            bitmap = activeArchBitmap!!,
                                            contentDescription = activeArchetype.name,
                                            contentScale = ContentScale.Crop,
                                            alignment = Alignment.TopCenter,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Text("🎯", fontSize = 28.sp)
                                    }
                                }

                                // Details Column
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = activeArchetype.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = Color(0xFF00E676).copy(alpha = 0.15f)
                                        ) {
                                            Text(
                                                text = activeArchetype.targetBodyFat,
                                                color = Color(0xFF00E676),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                maxLines = 1
                                            )
                                        }

                                        Text(
                                            text = activeArchetype.subtitle,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color(0xFFFF6482),
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                    }

                                    Text(
                                        text = activeArchetype.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFF9E9EA7),
                                        lineHeight = 15.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    // Focus areas chips
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(top = 2.dp)
                                    ) {
                                        activeArchetype.focusAreas.take(3).forEach { area ->
                                            Surface(
                                                shape = RoundedCornerShape(4.dp),
                                                color = Color(0xFF252738)
                                            ) {
                                                Text(
                                                    text = area,
                                                    color = Color(0xFFBDBDC7),
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(2.dp))

                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = Color(0xFFFF2D55).copy(alpha = 0.2f),
                                        border = BorderStroke(1.dp, Color(0xFFFF2D55))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("✓", color = Color(0xFFFF2D55), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                            Text("LOCKED ACTIVE TARGET", color = Color(0xFFFF2D55), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }

                        // Wide "Browse All Body Types" Button
                        OutlinedButton(
                            onClick = { showAllBodyTypesModal = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, Color(0xFF35374C)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = Color(0xFF181A26)
                            )
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SwapHoriz,
                                    contentDescription = null,
                                    tint = Color(0xFFFF2D55),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Browse & Compare All Body Types",
                                    color = Color(0xFFE2E2EA),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                if (showAllBodyTypesModal) {
                    AllBodyTypesSwipeableDialog(
                        userGender = userGender,
                        availableArchetypes = availableArchetypes,
                        activeGoalId = p.goalArchetype,
                        onSelectArchetype = { selectedArchId ->
                            val updated = p.copy(
                                goalArchetype = selectedArchId,
                                gender = userGender
                            )
                            vm.saveProfile(updated)
                            showAllBodyTypesModal = false
                        },
                        onDismiss = { showAllBodyTypesModal = false }
                    )
                }
            }
        }

        // 3. Weekly Photo Check-in History Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionTitle("Weekly Check-ins", "${checkins.size} check-ins recorded")
            Button(
                onClick = { showCheckinModal = true },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF2D55)),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Icon(Icons.Default.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Log Week ${checkins.size + 1}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (checkins.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color(0xFF151620),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("📸", fontSize = 36.sp)
                    Text(
                        text = "Start Your Visual Transformation",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Take Front and Side photos each week. They are saved on this phone. For each check-in you can choose whether to send them for AI analysis.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8E8E93),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(4.dp))
                    Button(
                        onClick = { showCheckinModal = true },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF2D55))
                    ) {
                        Text("Log Week 1 Baseline Photos")
                    }
                }
            }
        } else {
            // Horizontal Week Selector Tabs
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                checkins.forEachIndexed { idx, chk ->
                    FilterChip(
                        selected = selectedWeekIndex == idx,
                        onClick = { selectedWeekIndex = idx },
                        label = {
                            Text("Week ${chk.weekNumber} · ${chk.date}")
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color(0xFFFF2D55),
                            selectedLabelColor = Color.White
                        )
                    )
                }
            }

            // Selected Week Detail Card
            currentRecord?.let { chk ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF161722),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Week ${chk.weekNumber} Details",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            chk.weightLbs?.let { wt ->
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = Color(0xFF242635)
                                ) {
                                    val delta = baselineRecord?.weightLbs?.let { wt - it }
                                    Text(
                                        text = "$wt lbs" + (if (delta != null && delta != 0.0) " (${if (delta > 0) "+" else ""}${decimal(delta)} lbs)" else ""),
                                        color = if (delta != null && delta < 0) Color(0xFF00E676) else Color.White,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        // Front and Side Photos Grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Front View Card
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0D0E15),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(130.dp)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CheckinPhoto(chk.frontPhotoUri, "Front view photo")
                                }
                            }

                            // Side View Card
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFF0D0E15),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(130.dp)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CheckinPhoto(chk.sidePhotoUri, "Side view photo")
                                }
                            }
                        }

                        // Checkin Vision Log
                        chk.aiAnalysis?.let { note ->
                            Text(
                                text = "Analysis: $note",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFB0B0BD)
                            )
                        }
                    }
                }
            }
        }
    }

    // Modal to log new weekly photo check-in
    if (showCheckinModal) {
        WeeklyCheckinDialog(
            nextWeekNumber = (checkins.maxOfOrNull { it.weekNumber } ?: 0) + 1,
            unit = p.unit,
            canAnalyze = geminiActive,
            isBusy = checkinBusy,
            onDismiss = { unused -> vm.discardPhotos(unused); showCheckinModal = false },
            onSubmit = { weekNum, weight, frontPath, sidePath, share ->
                vm.logWeeklyCheckin(
                    weekNumber = weekNum,
                    weight = weight,
                    frontPhotoUri = frontPath,
                    sidePhotoUri = sidePath,
                    shareForAnalysis = share,
                    onSaved = { showCheckinModal = false }
                )
            }
        )
    }
}

@Composable
private fun CheckinPhoto(path: String?, description: String) {
    var bitmap by remember(path) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(path) { bitmap = path?.let { PlatformImageLoader.loadExerciseImage(it, "") } }
    if (bitmap != null) {
        Image(bitmap!!, description, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    } else {
        Text(if (path == null) "No photo" else "Photo unavailable", color = Color(0xFF8E8E93))
    }
}

/**
 * Dialog to submit new weekly photo check-in.
 */
@Composable
private fun WeeklyCheckinDialog(
    nextWeekNumber: Int,
    unit: String,
    canAnalyze: Boolean,
    isBusy: Boolean,
    onDismiss: (unusedPhotos: List<String>) -> Unit,
    onSubmit: (Int, Double?, String, String, Boolean) -> Unit
) {
    var weightInput by rememberSaveable { mutableStateOf("") }
    var frontPath by rememberSaveable { mutableStateOf<String?>(null) }
    var sidePath by rememberSaveable { mutableStateOf<String?>(null) }
    var photoSourceFor by remember { mutableStateOf<String?>(null) }
    val picked = rememberSaveable(saver = androidx.compose.runtime.saveable.listSaver({ it.toList() }, { it.toMutableStateList() })) { mutableStateListOf<String>() }
    // Off every time: agreeing once doesn't agree to later check-ins.
    var share by remember { mutableStateOf(false) }
    fun use(side: String, path: String?) {
        if (path == null) return
        picked += path
        if (side == "front") frontPath = path else sidePath = path
    }
    var frontPreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var sidePreview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(frontPath) { frontPreview = frontPath?.let { PlatformImageLoader.loadExerciseImage(it, "") } }
    LaunchedEffect(sidePath) { sidePreview = sidePath?.let { PlatformImageLoader.loadExerciseImage(it, "") } }

    Dialog(onDismissRequest = { if (!isBusy) onDismiss(picked.toList()) }) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF171822),
            border = BorderStroke(1.dp, Color(0xFF2F3245)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Week $nextWeekNumber Photo Check-in",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    IconButton(onClick = { onDismiss(picked.toList()) }, enabled = !isBusy) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }
                }

                Text(
                    text = "Your photos are saved in the app's private storage on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF8E8E93)
                )

                val weightOk = weightInput.isBlank() || weightInput.toDoubleOrNull()?.let { it.isFinite() && com.adhils.fitness.core.toKg(it, unit) in 20.0..650.0 } == true
                // Weight input
                OutlinedTextField(
                    value = weightInput,
                    onValueChange = { weightInput = it },
                    label = { Text("Body weight ($unit)") },
                    isError = !weightOk,
                    supportingText = { if (!weightOk) Text("Check the number. Leave it blank to skip.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color(0xFFFF2D55),
                        unfocusedBorderColor = Color(0xFF383B4F)
                    )
                )

                // Front and Side Photo Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { photoSourceFor = "front" },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (frontPath != null) Color(0xFF00E676).copy(alpha = 0.15f) else Color.Transparent
                        )
                    ) {
                        Icon(if (frontPath != null) Icons.Default.Check else Icons.Default.CameraAlt, contentDescription = null, tint = if (frontPath != null) Color(0xFF00E676) else Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(if (frontPath != null) "Front OK" else "Front Photo", color = if (frontPath != null) Color(0xFF00E676) else Color.White, fontSize = 12.sp)
                    }

                    OutlinedButton(
                        onClick = { photoSourceFor = "side" },
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = if (sidePath != null) Color(0xFF00E676).copy(alpha = 0.15f) else Color.Transparent
                        )
                    ) {
                        Icon(if (sidePath != null) Icons.Default.Check else Icons.Default.CameraAlt, contentDescription = null, tint = if (sidePath != null) Color(0xFF00E676) else Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(if (sidePath != null) "Side OK" else "Side Photo", color = if (sidePath != null) Color(0xFF00E676) else Color.White, fontSize = 12.sp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    frontPreview?.let { Image(it, "Front check-in photo", Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) }
                    sidePreview?.let { Image(it, "Side check-in photo", Modifier.size(96.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop) }
                }

                if (canAnalyze) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = share, onCheckedChange = { share = it }, enabled = !isBusy)
                        Text("Also send for AI analysis", color = Color.White)
                    }
                    Text(
                        text = "If ticked, both photos, plus your previous front photo if there is one, go to Google Gemini through your AI service. If you use your home backend instead, it also receives your weight and keeps a copy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFB0B0BD)
                    )
                } else Text("AI analysis isn't available right now. Photos stay on this phone.", style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0B0BD))

                // Submit Button
                Button(
                    onClick = {
                        val wt = weightInput.toDoubleOrNull()
                        if (frontPath != null && sidePath != null) onSubmit(nextWeekNumber, wt, frontPath!!, sidePath!!, share && canAnalyze)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFF2D55)),
                    shape = RoundedCornerShape(12.dp),
                    enabled = !isBusy && frontPath != null && sidePath != null && weightOk
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = Color.White)
                    } else {
                        Text(if (share && canAnalyze) "Save and send for analysis" else "Save on this phone", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    photoSourceFor?.let { side ->
        AlertDialog(
            onDismissRequest = { photoSourceFor = null },
            title = { Text("Add ${side} photo") },
            text = { Text("Take a photo or select one from your library.") },
            confirmButton = { TextButton(onClick = {
                photoSourceFor = null
                PlatformPhotoPicker.takePhoto { use(side, it) }
            }) { Text("Camera") } },
            dismissButton = { TextButton(onClick = {
                photoSourceFor = null
                PlatformPhotoPicker.pickPhoto { use(side, it) }
            }) { Text("Library") } }
        )
    }
}

/**
 * Interactive Popup Modal displaying BodySpec body types one-by-one in a swipeable horizontal carousel.
 * Allows user to swipe left/right, inspect realistic human body likeness with face swapping,
 * and lock the desired body type as their active goal target.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AllBodyTypesSwipeableDialog(
    userGender: String,
    availableArchetypes: List<PhysiqueArchetype>,
    activeGoalId: String,
    onSelectArchetype: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val initialPage = remember(availableArchetypes, activeGoalId) {
        val idx = availableArchetypes.indexOfFirst {
            it.id.equals(activeGoalId, ignoreCase = true) || it.name.equals(activeGoalId, ignoreCase = true)
        }
        if (idx >= 0) idx else 0
    }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { availableArchetypes.size })
    val coroutineScope = rememberCoroutineScope()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .wrapContentHeight()
                .clip(RoundedCornerShape(20.dp)),
            color = Color(0xFF13141E),
            border = BorderStroke(1.dp, Color(0xFF2E3147))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = if (userGender.equals("Female", ignoreCase = true)) "FEMALE BODY SHAPES" else "MALE SOMATOTYPES",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFFFF2D55),
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "Browse All Body Types",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(32.dp)
                            .background(Color(0xFF222434), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = Color(0xFFB0B0BE),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Text(
                    text = "Swipe left or right to inspect BodySpec somatotypes with realistic likeness and calibrated body fat targets.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF8E8E98),
                    lineHeight = 16.sp
                )

                // Swipeable Horizontal Pager
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(440.dp)
                ) { page ->
                    val arch = availableArchetypes[page]
                    val isLocked = (arch.id.equals(activeGoalId, ignoreCase = true) || arch.name.equals(activeGoalId, ignoreCase = true))
                    val archKey = arch.imageAssetKey.ifBlank {
                        ExerciseImageLoader.getPhysiqueKey(arch.id, userGender)
                    }
                    var archBitmap by remember(archKey) {
                        mutableStateOf(ExerciseImageLoader.getCachedPhysique(archKey))
                    }
                    LaunchedEffect(archKey) {
                        if (archBitmap == null) {
                            archBitmap = ExerciseImageLoader.loadPhysiqueBitmap(archKey)
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF191B26),
                        border = BorderStroke(
                            width = if (isLocked) 2.dp else 1.dp,
                            color = if (isLocked) Color(0xFFFF2D55) else Color(0xFF2B2E42)
                        ),
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(14.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceBetween
                        ) {
                            // Top Image & Counter Badge
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(210.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF090A0F)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (archBitmap != null) {
                                    Image(
                                        bitmap = archBitmap!!,
                                        contentDescription = arch.name,
                                        contentScale = ContentScale.Fit,
                                        alignment = Alignment.Center,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Text("🎯", fontSize = 38.sp)
                                }

                                // Top Right: Target Body Fat Pill
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color(0xFF00E676).copy(alpha = 0.9f),
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = arch.targetBodyFat,
                                        color = Color.Black,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }

                                // Top Left: Page Index Pill
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = Color.Black.copy(alpha = 0.75f),
                                    modifier = Modifier
                                        .align(Alignment.TopStart)
                                        .padding(8.dp)
                                ) {
                                    Text(
                                        text = "${page + 1} / ${availableArchetypes.size}",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            // Details Section
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = arch.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Text(
                                    text = arch.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFFFF6482),
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                Text(
                                    text = arch.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFF9E9EA7),
                                    lineHeight = 15.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                )

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(top = 2.dp)
                                ) {
                                    arch.focusAreas.forEach { area ->
                                        Surface(
                                            shape = RoundedCornerShape(4.dp),
                                            color = Color(0xFF252738)
                                        ) {
                                            Text(
                                                text = area,
                                                color = Color(0xFFBDBDC7),
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            // Selection Button
                            if (isLocked) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xFFFF2D55).copy(alpha = 0.2f),
                                    border = BorderStroke(1.dp, Color(0xFFFF2D55)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxSize(),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("✓", color = Color(0xFFFF2D55), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            "ACTIVE GOAL LOCKED",
                                            color = Color(0xFFFF2D55),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            } else {
                                Button(
                                    onClick = { onSelectArchetype(arch.id) },
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Color(0xFFFF2D55)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(40.dp)
                                ) {
                                    Text(
                                        text = "🎯 Lock As Goal Target",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                // Pager Bottom Controls: Prev Arrow, Dots, Next Arrow
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (pagerState.currentPage > 0) {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                }
                            }
                        },
                        enabled = pagerState.currentPage > 0,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Text(
                            text = "◀",
                            color = if (pagerState.currentPage > 0) Color.White else Color(0xFF4A4D62),
                            fontSize = 14.sp
                        )
                    }

                    // Dots row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        repeat(availableArchetypes.size) { index ->
                            val isSelected = pagerState.currentPage == index
                            Box(
                                modifier = Modifier
                                    .size(if (isSelected) 8.dp else 6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isSelected) Color(0xFFFF2D55) else Color(0xFF44475E)
                                    )
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (pagerState.currentPage < availableArchetypes.size - 1) {
                                coroutineScope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                }
                            }
                        },
                        enabled = pagerState.currentPage < availableArchetypes.size - 1,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Text(
                            text = "▶",
                            color = if (pagerState.currentPage < availableArchetypes.size - 1) Color.White else Color(0xFF4A4D62),
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}
