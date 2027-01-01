package com.adhils.fitness.core

import kotlinx.serialization.Serializable

@Serializable data class ProfileRecord(val id: String = newId(), val state: AppState = AppState())
@Serializable data class ProfileStore(val version: Int = 1, val selectedId: String = "",
    val profiles: List<ProfileRecord> = emptyList()) {
    fun initialized(): ProfileStore = if (profiles.isEmpty()) {
        val initial = ProfileRecord()
        copy(selectedId = initial.id, profiles = listOf(initial))
    } else this
    val selected: ProfileRecord get() = profiles.first { it.id == selectedId }
    fun update(id: String = selectedId, change: (AppState) -> AppState): ProfileStore =
        copy(profiles = profiles.map { if (it.id == id) it.copy(state = change(it.state)) else it })
    fun select(id: String): ProfileStore {
        require(profiles.any { it.id == id }); return copy(selectedId = id)
    }
    fun add(name: String): ProfileStore {
        require(name.trim().isNotEmpty() && name.length <= 80 && profiles.size < 20)
        val record = ProfileRecord(state = AppState(profile = Profile(name = name.trim())))
        return copy(selectedId = record.id, profiles = profiles + record)
    }
    /** Removes one profile and everything in it. At least one profile always remains. */
    fun remove(id: String): ProfileStore {
        require(profiles.size > 1) { "This is the only profile. Clear its data instead." }
        val left = profiles.filterNot { it.id == id }
        return copy(profiles = left, selectedId = if (selectedId == id) left.first().id else selectedId)
    }
    /** Upgrades older values in memory. The stored file changes only when the user next saves something. */
    fun migrated(): ProfileStore = copy(profiles = profiles.map { record ->
        val profile = record.state.profile
        record.copy(state = record.state.copy(profile = profile.copy(equipment = Equipment.normalize(profile.equipment))))
    })
    fun validated(): ProfileStore {
        require(version == 1 && profiles.size in 1..20)
        require(profiles.map { it.id }.distinct().size == profiles.size)
        require(profiles.any { it.id == selectedId })
        profiles.forEach { it.state.validated() }
        return this
    }
}
