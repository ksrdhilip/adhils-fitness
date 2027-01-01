package com.adhils.fitness

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate

@Composable fun toneOf(n: Nutrient): Tone = when (n) { Nutrient.KCAL -> Tones.food; Nutrient.PROTEIN -> Tones.move; Nutrient.CARBS -> Tones.photo; Nutrient.FAT -> Tones.sleep; else -> Tones.water }
fun amount(n: Nutrient, v: Double?): String = v?.let { "${grouped(it.roundToInt())} ${n.unit}" } ?: "Not known"

/** Name, amount, optional target and bar. The whole row is read out as one sentence. */
@Composable
fun NutrientBar(name: String, value: Double?, target: Double?, unit: String, tone: Tone, about: Boolean, missing: Int, modifier: Modifier = Modifier) {
    val shown = value?.let { (if (about) "≈ " else "") + grouped(it.roundToInt()) } ?: "–"
    Column(modifier.clearAndSetSemantics {
        contentDescription = "$name: " + (if (value == null) "nothing known yet" else (if (about) "about " else "") + "${value.roundToInt()} $unit") + (target?.let { " of ${it.roundToInt()} $unit" } ?: "") + if (missing > 0) ". Incomplete: $missing without a value" else ""
    }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(shown + (target?.let { " / ${grouped(it.roundToInt())}" } ?: "") + " $unit" + if (missing > 0 && value != null) " +" else "", fontWeight = FontWeight.Bold)
        }
        if (target != null) LinearProgressIndicator(progress = { ((value ?: 0.0) / target).toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp), color = tone.text, trackColor = tone.back, drawStopIndicator = {}, gapSize = 0.dp)
    }
}

