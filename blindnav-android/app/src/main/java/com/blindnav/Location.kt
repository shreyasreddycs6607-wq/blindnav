package com.blindnav

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.blindnav.core.Fix
import com.blindnav.core.LatLon

/** Plain LocationManager, no Play Services. Callers must hold ACCESS_FINE_LOCATION. */
class LocationProvider(ctx: Context) {
    private val app = ctx.applicationContext
    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var listener: LocationListener? = null
    private var fresh: LatLon? = null

    /** False when the phone's location switch is off: waiting for GPS would then never end. */
    val enabled get() = lm.isLocationEnabled

    private fun Location.toFix() = Fix(LatLon(latitude, longitude), accuracy)

    @SuppressLint("MissingPermission")
    private fun last(maxAgeMs: Long): Location? = try {
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { lm.getLastKnownLocation(it) }
            .filter { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos <= maxAgeMs * 1_000_000 }
            .maxByOrNull { it.elapsedRealtimeNanos }
    } catch (e: SecurityException) { null } catch (e: IllegalArgumentException) { null }

    /** Any position at all, however old: for an S O S and as a search hint, never as the start of a route. */
    fun lastKnown(): LatLon? = fresh ?: last(Long.MAX_VALUE / 1_000_000)?.toFix()?.pos

    /** network = also use Wi-Fi and mobile masts: less exact, but the only thing that works indoors. */
    @SuppressLint("MissingPermission")
    fun start(network: Boolean = false, onFix: (Fix) -> Unit) {
        stop()
        val l = LocationListener { loc -> fresh = loc.toFix().pos; onFix(loc.toFix()) }
        listener = l
        for (p in if (network) listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER) else listOf(LocationManager.GPS_PROVIDER)) {
            try { lm.requestLocationUpdates(p, 2000L, if (network) 0f else 2f, l, Looper.getMainLooper()) }
            catch (e: SecurityException) { } catch (e: IllegalArgumentException) { }
        }
    }

    /** The best position obtainable now: returns at once when it is good, else after [timeoutMs]. Null = none. */
    fun now(timeoutMs: Long = 12_000, cb: (Fix?) -> Unit) {
        var best = last(30_000)?.toFix()
        var finished = false
        fun finish() { if (!finished) { finished = true; stop(); cb(best) } }
        if (best != null && best!!.accuracyM <= 20) { finish(); return }
        start(network = true) { f -> if (best == null || f.accuracyM < best!!.accuracyM) best = f; if (f.accuracyM <= 20) finish() }
        main.postDelayed(::finish, timeoutMs)
    }

    private val geocoder by lazy { android.location.Geocoder(app, java.util.Locale.ENGLISH) }

    /** Blocking: call off the main thread. Null = the phone does not know. */
    @Suppress("DEPRECATION")
    fun address(at: LatLon): String? =
        geocoder.getFromLocation(at.lat, at.lon, 1)?.firstOrNull()?.getAddressLine(0)?.split(", ")?.take(4)?.joinToString(", ")

    /** Blocking. Within about 25 km only when a position is known: a namesake in another city is worse than no answer. */
    @Suppress("DEPRECATION")
    fun search(q: String, near: LatLon?): List<Place>? =
        (if (near == null) geocoder.getFromLocationName(q, 5)
        else geocoder.getFromLocationName(q, 5, near.lat - 0.25, near.lon - 0.25, near.lat + 0.25, near.lon + 0.25))
            ?.map { Place(it.getAddressLine(0) ?: q, LatLon(it.latitude, it.longitude)) }
            ?.sortedBy { p -> near?.let { com.blindnav.core.Geo.distanceM(it, p.pos) } ?: 0.0 }?.takeIf { it.isNotEmpty() }

    fun stop() {
        listener?.let { lm.removeUpdates(it) }
        listener = null
        fresh = null
    }
}
