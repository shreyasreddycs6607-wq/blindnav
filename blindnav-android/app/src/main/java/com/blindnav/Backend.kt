package com.blindnav

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import com.blindnav.core.CloudError
import com.blindnav.core.Fix
import com.blindnav.core.LatLon
import com.blindnav.core.Route
import com.blindnav.core.Step
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class BackendException(message: String) : Exception(message)

data class Track(val id: String, val token: String, val url: String, val expiresAtSec: Long)

/** Runs blocking work off the main thread and delivers the result back on it. */
object Bg {
    private val ex = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        ex.execute { val r = runCatching(work); main.post { done(r) } }
    }

    /** For server calls: silence makes a listener think the app has died, so after 8 s [notice] is called once. */
    fun <T> cloud(notice: () -> Unit, work: () -> T, done: (Result<T>) -> Unit) {
        val n = Runnable(notice)
        main.postDelayed(n, 8000)
        run(work) { main.removeCallbacks(n); done(it) }
    }
}

/** Advisory cloud features only. Obstacle warnings never depend on this. */
class Backend(private val s: Settings) {
    private fun base(): String =
        s.backendUrl.trimEnd('/').ifEmpty { throw BackendException("The server address is not set. Add it in Settings.") }

    private fun http(method: String, path: String, body: JSONObject? = null, auth: Boolean = true, retry: Boolean = true,
                     headers: Map<String, String> = emptyMap()): JSONObject {
        try {
            val c = (URL(base() + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 10_000
                readTimeout = 60_000
                setRequestProperty("Content-Type", "application/json")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (auth) setRequestProperty("Authorization", "Bearer " + token())
                if (body != null) { doOutput = true; outputStream.use { it.write(body.toString().toByteArray()) } }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code == 401 && auth && retry) { s.token = ""; return http(method, path, body, auth, false, headers) }
            if (code >= 400) throw failure(code, text)
            return JSONObject(text)
        } catch (e: IOException) {
            throw BackendException(CloudError.network(e))
        } catch (e: org.json.JSONException) {
            throw BackendException("The server gave an answer I do not understand. Try again later.")
        }
    }

    private fun failure(status: Int, text: String): BackendException {
        val e = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
        return BackendException(CloudError.http(status, e?.optString("code"), e?.optString("message")?.ifEmpty { null }))
    }

    private fun token(): String {
        if (s.token.isEmpty()) {
            val c = (URL(base() + "/v1/auth/register").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 10_000; readTimeout = 60_000; doOutput = true
                setRequestProperty("Content-Type", "application/json")
                if (s.registerKey.isNotEmpty()) setRequestProperty("X-Register-Key", s.registerKey)
                outputStream.use { it.write("{}".toByteArray()) }
            }
            val text = (if (c.responseCode < 400) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (c.responseCode >= 500) throw failure(c.responseCode, text)
            if (c.responseCode >= 400) throw BackendException("Could not register with the server. Check the server key in Settings.")
            s.token = JSONObject(text).getString("token")
        }
        return s.token
    }

    private fun jpeg64(bmp: Bitmap): String {
        val scale = 1024f / maxOf(bmp.width, bmp.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun code(tag: String) = tag.substringBefore('-')

    fun scene(bmp: Bitmap, lang: String): String =
        http("POST", "/v1/vision/scene", JSONObject().put("image", jpeg64(bmp)).put("language", code(lang))).getString("description")

    fun ask(bmp: Bitmap, question: String, lang: String, history: List<Pair<String, String>> = emptyList()): String {
        val h = JSONArray(history.takeLast(6).map { JSONObject().put("role", it.first).put("content", it.second) })
        return http("POST", "/v1/vision/ask", JSONObject().put("image", jpeg64(bmp)).put("question", question)
            .put("language", code(lang)).put("history", h)).getString("answer")
    }

    /** A question that needs no photo. [screen] is the text of the current screen, sent only when the user asks about it. */
    fun chat(message: String, lang: String, history: List<Pair<String, String>>, screen: String?): String {
        val h = JSONArray(history.takeLast(6).map { JSONObject().put("role", it.first).put("content", it.second.take(2000)) })
        val b = JSONObject().put("message", message.take(500)).put("language", code(lang)).put("history", h)
        if (!screen.isNullOrBlank()) b.put("context", screen)
        return http("POST", "/v1/assistant/chat", b).getString("reply")
    }

    /** The free server sleeps when unused and takes up to a minute to start. Wake it early, not during an S O S. */
    fun wake() { runCatching { (URL(base() + "/v1/health").openConnection() as HttpURLConnection).apply { connectTimeout = 10_000; readTimeout = 70_000 }.responseCode } }

    fun ocr(bmp: Bitmap, lang: String): String =
        http("POST", "/v1/ocr/read", JSONObject().put("image", jpeg64(bmp)).put("language", code(lang))).getString("text")

    fun search(q: String, near: LatLon?): List<Place> {
        val extra = if (near != null) "&lat=${near.lat}&lon=${near.lon}" else ""
        val arr = http("GET", "/v1/nav/search?q=" + URLEncoder.encode(q, "UTF-8") + extra).getJSONArray("results")
        return (0 until arr.length()).map { arr.getJSONObject(it).let { o -> Place(o.getString("name"), LatLon(o.getDouble("lat"), o.getDouble("lon"))) } }
    }

    /**
     * Straight from the phone: Open-Meteo's free allowance is per internet address, and our server shares its address with strangers.
     * The position is rounded to about a kilometre; the weather needs no more.
     */
    fun weather(at: LatLon): String {
        val c = URL(("https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&timezone=auto&forecast_days=1" +
            "&current=temperature_2m,apparent_temperature,weather_code&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max")
            .format(java.util.Locale.US, at.lat, at.lon)).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000
        val text = try {
            if (c.responseCode != 200) throw BackendException("The weather service did not answer. Try again later.")
            c.inputStream.bufferedReader().readText()
        } catch (e: IOException) { throw BackendException(CloudError.network(e)) }
        return weatherText(text) ?: throw BackendException("The weather service gave an answer I do not understand.")
    }

    fun where(at: LatLon): String = http("GET", "/v1/nav/where?lat=${at.lat}&lon=${at.lon}").getString("address")

    /** Returns the route plus its length in metres. If the free route service refuses our server's shared address, the phone asks it directly. */
    fun route(from: LatLon, to: LatLon): Pair<Route, Int> = try { serverRoute(from, to) } catch (e: BackendException) {
        runCatching { directRoute(from, to) }.getOrNull() ?: throw e
    }

    private fun directRoute(from: LatLon, to: LatLon): Pair<Route, Int>? {
        val at = { p: LatLon -> JSONObject().put("lat", p.lat).put("lon", p.lon) }
        val c = URL("https://valhalla1.openstreetmap.de/route").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 10_000; c.readTimeout = 20_000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json"); c.setRequestProperty("User-Agent", "BlindNav/" + BuildConfig.VERSION_NAME)
        c.outputStream.use { it.write(JSONObject().put("locations", JSONArray(listOf(at(from), at(to)))).put("costing", "pedestrian").toString().toByteArray()) }
        return if (c.responseCode == 200) valhallaRoute(c.inputStream.bufferedReader().readText()) else null
    }

    private fun serverRoute(from: LatLon, to: LatLon): Pair<Route, Int> {
        val j = http("POST", "/v1/nav/route", JSONObject()
            .put("from", JSONObject().put("lat", from.lat).put("lon", from.lon))
            .put("to", JSONObject().put("lat", to.lat).put("lon", to.lon)))
        val steps = j.getJSONArray("steps").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .map { Step(it.getString("instruction"), LatLon(it.getDouble("lat"), it.getDouble("lon"))) }
        val path = j.getJSONArray("path").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> LatLon(p.getDouble(0), p.getDouble(1)) } } }
        return Route(steps, path) to j.getInt("distance_m")
    }

    /** Starts a live location share on the server. Anyone with [Track.url] can watch until it expires. */
    fun trackStart(hours: Int): Track = http("POST", "/v1/track/start", JSONObject().put("hours", hours)).let {
        Track(it.getString("id"), it.getString("update_token"), it.getString("url"), it.getLong("expires_at"))
    }

    fun trackUpdate(t: Track, fix: Fix) {
        http("POST", "/v1/track/${t.id}/update",
            JSONObject().put("lat", fix.pos.lat).put("lon", fix.pos.lon).put("accuracy_m", fix.accuracyM.toDouble()),
            auth = false, headers = mapOf("X-Track-Token" to t.token))
    }

    fun trackStop(t: Track) {
        runCatching { http("POST", "/v1/track/${t.id}/stop", JSONObject(), auth = false, headers = mapOf("X-Track-Token" to t.token)) }
    }

    /** Returns the numbers that were sent. */
    fun notifySos(numbers: List<String>, at: LatLon?, message: String): List<String> {
        val body = JSONObject().put("contacts", JSONArray(numbers)).put("message", message)
        if (at != null) body.put("location", JSONObject().put("lat", at.lat).put("lon", at.lon))
        val sent = http("POST", "/v1/emergency/notify", body).getJSONArray("sent")
        return (0 until sent.length()).map { sent.getString(it) }
    }
}

/** Null if the reply is not what we expect. */
internal fun valhallaRoute(json: String): Pair<Route, Int>? = runCatching {
    val trip = JSONObject(json).getJSONObject("trip")
    val leg = trip.getJSONArray("legs").getJSONObject(0)
    val path = com.blindnav.core.Geo.decodePolyline(leg.getString("shape"), 1e6)
    val m = leg.getJSONArray("maneuvers")
    Route((0 until m.length()).map { m.getJSONObject(it) }.map { Step(it.getString("instruction"), path[it.getInt("begin_shape_index")]) }, path) to
        Math.round(trip.getJSONObject("summary").getDouble("length") * 1000).toInt()
}.getOrNull()

/** Null if the reply is not what we expect. */
internal fun weatherText(json: String): String? = runCatching {
    val now = JSONObject(json).getJSONObject("current"); val day = JSONObject(json).getJSONObject("daily")
    fun d(o: JSONObject, k: String) = Math.round(o.getDouble(k))
    fun first(k: String) = Math.round(day.getJSONArray(k).getDouble(0))
    val rain = day.getJSONArray("precipitation_probability_max").optInt(0, -1)
    "It is ${d(now, "temperature_2m")} degrees and ${com.blindnav.core.Sky.word(now.getInt("weather_code"))}, and feels like ${d(now, "apparent_temperature")}. " +
        "Today between ${first("temperature_2m_min")} and ${first("temperature_2m_max")} degrees" + if (rain >= 0) ", with a $rain percent chance of rain." else "."
}.getOrNull()
