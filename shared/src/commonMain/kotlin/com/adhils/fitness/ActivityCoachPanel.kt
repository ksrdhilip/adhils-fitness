package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*
import kotlinx.datetime.LocalDate

/** Suggestions from the user's own activity, with the evidence for each. Works offline and applies nothing by itself. */
@Composable
fun ActivityCoachPanel(state: AppState, vm: FitnessViewModel) {
    val day = LocalToday.current
    val report = remember(state, day.epochDay) { ActivityCoach.report(state, day) }
    var all by remember { mutableStateOf(false) }
    var gaps by remember { mutableStateOf(false) }
    PanelCard {
        SectionTitle("From your activity", if (report.insights.isEmpty()) "Nothing to suggest right now" else "${report.insights.size} suggestion${if (report.insights.size == 1) "" else "s"}")
        SmallLabel("Worked out on this phone with fixed rules, not AI. General training guidance, not medical advice.")
        (if (all) report.insights else report.insights.take(3)).forEach { insight ->
            HorizontalDivider()
            key(insight.id) { InsightCard(insight, state, vm, day.epochDay) }
        }
        if (report.insights.size > 3) TextButton(onClick = { all = !all }) { Text(if (all) "Show fewer" else "Show ${report.insights.size - 3} more") }
        if (report.hiddenCount > 0) TextButton(onClick = { vm.showHiddenInsights() }) { Text("Show ${report.hiddenCount} hidden") }
        if (report.notAssessed.isNotEmpty()) {
            TextButton(onClick = { gaps = !gaps }) { Text(if (gaps) "Hide what's missing" else "What couldn't be checked (${report.notAssessed.size})") }
            if (gaps) report.notAssessed.forEach { SmallLabel(it) }
        }
    }
}

private fun period(from: Long, to: Long) = LocalDate.fromEpochDays(from.toInt()).toString().let { a -> if (from == to) a else "$a to ${LocalDate.fromEpochDays(to.toInt())}" }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InsightCard(insight: Insight, state: AppState, vm: FitnessViewModel, today: Long) {
    var adjusting by remember { mutableStateOf(false) }
    var hiding by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(insight.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(insight.advice)
        insight.caution?.let { Text("⚠ $it", color = MaterialTheme.colorScheme.error) }
        SmallLabel("Based on: ${insight.source}, ${period(insight.fromDay, insight.toDay)}")
        insight.evidence.forEach { SmallLabel("${it.label}: ${it.value}") }
        message?.let { Text(it) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (val action = insight.action) {
                is InsightAction.SetLoad, is InsightAction.SetWeeklyGoal -> OutlinedButton(onClick = { adjusting = true }) { Text("Review change") }
                is InsightAction.TrainMuscle -> OutlinedButton(onClick = { vm.choose { it.copy(muscle = action.muscle, focus = null, swaps = emptyList()) }; message = "Today's suggestion on the Workout tab now includes it. If today is a rest day, it stays a rest day." }) { Text("Add to today's suggestion") }
                InsightAction.RestToday -> OutlinedButton(onClick = { vm.decideToday(today, "rest"); message = "Today is marked as a rest day." }) { Text("Rest today") }
                null -> Unit
            }
            if (insight.id != "symptoms") TextButton(onClick = { hiding = true }) { Text("Dismiss") }
        }
    }
    if (hiding) AlertDialog(
        onDismissRequest = { hiding = false },
        title = { Text("Dismiss this suggestion?") },
        text = { Text("You can bring dismissed suggestions back from the coach at any time.") },
        confirmButton = { TextButton(onClick = { hiding = false; vm.hideInsight(insight.id, today + 14) }) { Text("For 2 weeks") } },
        dismissButton = { TextButton(onClick = { hiding = false; vm.hideInsight(insight.id, null) }) { Text("Don't show again") } }
    )
    if (adjusting) when (val action = insight.action) {
        is InsightAction.SetLoad -> LoadDialog(action, state.profile, { adjusting = false }) { vm.setLoadTarget(action.exerciseId, it); adjusting = false }
        is InsightAction.SetWeeklyGoal -> {
            var days by remember { mutableIntStateOf(action.suggested) }
            AdjustDialog("Weekly goal", "Now ${action.current} days a week. This also changes when the app suggests rest.", "$days days a week",
                onLess = { if (days > 1) days-- }, onMore = { if (days < 7) days++ }, onDismiss = { adjusting = false }) { vm.setWeeklyGoal(days); adjusting = false }
        }
        else -> adjusting = false
    }
}

@Composable
private fun LoadDialog(action: InsightAction.SetLoad, profile: Profile, onDismiss: () -> Unit, onSave: (Double) -> Unit) {
    val step = profile.weightStep.takeIf { it.isFinite() && it >= 0.5 } ?: 2.5
    var shown by remember { mutableStateOf(fromKg(action.suggestedKg, profile.unit)) }
    val e = Catalog.get(action.exerciseId)
    AdjustDialog(e.name, "Last time: ${weightLabel(action.currentKg, profile)}${if (e.perHand) " per hand" else ""}. Your choice is used the next time a workout is made, until you log this exercise again. A workout you've already started doesn't change.",
        "${decimal(shown)} ${profile.unit}", onLess = { shown = (shown - step).coerceAtLeast(0.0) }, onMore = { shown = (shown + step).coerceAtMost(fromKg(500.0, profile.unit)) }, onDismiss = onDismiss) { onSave(toKg(shown, profile.unit).coerceIn(0.0, 500.0)) }
}

@Composable
private fun AdjustDialog(title: String, text: String, value: String, onLess: () -> Unit, onMore: () -> Unit, onDismiss: () -> Unit, onSave: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onLess, modifier = Modifier.heightIn(min = 48.dp)) { Text("Less") }
                Text(value, fontWeight = FontWeight.Bold)
                OutlinedButton(onClick = onMore, modifier = Modifier.heightIn(min = 48.dp)) { Text("More") }
            }
        }
    },
    confirmButton = { TextButton(onClick = onSave) { Text("Use this") } },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
)
