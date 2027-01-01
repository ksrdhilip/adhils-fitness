package com.adhils.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*

/** Text and background pair for one topic. Every pair is at least 4.5:1 in both themes. */
data class Tone(val text: Color, val back: Color)
object Tones {
    @Composable private fun pick(light: Tone, dark: Tone) = if (MaterialTheme.colorScheme.background.luminance() < .5f) dark else light
    val water @Composable get() = pick(Tone(Color(0xFF154E8C), Color(0xFFE7F3FF)), Tone(Color(0xFFB5DBFF), Color(0xFF17304C)))
    val food @Composable get() = pick(Tone(Color(0xFF9A3520), Color(0xFFFFEBE0)), Tone(Color(0xFFFFC2AC), Color(0xFF472619)))
    val sleep @Composable get() = pick(Tone(Color(0xFF6A38A2), Color(0xFFF1E9FF)), Tone(Color(0xFFDCC6FF), Color(0xFF35254D)))
    val photo @Composable get() = pick(Tone(Color(0xFF303FAE), Color(0xFFE9EAFF)), Tone(Color(0xFFCBD0FF), Color(0xFF2A3160)))
    val move @Composable get() = pick(Tone(Color(0xFF126546), Color(0xFFE2F6EB)), Tone(Color(0xFF9BE8C2), Color(0xFF173B2C)))
}
@Composable fun largeText() = LocalDensity.current.fontScale > 1.3f
fun grouped(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
fun hours(minutes: Int) = "${minutes / 60}h ${(minutes % 60).toString().padStart(2, '0')}m"
fun clock(minute: Int): String = ((minute / 60 + 11) % 12 + 1).toString() + ":" + (minute % 60).toString().padStart(2, '0') + if (minute < 720) " AM" else " PM"

@Composable
fun TopicIcon(icon: ImageVector, tone: Tone) = Box(Modifier.size(42.dp).background(tone.back, RoundedCornerShape(14.dp)), Alignment.Center) { Icon(icon, null, tint = tone.text) }

@Composable
fun Tag(text: String, tone: Tone) = Surface(shape = RoundedCornerShape(50), color = tone.back) {
    Text(text, Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = tone.text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
}

/** One tap logs a glass. The drawing shows the size, and the label says it. */
@Composable
fun GlassButton(ml: Int, modifier: Modifier, onAdd: (Int) -> Unit) {
    val tone = Tones.water
    Surface(onClick = { onAdd(ml) }, shape = RoundedCornerShape(16.dp), color = tone.back, border = BorderStroke(1.dp, tone.text.copy(alpha = .25f)),
        modifier = modifier.heightIn(min = 84.dp).semantics { role = Role.Button }) {
        // The label belongs to the content, so the tappable surface itself is announced with it.
        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp).clearAndSetSemantics { contentDescription = "Add $ml milliliters of water" }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Illustration(when (ml) { 200 -> Drawings.glass200; 250 -> Drawings.glass250; else -> Drawings.glass500 }, Modifier.size(48.dp))
            Text("+$ml mL", color = tone.text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}
@Composable
fun PhotoButton(modifier: Modifier, onClick: () -> Unit) {
    val tone = Tones.photo
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = tone.back, border = BorderStroke(1.dp, tone.text.copy(alpha = .25f)),
        modifier = modifier.heightIn(min = 84.dp).semantics { role = Role.Button }) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp).clearAndSetSemantics { contentDescription = "Log food with a photo" }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
            Box(Modifier.size(48.dp), Alignment.Center) { Icon(Icons.Default.PhotoCamera, null, Modifier.size(30.dp), tint = tone.text) }
            Text("Food photo", color = tone.text, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }
}
/** Glasses and the photo shortcut in one row, or two by two when text is large. */
@Composable
fun QuickLogRow(onWater: (Int) -> Unit, onPhoto: (() -> Unit)?) {
    val items: List<@Composable (Modifier) -> Unit> = DiaryRules.glasses.map { ml -> @Composable { m: Modifier -> GlassButton(ml, m, onWater) } } +
        listOfNotNull(onPhoto?.let { open -> @Composable { m: Modifier -> PhotoButton(m, open) } })
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(if (largeText()) 2 else 4).forEach { row ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
        }
    }
}

