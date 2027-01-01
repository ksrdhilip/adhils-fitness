package com.adhils.fitness

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.adhils.fitness.core.*
import kotlinx.datetime.LocalDate

/** Which small form is open. Shared by Today, Nutrition and Rest so each works the same everywhere. */
sealed interface DiaryForm {
    data object Quick : DiaryForm
    data object Photo : DiaryForm
    data class Food(val entry: FoodEntry? = null, val template: FoodEntry? = null) : DiaryForm
    data class Water(val entry: WaterEntry? = null) : DiaryForm
    data object Sleep : DiaryForm
    data class HabitForm(val habit: Habit? = null) : DiaryForm
    data object WindDownForm : DiaryForm
    data object SavedMeals : DiaryForm
    data class Totals(val entry: FoodEntry? = null) : DiaryForm
    data class Meal(val food: MyFood? = null) : DiaryForm
    data class Usual(val entry: FoodEntry) : DiaryForm
    data object Scan : DiaryForm
    data object Targets : DiaryForm
}

@Composable
fun DiaryForms(form: DiaryForm?, state: AppState, vm: FitnessViewModel, set: (DiaryForm?) -> Unit) {
    val close = { set(null) }
    val day = LocalToday.current.epochDay
    when (form) {
        null -> Unit
        DiaryForm.Quick -> AlertDialog(onDismissRequest = close, title = { Text("Quick log") }, text = {
            Column {
                listOf("Water" to DiaryForm.Water(), "Food photo" to DiaryForm.Photo, "Find a food" to DiaryForm.Food(), "Log a usual meal" to DiaryForm.SavedMeals, "Scan a package" to DiaryForm.Scan, "Type calories" to DiaryForm.Totals(), "Sleep" to DiaryForm.Sleep, "Habit" to DiaryForm.HabitForm()).forEach { (name, next) ->
                    TextButton(onClick = { set(next) }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(name, Modifier.fillMaxWidth()) }
                }
            }
        }, confirmButton = { TextButton(onClick = close) { Text("Close") } })
        DiaryForm.Photo -> FoodPhotoDialog(state, vm, onManual = { set(DiaryForm.Food()) }, onDismiss = close)
        // An entry without foods in it, such as an older one, is edited by its totals.
        is DiaryForm.Food -> if (form.entry != null && form.entry.items.isEmpty()) TotalsDialog(vm, form.entry, onDismiss = close)
            else FoodEditor(state, vm, form.entry, emptyList(), onTotals = { set(DiaryForm.Totals(form.entry)) }, onDismiss = close)
        is DiaryForm.Totals -> TotalsDialog(vm, form.entry, onDismiss = close)
        is DiaryForm.Meal -> FoodEditor(state, vm, null, emptyList(), meal = form.food, asMeal = true, onTotals = null, onDismiss = { set(DiaryForm.SavedMeals) })
        is DiaryForm.Usual -> SaveUsualDialog(vm, form.entry, close)
        DiaryForm.Scan -> ScanDialog(state, vm, close)
        DiaryForm.Targets -> TargetsDialog(state, vm, close)
        is DiaryForm.Water -> WaterDialog(vm, form.entry, close)
        DiaryForm.Sleep -> SleepDialog(vm, state.diary.sleepOn(day), close)
        is DiaryForm.HabitForm -> HabitDialog(vm, form.habit, close)
        DiaryForm.WindDownForm -> WindDownDialog(vm, state.diary.windDown, close)
        DiaryForm.SavedMeals -> MyMealsDialog(state, vm, onEdit = { set(DiaryForm.Meal(it)) }, onDismiss = close)
    }
}

@Composable
fun PageTitle(title: String, subtitle: String, action: (@Composable () -> Unit)? = null) {
    val text: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (largeText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { text(Modifier); action?.invoke() }
    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { text(Modifier.weight(1f)); action?.invoke() }
}
@Composable
fun dateLine(): String = LocalToday.current.let { d -> LocalDate.fromEpochDays(d.epochDay.toInt()).let { "${d.weekday}, ${it.month.name.lowercase().replaceFirstChar { c -> c.uppercase() }} ${it.dayOfMonth}" } }

@Composable
fun QuickLogButton(onClick: () -> Unit) = Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp),
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.onSurface, contentColor = MaterialTheme.colorScheme.surface)) {
    Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("Quick log")
}

