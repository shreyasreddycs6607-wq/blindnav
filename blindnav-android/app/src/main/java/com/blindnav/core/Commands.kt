package com.blindnav.core

sealed interface Command {
    // safety and seeing
    data object StartGuidance : Command
    data object StopGuidance : Command
    data object Read : Command
    data object Currency : Command
    data object CountNotes : Command
    data object NextNote : Command
    data object NoteTotal : Command
    data object Describe : Command
    data object Sos : Command
    data object CancelSos : Command
    data object StopSharing : Command
    data class Navigate(val destination: String) : Command
    data class Ask(val question: String) : Command
    data object WhereAmI : Command
    data object WhichWay : Command
    data class Find(val target: String) : Command
    data object WayOut : Command
    data object RecordWay : Command
    data object WayBack : Command
    data object MyPlaces : Command
    /** An empty name means: ask for it. */
    data class SaveWay(val name: String) : Command
    data class SavePlace(val name: String) : Command

    // talking to the app
    data object Repeat : Command
    data object More : Command
    data object Help : Command
    data object Time : Command
    data object Battery : Command
    data object Weather : Command
    data object LightLevel : Command
    /** exact = false: "7" was said without am or pm. */
    data class Alarm(val hour: Int, val minute: Int, val exact: Boolean) : Command
    data class Timer(val seconds: Int) : Command
    data object AddContact : Command
    data object MyContacts : Command
    data object Permissions : Command
    data object OpenSettings : Command
    data object Faster : Command
    data object Slower : Command
    data class Cloud(val on: Boolean) : Command
    data class Language(val tag: String) : Command
    data class Ultimate(val on: Boolean) : Command

    // controlling the phone (Ultimate Assistant)
    data object Send : Command
    data object Call : Command
    data class CallName(val name: String) : Command
    /** text = null: ask for it. Prepared in WhatsApp; only a spoken "send" sends it. */
    data class Message(val name: String, val text: String?) : Command
    data object HowFar : Command
    data object ReadScreen : Command
    data object Summarise : Command
    data object Back : Command
    data object Home : Command
    data object Recents : Command
    data object Notifications : Command
    data object ScrollDown : Command
    data object ScrollUp : Command
    data class OpenApp(val name: String) : Command
    data class Tap(val label: String) : Command
    data class Type(val text: String) : Command
    data class WebSearch(val query: String) : Command
}

/**
 * Maps recognised speech to a command. Fixed phrases only for the safety-relevant ones (stop, SOS, cancel, send),
 * matched in English, Hindi, Kannada and Telugu (romanised and native script). Anything else is a free question.
 * Latin keywords match whole words only, so "possible" can never trigger SOS.
 * ponytail: keyword lists, not NLU. Extend per language after testing with real speakers.
 */
object CommandParser {
    private val sos = listOf("sos", "s o s", "emergency", "call for help", "मदद", "बचाओ", "सहायता", "ಸಹಾಯ", "సహాయం", "madad", "bachao", "sahaya")
    private val cancel = listOf("cancel", "stop sos", "i am fine", "i'm fine", "don't send", "do not send", "रद्द", "ರದ್ದು", "రద్దు", "radd")
    private val stopShare = listOf("stop sharing", "stop tracking", "stop location")
    private val stop = listOf("stop", "pause", "quiet", "रुको", "बंद", "ನಿಲ್ಲಿಸು", "ఆపు", "ruko", "nillisu", "aapu")
    private val start = listOf("start", "begin guidance", "guide me", "शुरू", "ಪ್ರಾರಂಭ", "ప్రారంభం", "shuru")
    private val read = listOf("read", "what does it say", "पढ़ो", "पढ़", "ಓದು", "చదువు", "padho", "odu", "chaduvu")
    private val currency = listOf("currency", "note", "money", "rupee", "rupees", "नोट", "पैसे", "ನೋಟು", "నోటు", "paise")
    private val describe = listOf("what's ahead", "what is ahead", "what's in front", "what is in front", "describe", "around me",
        "सामने क्या", "वर्णन", "ಮುಂದೆ ಏನು", "ముందు ఏముంది", "samne kya")
    private val repeat = listOf("repeat", "say again", "फिर से", "ಮತ್ತೆ", "మళ్ళీ")
    private val navigate = listOf("navigate to ", "take me to ", "directions to ", "walk to ", "go to ")
    private val call = listOf("call ", "phone ", "ring ", "dial ")
    private val find = listOf("find the ", "find my ", "find a ", "find ", "where is the ", "where is my ", "where's the ", "where's my ", "look for the ", "look for my ", "look for ")
    private val savePlace = listOf("save this place as ", "remember this place as ", "save this location as ", "save place as ", "this place is ")
    private val saveWay = listOf("save the way as ", "save this way as ", "save way as ", "save the way to ")
    private val nearest = listOf("find the nearest ", "find nearest ", "where is the nearest ", "where's the nearest ", "nearest ", "find the way to ", "show me the way to ", "follow the way to ")
    private val open = listOf("open ", "launch ")
    private val tap = listOf("tap on ", "click on ", "tap ", "click ", "press ", "select ")
    private val type = listOf("type ", "write ")
    private val web = listOf("search for ", "search ", "google ")