/** A photo entry in any state. Only a real number is ever shown as calories. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoEntryCard(entry: FoodEntry, state: AppState, vm: FitnessViewModel, onUsual: () -> Unit, onEdit: () -> Unit) {
    val analysing = vm.analysingFood.collectAsState().value == entry.id
    val ai by vm.aiStatus.collectAsState()
    val e = entry.estimate
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                entry.photo?.let { path -> FoodThumb(path) }
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Tag(when {
                        entry.kcal != null && entry.estimated -> (if (entry.items.isEmpty()) "Photo estimate" else "From photo · ${entry.valueSource.label}") + if (entry.editedAt != null) " · Edited" else ""
                        entry.kcal != null -> entry.valueSource.label
                        analysing -> "Estimating…"
                        entry.photoStatus == PhotoStatus.WAITING -> "Waiting"
                        entry.photoStatus == PhotoStatus.NO_ESTIMATE -> "No estimate"
                        else -> "No calories yet"
                    }, Tones.photo)
                    Text(entry.name.ifBlank { "Food photo" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    entry.kcal?.let { Text((if (entry.estimated) "≈ " else "") + "${grouped(it)} kcal", fontWeight = FontWeight.Bold) }
                    val detail = when {
                        entry.kcal != null && e != null && entry.estimated -> "${e.portion}${if (entry.servings == 1.0) "" else " × ${decimalPlain(entry.servings)}"}${entry.range?.let { r -> " · likely ${grouped((r.first * entry.servings).toInt())}–${grouped((r.last * entry.servings).toInt())} kcal" }.orEmpty()}. Hidden ingredients and portions can change this."
                        entry.kcal != null -> "${decimalPlain(entry.servings)} × ${entry.kcalPerServing} kcal" + if (e != null) ". The photo estimate was ${e.kcal} kcal." else ""
                        analysing -> "Your photo is being analysed. Nothing is added until there's a result."
                        entry.photoStatus == PhotoStatus.WAITING -> "Saved on this device. Waiting for AI analysis." + (if (ai.state == AiStatus.State.UNAVAILABLE) " AI assistant: ${ai.label.lowercase()}." else "") + " Nothing is added to your total yet."
                        entry.photoStatus == PhotoStatus.NO_ESTIMATE -> entry.problem.orEmpty() + " Nothing was added to your total."
                        else -> "Saved on this phone and not sent anywhere. Add the calories yourself, or allow estimates."
                    }
                    SmallLabel(detail)
                    if (entry.kcal != null && entry.items.isNotEmpty()) {
                        SmallLabel(entry.items.joinToString(", ") { it.name + (it.grams?.let { g -> " ${decimalPlain(g)} g" } ?: "") })
                        SmallLabel(listOf(Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT).joinToString(" · ") { "${it.label} ${amount(it, entry.nutrients[it]).lowercase()}" })
                        entry.items.mapNotNull { i -> i.doubt?.takeIf { !i.adjusted }?.let { "${i.name} was calculated as “$it”" } }.ifEmpty { null }?.let { SmallLabel("Please check: " + it.joinToString("; ") + ".") }
                        if (entry.items.any { it.usualPortion != null }) SmallLabel("Your usual portion was used.")
                    }
                    if (entry.kcal != null) DiaryRules.total(state.diary.foodOn(entry.epochDay)).let { t ->
                        SmallLabel("Added automatically · ".takeIf { entry.estimated && entry.editedAt == null }.orEmpty() + (if (t.includesEstimates) "≈ " else "") + "${grouped(t.kcal ?: 0)} kcal that day")
                    }
                    if (entry.estimated && e != null) SmallLabel(if (entry.items.any { it.source != ValueSource.AI }) "Foods and portions recognised by AI (${e.model}). Calories from the food data on this phone." else "Estimated from your photo by AI (${e.model}).")
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onEdit, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (entry.kcal == null) "Add calories" else "Edit") }
                if (entry.kcal == null && entry.photoStatus != PhotoStatus.WAITING && state.diary.foodAnalysisAllowedAt != null)
                    TextButton(onClick = { vm.retryFood(entry.id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (entry.photoStatus == PhotoStatus.NO_ESTIMATE) "Try again" else "Estimate") }
                if (entry.kcal != null) TextButton(onClick = onUsual, modifier = Modifier.heightIn(min = 48.dp)) { Text("Save as usual meal") }
                if (entry.photoStatus == PhotoStatus.WAITING && !analysing) TextButton(onClick = { vm.stopWaiting(entry.id) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Don't analyse") }
                TextButton(onClick = { vm.removeFood(entry.id) }, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Undo ${entry.name.ifBlank { "food photo" }}" }) { Text("Undo") }
            }
        }
    }
}
fun decimalPlain(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else (kotlin.math.round(v * 100) / 100.0).toString()

@Composable
private fun FoodThumb(path: String) {
    var bitmap by remember(path) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(path) { bitmap = PlatformImageLoader.loadExerciseImage(path, "thumb") }
    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.size(64.dp)) {
        bitmap?.let { androidx.compose.foundation.Image(it, "Your food photo", contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
    }
}

/** Explains where a photo goes before the camera opens. Estimates stay off until the user turns them on. */
@Composable
fun FoodPhotoDialog(state: AppState, vm: FitnessViewModel, onManual: () -> Unit, onDismiss: () -> Unit) {
    val profileId = vm.store.collectAsState().value.selectedId
    val ai by vm.aiStatus.collectAsState(); val online = ai.state == AiStatus.State.AVAILABLE && ai.photos
    var later by remember { mutableStateOf(true) }
    val allowed = state.diary.foodAnalysisAllowedAt != null
    fun result(camera: Boolean): (String?) -> Unit = { path ->
        vm.foodPhotoFor = null
        if (path != null) vm.addFoodPhoto(profileId, path)
        else if (camera && vm.error.value == null) vm.notice.value = "No photo was taken. If the camera isn't available, choose a photo instead."
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Food photo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().height(120.dp)) { Illustration(Drawings.bowl, Modifier.fillMaxSize(), fill = true) }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Estimate calories automatically", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    Switch(checked = allowed, onCheckedChange = { vm.allowFoodAnalysis(it) }, modifier = Modifier.semantics { contentDescription = "Estimate calories automatically" })
                }
                Text(if (allowed) "Each food photo goes to ${if (state.ai.serviceUrl.isBlank()) "your home backend" else "your AI service"}, which passes it to Google Gemini. Names of up to 10 meals you saved go with it as hints. The result is added for you, and you can edit or undo it. Weights and calories from a photo are estimates."
                    else "Off. Your photo stays on this phone and you add the calories. This phone can't estimate calories by itself.")