@Composable
fun TodayDashboard(state: AppState, vm: FitnessViewModel, onGo: (String) -> Unit) {
    val day = LocalToday.current
    var form by remember { mutableStateOf<DiaryForm?>(null) }
    val d = state.diary
    PageTitle("Today", dateLine()) { QuickLogButton { form = DiaryForm.Quick } }
    QuickLogRow(onWater = vm::logGlass, onPhoto = { form = DiaryForm.Photo })
    // The latest photo stays in reach until it's settled or another day starts.
    d.foodOn(day.epochDay).lastOrNull { it.photo != null }?.let { PhotoEntryCard(it, state, vm, onUsual = { form = DiaryForm.Usual(it) }) { form = DiaryForm.Food(it) } }
    SuggestionHero(state, vm, onGo)

    ServiceStatus(state, vm) { onGo("settings") }
    SectionTitle("Daily log")
    val water = d.waterOn(day.epochDay); val food = d.foodOn(day.epochDay); val total = DiaryRules.total(food); val sleep = d.sleepOn(day.epochDay)
    val cards: List<@Composable (Modifier) -> Unit> = listOf(
        { m -> MetricCard(m, "Water", Icons.Default.WaterDrop, Tones.water, if (water.isEmpty()) "No log" else grouped(water.sumOf { it.ml }), if (water.isEmpty()) "" else state.nutrition.waterTargetMl?.let { "/ ${grouped(it)} mL" } ?: "mL",
            if (water.isEmpty()) "Tap a glass to start" else "${water.size} drink${if (water.size == 1) "" else "s"}", "Custom", { form = DiaryForm.Water() }) { onGo("nutrition") } },
        { m -> MetricCard(m, "Calories eaten", Icons.Default.Restaurant, Tones.food, total.kcal?.let { (if (total.includesEstimates) "≈ " else "") + grouped(it) } ?: "No total", if (total.kcal == null) "" else state.nutrition.targets[Nutrient.KCAL]?.let { "/ ${grouped(it.toInt())} kcal" } ?: "kcal",
            listOfNotNull(if (total.entries == 0) "Nothing logged" else "${total.entries} entr${if (total.entries == 1) "y" else "ies"}", "includes photo estimates".takeIf { total.includesEstimates }, "${total.unknown} without calories, not counted".takeIf { total.unknown > 0 }).joinToString(" · "),
            "Add food", { form = DiaryForm.Food() }) { onGo("nutrition") } },
        { m -> MetricCard(m, "Sleep", Icons.Default.Bedtime, Tones.sleep, sleep?.let { hours(it.asleep) } ?: "No log", "", if (sleep == null) "Your own estimate" else "Your estimate · ${sleep.feeling}", if (sleep == null) "Log sleep" else "Edit", { form = DiaryForm.Sleep }) { onGo("rest") } }
    )
    MacroCards(DiaryRules.nutrients(food), state.nutrition, food.any { it.estimated }) { onGo("nutrition") }
    BoxWithConstraints {
        if (maxWidth > 600.dp && !largeText()) Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { cards.forEach { it(Modifier.weight(1f)) } }
        else Column(verticalArrangement = Arrangement.spacedBy(14.dp)) { cards.forEach { it(Modifier) } }
    }
    HabitsCard(state, vm, editable = false, onEdit = { form = DiaryForm.HabitForm(it) }, onManage = { onGo("rest") })
    if (state.health.consents.isNotEmpty()) PanelCard {
        SectionTitle("From ${PlatformHealth.storeName}")
        state.health.consents.keys.forEach { m -> SmallLabel("${m.label}: " + (HealthLog.imported(state.health, m, day.epochDay)?.let(::describe) ?: "no data today")) }
        TextButton(onClick = { onGo("devices") }) { Text("Review devices") }
    }
    DiaryForms(form, state, vm) { form = it }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuggestionHero(state: AppState, vm: FitnessViewModel, onGo: (String) -> Unit) {
    val choices by vm.choices.collectAsState()
    val day = LocalToday.current
    val plan = remember(state, choices, day.epochDay) { DailyPlanner.plan(state, day, choices) }
    val s = plan.suggestion
    val active = state.active
    val lime = Color(0xFFE3FB87); val ink = Color(0xFF181C30)
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Brush.linearGradient(listOf(Color(0xFF2F38B5), Color(0xFF4655DF))))) {
        // The drawing would sit behind large text, so it steps aside.
        if (!largeText()) Illustration(Drawings.athlete, Modifier.matchParentSize().padding(start = 150.dp), alignEnd = true)
        Column(Modifier.padding(22.dp).heightIn(min = 210.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(when { active != null -> "IN PROGRESS"; s.kind == DailyKind.DONE -> "LOGGED TODAY"; s.kind == DailyKind.REST -> "REST"; else -> "TODAY'S SUGGESTION" }, color = lime, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium, letterSpacing = 1.sp)
            Text(active?.title ?: s.title, Modifier.fillMaxWidth(if (largeText()) 1f else .56f).semantics { heading() }, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            val moves = (active?.plan ?: plan.session?.plan)?.size
            Surface(color = Color(0xFF3441B8), shape = RoundedCornerShape(9.dp)) {
                Text(when {
                    active != null -> "${active.results.size} sets logged"
                    moves != null -> "${s.check?.minutes ?: state.profile.minutes} min · $moves moves"
                    else -> s.reasons.first()
                }, Modifier.padding(horizontal = 8.dp, vertical = 4.dp).widthIn(max = if (largeText()) 400.dp else 190.dp), color = Color.White, style = MaterialTheme.typography.bodyMedium)
            }
            if (s.cautions.isNotEmpty() && active == null) Text("Check it against your notes first.", Modifier.fillMaxWidth(if (largeText()) 1f else .56f), color = Color.White, style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onGo(if (active != null) "active" else "workout") }, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = lime, contentColor = ink)) {
                    Text(when { active != null -> "Resume"; plan.session != null -> "View plan"; else -> "Options" }, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun MetricCard(modifier: Modifier, title: String, icon: ImageVector, tone: Tone, value: String, unit: String, note: String, action: String, onAction: () -> Unit, onOpen: () -> Unit) = PanelCard(modifier) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TopicIcon(icon, tone)
        Text(title, Modifier.weight(1f).semantics { heading() }, fontWeight = FontWeight.Bold)
        IconButton(onClick = onOpen, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Filled.ArrowForward, "Open $title") }
    }
    Text("$value $unit".trim(), Modifier.semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$title: ${value.replace("≈", "about")} $unit" }, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
    val button: @Composable () -> Unit = { FilledTonalButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.filledTonalButtonColors(containerColor = tone.back, contentColor = tone.text)) { Text(action) } }
    if (largeText()) { SmallLabel(note); button() }
    else Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f)) { SmallLabel(note) }; button() }
}