    /** These must be the whole sentence: a stray "send" inside a conversation must never send a message. */
    private val exact: Map<String, Command> = buildMap {
        fun put(c: Command, vararg s: String) = s.forEach { put(it, c) }
        put(Command.Send, "send", "send it", "send now", "send message", "send the message", "yes send", "yes send it", "press send", "tap send", "sent",
            "भेजो", "भेज दो", "bhejo", "ಕಳುಹಿಸು", "ಕಳಿಸು", "kalisu", "పంపు", "పంపించు", "pampu")
        put(Command.Call, "call", "phone call", "call them", "call my contact", "call instead")
        // Whole sentence only: "help me read this" is a request, not an emergency.
        put(Command.Sos, "help me", "please help me", "help me please", "somebody help me", "help help")
        put(Command.CountNotes, "count money", "count my money", "count notes", "count my notes", "count the money", "start counting")
        put(Command.NextNote, "next", "next note", "another note", "one more", "one more note", "add another note")
        put(Command.NoteTotal, "total", "what is the total", "what's the total", "how much in total", "how much money do i have")
        put(Command.WhereAmI, "where am i", "where am i now", "what is my location", "what's my location", "my location", "what place is this", "tell me where i am")
        put(Command.WhichWay, "which way", "which way now", "which way do i go", "which direction", "am i going the right way", "where should i face", "where do i go")
        put(Command.HowFar, "how far", "how far is it", "how far now", "how much further", "how much farther", "how far to go", "what's next", "what is next", "next turn", "where is the next turn")
        put(Command.WayOut, "take me out", "take me outside", "get me out", "way out", "find the way out", "find the exit", "find exit", "how do i get out", "help me get out",
            "i want to go out", "i want to go outside", "take me out of the room", "take me out of this room", "exit the room", "leave the room")
        put(Command.RecordWay, "remember the way", "remember this way", "remember my way", "record the way", "record this way", "learn the way", "learn this way")
        put(Command.WayBack, "take me back", "way back", "go back the same way", "take me back the same way")
        put(Command.SaveWay(""), "save the way", "save this way", "save way")
        put(Command.SavePlace(""), "save this place", "remember this place", "save place", "save this location")
        put(Command.MyPlaces, "my places", "saved places", "what places do you know", "my ways")
        put(Command.Navigate("home"), "take me home", "take me back home", "i want to go home", "navigate home", "walk home")
        put(Command.Permissions, "allow permissions", "allow permission", "permissions", "give permissions")
        put(Command.MyContacts, "my contacts", "emergency contacts", "who are my contacts", "who is my contact", "who is my emergency contact", "who are my emergency contacts")
        put(Command.Help, "help", "commands", "what can i say", "what can you do")
        put(Command.More, "more", "continue", "read more", "keep reading", "go on", "और", "ಮುಂದೆ", "ఇంకా")
        put(Command.Back, "back", "go back", "पीछे", "ಹಿಂದೆ", "వెనక్కి")
        put(Command.Home, "home", "go home", "home screen", "go to home", "go to home screen", "go to the home screen")
        put(Command.Recents, "recent apps", "recents", "show recent apps", "switch app")
        put(Command.Notifications, "notifications", "open notifications", "read notifications", "read my notifications", "show notifications")
        put(Command.ScrollDown, "scroll down", "scroll", "next page", "page down", "down")
        put(Command.ScrollUp, "scroll up", "previous page", "page up", "up")
        put(Command.ReadScreen, "read screen", "read the screen", "read my screen", "read this screen", "read page", "read the page", "read this page",
            "what's on my screen", "what is on my screen", "what's on the screen", "what is on the screen", "where am i on the phone")
        put(Command.Summarise, "summarise", "summarize", "summarise screen", "summarize screen", "summarise the screen", "summarize the screen",
            "summarise this page", "summarize this page", "summarise the page", "summarize the page", "what is this page about", "what's this page about")
        put(Command.Time, "time", "what time is it", "what's the time", "what is the time", "tell me the time",
            "date", "what day is it", "what day is it today", "what is the date", "what's the date", "what is the date today", "what's the date today", "what is today's date", "what's today's date", "today's date")
        put(Command.Weather, "weather", "what's the weather", "what is the weather", "how is the weather", "how's the weather", "what's the weather like", "what is the weather like",
            "weather today", "what is the weather today", "what's the weather today", "will it rain", "will it rain today", "is it going to rain", "is it raining", "do i need an umbrella")
        put(Command.LightLevel, "is the light on", "is the light off", "are the lights on", "are the lights off", "is it dark", "is it dark here", "how bright is it", "is it bright", "light level")
        put(Command.Battery, "battery", "battery level", "how much battery", "how much battery is left", "what's my battery")
        put(Command.AddContact, "add contact", "add a contact", "add emergency contact", "add an emergency contact", "add my contact", "save contact")
        put(Command.OpenSettings, "settings", "open settings", "blindnav settings", "open blindnav settings")
        put(Command.Faster, "faster", "speak faster", "talk faster")
        put(Command.Slower, "slower", "speak slower", "talk slower", "speak slowly")
        put(Command.Cloud(true), "cloud on", "turn on cloud", "turn on cloud features", "go online")
        put(Command.Cloud(false), "cloud off", "turn off cloud", "turn off cloud features", "go offline")
        for (n in listOf("assistant", "ultimate assistant", "assistant mode", "ultimate mode", "ultimate")) {
            put(Command.Ultimate(true), "$n on", "start $n", "turn on $n", "activate $n", "start the $n", "turn on the $n")
            put(Command.Ultimate(false), "$n off", "stop $n", "turn off $n", "deactivate $n", "stop the $n", "turn off the $n")
        }
        for ((name, tag) in listOf("english" to "en-IN", "hindi" to "hi-IN", "kannada" to "kn-IN", "telugu" to "te-IN"))
            put(Command.Language(tag), "speak $name", "speak in $name", "change language to $name", "set language to $name", "switch to $name")
    }

