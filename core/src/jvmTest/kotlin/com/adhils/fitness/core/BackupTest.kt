package com.adhils.fitness.core
import kotlin.test.*

/** Backup uses the JVM crypto provider, so it can't be a common test. */
class BackupTest {
    @Test fun encryptedBackupRoundTripRejectsWrongPasswordAndTampering() {
        val state=ProfileStore().initialized().add("Second")
        val data=Backup.encrypt(state,"a-long-password".toCharArray())
        assertEquals(state,Backup.decrypt(data,"a-long-password".toCharArray()))
        assertFails { Backup.decrypt(data,"wrong-password".toCharArray()) }
        data[data.lastIndex]=(data.last().toInt() xor 1).toByte()
        assertFails { Backup.decrypt(data,"a-long-password".toCharArray()) }
    }
}