if (allowed && !online) {
                    Text("AI assistant: ${ai.label.lowercase()}. You can still take the photo.")
                    Toggle("Save and analyse later", "Otherwise the photo stays here until you ask", later) { later = it }
                }
                Button(onClick = { onDismiss(); vm.analyseNextPhoto = online || later; vm.foodPhotoFor = profileId; PlatformPhotoPicker.takePhoto(result(true)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("Take photo") }
                OutlinedButton(onClick = { onDismiss(); vm.analyseNextPhoto = online || later; vm.foodPhotoFor = profileId; PlatformPhotoPicker.pickPhoto(result(false)) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Choose a photo") }
                TextButton(onClick = { onDismiss(); onManual() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Add without a photo") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun WaterDialog(vm: FitnessViewModel, entry: WaterEntry?, onDismiss: () -> Unit) {
    // The old amount starts selected, so typing replaces it.
    var field by remember { mutableStateOf((entry?.ml?.toString() ?: "").let { TextFieldValue(it, TextRange(0, it.length)) }) }
    val text = field.text
    val ml = text.toIntOrNull()?.takeIf { it in 1..5000 }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entry == null) "Add water" else "Edit drink") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(field, { if (it.text.length <= 4 && it.text.all(Char::isDigit)) field = it }, label = { Text("Amount in mL (1 to 5000)") }, singleLine = true, isError = text.isNotEmpty() && ml == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                if (entry != null) TextButton(onClick = { vm.removeWater(entry.id); onDismiss() }) { Text("Remove drink", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = ml != null, onClick = { if (entry == null) vm.addWater(ml!!) else vm.editWater(entry.id, ml!!); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeField(label: String, minute: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("$label: ${clock(minute)}") }
    if (open) {
        val picker = rememberTimePickerState(minute / 60, minute % 60, false)
        AlertDialog(onDismissRequest = { open = false }, title = { Text(label) }, text = { TimeInput(picker) },
            confirmButton = { TextButton(onClick = { onChange(picker.hour * 60 + picker.minute); open = false }) { Text("Set") } },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SleepDialog(vm: FitnessViewModel, log: SleepLog?, onDismiss: () -> Unit) {
    var bed by remember { mutableIntStateOf(log?.bedMinute ?: (22 * 60 + 30)) }
    var wake by remember { mutableIntStateOf(log?.wakeMinute ?: (6 * 60 + 30)) }
    var awake by remember { mutableStateOf((log?.awakeMinutes ?: 0).toString()) }
    var feeling by remember { mutableStateOf(log?.feeling ?: "Okay") }
    val inBed = (wake - bed + 1440) % 1440; val a = awake.toIntOrNull()
    val ok = inBed > 0 && a != null && a in 0 until inBed
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your sleep estimate") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("For the night that ended this morning.")
                TimeField("Went to bed", bed) { bed = it }
                TimeField("Woke up", wake) { wake = it }
                OutlinedTextField(awake, { awake = it.filter(Char::isDigit).take(4) }, label = { Text("Minutes awake, including falling asleep") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("Rested", "Okay", "Tired").forEach { FilterChip(selected = feeling == it, onClick = { feeling = it }, label = { Text(it) }) } }
                Text(if (ok) "About ${hours(inBed - a!!)} asleep" else "Awake time must be less than time in bed.", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                if (log != null) TextButton(onClick = { vm.removeSleep(); onDismiss() }) { Text("Remove entry", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { vm.saveSleep(bed, wake, a!!, feeling); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HabitDialog(vm: FitnessViewModel, habit: Habit?, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(habit?.name.orEmpty()) }
    var repeat by remember { mutableStateOf(habit?.repeat ?: "Daily") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (habit == null) "New habit" else "Edit habit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it.take(60) }, label = { Text("Habit") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { DiaryRules.repeats.forEach { FilterChip(selected = repeat == it, onClick = { repeat = it }, label = { Text(it) }) } }
                if (habit != null) TextButton(onClick = { vm.removeHabit(habit.id); onDismiss() }) { Text("Remove habit and its history", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.saveHabit(habit?.id, name, repeat); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun WindDownDialog(vm: FitnessViewModel, value: WindDown, onDismiss: () -> Unit) {
    var on by remember { mutableStateOf(value.enabled) }
    var minute by remember { mutableIntStateOf(value.minute) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wind-down reminder") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("An optional evening notification. It's off until you turn it on.")
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Remind me every evening", Modifier.weight(1f))
                    Switch(checked = on, onCheckedChange = { on = it }, modifier = Modifier.semantics { contentDescription = "Remind me every evening" })
                }
                TimeField("Time", minute) { minute = it }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (on) PlatformNotification.requestPermission { granted ->
                vm.setWindDown(WindDown(granted, minute))
                if (!granted) vm.error.value = "Allow notifications for ADhils Fitness in your phone's settings, then turn the reminder on."
            } else vm.setWindDown(WindDown(false, minute))
            onDismiss()
        }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
