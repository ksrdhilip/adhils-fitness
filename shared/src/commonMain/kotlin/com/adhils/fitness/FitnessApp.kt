package com.adhils.fitness

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*

@Composable
fun FitnessApp(vm: FitnessViewModel = remember { FitnessViewModel() }, initialRoute: String? = null) {
    val store by vm.store.collectAsState()
    val ready by vm.ready.collectAsState()
    val error by vm.error.collectAsState()
    val loadProblem by vm.loadProblem.collectAsState()
    val record = store.selected

    FitnessTheme(record.state.profile.theme) {
        if (!ready) {
            Surface(Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        } else if (loadProblem != null) {
            RecoveryScreen(loadProblem!!, vm)
        } else {
            key(record.id) {
                AppContent(vm, store, record.state, initialRoute)
            }
        }
        error?.let { text ->
            AlertDialog(
                onDismissRequest = { vm.error.value = null },
                title = { Text("Could not complete that action") },
                text = { Text(text) },
                confirmButton = { TextButton(onClick = { vm.error.value = null }) { Text("OK") } }
            )
        }
    }
}

@Composable
private fun AppContent(vm: FitnessViewModel, store: ProfileStore, state: AppState, initialRoute: String? = null) {
    var route by rememberSaveable { mutableStateOf(initialRoute ?: if (state.profile.onboardingComplete) "today" else "welcome") }
    val navStack = remember { mutableStateListOf<String>() }
    var profiles by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val pageScroll = remember(route, if (route == "active") state.active?.currentExercise else null) { ScrollState(0) }
    val roots = listOf("today", "workout", "nutrition", "rest", "devices")
    val labels = listOf("Today", "Workout", "Nutrition", "Rest", "Devices")
    val icons = listOf(Icons.Default.Home, Icons.Default.FitnessCenter, Icons.Default.Restaurant, Icons.Default.Bedtime, Icons.Default.Watch)
    val tools = mapOf("workouts" to "Exercises & history", "progress" to "Body & recovery", "coach" to "Coach", "settings" to "Settings")
    val snack = remember { SnackbarHostState() }
    val removed by vm.removedFood.collectAsState()
    val glass by vm.glassAdded.collectAsState()
    val notice by vm.notice.collectAsState()
    var lastGlass by remember { mutableStateOf(vm.glassAdded.value) }
    LaunchedEffect(removed) {
        val r = removed ?: return@LaunchedEffect
        val result = snack.showSnackbar("Removed ${r.entry.name.ifBlank { "food photo" }}", "Put back", duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) vm.putBackFood() else if (vm.removedFood.value == r) vm.forgetRemoved()
    }
    LaunchedEffect(glass) {
        val g = glass ?: return@LaunchedEffect
        if (g == lastGlass) return@LaunchedEffect
        lastGlass = g
        // Never cut short a "Put back" offer: dismissing it would delete the photo.
        if (vm.removedFood.value == null) snack.currentSnackbarData?.dismiss()
        val total = vm.store.value.selected.state.diary.waterOn(calendarDay().epochDay).sumOf { it.ml }
        if (snack.showSnackbar("Added ${g.ml} mL · ${grouped(total)} mL today", "Undo", duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.undoGlass(g)
    }
    LaunchedEffect(notice) { notice?.let { snack.showSnackbar(it); vm.notice.value = null } }

    fun navigateTo(dest: String) {
        if (route != dest) {
            navStack.add(route)
            route = dest
        }
    }

    /** Tabs replace each other; anything else opens on top and can be closed with Back. */
    fun navigateRoot(dest: String) {
        if (dest in roots) { navStack.clear(); route = dest } else navigateTo(dest)
    }

    fun back() {
        if (navStack.isNotEmpty()) {
            route = navStack.removeAt(navStack.lastIndex)
        } else {
            route = if (route == "active") "today" else "today"
        }
    }

    fun showExercise(id: String) {
        navigateTo("exercise:$id")
    }

    fun showHowTo(id: String) {
        navigateTo("howto:$id")
    }

    // Back goes to Today first, and leaves the app only from there.
    PlatformBackHandler(route != "today" && route != "welcome") {
        back()
    }

    PairingDialog(vm) { navigateTo("settings") }

    // Keep screen awake while workout is started/active or camera is open
    val isWorkoutActive = state.active != null || route == "active" || route.startsWith("camera")
    DisposableEffect(isWorkoutActive) {
        PlatformScreen.setKeepScreenOn(isWorkoutActive)
        onDispose {
            PlatformScreen.setKeepScreenOn(false)
        }
    }

    if (route == "welcome") {
        WelcomeScreen(
            onStart = { route = "onboarding_quiz" },
            onLogIn = { if (store.profiles.size > 1) profiles = true else route = "onboarding_quiz" }
        )
        return
    }

    if (route.startsWith("onboarding_quiz")) {
        val initialStep = route.substringAfter(":", "").toIntOrNull() ?: 0
        OnboardingQuestionnaire(
            initialProfile = state.profile,
            initialStep = initialStep,
            onFinish = {
                vm.saveProfile(it)
                route = "today"
            },
            onBackToWelcome = {
                route = "welcome"
            }
        )
        return
    }

    if (route.startsWith("camera")) {
        val exerciseIdParam = route.substringAfter(":", "").takeIf { it.isNotBlank() && it != "camera" }
        val currentExercise = exerciseIdParam?.let { Catalog.byId[it] }
            ?: state.active?.let { s -> s.plan.getOrNull(s.currentExercise)?.exerciseId?.let { Catalog.byId[it] } }
            ?: Catalog.byId["goblet-squat"]
            ?: Catalog.exercises.first()

        CameraCoachScreen(
            exercise = currentExercise,
            state = state,
            vm = vm,
            onBack = ::back
        ) { reps, seconds, notes ->
            state.active?.let { s ->
                CameraDraft.value = CameraSetDraft(store.selectedId, s.id, currentExercise.id, reps, seconds, notes)
            }
            back()
        }
        return
    }

    // One clock for every tab, so the day changes at midnight even if the app stays open.
    var today by remember { mutableStateOf(calendarDay()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(10_000); calendarDay().let { if (it.epochDay != today.epochDay) today = it } } }
    CompositionLocalProvider(LocalToday provides today) { BoxWithConstraints {
        val tablet = maxWidth >= 600.dp
        Scaffold(snackbarHost = { SnackbarHost(snack) }, bottomBar = {
            if (!tablet && route in roots) NavigationBar {
                roots.forEachIndexed { i, name ->
                    NavigationBarItem(
                        selected = route == name,
                        onClick = {
                            navStack.clear()
                            route = name
                        },
                        icon = { Icon(icons[i], labels[i]) },
                        label = {
                            // Five labels can't all double in size, so these stop growing before they get cut off.
                            val density = androidx.compose.ui.platform.LocalDensity.current
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density, minOf(density.fontScale, 1.1f))) { Text(labels[i], maxLines = 1) }
                        }
                    )
                }
            }
        }) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (tablet && route in roots) NavigationRail {
                    roots.forEachIndexed { i, name ->
                        NavigationRailItem(
                            selected = route == name,
                            onClick = {
                                navStack.clear()
                                route = name
                            },
                            icon = { Icon(icons[i], labels[i]) },
                            label = { Text(labels[i]) }
                        )
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(pageScroll).padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Column(Modifier.widthIn(max = 700.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        tools[route]?.let { ScreenHeader(it, ::back) }
                        if (route in roots) ScreenHeader("ADhils Fitness", action = {
                            IconButton(onClick = { navigateTo("settings") }, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Settings, "Settings") }
                            FilledTonalButton(onClick = { profiles = true }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Profile: ${state.profile.name.ifBlank { "Athlete" }}. Switch profile" }) {
                                Text(state.profile.name.ifBlank { "Athlete" }.take(12) + " ▾", maxLines = 1)
                            }
                        })
                        when {
                            route == "profile" -> ProfileScreen(state.profile, onSave = { vm.saveProfile(it); back() }, onBack = if (state.profile.onboardingComplete) ({ back() }) else ({ route = "welcome" }))
                            route == "today" -> TodayDashboard(state, vm, ::navigateRoot)
                            route == "nutrition" -> NutritionScreen(state, vm)
                            route == "rest" -> RestScreen(state, vm, ::navigateRoot)
                            route == "devices" -> DevicesScreen(state, vm)
                            route == "workout" -> WorkoutHub(state, vm, ::navigateRoot) {
                                WorkoutBuilder(state, vm, { navigateTo("checkin") }, { navigateTo("active") }, ::showExercise, { navigateTo("workouts") }, onCameraExercise = { navigateTo("camera:$it") })
                            }
                            route == "checkin" -> CheckInScreen(state.profile, { vm.start(it); navigateTo("active") }, { back() }) { check ->
                                val targetNote = if (check.targetMuscles.isNotEmpty()) " Target muscles: ${check.targetMuscles.joinToString(", ")}."
                                else if (check.focus.startsWith("Fresh") || check.focus.startsWith("Auto")) " Freshest recovered muscles: ${Recovery.freshestMuscles(state, 4).joinToString(", ")}."
                                else ""
                                val prompt = "I am feeling ${check.feeling} today (energy ${check.energy}/5, soreness ${check.soreness}/2). My focus today is ${check.focus} and I have ${check.minutes} minutes.$targetNote Please propose today's workout exercise list using the available catalog exercises (with replacePlan: true)."
                                vm.ask(prompt, false, planRequested = true)
                                navigateTo("coach")
                            }
                            route == "workouts" -> LibraryScreen(
                                state,
                                ::showExercise,
                                { vm.start(CheckIn(minutes = state.profile.minutes), it); navigateTo("active") },
                                { navigateTo("summary:$it") },
                                onCameraExercise = { exId ->
                                    navigateTo("camera:$exId")
                                }
                            )
                            route == "active" -> {
                                val s = state.active
                                if (s != null) {
                                    WorkoutScreen(
                                        state = state,
                                        s = s,
                                        vm = vm,
                                        onBack = ::back,
                                        onExercise = ::showExercise,
                                        onCamera = { navigateTo("camera") },
                                        onFinish = {
                                            vm.finish()
                                            navigateTo("summary:${s.id}")
                                        }
                                    )
                                } else {
                                    EmptyState("Getting your workout ready", "Your sets are saved as you train.")
                                }
                            }
                            route.startsWith("exercise:") -> ExerciseScreen(
                                id = route.substringAfter(":"),
                                state = state,
                                vm = vm,
                                onBack = ::back,
                                onOpenHowTo = ::showHowTo,
                                onOpenCameraCoach = {
                                    navigateTo("camera:" + route.substringAfter(":"))
                                }
                            )
                            route.startsWith("howto:") -> {
                                val raw = route.substringAfter(":")
                                val exId = raw.substringBefore(":")
                                val tabIndex = raw.substringAfter(":", "").toIntOrNull() ?: 0
                                HowToScreen(
                                    exerciseId = exId,
                                    onBack = ::back,
                                    youtubeUrl = state.videos[exId],
                                    initialTab = tabIndex
                                )
                            }
                            route.startsWith("summary:") -> state.sessions.find { it.id == route.substringAfter(":") }?.let { SummaryScreen(it, state, vm, { navStack.clear(); route = "today" }, { navigateTo("coach") }) }
                            route == "progress" -> ProgressScreen(state, vm)
                            route == "coach" -> CoachScreen(state, vm, { navigateTo("active") })
                            route == "settings" -> SettingsScreen(state, vm, { navigateTo("profile") }, { profiles = true })
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
        }
    } }
    if (profiles) ProfilePicker(store, onSelect = { vm.selectProfile(it); profiles = false }, onAdd = { vm.addProfile(it); profiles = false }, onRemove = { vm.removeProfile(it); profiles = false }, onDismiss = { profiles = false })
    if (leave) AlertDialog(
        onDismissRequest = { leave = false },
        title = { Text("Leave this workout?") },
        text = { Text("Your completed sets are saved for ${state.profile.name}. You can resume from Today.") },
        confirmButton = { TextButton(onClick = { leave = false; route = "today" }) { Text("Save and leave") } },
        dismissButton = {
            Row {
                TextButton(onClick = { leave = false }) { Text("Continue") }
                TextButton(onClick = { leave = false; discard = true }) { Text("Discard") }
            }
        }
    )
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Discard this workout?") },
        text = { Text("This removes its logged sets from this profile.") },
        confirmButton = { TextButton(onClick = { vm.discard(); discard = false; route = "today" }) { Text("Discard workout") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep it") } }
    )
}