@Composable
fun HabitsCard(state: AppState, vm: FitnessViewModel, editable: Boolean, onEdit: (Habit?) -> Unit, onManage: () -> Unit) = PanelCard {
    val day = LocalToday.current
    val today = DiaryRules.habitsFor(state.diary, day.weekday, state.profile)
    val shown = if (editable) state.diary.habits else today
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (editable) "Your habits" else "Daily habits", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (today.isNotEmpty()) Tag("${today.count { day.epochDay in it.doneDays }} / ${today.size} done", Tones.photo)
    }
    if (shown.isEmpty()) SmallLabel(if (state.diary.habits.isEmpty()) "Add something small you'd like to do regularly." else "No habits for today.")
    shown.forEach { h ->
        val done = day.epochDay in h.doneDays
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 52.dp).toggleable(done, role = Role.Checkbox) { vm.toggleHabit(h.id) }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = done, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                Column {
                    Text(h.name, textDecoration = if (done) TextDecoration.LineThrough else null)
                    if (editable) SmallLabel(h.repeat)
                }
            }
            if (editable) IconButton(onClick = { onEdit(h) }, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Edit, "Edit ${h.name}") }
        }
    }
    if (editable || state.diary.habits.isEmpty()) TextButton(onClick = { onEdit(null) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add habit") }
    else TextButton(onClick = onManage, modifier = Modifier.heightIn(min = 48.dp)) { Text("Manage habits") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NutritionScreen(state: AppState, vm: FitnessViewModel) {
    var form by remember { mutableStateOf<DiaryForm?>(null) }
    val today = LocalToday.current.epochDay
    var day by remember(today) { mutableLongStateOf(today) }
    val d = state.diary; val food = d.foodOn(day); val total = DiaryRules.total(food); val water = d.waterOn(day)
    PageTitle("Food & water", if (day == today) dateLine() else LocalDate.fromEpochDays(day.toInt()).toString()) { if (day == today) QuickLogButton { form = DiaryForm.Quick } }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { day-- }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Earlier day") }
        if (day < today) TextButton(onClick = { day++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Later day") }
    }
    NutritionDashboard(state, day) { form = DiaryForm.Targets }
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { TopicIcon(Icons.Default.Restaurant, Tones.food); SectionTitle("Food diary") }
        Text(total.kcal?.let { "${if (total.includesEstimates) "≈ " else ""}${grouped(it)} kcal eaten" } ?: if (food.isEmpty()) "No food logged" else "No calories known yet",
            Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        SmallLabel(listOfNotNull("Includes photo estimates. Portions and ingredients can vary.".takeIf { total.includesEstimates }, "${total.unknown} without calories, not counted.".takeIf { total.unknown > 0 },
            "Food and drink only. Activity calories are separate.").joinToString(" "))
        if (day == today) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { form = DiaryForm.Food() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Find a food") }
                OutlinedButton(onClick = { form = DiaryForm.SavedMeals }, modifier = Modifier.heightIn(min = 48.dp)) { Text("My meals") }
                OutlinedButton(onClick = { form = DiaryForm.Scan }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Scan a package") }
                OutlinedButton(onClick = { form = DiaryForm.Totals() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Type calories") }
            }
            Surface(shape = RoundedCornerShape(18.dp), color = Tones.photo.back, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!largeText()) Illustration(Drawings.bowl, Modifier.size(84.dp).clip(RoundedCornerShape(16.dp)), fill = true)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Food photo", fontWeight = FontWeight.Bold, color = Tones.photo.text)
                        Text(if (d.foodAnalysisAllowedAt != null) "Estimates are on. Results are added for you to edit or undo." else "Photos stay on this phone unless you turn on estimates.", color = Tones.photo.text, style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = { form = DiaryForm.Photo }, modifier = Modifier.heightIn(min = 48.dp)) { Icon(Icons.Default.PhotoCamera, null); Spacer(Modifier.width(8.dp)); Text("Food photo") }
                    }
                }
            }
        }
        if (d.foodAnalysisAllowedAt != null) TextButton(onClick = { vm.allowFoodAnalysis(false) }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Stop sending food photos") }
        food.reversed().forEach { e ->
            if (e.photo != null) PhotoEntryCard(e, state, vm, onUsual = { form = DiaryForm.Usual(e) }) { form = DiaryForm.Food(e) }
            else EntryRow(e.name, "${decimalPlain(e.servings)} × ${e.kcalPerServing} kcal · ${e.valueSource.label}", "${grouped(e.kcal ?: 0)} kcal", "Edit ${e.name}") { form = DiaryForm.Food(e) }
        }
    }
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { TopicIcon(Icons.Default.WaterDrop, Tones.water); SectionTitle("Drinking water") }
        Text(if (water.isEmpty()) "No water logged" else "${grouped(water.sumOf { it.ml })} mL", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        SmallLabel("Plain water only." + (state.nutrition.waterTargetMl?.let { " Your target: ${grouped(it)} mL." } ?: " You can set your own target."))
        if (day == today) {
            QuickLogRow(vm::logGlass, null)
            TextButton(onClick = { form = DiaryForm.Water() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Enter custom amount") }
        }
        water.forEachIndexed { i, w -> EntryRow("Drink ${i + 1}", "", "${w.ml} mL", "Edit drink ${i + 1}, ${w.ml} milliliters") { form = DiaryForm.Water(w) } }
        if (day == today && water.isNotEmpty()) TextButton(onClick = { vm.undoLastDrink() }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Undo last drink") }
    }
    TrendCard(state, today)
    if (day == today) IdeasCard(state, vm, today)
    DiaryForms(form, state, vm) { form = it }
}

@Composable
private fun EntryRow(title: String, sub: String, value: String, editLabel: String, onEdit: () -> Unit) {
    HorizontalDivider()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, fontWeight = FontWeight.SemiBold); if (sub.isNotEmpty()) SmallLabel(sub) }
        Text(value, fontWeight = FontWeight.Bold)
        IconButton(onClick = onEdit, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.Edit, editLabel) }
    }
}

@Composable
fun RestScreen(state: AppState, vm: FitnessViewModel, onGo: (String) -> Unit) {
    var form by remember { mutableStateOf<DiaryForm?>(null) }
    val today = LocalToday.current.epochDay
    val log = state.diary.sleepOn(today)
    PageTitle("Sleep & habits", dateLine())
    PanelCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TopicIcon(Icons.Default.Bedtime, Tones.sleep); Box(Modifier.weight(1f)) { SectionTitle("Last night") }; Tag("Your estimate", Tones.sleep)
        }
        if (log == null) Text("No sleep entry. Add when you went to bed and woke up.")
        else {
            Text(hours(log.asleep), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            SmallLabel("${clock(log.bedMinute)} to ${clock(log.wakeMinute)} · ${hours(log.inBed)} in bed · ${log.awakeMinutes} min awake · ${log.feeling}")
        }
        SmallLabel("Time in bed minus the time you think you were awake. It has no sleep stages.")
        Button(onClick = { form = DiaryForm.Sleep }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (log == null) "Log sleep" else "Edit sleep") }
        state.diary.sleep.filter { it.epochDay < today }.sortedByDescending { it.epochDay }.take(7).forEach { SmallLabel("${LocalDate.fromEpochDays(it.epochDay.toInt())}: ${hours(it.asleep)} · ${it.feeling}") }
        HorizontalDivider()
        val w = state.diary.windDown
        Text("Wind-down reminder", fontWeight = FontWeight.Bold)
        SmallLabel(if (w.enabled) "On · ${clock(w.minute)} every evening" else "Off · Optional")
        OutlinedButton(onClick = { form = DiaryForm.WindDownForm }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (w.enabled) "Change" else "Set up") }
    }
    PanelCard {
        SectionTitle("From your watch or phone")
        val r = HealthLog.imported(state.health, HealthMetric.SLEEP, today)
        Text(when {
            r != null -> describe(r)
            HealthMetric.SLEEP in state.health.consents -> "No sleep data today, or access isn't allowed in ${PlatformHealth.storeName}."
            else -> "Not connected."
        })
        SmallLabel("Shown separately from your own estimate. Only stages your device reported appear here.")
        TextButton(onClick = { onGo("devices") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Choose sources") }
    }
    HabitsCard(state, vm, editable = true, onEdit = { form = DiaryForm.HabitForm(it) }, onManage = {})
    DiaryForms(form, state, vm) { form = it }
}

@Composable
fun DevicesScreen(state: AppState, vm: FitnessViewModel) {
    PageTitle("Devices", "Optional and read-only")
    HealthPanel(state, vm)
    PanelCard {
        SectionTitle("How readings get here")
        Text("Apple Watch: Apple Health on your iPhone.")
        Text("Galaxy Watch: Samsung Health shares with Health Connect on your Android phone.")
        Text("Garmin: Garmin Connect shares with Apple Health, or with Health Connect on Android 14 or later.")
        SmallLabel("Each app decides what it shares and when. Everything else in this app works without a watch.")
    }
}

/** The day's plan, with every other training tool one tap away. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkoutHub(state: AppState, vm: FitnessViewModel, onGo: (String) -> Unit, builder: @Composable () -> Unit) {
    var building by remember { mutableStateOf(false) }
    PageTitle("Workout", dateLine())
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("Coach" to "coach", "Exercises & history" to "workouts", "Body & recovery" to "progress").forEach { (label, to) ->
            OutlinedButton(onClick = { onGo(to) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(label) }
        }
    }
    DailySuggestionCard(state, vm) { onGo("active") }
    OutlinedButton(onClick = { building = !building }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (building) "Hide workout builder" else "Gentle plan & workout builder") }
    if (building) builder()
}
