package com.blindnav

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings as AndroidSettings
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.blindnav.core.Command
import com.blindnav.core.CommandParser
import com.blindnav.core.MultiPress
import com.blindnav.core.Pager
import com.blindnav.core.Script

/**
 * The one place that listens and decides who acts. Works in the app and, through AssistantService, over any other app.
 * Commands that need the camera or a screen go to AppController (bringing BlindNav to the front if necessary);
 * commands that drive the phone go to AssistantService; the rest is answered here. Main thread only.
 */
class Hub(private val app: BlindNavApp) {
    private val main = Handler(Looper.getMainLooper())
    private val s get() = app.settings
    private val say = { t: String -> status = t; app.alerter.say(t) }
    private val backend by lazy { Backend(s) }
    private val pager = Pager()
    private val history = mutableListOf<Pair<String, String>>()
    val voice by lazy { VoiceInput(app, s, app.alerter) }

    var status by mutableStateOf("")
    /** The talk button: on until pressed again. Nothing but the user (or the Ultimate Assistant switch) turns it on. */
    var micOn by mutableStateOf(app.settings.ultimate)
        private set
    /** For the screen: the switch is on, or the phone has asked a question. Steady, unlike the recogniser itself. */
    var listening by mutableStateOf(false)
        private set
    var ultimate by mutableStateOf(app.settings.ultimate)
        private set
    var controller: AppController? = null
    var visible = false
        set(v) { field = v; if (!v && !ultimate) micOn = false } // leaving the app switches the microphone off
    private var pending: Command? = null
    var service: AssistantService? = null
        set(v) { field = v; connected = v != null }
    var connected by mutableStateOf(false)
        private set

    /** True while an S O S message waits in WhatsApp for a spoken "send". */
    var awaitingSend = false
        private set
    private var prompts = 0

    private var asking = 0        // id of the current one-shot question; 0 = none
    private var askId = 0
    private var retryAt = 0L
    private var errorSpoken = false
    var lastSpeakingMs = 0L
        private set

