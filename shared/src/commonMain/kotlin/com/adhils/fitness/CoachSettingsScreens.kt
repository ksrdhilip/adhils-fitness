package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachScreen(state: AppState, vm: FitnessViewModel, onOpenWorkout: (() -> Unit)? = null) {
    val busy by vm.busy.collectAsState()
    val suggestion by vm.proposal.collectAsState()
    var message by remember { mutableStateOf("") }
    var feeling by remember { mutableStateOf("Good") }
    var focus by remember { mutableStateOf("Freshest Muscles (Auto)") }
    var targetMuscles by remember { mutableStateOf(emptySet<String>()) }
    var minutes by remember { mutableIntStateOf(state.profile.minutes) }
    var showBuilder by remember { mutableStateOf(true) }
    val geminiActive by vm.geminiActive.collectAsState()
    val freshest = remember(state) { Recovery.freshestMuscles(state, 4) }
    val week = state.sessions.filter { it.finishedAt != null && it.finishedAt!! >= nowMillis() - 7 * 86400000L }

    SectionTitle("Your coach", "Advice & workout builder for ${state.profile.name} · ${state.profile.goal}")

    ActivityCoachPanel(state, vm)

    // Goal Archetype & AI Engine Status Card
    PanelCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Column {
                SmallLabel("TARGET DREAM PHYSIQUE")
                Text("🎯 ${state.profile.goalArchetype}", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            }
            Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
                color = if (geminiActive) androidx.compose.ui.graphics.Color(0xFF00E676).copy(alpha = 0.15f) else androidx.compose.ui.graphics.Color(0xFF2A2B3D)
            ) {
                Text(
                    text = if (geminiActive && state.ai.coachAllowedAt != null) "AI assistant available" else "On-device plans",
                    color = if (geminiActive) androidx.compose.ui.graphics.Color(0xFF00E676) else androidx.compose.ui.graphics.Color(0xFF9E9EA7),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        PrimaryButton("Plan Workout for ${state.profile.goalArchetype}", !busy) {
            vm.generateGoalWorkout()
            onOpenWorkout?.invoke()
        }
    }

    CoachConsent(state, vm)
    PanelCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SectionTitle("Customize today’s workout", if (state.active != null) "Active: ${state.active!!.title}" else "No workout started yet")
            TextButton(onClick = { showBuilder = !showBuilder }) { Text(if (showBuilder) "Hide" else "Show") }
        }
        if (showBuilder) {
            SmallLabel("HOW ARE YOU FEELING TODAY?")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Energized", "Good", "Tired", "Sore / Stiff", "Recovering").forEach { item ->
                    FilterChip(selected = feeling == item, onClick = { feeling = item }, label = { Text(item) })
                }
            }
            SmallLabel("WHAT IS YOUR FOCUS TODAY?")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "Freshest Muscles (Auto)",
                    "Full Body",
                    "Upper Body",
                    "Lower Body",
                    "Push (Chest & Shoulders)",
                    "Pull (Back & Biceps)",
                    "Shoulders & Arms",
                    "Core & Mobility"
                ).forEach { item ->
                    FilterChip(selected = focus == item, onClick = { focus = item }, label = { Text(item) })
                }
            }
            SmallLabel("TIME AVAILABLE: ${minutes}m")
            Slider(value = minutes.toFloat(), onValueChange = { minutes = it.toInt() }, valueRange = 15f..90f, steps = 14)
            PrimaryButton("Generate Workout With AI", !busy) {
                val targetNote = if (targetMuscles.isNotEmpty()) " Target muscles: ${targetMuscles.joinToString(", ")}."
                else if (focus.startsWith("Fresh") || focus.startsWith("Auto")) " Freshest recovered muscles: ${freshest.joinToString(", ")}."
                else ""
                val prompt = "I feel $feeling today. Focus: $focus. Time: $minutes min.$targetNote Propose today's workout plan."
                vm.ask(prompt, false, planRequested = true)
            }
        }
    }
    suggestion?.let { reply ->
        PanelCard {
            SectionTitle("Coach Proposal", reply.explanation)
            reply.proposal?.let { change ->
                Text("Proposed: ${change.title ?: "Workout adjustments"} (${change.changes.size} exercises)")
                reply.provider.takeIf { it.isNotBlank() }?.let { SmallLabel("From: $it") }
                PrimaryButton("Accept & Replace Plan") { vm.applyProposal(); onOpenWorkout?.invoke() }
            }
        }
    }
    SectionTitle("Chat with Coach")
    state.chats.takeLast(10).forEach { entry ->
        PanelCard {
            SmallLabel(if (entry.role == "you") "YOU" else "COACH")
            Text(entry.text)
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(value = message, onValueChange = { message = it }, label = { Text("Ask your coach anything...") }, modifier = Modifier.weight(1f))
        Button(onClick = { vm.ask(message); message = "" }, enabled = message.isNotBlank() && !busy) { Text("Send") }
    }
}

