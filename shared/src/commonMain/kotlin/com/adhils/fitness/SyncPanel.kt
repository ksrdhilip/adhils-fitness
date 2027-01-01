package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.adhils.fitness.core.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SyncPanel(state: AppState, vm: FitnessViewModel) {
    val progress by vm.syncProgress.collectAsState()
    val different by vm.differentBackend.collectAsState()
    val kinds by vm.homeKinds.collectAsState()
    val pending = remember(state, kinds) { if (state.sync.enabled) SyncEngine.pending(state, kinds).size else 0 }
    var askScope by remember { mutableStateOf<SyncScope?>(null) }
    var askEnable by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    var askDifferent by remember { mutableStateOf(false) }
    PanelCard {
        SectionTitle("Personal sync", when {
            !state.sync.enabled -> "Off. Everything is saved on this phone."
            progress.running -> "Syncing…"
            pending > 0 -> "Waiting for home server: $pending change${if (pending == 1) "" else "s"} waiting. Saved on this phone."
            state.sync.conflicts.isNotEmpty() -> "${state.sync.conflicts.size} need your decision"
            state.sync.lastSyncAt != null -> "Up to date · ${formatDate(state.sync.lastSyncAt!!)}"
            else -> "Waiting for the first sync"
        })
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Sync with my home server", Modifier.weight(1f))
            Switch(checked = state.sync.enabled, onCheckedChange = { if (it) askEnable = true else vm.setSyncEnabled(false) })
        }
        SyncScope.entries.forEach { scope ->
            Toggle(scope.label, scope.detail, scope in state.sync.scopes) { on -> if (on) askScope = scope else vm.setSyncScope(scope, false) }
            if (scope in state.sync.scopes && state.sync.enabled && kinds?.containsAll(scope.kinds) == false) SmallLabel("Your home server needs an update before it can store this.")
        }
        Toggle("Only on Wi-Fi", "Doesn't affect the AI assistant", state.sync.wifiOnly, vm::setSyncWifiOnly)
        progress.message?.let { Text(it) }
        if (different) {
            Text("The backend at this address has a different database. That can happen after a reinstall or on another network. Syncing is paused.")
            OutlinedButton(onClick = { askDifferent = true }) { Text("Use this backend") }
        }
        state.sync.conflicts.forEach { conflict ->
            HorizontalDivider()
            Text(SyncEngine.describe(conflict.key, state).takeIf { SyncEngine.records(state).containsKey(conflict.key) } ?: "Deleted on this phone")
            SmallLabel("Changed in both places. Backend copy: " + if (conflict.deleted) "deleted" else SyncEngine.describe(conflict.key, state, conflict))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.resolveConflict(conflict.key, true) }) { Text("Keep phone's") }
                OutlinedButton(onClick = { vm.resolveConflict(conflict.key, false) }) { Text("Use backend's") }
            }
        }
        if (state.sync.enabled) Button(onClick = { vm.syncNow() }, enabled = !progress.running) { Text("Sync now") }
        if (state.profile.backendUserId != null) TextButton(onClick = { askDelete = true }) { Text("Delete backend copy", color = MaterialTheme.colorScheme.error) }
        SmallLabel("Food photos, chats, targets, health readings and the workout in progress always stay on this phone. Totals aren't sent; they're worked out from the entries.")
    }
    askScope?.let { scope -> AlertDialog(
        onDismissRequest = { askScope = null },
        title = { Text("Sync ${scope.label.lowercase()}?") },
        text = { Text("${scope.detail}. ${if (state.sync.enabled) "Everything of this kind, including older entries, will be copied to your home server." else "It will be copied once you turn on sync."} Turning it off later stops new changes; “Delete backend copy” removes what was sent.") },
        confirmButton = { TextButton(onClick = { vm.setSyncScope(scope, true); askScope = null }) { Text("Sync this") } },
        dismissButton = { TextButton(onClick = { askScope = null }) { Text("Cancel") } }
    ) }
    if (askEnable) AlertDialog(
        onDismissRequest = { askEnable = false },
        title = { Text("Sync to your home server?") },
        text = { Text("What you ticked (${state.sync.scopes.sorted().joinToString { it.label.lowercase() }.ifEmpty { "nothing yet" }}) will be copied to ${state.profile.backendHostUrl} whenever the app can reach it and confirm it's yours." +
            if (state.profile.backendUserId != null && state.sync.entries.isEmpty()) " If it already has a copy of this profile, those workouts will also be added back to this phone. To avoid that, cancel and delete the backend copy first." else "") },
        confirmButton = { TextButton(onClick = { askEnable = false; vm.setSyncEnabled(true) }) { Text("Turn on sync") } },
        dismissButton = { TextButton(onClick = { askEnable = false }) { Text("Cancel") } }
    )
    if (askDelete) AlertDialog(
        onDismissRequest = { askDelete = false },
        title = { Text("Delete the backend copy?") },
        text = { Text("This permanently deletes ${state.profile.name}'s synced data and uploaded photos from your backend and turns sync off. Data on this phone stays. It can't be undone, and photos already sent to Google for analysis aren't affected.") },
        confirmButton = { TextButton(onClick = { askDelete = false; vm.deleteBackendCopy() }) { Text("Delete backend copy") } },
        dismissButton = { TextButton(onClick = { askDelete = false }) { Text("Cancel") } }
    )
    if (askDifferent) AlertDialog(
        onDismissRequest = { askDifferent = false },
        title = { Text("Use this backend?") },
        text = { Text("This profile will be registered there as new, and if sync is on, everything on this phone will be sent to it.") },
        confirmButton = { TextButton(onClick = { askDifferent = false; vm.useThisBackend() }) { Text("Use this backend") } },
        dismissButton = { TextButton(onClick = { askDifferent = false }) { Text("Cancel") } }
    )
}
