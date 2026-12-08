package top.krushiler.tracktalk.data.storage

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.first
import okio.Path.Companion.toPath
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSUserDomainMask
import top.krushiler.tracktalk.geo.GeoPoint

actual fun createLocationCache(): LocationCache = DataStoreLocationCache(IosLocationDataStore.get())

private class DataStoreLocationCache(
    private val dataStore: DataStore<Preferences>,
) : LocationCache {
    override suspend fun read(): GeoPoint? {
        val prefs = dataStore.data.first()
        val latitude = prefs[LATITUDE] ?: return null
        val longitude = prefs[LONGITUDE] ?: return null
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        return GeoPoint(latitude, longitude)
    }

    override suspend fun write(point: GeoPoint) {
        dataStore.edit { prefs ->
            prefs[LATITUDE] = point.latitude
            prefs[LONGITUDE] = point.longitude
        }
    }

    private companion object {
        val LATITUDE = doublePreferencesKey("latitude")
        val LONGITUDE = doublePreferencesKey("longitude")
    }
}

private object IosLocationDataStore {
    private const val FILE_NAME = "location.preferences_pb"

    private val instance: DataStore<Preferences> by lazy { create() }

    fun get(): DataStore<Preferences> = instance

    @OptIn(ExperimentalForeignApi::class)
    private fun create(): DataStore<Preferences> =
        PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { storePath().toPath() },
        )

    @OptIn(ExperimentalForeignApi::class)
    private fun storePath(): String {
        val url = NSFileManager.defaultManager.URLForDirectory(
            directory = NSDocumentDirectory,
            inDomain = NSUserDomainMask,
            appropriateForURL = null,
            create = true,
            error = null,
        )
        return requireNotNull(url?.path).trimEnd('/') + "/$FILE_NAME"
    }
}
