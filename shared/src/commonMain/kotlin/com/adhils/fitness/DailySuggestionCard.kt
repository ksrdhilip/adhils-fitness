package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*
import kotlinx.datetime.*

/** The user's local calendar day. */
fun calendarDay(now: Long = nowMillis()): CalendarDay {
    val zone = TimeZone.currentSystemDefault()
    fun day(at: Long) = Instant.fromEpochMilliseconds(at).toLocalDateTime(zone).date
    val today = day(now)
    return CalendarDay(today.toEpochDays().toLong(), today.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }) { day(it).toEpochDays().toLong() }
}

/** Today, kept current by the app shell. */
val LocalToday = staticCompositionLocalOf { calendarDay() }

fun startOfEpochDay(day: Long): Long = LocalDate.fromEpochDays(day.toInt()).atStartOfDayIn(TimeZone.currentSystemDefault()).toEpochMilliseconds()

/** Today's suggestion. It works offline, and nothing starts, is shared or is scheduled from here without a tap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DailySuggestionCard(state: AppState, vm: FitnessViewModel, onOpenWorkout: () -> Unit) {
    val profileId = vm.store.collectAsState().value.selectedId
    val day = LocalToday.current
    val stored by vm.choices.collectAsState()
    var changing by remember { mutableStateOf(false) }
    var equipment by remember { mutableStateOf(false) }
    var swapping by remember { mutableStateOf<String?>(null) }
    // Shared with Today, and kept while moving between tabs.
    val plan = remember(state, stored, day.epochDay) { DailyPlanner.plan(state, day, stored) }
    val (suggestion, session, planned, choices) = plan

    PanelCard {
        SmallLabel("TODAY'S SUGGESTION · ${day.weekday.uppercase()}")
        Text(suggestion.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        suggestion.reasons.forEach { Text(it) }
        choices.muscle?.takeIf { choices.focus == null }?.let { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                SmallLabelBox("Includes ${m.lowercase()}, as you asked.", Modifier.weight(1f))
                TextButton(onClick = { vm.choose { it.copy(muscle = null, swaps = emptyList()) } }) { Text("Undo") }
            }
        }
        suggestion.cautions.forEach { Text("⚠ $it", color = MaterialTheme.colorScheme.error) }

        session?.plan?.forEach { item ->
            val e = Catalog.get(item.exerciseId)
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, fontWeight = FontWeight.SemiBold)
                    SmallLabel("${item.sets} × " + (if (e.timed) "${item.seconds}s" else "${item.minReps}–${item.maxReps}") +
                        (if (item.weightKg > 0) " · ${weightLabel(item.weightKg, state.profile)}" else "") + " · ${e.equipment}")
                }
                TextButton(onClick = { swapping = item.exerciseId }) { Text("Swap") }
            }
        }

        when (suggestion.kind) {
            DailyKind.RESUME -> PrimaryButton("Resume workout", onClick = onOpenWorkout)
            DailyKind.REST, DailyKind.DONE -> OutlinedButton(onClick = { vm.decideToday(day.epochDay, "train") }) {
                Text(if (suggestion.kind == DailyKind.DONE) "Suggest another workout" else "Train anyway")
            }
            else -> {
                val blocked = state.active?.results?.isNotEmpty() == true
                PrimaryButton("Start this workout", session != null && !blocked) { session?.let { vm.startSuggestion(it, profileId); onOpenWorkout() } }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { changing = !changing }) { Text(if (changing) "Hide options" else "Change it") }
                    TextButton(onClick = { vm.decideToday(day.epochDay, "rest") }) { Text("Rest today") }
                }
            }
        }
        if (changing && suggestion.check != null) {
            SmallLabel("HOW DO YOU FEEL?")
            Chips(listOf("Good", "Tired", "Sore / Stiff", "Energized"), choices.feeling) { f -> vm.choose { it.copy(feeling = f, swaps = emptyList()) } }
            SmallLabel("TIME")
            Chips(listOf("15", "20", "30", "40", "45", "60", "75"), suggestion.check!!.minutes.toString()) { m -> vm.choose { it.copy(minutes = m.toInt(), swaps = emptyList()) } }
            SmallLabel("FOCUS")
            Chips(listOf("Freshest Muscles (Auto)", "Full Body", "Upper Body", "Lower Body", "Core & Mobility"), suggestion.check!!.focus) { f -> vm.choose { it.copy(focus = f, swaps = emptyList()) } }
        }
        HorizontalDivider()
        FilterChip(selected = choices.noGym, onClick = { vm.choose { it.copy(noGym = !it.noGym, swaps = emptyList()) } }, label = { Text("No gym or equipment today") })
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            SmallLabelBox("Training at ${state.profile.gymPreset}: ${DailyPlanner.ownedLabel(state.profile)}", Modifier.weight(1f))
            TextButton(onClick = { equipment = true }) { Text("Place & equipment") }
        }
    }
    if (equipment) EquipmentDialog(state.profile, onDismiss = { equipment = false }) { preset, owned -> vm.confirmEquipment(preset, owned); equipment = false }
    swapping?.let { old ->
        val current = session
        val options = remember(old, current, planned) {
            val used = current?.plan?.map { it.exerciseId }.orEmpty().toSet()
            val same = Catalog.alternatives(old, planned.profile).filter { it.id !in used && it.id !in BeginnerGym.specialIds }
            val muscles = Recovery.extractMuscles(Catalog.get(old)).toSet()
            (same + Catalog.exercises.filter { it.id !in used && it.id !in BeginnerGym.specialIds && PlanPolicy.allows(it, planned.profile) &&
                Recovery.extractMuscles(it).any { m -> m in muscles } }).distinct().take(15)
        }
        AlertDialog(
            onDismissRequest = { swapping = null },
            title = { Text("Swap ${Catalog.get(old).name}") },
            text = {
                ScrollingColumn {
                    if (options.isEmpty()) Text("No other exercise matches your equipment and exclusions.")
                    options.forEach { alt ->
                        OutlinedButton(onClick = {
                            vm.choose { it.copy(swaps = it.swaps + (old to alt.id)) }
                            swapping = null
                        }, modifier = Modifier.fillMaxWidth()) { Text("${alt.name} · ${alt.equipment}") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { swapping = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SmallLabelBox(text: String, modifier: Modifier) = Box(modifier) { SmallLabel(text) }

@Composable
private fun ScrollingColumn(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(options: List<String>, selected: String, onSelect: (String) -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { FilterChip(selected = selected == it, onClick = { onSelect(it) }, label = { Text(it.substringBefore(" (")) }) }
    }

/** Gyms differ, even within a chain, so the user ticks what theirs has. Nothing is assumed from a name. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EquipmentDialog(profile: Profile, initialPlace: String = profile.gymPreset, onDismiss: () -> Unit, onSave: (String, Set<String>) -> Unit) {
    var place by remember { mutableStateOf(initialPlace) }
    fun known(preset: String) = if (preset == profile.gymPreset) profile.equipment else profile.savedEquipment[preset] ?: emptySet()
    var owned by remember(place) { mutableStateOf(Equipment.normalize(known(place)) + "Bodyweight") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Where are you training?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Chips(listOf("Home Gym", "Commercial Gym", "Bodyweight / Travel"), place) { place = it }
                Text("Tick only what you know is there. Suggestions use nothing else.")
                Equipment.options.filterNot { it == "Bodyweight" }.forEach { item ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = item in owned, onCheckedChange = { owned = if (it) owned + item else owned - item })
                        Text(item)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(place, owned) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