@Composable
fun SettingsScreen(state: AppState, vm: FitnessViewModel, onProfile: () -> Unit, onProfiles: () -> Unit) {
    val status by vm.connectionStatus.collectAsState()
    val backendActive by vm.backendActive.collectAsState()
    val busy by vm.busy.collectAsState()
    var clear by remember { mutableStateOf(false) }
    var hostUrlInput by remember(state.profile.backendHostUrl) { mutableStateOf(state.profile.backendHostUrl) }
    var backendKeyInput by remember { mutableStateOf("") }
    var backendKeyError by remember { mutableStateOf<String?>(null) }

    PanelCard {
        SectionTitle(state.profile.name, "${state.profile.experience} · ${state.profile.days} days a week · Goal: ${state.profile.goalArchetype}")
        Row {
            TextButton(onClick = onProfile) { Text("Edit profile") }
            TextButton(onClick = onProfiles) { Text("Switch or add profile") }
        }
        SmallLabel("Workouts, progress and coach context are kept separately for each profile.")
    }
    AiPanel(state, vm)
    PanelCard {
        SectionTitle("Home server", if (backendActive) "Connected" else "Not connected right now")
        Text(status)
        OutlinedTextField(
            value = hostUrlInput,
            onValueChange = { hostUrlInput = it },
            label = { Text("Home server address") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        OutlinedTextField(
            value = backendKeyInput,
            onValueChange = { backendKeyInput = it },
            label = { Text(if (PlatformBackendClient.hasApiKey()) "Backend key saved · enter to replace" else "Backend access key") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        backendKeyError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                backendKeyError = null
                try {
                    if (backendKeyInput.isNotBlank()) {
                        PlatformBackendClient.saveApiKey(backendKeyInput)
                        backendKeyInput = ""
                    }
                    vm.updateBackendHost(hostUrlInput)
                } catch (e: Exception) {
                    backendKeyError = e.message ?: "Could not save backend key"
                }
            }) {
                Text("Test & Connect")
            }
            OutlinedButton(onClick = { vm.syncProfileToBackend() }) {
                Text("Sync Profile")
            }
        }
        SmallLabel("The app only sends data after the backend proves it holds the same key. It stores what you choose to sync." + if (state.ai.serviceUrl.isBlank()) " Without a separate AI service, it also answers AI requests." else " The AI assistant doesn't use it.")
    }
    SyncPanel(state, vm)
    PanelCard {
        SectionTitle("Appearance & preferences")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Dark", "Light", "System").forEach { theme ->
                FilterChip(selected = state.profile.theme == theme, onClick = { vm.edit { it.copy(profile = it.profile.copy(theme = theme)) } }, label = { Text(theme) })
            }
        }
        SettingSwitch("Spoken movement cues", state.profile.voice) { value -> vm.edit { it.copy(profile = it.profile.copy(voice = value)) } }
        SettingSwitch("Experimental movement cues", state.profile.experimentalCues) { value -> vm.edit { it.copy(profile = it.profile.copy(experimentalCues = value)) } }
    }
    PanelCard {
        val notifStatus = if (state.profile.workoutPreviewEnabled) "Active" else "Disabled"
        SectionTitle("Workout Reminders & Notifications", notifStatus)
        SettingSwitch("Workout reminders", state.profile.workoutPreviewEnabled) { enabled ->
            fun save(on: Boolean) = vm.saveProfile(state.profile.copy(workoutPreviewEnabled = on))
            if (enabled) PlatformNotification.requestPermission { granted ->
                save(granted)
                if (!granted) vm.error.value = "Allow notifications for ADhils Fitness in your phone's settings, then turn reminders on."
            } else save(false)
        }
        Text("${state.profile.workoutPreviewTime} · " + if (WorkoutNotificationManager.reminderDays(state.profile).size == 7) "every day" else state.profile.specificDays.joinToString(", "))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { WorkoutNotificationManager.sendTest(state.profile.workoutPreviewTime) }
            ) {
                Text("Test Notification")
            }
        }
    }
    PanelCard {
        SectionTitle("Reset & Maintenance")
        TextButton(onClick = { clear = true }) {
            Text("Clear ${state.profile.name}'s training data", color = MaterialTheme.colorScheme.error)
        }
        SmallLabel("ADhils Fitness 0.2.0")
    }

    if (clear) AlertDialog(
        onDismissRequest = { clear = false },
        title = { Text("Clear this profile's data?") },
        text = { Text("This permanently removes ${state.profile.name}'s workouts, measurements, routines, chats, food, water, sleep, habits, saved meals and photos from this phone and turns sync off. Profile settings stay." +
            if (state.profile.backendUserId != null) " A copy on your backend isn't deleted; use “Delete backend copy” for that." else "") },
        confirmButton = { TextButton(onClick = { vm.clearProfileData(); clear = false }) { Text("Clear data") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } }
    )
}

