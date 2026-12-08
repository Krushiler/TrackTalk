package top.krushiler.tracktalk.data.storage

import top.krushiler.tracktalk.geo.GeoPoint

interface LocationCache {
    suspend fun read(): GeoPoint?

    suspend fun write(point: GeoPoint)
}

class MemoryLocationCache : LocationCache {
    private var point: GeoPoint? = null

    override suspend fun read(): GeoPoint? = point

    override suspend fun write(point: GeoPoint) {
        this.point = point
    }
}

expect fun createLocationCache(): LocationCache
