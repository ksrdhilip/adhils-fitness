package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*

/** Optional readings from the phone's health store. Each one has its own switch, for this profile only. */
@Composable
fun HealthPanel(state: AppState, vm: FitnessViewModel) {
    val health = state.health
    val today = LocalToday.current.epochDay
    val store = PlatformHealth.storeName
    var askDelete by remember { mutableStateOf(false) }
    PanelCard {
        SectionTitle("Health readings", if (health.consents.isEmpty()) "Off" else "Reading ${health.consents.size} of ${HealthMetric.entries.size} from $store")
        Text("Reads what your watch or its app has shared with $store. Readings stay in this profile on this phone. They aren't synced or sent to the AI coach, and they never change your workouts.")
        HealthMetric.entries.forEach { metric ->
            val on = metric in health.consents
            val reading = HealthLog.imported(health, metric, today)
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(metric.label)
                    SmallLabel(when {
                        reading != null -> describe(reading)
                        on -> "No data today, or access isn't allowed in $store"
                        else -> "Off"
                    })
                }
                Switch(checked = on, onCheckedChange = { vm.setHealthMetric(metric, it) })
            }
            // Only these two have a coaching rule, so only these ask for it.
            if (on && metric in setOf(HealthMetric.SLEEP, HealthMetric.STEPS)) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = metric in state.coach.healthUse, onCheckedChange = { vm.setCoachUse(metric, it) })
                Text("Use the last 2 weeks for coach suggestions")
            }
        }
        if (health.consents.isNotEmpty()) TextButton(onClick = { vm.refreshHealth() }) { Text("Read again") }
        if (health.readings.any { !it.manual }) TextButton(onClick = { askDelete = true }) { Text("Delete imported readings", color = MaterialTheme.colorScheme.error) }
        SmallLabel("Turning a switch off stops reading. To withdraw the permission itself, use $store's own settings.")
    }
    if (askDelete) AlertDialog(
        onDismissRequest = { askDelete = false },
        title = { Text("Delete imported readings?") },
        text = { Text("This removes this profile's copies from the app. The originals in $store aren't changed. Metrics that are still on will be read again.") },
        confirmButton = { TextButton(onClick = { askDelete = false; vm.deleteHealthReadings() }) { Text("Delete readings") } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Cancel") } }
    )
}

fun describe(r: HealthReading): String {
    fun time(minutes: Int) = if (minutes >= 60) "${minutes / 60}h ${minutes % 60}m" else "${minutes}m"
    val value = r.value
    val amount = when {
        value == null -> "Recorded, no total given"
        r.metric == HealthMetric.SLEEP -> time(value.toInt()) + " asleep"
        else -> "${value.toLong()} ${r.metric.unit}"
    }
    val stages = r.stages?.let { s -> listOfNotNull(s.light?.let { "light ${time(it)}" }, s.deep?.let { "deep ${time(it)}" }, s.rem?.let { "REM ${time(it)}" }, s.awake?.let { "awake ${time(it)}" }) }.orEmpty()
    val origin = "from ${r.source ?: "an unknown source"}" + (r.device?.let { " ($it)" } ?: "") + if (r.enteredByHand == true) ", entered by hand" else ""
    return (listOf(amount) + stages + origin).joinToString(" · ")
}