/** Protein, carbohydrates and fat side by side on Today, or stacked when text is large. */
@Composable
fun MacroCards(totals: Map<Nutrient, NutrientTotal>, s: NutritionSettings, about: Boolean, onOpen: () -> Unit) {
    val cards: List<@Composable (Modifier) -> Unit> = listOf(Nutrient.PROTEIN, Nutrient.CARBS, Nutrient.FAT).map { n -> @Composable { m: Modifier ->
        val t = totals.getValue(n); val tone = toneOf(n); val target = s.targets[n]; val name = if (n == Nutrient.CARBS) "Carbs" else n.label
        Surface(onClick = onOpen, modifier = m.heightIn(min = 92.dp), shape = RoundedCornerShape(18.dp), color = tone.back) {
            Column(Modifier.padding(12.dp).clearAndSetSemantics {
                contentDescription = "${n.label}: " + (t.value?.let { (if (about) "about " else "") + "${it.roundToInt()} grams" } ?: "not known yet") + (target?.let { " of ${it.roundToInt()}" } ?: "") + if (t.missing > 0) ", incomplete" else ""
            }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, color = tone.text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(t.value?.let { "${it.roundToInt()} g" } ?: "–", color = tone.text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(listOfNotNull(target?.let { "of ${it.roundToInt()} g" }, "incomplete".takeIf { t.missing > 0 }).joinToString(" · ").ifEmpty { "today" }, color = tone.text, style = MaterialTheme.typography.labelMedium)
            }
        }
    } }
    if (largeText()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { cards.forEach { it(Modifier.fillMaxWidth()) } }
    else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) { cards.forEach { it(Modifier.weight(1f).fillMaxHeight()) } }
}

/** AI, sync and storage each say how they are. One being away never makes the others look broken. */
@Composable
fun ServiceStatus(state: AppState, vm: FitnessViewModel, onSettings: () -> Unit) {
    val ai by vm.aiStatus.collectAsState(); val home by vm.backendActive.collectAsState(); val progress by vm.syncProgress.collectAsState(); val kinds by vm.homeKinds.collectAsState()
    val pending = remember(state, kinds) { if (state.sync.enabled) SyncEngine.pending(state, kinds).size else 0 }
    val sync = when { !state.sync.enabled -> "Off"; state.sync.conflicts.isNotEmpty() -> "Needs your decision"; progress.running -> "Syncing"; pending == 0 && state.sync.lastSyncAt != null -> "Up to date"; home -> "$pending waiting"; else -> "Waiting for home server" }
    Surface(onClick = onSettings, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("AI assistant" to if (state.ai.coachAllowedAt == null && state.diary.foodAnalysisAllowedAt == null) "Off" else ai.label, "Personal sync" to sync, "Local changes" to "Saved").forEach { (name, value) ->
                Row { SmallLabel("$name: "); Text(value, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NutritionDashboard(state: AppState, day: Long, onTargets: () -> Unit) = PanelCard {
    val food = state.diary.foodOn(day); val totals = DiaryRules.nutrients(food); val s = state.nutrition; val about = food.any { it.estimated }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) { TopicIcon(Icons.Default.Restaurant, Tones.food); Box(Modifier.weight(1f)) { SectionTitle("Nutrition") }; TextButton(onClick = onTargets, modifier = Modifier.heightIn(min = 48.dp)) { Text("Targets") } }
    s.shown.sorted().forEach { n -> val t = totals.getValue(n); NutrientBar(n.label, t.value, s.targets[n], n.unit, toneOf(n), about, t.missing) }
    NutrientBar("Water", state.diary.waterOn(day).let { if (it.isEmpty()) null else it.sumOf { w -> w.ml }.toDouble() }, s.waterTargetMl?.toDouble(), "mL", Tones.water, false, 0)
    val gaps = s.shown.filter { it != Nutrient.KCAL && totals.getValue(it).missing > 0 }
    if (gaps.isNotEmpty()) Text("Some foods have no value for ${gaps.joinToString(", ") { it.label.lowercase() }}, so those totals are incomplete (+).", style = MaterialTheme.typography.bodyMedium)
    totals.getValue(Nutrient.KCAL).missing.let { if (it > 0) Text("$it without calories, not counted.", style = MaterialTheme.typography.bodyMedium) }
    SmallLabel((if (about) "≈ includes photo estimates. " else "") + "Food and drink only. Exercise calories are never added or subtracted.")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrendCard(state: AppState, today: Long) = PanelCard {
    var days by remember { mutableIntStateOf(7) }; var what by remember { mutableStateOf<Nutrient?>(Nutrient.KCAL) }
    val trend = remember(state.diary, days, what, today) { what?.let { NutritionCoach.trend(state.diary, it, today, days) } ?: NutritionCoach.waterTrend(state.diary, today, days) }
    val unit = what?.unit ?: "mL"; val name = what?.label ?: "Water"; val target = if (what == null) state.nutrition.waterTargetMl?.toDouble() else state.nutrition.targets[what]
    SectionTitle("Trends")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(7 to "Week", 30 to "Month").forEach { (d, l) -> FilterChip(selected = days == d, onClick = { days = d }, label = { Text(l) }) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.nutrition.shown.sorted().forEach { n -> FilterChip(selected = what == n, onClick = { what = n }, label = { Text(n.label) }) }
        FilterChip(selected = what == null, onClick = { what = null }, label = { Text("Water") })
    }
    if (trend.logged == 0) Text("Nothing logged in this time yet.")
    else {
        val tone = what?.let { toneOf(it) } ?: Tones.water; val top = maxOf(trend.days.maxOf { it.value ?: 0.0 }, target ?: 0.0).coerceAtLeast(1.0); val line = MaterialTheme.colorScheme.onSurfaceVariant
        Text("${grouped(trend.average!!.roundToInt())} $unit a day", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        SmallLabel("Average of ${trend.logged} logged day${if (trend.logged == 1) "" else "s"} of $days." + if (trend.days.any { it.incomplete }) " Some entries had no value, so the real number is higher." else "")
        Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "$name over $days days: " + trend.days.filter { it.value != null }.joinToString { "${LocalDate.fromEpochDays(it.epochDay.toInt())} ${it.value!!.roundToInt()} $unit" } }) {
            val gap = if (days > 7) 3.dp.toPx() else 10.dp.toPx(); val w = (size.width - gap * (days - 1)) / days
            trend.days.forEachIndexed { i, d ->
                val x = i * (w + gap)
                // A day without entries is a dot on the line, not a bar of zero.
                if (d.value == null) drawCircle(line.copy(alpha = .4f), 2.dp.toPx(), Offset(x + w / 2, size.height - 2.dp.toPx()))
                else (d.value!! / top * size.height).toFloat().coerceAtLeast(3f).let { h -> drawRoundRect(tone.text, Offset(x, size.height - h), Size(w, h), CornerRadius(4.dp.toPx())) }
            }
            target?.let { t -> val y = (size.height * (1 - t / top)).toFloat(); drawLine(line, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(12f, 10f))) }
        }
        Row { SmallLabel(LocalDate.fromEpochDays(trend.days.first().epochDay.toInt()).toString()); Spacer(Modifier.weight(1f)); SmallLabel("Today") }
        if (target != null) SmallLabel("Dashed line: your target of ${grouped(target.roundToInt())} $unit")
    }
}

/** Remembers what was logged from a list. Logging reorders the list, so this can't live in the rows themselves. */
class Taps {
    private val ids = mutableMapOf<String, String>()
    private val done = mutableStateMapOf<String, Boolean>()
    fun logged(key: String) = done[key] == true
    /** Runs once for each key, with an entry ID that would make a repeat harmless. */
    fun log(key: String, action: (String) -> Unit) { if (done[key] == true) return; done[key] = true; action(ids.getOrPut(key) { newId() }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IdeasCard(state: AppState, vm: FitnessViewModel, today: Long) = PanelCard {
    val local = remember(state, today) { NutritionCoach.suggest(state, today) }; val progress = remember(state, today) { NutritionCoach.progress(state, today) }; val weekly = remember(state, today) { NutritionCoach.weekly(state, today) }
    val ideas by vm.ideas.collectAsState(); var round by remember { mutableIntStateOf(-1) }; var showWeek by remember { mutableStateOf(false) }
    val taps = remember(today) { Taps() }
    SectionTitle("Ideas from your foods", "Worked out on this phone")
    progress.forEach { Text(it) }
    if (local.isEmpty()) SmallLabel("Log or save a few meals and suggestions will appear here.")
    local.forEach { IdeaRow(it, vm, taps, "local") }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { round++ }, enabled = state.nutrition.targets[Nutrient.KCAL] != null, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (round < 0) "Plan a day" else "Another plan") }
        if (weekly.isNotEmpty()) OutlinedButton(onClick = { showWeek = !showWeek }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (showWeek) "Hide summary" else "Last 7 days") }
        OutlinedButton(onClick = { vm.askForIdeas() }, enabled = ideas != FitnessViewModel.Ideas.Working, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (ideas == FitnessViewModel.Ideas.Working) "Asking…" else "Ask the AI assistant") }
    }
    if (state.nutrition.targets[Nutrient.KCAL] == null) SmallLabel("Set a calorie target to plan a day.")
    if (showWeek) weekly.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (round >= 0) runCatching { NutritionCoach.plan(state, round) }.getOrNull()?.let { plan ->
        HorizontalDivider()
        plan.meals.forEach { m -> SmallLabel(m.slot.uppercase()); IdeaRow(m.idea, vm, taps, "$round ${m.slot}") }
        plan.totals.kcal?.let { SmallLabel("About ${grouped(it.roundToInt())} kcal" + (plan.totals.protein?.let { p -> " and ${p.roundToInt()} g protein" } ?: "") + ". Ideas only; nothing is logged until you tap Log.") }
    }
    when (val i = ideas) {
        is FitnessViewModel.Ideas.Failed -> Text(i.text)
        is FitnessViewModel.Ideas.Ready -> { HorizontalDivider(); if (i.list.isEmpty()) Text("No ideas this time."); i.list.forEach { IdeaRow(it, vm, taps, "ai") }; SmallLabel("Foods chosen by AI. Calories come from the food data on this phone, or are missing when a food isn't in it.") }
        else -> Unit
    }
    SmallLabel("General information, not medical or dietary advice.")
}
@Composable
private fun IdeaRow(idea: MealIdea, vm: FitnessViewModel, taps: Taps, group: String) {
    val key = "$group ${idea.name} ${idea.servings}"; val done = taps.logged(key)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(idea.name + if (idea.servings == 1.0) "" else " × ${decimalPlain(idea.servings)}", fontWeight = FontWeight.SemiBold)
            SmallLabel(listOfNotNull(idea.nutrients.kcal?.let { "${grouped(it.roundToInt())} kcal" } ?: "Calories not known", idea.why.ifBlank { null }).joinToString(" · "))
        }
        if (idea.nutrients.kcal != null) TextButton(enabled = !done, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Log ${idea.name}" }, onClick = {
            taps.log(key) { tap -> when { idea.meal != null -> vm.logMeal(idea.meal!!, idea.servings, tap); idea.entry != null -> vm.logAgain(idea.entry!!, idea.servings, tap); else -> vm.addItems(idea.name, idea.items, idea.servings, tap) } }
        }) { Text(if (done) "Logged" else "Log") }
    }
}

