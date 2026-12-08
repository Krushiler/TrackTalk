package top.krushiler.tracktalk.platform.location

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import top.krushiler.tracktalk.geo.GeoPoint
import top.krushiler.tracktalk.platform.DeviceLocation
import top.krushiler.tracktalk.platform.LocationAccess
import top.krushiler.tracktalk.platform.context.androidAppContext
import top.krushiler.tracktalk.platform.permission.locationPermissions

private const val FineLocation = android.Manifest.permission.ACCESS_FINE_LOCATION
private const val CoarseLocation = android.Manifest.permission.ACCESS_COARSE_LOCATION
private const val BackgroundLocation = android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
private const val MaxFixAgeNanos = 30_000_000_000L
private const val MaxAccuracyLossMeters = 200f

@SuppressLint("MissingPermission")
class AndroidDeviceLocation(
    private val context: Context = androidAppContext,
) : DeviceLocation {
    private val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val access = MutableStateFlow(currentAccess())
    override val permission: StateFlow<LocationAccess> = access

    override val fixes: Flow<GeoPoint> = callbackFlow {
        if (!hasPermission()) {
            close()
            return@callbackFlow
        }
        var lastFix: Location? = null
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val now = SystemClock.elapsedRealtimeNanos()
                // Providers can deliver cached fixes even through a live update callback.
                if (!location.isFresh(now) || !location.hasAccuracy()) return
                val previous = lastFix
                if (previous != null) {
                    if (location.elapsedRealtimeNanos <= previous.elapsedRealtimeNanos) return
                    val accuracyLoss = location.accuracy - previous.accuracy
                    // A coarse network fix must not displace a recent, accurate GPS fix.
                    if (previous.isFresh(now) && accuracyLoss > 0f &&
                        (location.provider != previous.provider || accuracyLoss > MaxAccuracyLossMeters)
                    ) return
                }
                lastFix = location
                trySend(location.toPoint())
            }

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) = Unit
        }
        val providers = buildList {
            // Keep network updates active while GPS is acquiring a fix, including indoors.
            if (LocationManager.NETWORK_PROVIDER in manager.allProviders) {
                add(LocationManager.NETWORK_PROVIDER)
            }
            if (context.checkSelfPermission(FineLocation) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                LocationManager.GPS_PROVIDER in manager.allProviders
            ) {
                add(LocationManager.GPS_PROVIDER)
            }
        }
        var registered = false
        for (provider in providers) {
            try {
                // Allow accuracy improvements even when the device has not moved.
                manager.requestLocationUpdates(provider, 5_000L, 0f, listener, Looper.getMainLooper())
                registered = true
            } catch (_: IllegalArgumentException) {
                // A provider can disappear; keep listening to the remaining providers.
            } catch (_: SecurityException) {
                // Precise access can be revoked independently of approximate access.
            }
        }
        if (!registered) {
            close()
            return@callbackFlow
        }
        awaitClose { manager.removeUpdates(listener) }
    }.conflate()

    override suspend fun requestWhileInUse() {
        request()
    }

    override suspend fun requestAlways() {
        if (!hasPermission()) request()
        if (!hasPermission()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || hasBackground()) {
            access.value = LocationAccess.Always
            return
        }
        val granted = locationPermissions.requestBackground()
        access.value = if (granted && hasBackground()) LocationAccess.Always else LocationAccess.WhileInUse
    }

    override fun refresh() {
        access.value = currentAccess()
    }

    override fun stop() = Unit

    override fun openSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = android.net.Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private suspend fun request() {
        if (!hasPermission()) {
            val granted = locationPermissions.requestWhileInUse()
            access.value = if (granted && hasPermission()) LocationAccess.WhileInUse else LocationAccess.Denied
        } else {
            access.value = LocationAccess.WhileInUse
        }
    }

    private fun hasPermission(): Boolean =
        context.checkSelfPermission(FineLocation) == android.content.pm.PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(CoarseLocation) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun hasBackground(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.checkSelfPermission(BackgroundLocation) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun currentAccess(): LocationAccess = when {
        !hasPermission() -> LocationAccess.Unknown
        hasBackground() -> LocationAccess.Always
        else -> LocationAccess.WhileInUse
    }
}

private fun Location.toPoint() = GeoPoint(latitude, longitude)

private fun Location.isFresh(nowNanos: Long): Boolean =
    nowNanos - elapsedRealtimeNanos in 0L..MaxFixAgeNanos
