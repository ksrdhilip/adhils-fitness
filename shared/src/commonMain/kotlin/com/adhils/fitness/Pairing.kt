package com.adhils.fitness

import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/** What a pairing code holds. Not a data class, so the key can't end up in a log by accident. */
class Pairing(val address: String, val key: String)

/**
 * Reads the link inside the QR code that `scripts/pairing_code.swift` shows on the computer running the backend:
 * `adhilsfitness://connect?url=<address>&key=<access key>`. Nothing is saved until the user agrees in [PairingDialog].
 */
object PairingLink {
    val pending = MutableStateFlow<Pairing?>(null)

    fun open(link: String): Boolean {
        pending.value = parse(link) ?: return false
        return true
    }

    fun parse(link: String): Pairing? {
        if (link.length > 600 || !link.startsWith("adhilsfitness://connect?")) return null
        val fields = link.substringAfter('?').split('&').associate { it.substringBefore('=') to decode(it.substringAfter('=', "")) }
        val address = fields["url"].orEmpty().trimEnd('/')
        val key = fields["key"].orEmpty()
        if (!BackendApi.isAllowedAddress(address) || key.length !in 32..200 || key.any { it <= ' ' || it > '~' }) return null
        return Pairing(address, key)
    }

    private fun decode(text: String) = Regex("%([0-9A-Fa-f]{2})").replace(text) { it.groupValues[1].toInt(16).toChar().toString() }
}

/** Any app or website can open a link, so the address is shown and the user decides. */
@Composable
fun PairingDialog(vm: FitnessViewModel, onConnecting: () -> Unit) {
    val pairing by PairingLink.pending.collectAsState()
    var tries by remember { mutableStateOf(0) }
    // The first request fails while the phone is still asking about local network access, so try again for a while.
    LaunchedEffect(tries) {
        if (tries > 0) repeat(6) {
            delay(4000)
            if (vm.backendActive.value) return@LaunchedEffect
            vm.checkBackend()
        }
    }
    val p = pairing ?: return
    AlertDialog(
        onDismissRequest = { PairingLink.pending.value = null },
        title = { Text("Connect to this backend?") },
        text = { Text("${p.address}\n\nContinue only if you just scanned the code on your own computer. This replaces the backend address for this profile and the access key on this phone.") },
        confirmButton = {
            TextButton(onClick = {
                PairingLink.pending.value = null
                try {
                    PlatformBackendClient.saveApiKey(p.key)
                    vm.updateBackendHost(p.address)
                    tries++
                    onConnecting()
                } catch (e: Exception) {
                    vm.error.value = e.message ?: "The access key could not be saved."
                }
            }) { Text("Connect") }
        },
        dismissButton = { TextButton(onClick = { PairingLink.pending.value = null }) { Text("Cancel") } }
    )
}
