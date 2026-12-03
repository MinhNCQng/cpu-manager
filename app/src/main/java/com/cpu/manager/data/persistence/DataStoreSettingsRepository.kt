package com.cpu.manager.data.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.cpuSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "cpu_manager_settings",
)

class DataStoreSettingsRepository(
    private val context: Context,
) : SettingsRepository {

    private object Keys {
        val POLLING_INTERVAL_MS = longPreferencesKey("polling_interval_ms")
        val APPLY_ON_BOOT = booleanPreferencesKey("apply_on_boot")
        val BOOT_DELAY_SECONDS = intPreferencesKey("boot_delay_seconds")
        val BOOT_APPLY_IN_PROGRESS = booleanPreferencesKey("boot_apply_in_progress")
        val BOOT_CRASH_DETECTED = booleanPreferencesKey("boot_crash_detected")
    }

    override val settings: Flow<AppSettings> = context.cpuSettingsDataStore.data.map { prefs ->
        AppSettings(
            pollingIntervalMs = (prefs[Keys.POLLING_INTERVAL_MS] ?: 1500L).coerceIn(500L, 10_000L),
            applyOnBoot = prefs[Keys.APPLY_ON_BOOT] ?: false,
            bootDelaySeconds = (prefs[Keys.BOOT_DELAY_SECONDS] ?: 30).coerceIn(5, 120),
            bootCrashDetected = prefs[Keys.BOOT_CRASH_DETECTED] ?: false,
        )
    }

    override suspend fun setPollingIntervalMs(intervalMs: Long) {
        context.cpuSettingsDataStore.edit {
            it[Keys.POLLING_INTERVAL_MS] = intervalMs.coerceIn(500L, 10_000L)
        }
    }

    override suspend fun setApplyOnBoot(enabled: Boolean) {
        context.cpuSettingsDataStore.edit {
            it[Keys.APPLY_ON_BOOT] = enabled
            if (enabled) {
                it[Keys.BOOT_CRASH_DETECTED] = false
            }
        }
    }

    override suspend fun setBootDelaySeconds(seconds: Int) {
        context.cpuSettingsDataStore.edit {
            it[Keys.BOOT_DELAY_SECONDS] = seconds.coerceIn(5, 120)
        }
    }

    override suspend fun markBootApplyInProgress(inProgress: Boolean) {
        context.cpuSettingsDataStore.edit {
            it[Keys.BOOT_APPLY_IN_PROGRESS] = inProgress
        }
    }

    override suspend fun isBootApplyInProgress(): Boolean {
        return context.cpuSettingsDataStore.data.first()[Keys.BOOT_APPLY_IN_PROGRESS] ?: false
    }

    override suspend fun markBootCrashDetected(detected: Boolean) {
        context.cpuSettingsDataStore.edit {
            it[Keys.BOOT_CRASH_DETECTED] = detected
            if (detected) {
                it[Keys.APPLY_ON_BOOT] = false
                it[Keys.BOOT_APPLY_IN_PROGRESS] = false
            }
        }
    }
}
