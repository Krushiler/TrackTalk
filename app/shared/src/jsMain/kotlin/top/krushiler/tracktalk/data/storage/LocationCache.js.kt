package top.krushiler.tracktalk.data.storage

import kotlinx.browser.localStorage
import top.krushiler.tracktalk.geo.GeoPoint

actual fun createLocationCache(): LocationCache = BrowserLocationCache()

private class BrowserLocationCache : LocationCache {
    override suspend fun read(): GeoPoint? {
        val latitude = item(LATITUDE)?.toDoubleOrNull() ?: return null
        val longitude = item(LONGITUDE)?.toDoubleOrNull() ?: return null
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        return GeoPoint(latitude, longitude)
    }

    override suspend fun write(point: GeoPoint) {
        put(LATITUDE, point.latitude.toString())
        put(LONGITUDE, point.longitude.toString())
    }

    private fun item(key: String): String? = try {
        localStorage.getItem(key)?.takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }

    private fun put(key: String, value: String) {
        try {
            localStorage.setItem(key, value)
        } catch (_: Throwable) {
            // Private browsing can reject storage.
        }
    }

    private companion object {
        const val LATITUDE = "location_latitude"
        const val LONGITUDE = "location_longitude"
    }
}