    // ---------- listening loop ----------
    private val poll = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (app.alerter.speaking) {
                lastSpeakingMs = now
                if (asking == 0 && voice.active) voice.cancel() // otherwise the phone would hear itself
            } else if (asking == 0) {
                if (!shouldListen()) { if (voice.active) voice.cancel() }
                else if (!voice.active && now >= retryAt && now - lastSpeakingMs > 250) background()
            }
            listening = micOn || asking != 0
            main.postDelayed(this, 300)
        }
    }

    fun start() { main.removeCallbacks(poll); main.post(poll) }

    private fun mic() = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun shouldListen(): Boolean {
        // An S O S must be stoppable and sendable by voice without finding the button first.
        val wanted = micOn && (visible || (ultimate && service != null)) || awaitingSend && service != null || controller?.sosCounting == true
        return wanted && mic() &&
            app.getSystemService(PowerManager::class.java).isInteractive &&
            app.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL // never during a phone call
    }

    /** The button was pressed for this, so every sentence counts. The assistant and an S O S also hear other people: clear commands only. */
    private fun free() = micOn && visible && !ultimate && !awaitingSend && controller?.sosCounting != true

    private fun background() = voice.listen(quiet = true, offline = !free(), onText = { t ->
        errorSpoken = false
        (if (free()) CommandParser.parse(t) else CommandParser.parseHandsFree(t))?.let(::handle)
    }, onError = { msg, silent ->
        retryAt = SystemClock.elapsedRealtime() + if (silent) 200 else 5000
        if (!silent && !errorSpoken) { errorSpoken = true; say(msg) }
    })

    /** Speaks the question first, and opens the microphone only when the phone has finished talking. */
    fun ask(prompt: String?, retries: Int = if (prompt == null) 0 else 1, onText: (String) -> Unit) {
        voice.cancel()
        val id = ++askId
        asking = id
        if (prompt != null) say(prompt) else app.alerter.stop()
        val t0 = SystemClock.elapsedRealtime()
        val wait = object : Runnable {
            override fun run() {
                if (asking != id) return
                if (app.alerter.speaking && SystemClock.elapsedRealtime() - t0 < 20_000) { main.postDelayed(this, 150); return }
                voice.listen(onText = { asking = 0; onText(it) }, onError = { m, silent ->
                    asking = 0
                    if (silent && retries > 0) ask("$m $prompt", retries - 1, onText) else say(m)
                })
            }
        }
        main.postDelayed(wait, if (prompt != null) 300 else 0)
    }

    /** Runs [then] once the phone has finished talking, so one message does not cut off the one before. */
    fun afterSpeech(then: () -> Unit) {
        val gen = offs
        val t0 = SystemClock.elapsedRealtime()
        main.postDelayed(object : Runnable {
            override fun run() {
                if (app.alerter.speaking && SystemClock.elapsedRealtime() - t0 < 20_000) main.postDelayed(this, 150) else if (gen == offs) then()
            }
        }, 300)
    }

    private var offs = 0 // counts switch-offs, so nothing planned before one speaks or listens after it

    /** The big button: on, off, nothing else. Off also ends a question and whatever is being said. */
    fun toggleMic() {
        if (!micOn && asking == 0) {
            if (!mic()) { if (visible) controller?.ensureMic { toggleMic() } else say("Microphone permission is needed. Open BlindNav to allow it."); return }
            app.alerter.stop(); app.alerter.beep()
            errorSpoken = false; retryAt = SystemClock.elapsedRealtime() + 300 // let the beep finish
            micOn = true
        } else {
            micOn = false; asking = 0; offs++
            voice.cancel(); controller?.stopLooking()
            app.alerter.stop(); say("Microphone off.")
        }
        listening = micOn
    }

    /** Assistant or S O S, two quick presses of volume up: interrupts any speech and takes one free sentence. */
    fun listenNow() {
        if (!mic() && visible) { controller?.ensureMic { listenNow() }; return }
        if (!mic()) { say("Microphone permission is needed. Open BlindNav to allow it."); return }
        ask(null) { handle(CommandParser.parse(it)) }
    }

    // ---------- volume keys ----------
    private val down3 = MultiPress(3, 1500)
    private val up2 = MultiPress(2, 500)

    /** Returns true if the press was used. Called by the service everywhere, or by the screen when the service is off. */
    fun onVolume(key: Int): Boolean {
        val now = SystemClock.elapsedRealtime()
        val c = controller
        if (c != null && c.sosCounting) { if (now - c.sosStartedMs > 1500) c.cancelSos(); return true } // a panicked fourth press must not cancel
        if (key == KeyEvent.KEYCODE_VOLUME_DOWN && down3.press(now)) { handle(Command.Sos); return true }
        if (key == KeyEvent.KEYCODE_VOLUME_UP && (visible || ultimate || awaitingSend) && up2.press(now)) { if (ultimate || awaitingSend) listenNow() else toggleMic(); return true }
        return false
    }

    // ---------- commands ----------
    fun handle(c: Command) {
        when (c) {
            Command.Repeat -> app.alerter.repeatLast()
            Command.More -> more()
            Command.Help -> say(HELP)
            Command.Time -> say("It is " + java.text.SimpleDateFormat("h:mm a, EEEE d MMMM", java.util.Locale.ENGLISH).format(java.util.Date()))
            Command.Battery -> say("Battery ${app.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)} percent.")
            Command.Faster -> { s.speechRate += 0.2f; say("Speaking faster.") }
            Command.Slower -> { s.speechRate -= 0.2f; say("Speaking slower.") }
            is Command.Language -> { s.language = c.tag; say("Language set to ${Settings.nameOf(c.tag)}.") }
            is Command.Cloud -> {
                s.cloudEnabled = c.on
                say(if (c.on) "Cloud features on. Photos and questions go to the BlindNav server." else "Cloud features off. Nothing is sent.")
            }
            is Command.Ultimate -> switchUltimate(c.on)
            Command.Send -> send()
            Command.CancelSos -> if (awaitingSend) { awaitingSend = false; say("Not sent.") } else controller?.cancelSos()
            Command.StopGuidance -> {
                app.alerter.stop(); pager.start(emptyList())
                controller?.run(c) ?: run { app.liveOn = false; GuidanceService.sync(app) }
            }
            Command.StopSharing -> { app.share.stop(); say("Location sharing stopped.") }
            Command.MyContacts -> say(s.contacts.takeIf { it.isNotEmpty() }?.joinToString(prefix = "Your emergency contacts are: ", postfix = ". The first one gets the S O S.") { it.name }
                ?: "No emergency contact is saved. Say add contact.")
            is Command.CallName -> when {
                c.name.lowercase().trim() in setOf("police", "the police", "ambulance", "an ambulance", "fire brigade", "112") ->
                    open(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")), "1 1 2 is ready to dial. Press the call button.") // Android does not let apps ring it themselves
                knows(c.name) -> callByName(c.name)
                else -> toScreen(c) // asks for the contacts permission
            }
            is Command.Message -> if (knows(c.name)) message(c) else toScreen(c)
            Command.Call -> {
                val to = sendTo.takeIf { awaitingSend && !sendingSos }
                awaitingSend = false
                if (to != null) dial(to, "", Priority.USER) else callFirst("")
            }
            Command.Summarise -> phone { it.screenText().let { t -> if (t.isBlank()) say("The screen has no readable text.") else chat("Summarise this screen for me: what is it, and what can I do here?", t) } }
            is Command.Alarm -> {
                val now = java.util.Calendar.getInstance()
                val (h, m) = com.blindnav.core.Clock.next(c, now.get(java.util.Calendar.HOUR_OF_DAY) * 60 + now.get(java.util.Calendar.MINUTE))
                open(Intent(android.provider.AlarmClock.ACTION_SET_ALARM).putExtra(android.provider.AlarmClock.EXTRA_HOUR, h).putExtra(android.provider.AlarmClock.EXTRA_MINUTES, m)
                    .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true), "Alarm for %d:%02d %s.".format((h + 11) % 12 + 1, m, if (h < 12) "A M" else "P M"))
            }
            is Command.Timer -> open(Intent(android.provider.AlarmClock.ACTION_SET_TIMER).putExtra(android.provider.AlarmClock.EXTRA_LENGTH, c.seconds)
                .putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true), "Timer for " + (if (c.seconds % 60 == 0) "${c.seconds / 60} minutes." else "${c.seconds} seconds."))
            is Command.Ask -> if (CommandParser.foreign(c.question) && cloudOn) understand(c) else when {
                visible && CommandParser.needsCamera(c.question) -> toScreen(c)
                visible || service == null -> chat(c.question, null)
                else -> chat(c.question, service?.screenText())
            }
            is Command.WebSearch -> open(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(c.query))), "Searching for ${c.query}.")
            is Command.OpenApp -> openApp(c.name)
            Command.ReadScreen, Command.Back, Command.Home, Command.Recents, Command.Notifications, Command.ScrollDown, Command.ScrollUp,
            is Command.Tap, is Command.Type -> phone { it.perform(c) }
            else -> toScreen(c)
        }
    }

    private val cloudOn get() = s.cloudEnabled && s.backendUrl.isNotBlank()

    /**
     * The keyword lists know few words of Hindi, Kannada and Telugu. Translate the request, and see if it is a command after all.
     * Safety words (S O S, stop, cancel, send) never come this way: they are matched on the phone, without internet.
     */
    private fun understand(c: Command.Ask) {
        say("One moment.")
        Bg.cloud({ say("Still working. The server may be waking up.") }, {
            backend.chat("Translate this spoken request into one short, plain English sentence, in the words the user would say. Reply with that sentence only. Request: ${c.question}", "en-IN", emptyList(), null)
        }) { r ->
            r.onFailure { say(it.message ?: "Could not answer.") }.onSuccess { en ->
                val t = CommandParser.fromTranslation(en)
                when {
                    t != null && t !is Command.Ask -> handle(t)
                    CommandParser.needsCamera(en) && (visible || service == null) -> toScreen(c)
                    else -> chat(c.question, if (visible) null else service?.screenText())
                }
            }
        }
    }

    /** Only whether there is a connection at all, not whether it works. An error here must never stop an S O S. */
    val online get() = runCatching { app.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork != null }.getOrDefault(true)

    private fun toScreen(c: Command) {
        val ctl = controller
        if (visible && ctl != null) { ctl.run(c); return }
        if (c == Command.Sos) {
            ctl?.activity?.setShowWhenLocked(true)
            if (ctl != null) { ctl.run(c); launch(Intent(app, MainActivity::class.java)); return } // the countdown must not wait for a screen
        }
        pending = c
        launch(Intent(app, MainActivity::class.java))
    }

    val hasPending get() = pending != null
    val sosPending get() = pending == Command.Sos

    fun takePending(): Command? = pending.also { pending = null }

    /** The accessibility service may open apps from the background; a normal app may not. */
    fun launch(i: Intent): Boolean = try {
        (service ?: controller?.activity ?: app).startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
    } catch (e: android.content.ActivityNotFoundException) { false } catch (e: SecurityException) { false }

    private fun open(i: Intent, ok: String) { if (launch(i)) say(ok) else say("I could not open that.") }

    private fun phone(f: (AssistantService) -> Unit) {
        val sv = service
        if (sv != null) f(sv) else say("To control other apps, say: turn on assistant.")
    }

    private fun openApp(name: String) {
        val pm = app.packageManager
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val labels = list.map { it.loadLabel(pm).toString() }
        val i = com.blindnav.core.AppMatch.best(name, labels) ?: return say("I could not find an app called $name.")
        val intent = pm.getLaunchIntentForPackage(list[i].activityInfo.packageName) ?: return say("I could not open ${labels[i]}.")
        open(intent, "Opening ${labels[i]}.")
    }

    private fun chat(q: String, screen: String?) {
        if (!cloudOn) { say("Questions need internet. Say: turn on cloud."); return }
        say("One moment.")
        Bg.cloud({ say("Still working. The server may be waking up.") }, { backend.chat(q, s.language, history.toList(), screen) }) { r ->
            r.onSuccess {
                history += "user" to q; history += "assistant" to it
                while (history.size > 6) history.removeAt(0)
                say(it)
            }.onFailure { say(it.message ?: "Could not answer.") }
        }
    }

    fun forget() { history.clear(); pager.start(emptyList()); awaitingSend = false; ultimate = false; micOn = false }

    // ---------- reading aloud in parts ----------
    /** Speaks the first part of a long text; "more" continues. Returns false if something more important is being said. */
    fun readAloud(lines: List<String>, p: Priority = Priority.USER): Boolean {
        if (lines.isEmpty() || !app.alerter.canSpeak(p, true)) return false
        return speakPart(pager.start(lines), p)
    }

    private fun speakPart(part: List<String>, p: Priority) =
        app.alerter.speakLines(if (pager.hasMore) part + "Say more to continue." else part, p, true)

    private fun more() { if (pager.hasMore) speakPart(pager.next(), Priority.USER) else say("That is all.") }

    // ---------- Ultimate Assistant ----------
    fun switchUltimate(on: Boolean) {
        ultimate = on; s.ultimate = on; micOn = on
        when {
            !on -> { app.alerter.stop(); say("Ultimate Assistant off. To talk to me, open BlindNav and press the middle of the screen.") }
            service != null -> { service?.resetScreen(); say(ULTIMATE_ON) }
            else -> {
                say("One step is needed, once. In the list that opens, find BlindNav, switch it on, and press allow. A sighted person can help. I will speak when it is ready.")
                launch(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
                settingUp = true
            }
        }
    }

    private var settingUp = false

    /** Back from the accessibility settings: if BlindNav is still not on, say why that usually is. */
    fun onReturn() {
        if (!settingUp) return
        settingUp = false
        main.postDelayed({
            if (service == null && ultimate) say("BlindNav is not switched on yet. If the phone said restricted setting, open BlindNav's app info page, " +
                "press the three dots at the top right, and choose allow restricted settings. Then say turn on assistant to try again.")
        }, 1500)
    }

    fun onServiceReady() { if (ultimate) say(ULTIMATE_ON) else say("BlindNav can now press send for you by voice.") }

    val locked get() = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    // ---------- S O S in WhatsApp ----------
    /** Opens the chat with the message typed. With no saved number, WhatsApp asks which chat to use. */
    fun openWhatsApp(c: Contact?, text: String, sos: Boolean = true): Boolean {
        for (pkg in WHATSAPP) {
            val tries = if (c == null) listOf(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))
            else listOf(Intent(Intent.ACTION_VIEW, Uri.parse(com.blindnav.core.Whatsapp.appUrl(c.number, text))),
                Intent(Intent.ACTION_VIEW, Uri.parse(com.blindnav.core.Whatsapp.url(c.number, text))))
            if (tries.any { launch(it.setPackage(pkg)) }) { awaitSend(c, sos); return true }
        }
        return false
    }

    private var sendTo: Contact? = null
    private var sendingSos = false
    private val kind get() = if (sendingSos) "S O S" else "message"
    private val sendRank get() = if (sendingSos) Priority.SOS else Priority.USER

    private fun awaitSend(c: Contact?, sos: Boolean) {
        prompts = 0
        sendTo = c; sendingSos = sos
        awaitingSend = true
        main.removeCallbacks(remind)
        val name = c?.name
        val what = if (service != null) {
            if (name != null) "WhatsApp is open with your $kind to $name. Say send, or say cancel."
            else "WhatsApp is open, but no emergency contact is saved. Say tap and the name of a person, then say send."
        } else (if (name != null) "WhatsApp is open with your $kind to $name. " else "WhatsApp is open. Choose a person. ") +
            "Press the send button at the bottom right. To send by voice next time, turn on assistant."
        app.alerter.say(what, sendRank)
        if (service != null) main.postDelayed(remind, 20_000)
    }

    private val remind = object : Runnable {
        override fun run() {
            if (!awaitingSend) return
            if (++prompts > 5) { awaitingSend = false; app.alerter.say("Your $kind was not sent.", sendRank); return }
            if (!voice.hearing) app.alerter.say("Your $kind is not sent yet. Say send, or say cancel.", sendRank)
            main.postDelayed(this, 20_000)
        }
    }

    private fun send() = phone { sv ->
        sv.pressSend(onlyWhatsApp = awaitingSend) { sent ->
            if (sent) { awaitingSend = false; app.alerter.say(if (online) "Message sent." else "WhatsApp has the message, but there is no internet, so it has not gone out. Say call to ring instead.", Priority.SOS) }
            else app.alerter.say(if (awaitingSend) "I cannot see the send button. If WhatsApp wants your fingerprint, touch the sensor, then say send. Or say call to ring instead." else "I cannot find a send button here.", Priority.SOS)
        }
    }

    fun callFirst(prefix: String) {
        val first = s.contacts.firstOrNull()
        if (first == null) { // Android does not let apps ring 112 themselves
            launch(Intent(Intent.ACTION_DIAL, Uri.parse("tel:112")))
            app.alerter.say(prefix + "No emergency contact is saved. 1 1 2 is ready to dial. Press the call button.", Priority.SOS); return
        }
        dial(first, prefix, Priority.SOS)
    }

    private fun dial(c: Contact, prefix: String, p: Priority) {
        val granted = ContextCompat.checkSelfPermission(app, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val ok = launch(Intent(if (granted) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + c.number.filter { it.isDigit() || it == '+' })))
        app.alerter.say(prefix + when { !ok -> "The phone could not start a call."; granted -> "Calling ${c.name}."; else -> "Press call to ring ${c.name}." }, p)
    }

    private fun savedContact(name: String) = com.blindnav.core.AppMatch.best(name, s.contacts.map { it.name })?.let { s.contacts[it] }

    private fun knows(name: String) = savedContact(name) != null ||
        ContextCompat.checkSelfPermission(app, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /** Reads name and text back, opens the chat with it typed, then waits for "send". */
    fun message(m: Command.Message) {
        val c = lookUp(m.name) ?: return say("I could not find ${m.name} in your contacts.")
        if (m.text == null) { ask("What should I write to ${c.name}?") { message(Command.Message(c.name, it)) }; return }
        ask("To ${c.name}: ${m.text}. Is that right? Say yes or no.") {
            if (!CommandParser.isYes(it)) say("Not written.")
            else if (!openWhatsApp(c, m.text, sos = false)) say("WhatsApp could not be opened.")
        }
    }

    /** Emergency contacts first, then the phone book. */
    private fun lookUp(name: String): Contact? = savedContact(name) ?: runCatching {
            val book = mutableListOf<Contact>()
            val col = android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            val num = android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
            app.contentResolver.query(android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI, arrayOf(col, num), null, null, null)?.use {
                while (it.moveToNext()) book += Contact(it.getString(0).orEmpty(), it.getString(1).orEmpty())
            }
            com.blindnav.core.AppMatch.best(name, book.map { it.name })?.let(book::get)
        }.getOrNull()

    /** Always asks before ringing: names are easily misheard. */
    fun callByName(name: String) {
        val c = lookUp(name) ?: return say("I could not find $name in your contacts.")
        ask("Call ${c.name}? Say yes or no.") { if (CommandParser.isYes(it)) dial(c, "", Priority.USER) else say("Not calling.") }
    }

    companion object {
        val WHATSAPP = listOf("com.whatsapp", "com.whatsapp.w4b")
        const val ULTIMATE_ON = "Ultimate Assistant is on. I will read your screen and your notifications, and I am always listening. " +
            "Say open, tap, type, scroll, back or home. Press volume up twice to interrupt me. Say assistant off to stop."
        const val HELP = "Press the middle of the screen once to talk, and once more to switch the microphone off. You can say: start guidance. What is in front. Read this. What note is this. Count money. Where am I. Find the door. Take me out. Take me to, and a place. Save this place as home. Remember the way, to learn a way indoors. How far, on a route. Call, and a name. Message, and a name. " +
            "S O S. Add contact. What time is it. Weather. Is the light on. Set an alarm for 6 A M. Timer 10 minutes. Search for something. Turn on assistant, to control the whole phone. " +
            "You can also ask any question. Say stop to stop anything."
    }
}