@Composable
fun NumberField(value: String, label: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, problem: Boolean = false) =
    OutlinedTextField(value, { t -> if (t.length <= 7 && t.all { it.isDigit() || it == '.' || it == ',' }) onChange(t) }, label = { Text(label) }, singleLine = true, isError = problem, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = modifier.fillMaxWidth())
fun String.number(): Double? = replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TargetsDialog(state: AppState, vm: FitnessViewModel, onDismiss: () -> Unit) {
    val s = state.nutrition
    val texts = remember { mutableStateMapOf<Nutrient, String>().apply { s.targets.forEach { (n, v) -> put(n, v.roundToInt().toString()) } } }
    var water by remember { mutableStateOf(s.waterTargetMl?.toString().orEmpty()) }
    var meals by remember { mutableStateOf(s.mealReminders.isNotEmpty()) }; var drinks by remember { mutableStateOf(s.waterReminders.isNotEmpty()) }
    // Checked while typing, so a refused value never closes the form.
    val problems = Nutrient.entries.associateWith { n -> texts[n]?.takeIf { it.isNotBlank() }?.let { t -> runCatching { NutritionRules.target(s, n, t.number() ?: Double.NaN) }.exceptionOrNull()?.message } }
    val waterProblem = water.takeIf { it.isNotBlank() }?.let { t -> runCatching { NutritionRules.water(s, t.toIntOrNull() ?: -1) }.exceptionOrNull()?.message }
    FormDialog("Targets", onDismiss, "Save", problems.values.all { it == null } && waterProblem == null, {
        Nutrient.entries.forEach { n -> val v = texts[n]?.number(); if (v != s.targets[n]?.let { kotlin.math.round(it) }) vm.setTarget(n, v) }
        val w = water.toIntOrNull(); if (w != s.waterTargetMl) vm.setWaterTarget(w)
        val m = if (meals) s.mealReminders.ifEmpty { setOf(8 * 60 + 30, 13 * 60, 20 * 60) } else emptySet(); val d = if (drinks) s.waterReminders.ifEmpty { setOf(10 * 60, 12 * 60, 15 * 60, 17 * 60) } else emptySet()
        if (m != s.mealReminders || d != s.waterReminders) {
            if (m.isEmpty() && d.isEmpty()) vm.setFoodReminders(m, d)
            else PlatformNotification.requestPermission { ok -> if (ok) vm.setFoodReminders(m, d) else vm.error.value = "Allow notifications for ADhils Fitness in your phone's settings, then turn reminders on." }
        }
        onDismiss()
    }) {
        Text("Your own numbers. Leave a field empty for no target. The app doesn't recommend any.")
        Nutrient.entries.forEach { n -> Row(verticalAlignment = Alignment.CenterVertically) {
            NumberField(texts[n].orEmpty(), "${n.label} (${n.unit})", { texts[n] = it }, Modifier.weight(1f), problem = problems[n] != null)
            Checkbox(checked = n in s.shown, onCheckedChange = { vm.showNutrient(n, it) }, modifier = Modifier.size(48.dp).semantics { contentDescription = "Show ${n.label}" })
        }; problems[n]?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) } }
        SmallLabel("Tick what you want to see.")
        NumberField(water, "Water (mL)", { water = it.filter(Char::isDigit) }, problem = waterProblem != null)
        waterProblem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Toggle("Meal reminders", "8:30 AM, 1 PM and 8 PM", meals) { meals = it }
        Toggle("Water reminders", "10 AM, noon, 3 PM and 5 PM", drinks) { drinks = it }
    }
}
@Composable
fun Toggle(label: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) { Text(label); detail?.let { SmallLabel(it) } }
    Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = label })
}