    private val wake = Regex("^(?:(?:hey|ok|okay|hello) )?(?:blind ?nav|blind now|assistant)\\b[ ,.]*")

    // Without "saying" the whole rest counts as the name, and the text is asked for: guessing where a name ends could send the wrong words.
    private val message = Regex("^(?:please )?(?:send (?:a |an )?(?:whatsapp )?message to|send (?:a )?whatsapp to|message|whatsapp) (.+?)(?: (?:saying|that says) (.+))?$", RegexOption.IGNORE_CASE)
    private val asks = Regex("^(?:what|who|whom|whose|when|why|how|which|does|do|did|is|are|was|can you tell|tell me)\\b")
    private val aboutHere = listOf("this", "these", "here", "in front", "ahead", "around me", "does it say", "call for help", "get help")

    /** "When does the movie start" must not start guidance, nor "what is the emergency number" an S O S. Short or here-and-now questions stay commands. */
    private fun isQuestion(t: String) = asks.containsMatchIn(t) && !any(t, aboutHere) && (t.split(' ').size > 4 || !any(t, currency))

    private fun has(t: String, k: String): Boolean =
        if (k.all { it.code < 128 }) Regex("(?<![a-z])" + Regex.escape(k) + "(?![a-z])").containsMatchIn(t) else t.contains(k)

    private fun any(t: String, keys: List<String>) = keys.any { has(t, it) }

    private fun clean(raw: String) = raw.trim().lowercase().replace('\u2019', '\'').trimEnd('.', '?', '!', ',')

    private fun after(raw: String, t: String, keys: List<String>): String? =
        keys.firstOrNull { t.startsWith(it) && t.length > it.length }?.let { raw.trim().drop(it.length).trim().trimEnd('.', '?', '!') }

