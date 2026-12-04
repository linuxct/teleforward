package space.linuxct.teleforward.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NotificationConsentRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val accepted: Flow<Boolean> = dataStore.data
        .map { it[VERSION_KEY] == DISCLOSURE_VERSION }
        .catch { error -> if (error is IOException) emit(false) else throw error }
        .distinctUntilChanged()

    suspend fun accept() {
        dataStore.edit { it[VERSION_KEY] = DISCLOSURE_VERSION }
    }

    private companion object {
        val VERSION_KEY = intPreferencesKey("notification_disclosure_version")
        const val DISCLOSURE_VERSION = 1
    }
}
