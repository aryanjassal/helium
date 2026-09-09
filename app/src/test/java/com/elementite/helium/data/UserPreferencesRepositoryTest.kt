package com.elementite.helium.data

import com.elementite.helium.data.local.UserPreferencesDao
import com.elementite.helium.data.local.UserPreferencesEntity
import com.elementite.helium.model.ReadingSettings
import com.elementite.helium.model.ReadingTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test

class UserPreferencesRepositoryTest {
    private class FakeDao : UserPreferencesDao {
        val saved = MutableStateFlow<UserPreferencesEntity?>(null)
        var gate: CompletableDeferred<Unit>? = null
        var fail = false
        override suspend fun get() = saved.value
        override suspend fun save(options: UserPreferencesEntity) {
            gate?.await()
            if (fail) error("disk unavailable")
            saved.value = options
        }
    }

    @Test fun preferencesSurviveRepositoryRecreation() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repository = UserPreferencesRepository(dao, scope)
            assertEquals(ReadingSettings(), repository.state.value.settings)
            val selected = ReadingSettings("sans-serif", 26f, 2f, "justify", ReadingTheme.Sepia, 0.4f)
            repository.update(selected)
            withTimeout(2000) { dao.saved.first { it?.toSettings() == selected } }
            val reopened = UserPreferencesRepository(dao, scope)
            assertEquals(selected, reopened.state.value.settings)
            reopened.update(selected.copy(brightness = null))
            withTimeout(2000) { dao.saved.first { it?.brightness == null } }
            assertNull(UserPreferencesRepository(dao, scope).state.value.settings!!.brightness)
        } finally { scope.cancel() }
    }

    @Test fun rapidChangesPersistLatestValueInOrder() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repository = UserPreferencesRepository(dao, scope)
            dao.gate = CompletableDeferred()
            repository.update(ReadingSettings(fontSize = 20f))
            repository.update(ReadingSettings(fontSize = 24f))
            repository.update(ReadingSettings(fontSize = 30f, theme = ReadingTheme.Black))
            dao.gate!!.complete(Unit)
            val saved = withTimeout(2000) { dao.saved.first { it?.fontSize == 30f } }
            assertEquals("Black", saved!!.theme)
            assertEquals(30f, repository.state.value.settings!!.fontSize, 0f)
        } finally { scope.cancel() }
    }

    @Test fun failuresAreVisibleAndNextChangeRetries() = runBlocking {
        val dao = FakeDao()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val repository = UserPreferencesRepository(dao, scope)
            dao.fail = true
            repository.update(ReadingSettings(fontSize = 25f))
            withTimeout(2000) { repository.state.first { it.error != null } }
            dao.fail = false
            repository.update(ReadingSettings(fontSize = 26f))
            withTimeout(2000) { repository.state.first { it.error == null } }
            assertEquals(26f, dao.saved.value!!.fontSize, 0f)
        } finally { scope.cancel() }
    }

    @Test fun invalidStoredOptionsFallBackToSupportedValues() {
        val invalid = UserPreferencesEntity(1, "missing", Float.NaN, 10f, "unknown", "unknown", -1f).toSettings()
        assertEquals("serif", invalid.fontFamily)
        assertEquals(18f, invalid.fontSize, 0f)
        assertEquals(2.4f, invalid.lineHeight, 0f)
        assertEquals("left", invalid.alignment)
        assertEquals(ReadingTheme.Dark, invalid.theme)
        assertEquals(0.02f, invalid.brightness!!, 0f)
    }
}