    fun parse(raw: String): Command {
        val t = clean(raw)
        if (t.isEmpty()) return Command.Repeat
        exact[t]?.let { return it }
        val stripped = t.replace(wake, "")
        if (stripped != t) return if (stripped.isEmpty()) Command.Help else parse(raw.trim().takeLast(raw.trim().length - (t.length - stripped.length)))
        // Dictation: whatever follows "type" is text, not a command.
        after(raw, t, type)?.let { return Command.Type(it) }
        Clock.parse(t)?.let { return it }
        message.find(raw.trim().trimEnd('.', '!'))?.let { m -> return Command.Message(m.groupValues[1].trim(), m.groupValues[2].trim().ifEmpty { null }) }
        if (has(t, "weather") && t.split(' ').size <= 8 && !has(t, "in")) return Command.Weather // "in Delhi" is a free question
        if (isQuestion(t)) return Command.Ask(raw.trim())
        // safety first; "cancel" / "cancel sos" must beat both "stop" and "sos"
        if (any(t, cancel)) return Command.CancelSos
        if (any(t, sos)) return Command.Sos
        after(raw, t, web)?.let { return Command.WebSearch(it) }
        after(raw, t, call)?.let { return Command.CallName(it) }
        after(raw, t, open)?.let { return Command.OpenApp(it) }
        after(raw, t, tap)?.let { return Command.Tap(it) }
        after(raw, t, savePlace)?.let { return Command.SavePlace(it.lowercase()) }
        after(raw, t, saveWay)?.let { return Command.SaveWay(it.lowercase()) }
        after(raw, t, nearest)?.let { return Command.Navigate(it.lowercase()) }
        after(raw, t, find)?.let { return Command.Find(it.lowercase()) }
        after(raw, t, navigate)?.let { return Command.Navigate(it.lowercase()) }
        if (any(t, stopShare)) return Command.StopSharing
        if (any(t, stop)) return Command.StopGuidance
        if (any(t, start)) return Command.StartGuidance
        if (any(t, currency)) return Command.Currency
        if (any(t, read)) return Command.Read
        if (any(t, describe)) return Command.Describe
        if (any(t, repeat)) return Command.Repeat
        return Command.Ask(raw.trim())
    }

    /**
     * For the always-listening microphone, which also hears other people. Null means "not meant for me".
     * Accepts anything after the wake word ("BlindNav, ..."), otherwise only short, clear commands. Free questions need the wake word.
     */
    fun parseHandsFree(raw: String): Command? {
        val t = clean(raw)
        if (t.isEmpty()) return null
        if (wake.containsMatchIn(t)) return parse(raw)
        exact[t]?.let { return it }
        val c = parse(raw)
        val words = t.split(' ').size
        return when (c) {
            is Command.Ask -> null
            is Command.Type, is Command.Navigate, is Command.WebSearch -> c.takeIf { words <= 25 }
            is Command.Find, is Command.SavePlace, is Command.SaveWay -> c.takeIf { words <= 8 }
            is Command.CallName -> c.takeIf { words <= 3 }
            is Command.Message -> c.takeIf { words <= 6 || it.text != null && words <= 30 }
            is Command.OpenApp, is Command.Tap -> c.takeIf { words <= 6 }
            is Command.Alarm, is Command.Timer -> c.takeIf { words <= 10 }
            else -> c.takeIf { words <= 4 }
        }
    }

    /** Letters of a script other than Latin: the request was spoken in Hindi, Kannada, Telugu... */
    fun foreign(raw: String) = raw.any { it.isLetter() && it.code > 0x24F }

    /** A machine translation of a request. Never "send" or "type": those act on the exact words of the user only. */
    fun fromTranslation(english: String): Command? =
        if (english.isBlank() || english.length > 300) null
        else parse(english.trim().replace(Regex("^the (?:translation|user is asking)(?: is)?:? ", RegexOption.IGNORE_CASE), "").trim('"', '\'')) .takeIf { it != Command.Send && it !is Command.Type && it != Command.Repeat }

    private val seeing = listOf("see", "look", "looking", "this", "that", "these", "colour", "color", "wearing", "holding", "front", "ahead", "here", "there",
        "room", "picture", "photo", "camera", "behind", "left", "right")

    /** Whether a question needs the camera. "What colour is this" does; "who is the president" does not. */
    fun needsCamera(question: String) = any(clean(question), seeing)

    private val yes = listOf("yes", "yeah", "correct", "right", "ok", "okay", "save", "हाँ", "हां", "haan", "ಹೌದು", "haudu", "అవును", "avunu")
    private val no = listOf("no", "not", "nope", "wrong", "isn't", "incorrect", "don't", "नहीं", "nahi", "ಇಲ್ಲ", "illa", "కాదు", "kaadu")

    /** Any "no" wins: "that's not right" contains "right" but is not a yes. */
    fun isYes(raw: String) = clean(raw).let { any(it, yes) && !any(it, no) }
}

/** Picks the installed app whose name best matches what was said. */
object AppMatch {
    fun best(said: String, labels: List<String>): Int? {
        fun n(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val q = n(said.lowercase().removeSuffix(" app"))
        if (q.isEmpty()) return null
        val ls = labels.map(::n)
        ls.indexOf(q).takeIf { it >= 0 }?.let { return it }
        return ls.indices.filter { ls[it].contains(q) || (ls[it].length >= 3 && q.contains(ls[it])) }
            .minByOrNull { kotlin.math.abs(ls[it].length - q.length) }
    }
}
