package com.blindnav

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.blindnav.core.Command
import com.blindnav.core.CommandParser
import com.blindnav.core.Phone
import com.blindnav.core.Rupee
import com.blindnav.core.LatLon
import com.blindnav.core.RouteTracker
import com.blindnav.core.SosMachine
import com.blindnav.core.SosMessage

enum class Screen { HOME, SETTINGS }

/** Everything that needs the camera, a permission dialog or the location. Speech and phone control live in Hub. */
class AppController(
    val activity: ComponentActivity,
    private val askPermission: (Array<String>, (Boolean) -> Unit) -> Unit,
    private val keepScreenOn: (Boolean) -> Unit,
) {
    private val act get() = activity
    private val app = activity.application as BlindNavApp
    private val hub = app.hub
    val settings = app.settings
    val alerter = app.alerter
    private val backend = Backend(settings)
    private val camera = app.camera
    private val location = LocationProvider(act)
    private val sosLocation = LocationProvider(act) // separate, so an S O S never stops the navigation listener
    private val currency by lazy { CurrencyClassifier(act) }
    private val main = Handler(Looper.getMainLooper())
    private val sos = SosMachine(5)
    private var tracker: RouteTracker? = null
    private val history = mutableListOf<Pair<String, String>>() // short in-session memory for questions

    var screen by mutableStateOf(Screen.HOME)
        private set
    var status: String
        get() = hub.status
        private set(v) { hub.status = v }
    val liveOn get() = app.liveOn // owned by the app/service so it survives the screen closing
    var navOn by mutableStateOf(false)
        private set
    var sosActive by mutableStateOf(false)
        private set
    var sosStartedMs = 0L
        private set

    private val sosTick = object : Runnable {
        override fun run() {
            when (val o = sos.tick()) {
                is SosMachine.Out.Say -> alerter.say(o.text, Priority.SOS)
                SosMachine.Out.Fire -> { sosActive = false; fireSos(); return }
                SosMachine.Out.None -> {}
            }
            if (sos.active) main.postDelayed(this, 1000)
        }
    }

    fun go(s: Screen) { screen = s; status = "" }

    /** First start: permissions once, up front (never during an emergency), then one emergency contact, all by voice. */
    fun welcome() {
        if (settings.welcomed) {
            ensureMic {
                val place = ContextCompat.checkSelfPermission(act, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                say("BlindNav ready. " + when {
                    settings.contacts.isEmpty() -> "No emergency contact is saved. Say add contact."
                    !place -> "S O S cannot tell where you are, because location is not allowed. Say allow permissions."
                    else -> "Say a command, or say help."
                })
            }
            return
        }
        say("Welcome to BlindNav. I work by voice. Please allow the permissions that appear now: microphone, camera, location, phone and notifications. " +
            "Press allow for each one.")
        askAll()
    }

    /** All permissions in one go. Also "allow permissions", for whoever skipped some the first time. */
    private fun askAll() {
        val all = buildList {
            add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.CAMERA)
            add(Manifest.permission.ACCESS_FINE_LOCATION); add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.CALL_PHONE)
            if (android.os.Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        askPermission(all.toTypedArray()) {
            settings.welcomed = true
            if (settings.cloudEnabled) say("Thank you. Photos and questions you ask about go to an online A I. Say turn off cloud to stop that.")
            hub.afterSpeech { if (settings.contacts.isEmpty()) addContact() else say("Ready. Say help to hear what I can do.") }
        }
    }

    fun ensureMic(then: () -> Unit) = ensure(arrayOf(Manifest.permission.RECORD_AUDIO), then)

    /** Name, number and a yes, all spoken. */
    fun addContact() = ensureMic {
        hub.ask("Who should I contact in an emergency? Say the name after the beep.") { name -> askNumber(name.trim(), 3) }
    }

    private fun askNumber(name: String, tries: Int) {
        hub.ask("Say the ten digit mobile number of $name after the beep.") { spoken ->
            val n = Phone.normalise(spoken)
            when {
                n == null && tries > 1 -> { say("That was not a full phone number."); hub.afterSpeech { askNumber(name, tries - 1) } }
                n == null -> say("I could not get the number. Say add contact to try again.")
                else -> hub.ask("$name, ${n.drop(1).toList().joinToString(" ")}. Is that right? Say yes or no.") { a ->
                    if (CommandParser.isYes(a)) {
                        settings.contacts = settings.contacts.filter { it.number != n } + Contact(name, n)
                        say("Saved. $name will get your S O S. Say help to hear what I can do.")
                    } else if (tries > 1) { say("Let us try the number again."); hub.afterSpeech { askNumber(name, tries - 1) } }
                    else say("Not saved. Say add contact to try again.")
                }
            }
        }
    }

    private fun say(text: String, p: Priority = Priority.USER) { status = text; alerter.say(text, p) }

    private fun cloudReady() = settings.cloudEnabled && settings.backendUrl.isNotBlank()

    private fun needCloud(what: String): Boolean {
        if (cloudReady()) return true
        say("$what needs internet. Say: turn on cloud.")
        return false
    }

    private fun ensure(perms: Array<String>, then: () -> Unit) {
        val missing = perms.filter { ContextCompat.checkSelfPermission(act, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) then()
        else askPermission(missing.toTypedArray()) { ok -> if (ok) then() else refused(missing) }
    }

    /** After two refusals Android stops showing the question, so the only way left is the settings page. */
    private fun refused(perms: List<String>) {
        val name = when (perms.first()) {
            Manifest.permission.RECORD_AUDIO -> "microphone"
            Manifest.permission.CAMERA -> "camera"
            Manifest.permission.READ_CONTACTS -> "contacts"
            else -> "precise location"
        }
        if (perms.any { act.shouldShowRequestPermissionRationale(it) }) { say("I need the $name for this. Try again and press allow."); return }
        say("The $name permission is off. I am opening BlindNav's settings page. Choose permissions, then $name, then allow.")
        hub.launch(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", act.packageName, null)))
    }

    private val waking = { say("Still working. The server may be waking up.") }

    // ---------- camera ----------
    private fun ensureCamera(then: () -> Unit) = ensure(arrayOf(Manifest.permission.CAMERA)) {
        if (!camera.running) camera.start(act) { say("Could not start the camera.", Priority.HAZARD) }
        then()
    }

    private fun releaseCameraIfIdle() { if (!liveOn) camera.stop() }

    /** Called when the screen leaves the foreground: a screen-bound camera would stop anyway, so reset our state. */
    fun onBackground() { if (!liveOn) camera.stop() }

    private fun syncService() = GuidanceService.sync(act)

    private fun setNav(on: Boolean) { navOn = on; app.navOn = on; syncService() }

    private fun askNotifications(then: () -> Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(act, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askPermission(arrayOf(Manifest.permission.POST_NOTIFICATIONS)) { then() } // optional: guidance still runs if refused
        else then()
    }

    /** Waits up to ~3 s for a frame, then hands it over. */
    private fun withFrame(cb: (Bitmap) -> Unit) = ensureCamera {
        var tries = 0
        val poll = object : Runnable {
            override fun run() {
                val f = camera.latest
                when {
                    f != null -> cb(f)
                    ++tries > 30 -> { say("The camera is not ready. Try again."); releaseCameraIfIdle() }
                    else -> main.postDelayed(this, 100)
                }
            }
        }
        poll.run()
    }

    // ---------- live guidance ----------
    /** The foreground service does the actual work, so guidance keeps running with the screen off. */
    fun toggleLive() {
        if (liveOn) {
            app.liveOn = false; keepScreenOn(false); syncService(); status = "Guidance stopped."
        } else ensure(arrayOf(Manifest.permission.CAMERA)) {
            askNotifications {
                camera.stop() // drop any screen-bound session; the service re-binds the camera to itself
                app.liveOn = true; keepScreenOn(true); syncService()
                status = "Guidance running. You can turn the screen off."
            }
        }
    }

    // ---------- scene and questions ----------
    fun describeScene() {
        if (!needCloud("Scene description")) return
        say("Looking.")
        withFrame { f ->
            Bg.cloud(waking, { backend.scene(f, settings.language) }) { r ->
                releaseCameraIfIdle()
                r.onSuccess { say(it) }.onFailure { say(it.message ?: "Could not describe the scene.") }
            }
        }
    }

    fun askQuestion(question: String? = null) {
        if (!needCloud("Questions")) return
        if (question == null) {
            hub.ask("Ask your question after the beep.") { askQuestion(it) }
            return
        }
        say("Looking.")
        withFrame { f ->
            Bg.cloud(waking, { backend.ask(f, question, settings.language, history.toList()) }) { r ->
                releaseCameraIfIdle()
                r.onSuccess {
                    history += "user" to question; history += "assistant" to it
                    while (history.size > 6) history.removeAt(0)
                    say(it)
                }.onFailure { say(it.message ?: "Could not answer.") }
            }
        }
    }

    // ---------- reading ----------
    fun readText() {
        say("Hold the phone steady over the text.")
        main.postDelayed({
            withFrame { f ->
                val tag = settings.language
                val indic = tag.startsWith("kn") || tag.startsWith("te")
                fun finish(t: String) { releaseCameraIfIdle(); status = t.take(400); hub.readAloud(t.lines().filter { it.isNotBlank() }) }
                fun nothing() { releaseCameraIfIdle(); say("I could not find any text. Move closer, hold steady, and try again.") }
                // onFail gets the reason the server could not read it, or null if there was simply no text.
                fun cloud(onFail: (String?) -> Unit) {
                    if (!cloudReady()) { onFail(null); return }
                    Bg.cloud(waking, { backend.ocr(f, tag) }) { r -> r.onSuccess { if (it.isBlank()) onFail(null) else finish(it) }.onFailure { onFail(it.message) } }
                }
                fun local(onFail: () -> Unit) = OcrReader.read(f) { t -> if (t.isBlank()) onFail() else finish(t) }
                if (indic) cloud { why ->
                    if (cloudReady() && why == null) nothing()
                    else { releaseCameraIfIdle(); say(why ?: "Kannada and Telugu reading needs internet. Say: turn on cloud.") }
                }
                else local { cloud { nothing() } }
            }
        }, 2500)
    }

    // ---------- currency ----------
    /** Looks at up to three frames. Each one is checked by the printed text and by the trained model, both on the phone. */
    fun readCurrency() { total = null; lookAtNote() }

    /** Adding up notes one by one; null when not counting. */
    private var total: Int? = null

    private fun lookAtNote() {
        say("Hold the note flat in front of the camera.")
        main.postDelayed({ checkNote(3) }, 2000)
    }

    private fun checkNote(tries: Int): Unit = withFrame { f ->
        OcrReader.read(f) { text ->
            Bg.run({ currency.classify(f) }) { r ->
                val phrase = Rupee.phrase(Rupee.fromText(text), r.getOrNull())
                when {
                    phrase != null -> {
                        releaseCameraIfIdle()
                        val v = Rupee.value(Rupee.fromText(text), r.getOrNull())
                        val t = total
                        if (t == null) say(phrase)
                        else if (v == null) say("$phrase Not added. The total is still $t.")
                        else { total = t + v; say("$v rupees. Total ${t + v}. Say next note, or say stop.") }
                    }
                    tries > 1 -> main.postDelayed({ checkNote(tries - 1) }, 700)
                    cloudReady() -> Bg.run({
                        backend.ask(f, "Which Indian rupee banknote is this? Reply with only the denomination in rupees, or say you are not sure.", "en-IN")
                    }) { res ->
                        releaseCameraIfIdle()
                        say(res.fold({ "Online guess: $it Please confirm by feel." }, { "I am not sure which note this is. Hold it flat in good light and try again." }))
                    }
                    else -> { releaseCameraIfIdle(); say("I am not sure which note this is. Hold it flat in good light and try again.") }
                }
            }
        }
    }

    // ---------- navigation ----------
    fun navigateTo(dest: String) {
        if (!needCloud("Navigation")) return
        ensure(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) {
            if (!location.enabled) { say("Location is turned off on this phone. Turn it on in the quick settings, then ask again."); return@ensure }
            stopNavigation(silent = true)
            say("Searching for $dest.")
            Bg.cloud(waking, { backend.search(dest, location.lastKnown()) }) { r ->
                r.onFailure { say(it.message ?: "Search failed.") }
                r.onSuccess { list ->
                    val p = list.firstOrNull() ?: return@onSuccess say("I could not find $dest.")
                    say("Found ${p.name}. Planning a walking route.")
                    val here = location.lastKnown()
                    if (here != null) planRoute(here, p.pos) else {
                        say("Waiting for a GPS signal. Stay outdoors.")
                        location.start { fix -> main.removeCallbacks(noGps); location.stop(); planRoute(fix.pos, p.pos) }
                        main.postDelayed(noGps, 60_000)
                    }
                }
            }
        }
    }

    private val noGps = Runnable { location.stop(); say("I still have no GPS signal. Go outside, away from tall buildings, and ask again.") }

    private fun planRoute(from: LatLon, to: LatLon) {
        Bg.cloud(waking, { backend.route(from, to) }) { r ->
            r.onFailure { say(it.message ?: "Could not plan a route.") }
            r.onSuccess { (route, meters) ->
                tracker = RouteTracker(route)
                setNav(true)
                say("Route ready, about $meters metres. Walking directions only: keep using your cane or guide dog. I do not detect crossings.")
                location.start { fix ->
                    tracker?.update(fix)?.let { say(it, Priority.NAV) }
                    if (tracker?.arrived == true) stopNavigation(silent = true)
                }
            }
        }
    }

    fun stopNavigation(silent: Boolean = false) {
        main.removeCallbacks(noGps)
        location.stop(); tracker = null; setNav(false)
        if (!silent) say("Navigation stopped.")
    }

    // ---------- SOS ----------
    fun triggerSos() {
        val o = sos.trigger()
        if (o is SosMachine.Out.Say) {
            sosActive = true
            sosStartedMs = android.os.SystemClock.elapsedRealtime()
            Bg.run({ backend.wake() }) { } // so the live link has a chance to be ready in time
            sosLocation.start { } // use the countdown to get a fresh position
            say(o.text, Priority.SOS)
            main.postDelayed(sosTick, 1000)
        }
    }

    fun cancelSos() {
        val o = sos.cancel()
        main.removeCallbacks(sosTick)
        sosActive = false
        sosLocation.stop()
        if (o is SosMachine.Out.Say) say(o.text, Priority.SOS)
    }

    val sosCounting get() = sos.active

    private fun fireSos() {
        val contacts = settings.contacts
        say("Sending S O S.", Priority.SOS)
        val hours = settings.shareHours
        val first = contacts.firstOrNull()

        // Runs once: either when the live link is ready, or after 4 s without it. An emergency must not wait on the network.
        val delivered = java.util.concurrent.atomic.AtomicBoolean(false)
        fun deliver(liveUrl: String?) {
            if (!delivered.compareAndSet(false, true)) return
            val here = sosLocation.lastKnown()
            sosLocation.stop()
            if (cloudReady() && contacts.isNotEmpty()) { // text the contacts from the server too, if it can send texts
                val serverText = SosMessage.build(here, liveUrl, hours, includeLocation = false)
                Bg.run({ backend.notifySos(contacts.take(5).map { it.number }, here, serverText) }) { r ->
                    status = r.fold({ "Text alert sent to ${it.size}." }, { "Text alerts are not available: ${it.message}" }) // shown, not spoken: it would talk over "say send"
                }
            }
            val message = SosMessage.build(here, liveUrl, hours)
            // WhatsApp cannot be used behind the lock screen, but a call can.
            if (hub.locked && first != null) hub.callFirst("The phone is locked, so I am calling instead. ")
            else if (settings.sosMethod == "whatsapp") { if (!hub.openWhatsApp(first, message)) hub.callFirst("WhatsApp could not be opened. ") }
            else hub.callFirst("")
        }

        val mayLocate = ContextCompat.checkSelfPermission(act, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (cloudReady() && mayLocate) { // a live link without a position would only mislead
            main.postDelayed({ deliver(null) }, 4000)
            Bg.run({ backend.trackStart(hours) }) { r ->
                r.onSuccess { t ->
                    if (delivered.get()) Bg.run({ backend.trackStop(t) }) { } // too late for the message: don't leave an unknown live link running
                    else { app.share.begin(t); deliver(t.url) }
                }.onFailure { deliver(null) }
            }
        } else deliver(null)
    }

    val sharing get() = app.share.active
    val shareUntilMs get() = app.share.untilMs

    fun stopSharing() { app.share.stop(); say("Location sharing stopped.") }

    fun toggleSosMethod() {
        settings.sosMethod = if (settings.sosMethod == "whatsapp") "call" else "whatsapp"
        say(if (settings.sosMethod == "whatsapp") "S O S opens WhatsApp." else "S O S calls your first contact.")
    }

    fun cycleShareHours() {
        settings.shareHours = when (settings.shareHours) { 1 -> 8; 8 -> 15; else -> 1 }
        say("Live location will be shared for ${settings.shareHours} hours after an S O S.")
    }

    // ---------- voice commands ----------
    /** Only commands that need this screen. Hub answers everything else and brings the app to the front first. */
    fun run(c: Command) {
        when (c) {
            Command.StartGuidance -> if (liveOn) say("Guidance is already running.") else toggleLive()
            Command.StopGuidance -> { if (liveOn) toggleLive(); stopNavigation(silent = true); alerter.stop()
                total?.let { say("Counting finished. Total $it rupees.") } ?: run { status = "Stopped." }
                total = null }
            Command.Read -> readText()
            Command.Currency -> readCurrency()
            Command.CountNotes -> { total = 0; lookAtNote() }
            Command.NextNote -> { if (total == null) total = 0; lookAtNote() }
            Command.NoteTotal -> say(total?.let { "The total is $it rupees." } ?: "You are not counting. Say count money.")
            is Command.CallName -> ensure(arrayOf(Manifest.permission.READ_CONTACTS)) { hub.callByName(c.name) }
            Command.Describe -> describeScene()
            Command.Sos -> { go(Screen.HOME); triggerSos() }
            Command.AddContact -> addContact()
            Command.Permissions -> askAll()
            Command.OpenSettings -> { go(Screen.SETTINGS); say("Settings are open. A sighted person can help here. You can also say: speak Kannada, faster, slower, or add contact.") }
            is Command.Navigate -> navigateTo(c.destination)
            is Command.Ask -> askQuestion(c.question)
            else -> hub.handle(c)
        }
    }

    // ---------- settings ----------
    fun cycleLanguage() {
        val l = Settings.LANGUAGES
        val next = l[(l.indexOfFirst { it.first == settings.language } + 1) % l.size]
        settings.language = next.first
        say("Language set to ${next.second}.")
    }

    fun changeRate(delta: Float) {
        settings.speechRate = settings.speechRate + delta
        say("Speech speed ${"%.1f".format(settings.speechRate)}.")
    }

    fun toggleCloud() {
        settings.cloudEnabled = !settings.cloudEnabled
        say(if (settings.cloudEnabled) "Cloud features on. Photos you ask about are sent to the server." else "Cloud features off. Nothing is sent.")
    }

    fun deleteAllData() {
        stopNavigation(silent = true)
        app.share.stop()
        settings.clearAll(); history.clear(); hub.forget()
        say("All saved settings, contacts and the server login were deleted.")
    }

    /** The screen is going away. Guidance (in the service) keeps running; navigation is tied to this screen and stops. */
    fun shutdown() {
        if (navOn) stopNavigation(silent = true)
        if (!liveOn) camera.stop()
        location.stop(); sosLocation.stop()
    }
}