@Composable
private fun SettingSwitch(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
    ) {
        Text(label)
        Switch(checked = value, onCheckedChange = onChange)
    }
}

/** Asks before anything typed is sent to an AI provider. Without it the on-device coach and generator still work. */
@Composable
fun CoachConsent(state: AppState, vm: FitnessViewModel) = PanelCard {
    Toggle("AI assistant for questions and plans", null, state.ai.coachAllowedAt != null, vm::allowCoach)
    SmallLabel("When on, your question, the last few messages, your training goal, equipment, exclusions and, for meal ideas, what's left of your targets and names of foods you often log go to ${if (state.ai.serviceUrl.isBlank()) "your home backend" else "your AI service"} and Google Gemini. ${if (state.ai.serviceUrl.isBlank()) "Your home backend also adds your profile name. " else "Your name isn't sent. "}Weight, health readings and profile notes aren't sent. When off, everything stays on this phone.")
}

@Composable
private fun AiPanel(state: AppState, vm: FitnessViewModel) {
    val ai by vm.aiStatus.collectAsState()
    var address by remember(state.ai.serviceUrl) { mutableStateOf(state.ai.serviceUrl) }
    var code by remember { mutableStateOf("") }
    val waiting = DiaryRules.waiting(state.diary).size
    PanelCard {
        SectionTitle("AI assistant", ai.label)
        SmallLabel("Works over any internet connection. It doesn't need your home network, and sync doesn't need it.")
        if (waiting > 0) Text("$waiting photo${if (waiting == 1) "" else "s"} waiting for analysis")
        OutlinedTextField(address, { address = it.trim() }, label = { Text("AI service address (https://…)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(code, { code = it.trim() }, label = { Text("Access code, enter to set or replace") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { vm.setAiService(address, code); code = "" }) { Text("Save and check") }
            OutlinedButton(onClick = { vm.checkAi(); vm.checkBackend() }) { Text("Check again") }
        }
        if (state.ai.serviceUrl.isBlank()) SmallLabel("No separate service is set, so AI requests use your home server when it can be reached.")
        Toggle("Analyse food photos", "Each photo goes to the AI service and Google Gemini", state.diary.foodAnalysisAllowedAt != null, vm::allowFoodAnalysis)
    }
    CoachConsent(state, vm)
}
