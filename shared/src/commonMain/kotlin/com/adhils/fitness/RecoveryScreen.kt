package com.adhils.fitness

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Saved data exists but can't be used. Nothing is overwritten until the user picks an option. */
@Composable
fun RecoveryScreen(problem: LoadProblem, vm: FitnessViewModel) {
    var confirmFresh by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SectionTitle("Your saved data didn't open", problem.reason)
            Text("Nothing has been changed or deleted. If your phone was just unlocked or restarted, trying again often works.")
            PrimaryButton("Try again") { vm.retryLoad() }
            if (problem.backupSummary != null) {
                Text("The copy from your last successful launch has ${problem.backupSummary}. Anything logged after that launch won't be in it.")
                OutlinedButton(onClick = { vm.restoreBackup() }, modifier = Modifier.fillMaxWidth()) { Text("Use the last good copy") }
            }
            TextButton(onClick = { confirmFresh = true }, modifier = Modifier.fillMaxWidth()) { Text("Start with an empty app") }
        }
    }
    if (confirmFresh) AlertDialog(
        onDismissRequest = { confirmFresh = false },
        title = { Text("Start with an empty app?") },
        text = { Text("Your workouts won't appear in the app. The file that didn't open is kept on this phone, but the app can't restore it for you.") },
        confirmButton = { TextButton(onClick = { confirmFresh = false; vm.startFresh() }) { Text("Start empty") } },
        dismissButton = { TextButton(onClick = { confirmFresh = false }) { Text("Cancel") } }
    )
}
