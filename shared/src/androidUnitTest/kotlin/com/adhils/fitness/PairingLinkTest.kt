package com.adhils.fitness

import kotlin.test.*

class PairingLinkTest {
    private val key = "k".repeat(40)

    @Test fun aCodeFromTheBackendIsRead() {
        val p = assertNotNull(PairingLink.parse("adhilsfitness://connect?url=http%3A%2F%2F192.168.1.5%3A8000&key=ab%2Bc%3D$key"))
        assertEquals("http://192.168.1.5:8000", p.address)
        assertEquals("ab+c=$key", p.key)
        assertFalse(key in p.toString())
    }

    @Test fun otherLinksAreRefused() {
        for (bad in listOf("", "https://example.com/?url=http://192.168.1.5&key=$key", "adhilsfitness://other?url=http://192.168.1.5&key=$key",
            "adhilsfitness://connect?url=http://example.com&key=$key", "adhilsfitness://connect?url=http://192.168.1.5@evil.com&key=$key",
            "adhilsfitness://connect?url=http://192.168.1.5&key=short", "adhilsfitness://connect?url=http://192.168.1.5",
            "adhilsfitness://connect?url=http://192.168.1.5&key=$key%0A", "adhilsfitness://connect?url=http://192.168.1.5&key=${"k".repeat(900)}")) {
            assertNull(PairingLink.parse(bad), bad.take(80))
        }
    }

    @Test fun aBadLinkDoesNotReplaceAWaitingOne() {
        assertTrue(PairingLink.open("adhilsfitness://connect?url=http://192.168.1.5&key=$key"))
        assertFalse(PairingLink.open("adhilsfitness://connect?url=http://example.com&key=$key"))
        assertEquals("http://192.168.1.5", PairingLink.pending.value?.address)
        PairingLink.pending.value = null
    }
}
