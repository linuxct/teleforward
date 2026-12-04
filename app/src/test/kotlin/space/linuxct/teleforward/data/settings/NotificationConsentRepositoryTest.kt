package space.linuxct.teleforward.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotificationConsentRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun completedSetupStillNeedsConsentAndNewConsentSurvivesRestart() = runBlocking {
        val file = folder.root.resolve("settings.preferences_pb")
        val firstScope = CoroutineScope(Dispatchers.IO)
        try {
            val legacyStore = PreferenceDataStoreFactory.create(scope = firstScope) { file }
            legacyStore.edit { it[SettingsKeys.ONBOARDING_COMPLETE] = true }
            val repository = NotificationConsentRepository(legacyStore)

            assertFalse(repository.accepted.first())
            repository.accept()
        } finally {
            firstScope.coroutineContext.job.cancelAndJoin()
        }

        val restartedScope = CoroutineScope(Dispatchers.IO)
        try {
            val restartedStore = PreferenceDataStoreFactory.create(scope = restartedScope) { file }
            assertTrue(NotificationConsentRepository(restartedStore).accepted.first())
        } finally {
            restartedScope.coroutineContext.job.cancelAndJoin()
        }
    }
}
