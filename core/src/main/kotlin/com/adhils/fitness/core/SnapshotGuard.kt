package com.adhils.fitness.core

import kotlinx.serialization.decodeFromString

/** What a device found when it looked for saved data. "Missing" and "unreadable" must never be confused. */
sealed interface StoredSnapshot {
    data object Missing : StoredSnapshot
    data class Text(val json: String) : StoredSnapshot
    data class Unreadable(val reason: String) : StoredSnapshot
}

interface SnapshotStorage {
    fun load(): StoredSnapshot
    /** The copy made after the last successful launch. */
    fun loadBackup(): StoredSnapshot
    /** Replaces the snapshot atomically. Throws when anything fails, leaving the previous snapshot in place. */
    fun save(json: String)
    /** Copies the current snapshot over the last-known-good copy. */
    fun keepAsBackup()
    /** Moves nothing: copies the damaged snapshot to a separate file. Throws if the copy cannot be made. */
    fun setAsideDamaged()
}

sealed interface LoadOutcome {
    data object Fresh : LoadOutcome
    data class Loaded(val store: ProfileStore) : LoadOutcome
    data class Failed(val reason: String, val backup: ProfileStore?) : LoadOutcome
}

object SnapshotGuard {
    fun open(storage: SnapshotStorage): LoadOutcome {
        return when (val found = storage.load()) {
            is StoredSnapshot.Text -> try {
                LoadOutcome.Loaded(decode(found.json))
            } catch (_: Exception) {
                LoadOutcome.Failed("The saved file is damaged or incomplete.", backup(storage))
            }
            is StoredSnapshot.Unreadable -> LoadOutcome.Failed("Your saved data could not be read (${found.reason}).", backup(storage))
            StoredSnapshot.Missing -> when (storage.loadBackup()) {
                StoredSnapshot.Missing -> LoadOutcome.Fresh
                else -> LoadOutcome.Failed("Your saved data file is missing.", backup(storage))
            }
        }
    }
    private fun backup(storage: SnapshotStorage): ProfileStore? =
        (storage.loadBackup() as? StoredSnapshot.Text)?.let { runCatching { decode(it.json) }.getOrNull() }

    fun decode(json: String): ProfileStore {
        require(json.isNotBlank()) { "the file is empty" }
        return AppJson.decodeFromString<ProfileStore>(json).migrated().validated()
    }
}
