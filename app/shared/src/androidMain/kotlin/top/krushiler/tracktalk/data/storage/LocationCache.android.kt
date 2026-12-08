package top.krushiler.tracktalk.data.storage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import java.io.File
import kotlinx.coroutines.flow.first
import top.krushiler.tracktalk.geo.GeoPoint
import top.krushiler.tracktalk.platform.context.androidAppContext
import top.krushiler.tracktalk.platform.context.hasAndroidAppContext

actual fun createLocationCache(): LocationCache =
    if (hasAndroidAppContext()) {
        DataStoreLocationCache(AndroidLocationDataStore.get(androidAppContext))
    } else {
        MemoryLocationCache()
    }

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

private object AndroidLocationDataStore {
    private const val FILE_NAME = "location.preferences_pb"

    @Volatile
    private var instance: DataStore<Preferences>? = null

    fun get(context: Context): DataStore<Preferences> =
        instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

    private fun create(context: Context): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            produceFile = { File(context.filesDir, FILE_NAME) },
        )
}
