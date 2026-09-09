package com.elementite.helium.data

import com.elementite.helium.data.local.UserPreferencesDao
import com.elementite.helium.data.local.UserPreferencesEntity
import com.elementite.helium.model.ReadingSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UserPreferencesState(val settings: ReadingSettings? = null, val error: String? = null)

class UserPreferencesRepository(dao: UserPreferencesDao, applicationScope: CoroutineScope) {
    private val mutableState = MutableStateFlow(UserPreferencesState())
    val state = mutableState.asStateFlow()
    private val writes = Channel<ReadingSettings>(Channel.CONFLATED)

    init {
        applicationScope.launch {
            try {
                mutableState.value = UserPreferencesState(dao.get()?.toSettings() ?: ReadingSettings())
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.value = UserPreferencesState(error = "Could not load reading preferences. Please reopen the app.")
                return@launch
            }
            // Serialized writes survive reader closure; rapid slider changes retain the latest value.
            for (settings in writes) {
                try {
                    dao.save(UserPreferencesEntity.from(settings))
                    mutableState.update { it.copy(error = null) }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    mutableState.update { it.copy(error = "Could not save reading preferences. Try changing the setting again.") }
                }
            }
        }
    }

    fun update(settings: ReadingSettings) {
        if (mutableState.value.settings == null) return
        val normalized = UserPreferencesEntity.from(settings).toSettings()
        mutableState.update { it.copy(settings = normalized) }
        writes.trySend(normalized)
    }
}
