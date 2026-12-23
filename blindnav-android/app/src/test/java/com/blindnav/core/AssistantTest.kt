package com.blindnav.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTest {
    private fun p(s: String) = CommandParser.parse(s)
    private fun hf(s: String) = CommandParser.parseHandsFree(s)

    @Test fun phoneControlCommands() {
        assertEquals(Command.OpenApp("WhatsApp"), p("Open WhatsApp"))
        assertEquals(Command.Tap("Sign in"), p("tap Sign in"))
        assertEquals(Command.Type("Help me carry this note"), p("Type Help me carry this note")) // dictation, not SOS or currency
        assertEquals(Command.WebSearch("weather in Bengaluru"), p("search for weather in Bengaluru"))
        assertEquals(Command.Back, p("go back"))
        assertEquals(Command.Home, p("Go to home screen"))
        assertEquals(Command.ReadScreen, p("What\u2019s on my screen?"))
        assertEquals(Command.Notifications, p("read my notifications"))
        assertEquals(Command.Read, p("read this"))
        assertEquals(Command.Ultimate(true), p("turn on ultimate assistant"))
        assertEquals(Command.Ultimate(false), p("assistant off"))
        assertEquals(Command.Language("kn-IN"), p("speak Kannada"))
        assertEquals(Command.OpenSettings, p("open settings"))
        assertEquals(Command.Help, p("help"))
        assertEquals(Command.Sos, p("help me"))
    }

    @Test fun sendOnlyWhenItIsTheWholeSentence() {
        assertEquals(Command.Send, p("Send."))
        assertEquals(Command.Send, hf("send it"))
        assertEquals(Command.Send, p("भेजो"))
        assertEquals(Command.CancelSos, hf("don't send"))
        assertNull(hf("I will send the papers tomorrow"))
    }

    @Test fun wakeWordAndOverheardSpeech() {
        assertEquals(Command.Ask("who is the president"), hf("hey BlindNav who is the president"))
        assertEquals(Command.Ask("how far is the moon"), hf("Blind nav, how far is the moon"))
        assertEquals(Command.Currency, hf("assistant what note is this"))
        assertNull(hf("who is the president"))
        assertNull(hf("we should stop by the market on the way home"))
        assertNull(hf("he left a note on the table for you"))
        assertEquals(Command.StopGuidance, hf("stop"))
        assertEquals(Command.Sos, hf("emergency"))
    }

    @Test fun cameraOnlyForSeeingQuestions() {
        assertTrue(CommandParser.needsCamera("What colour is this shirt"))
        assertFalse(CommandParser.needsCamera("who wrote the constitution of India"))
        assertTrue(CommandParser.isYes("yes that's right")); assertFalse(CommandParser.isYes("no"))
    }

    @Test fun screenDiffReadsOnlyWhatIsNew() {
        val d = ScreenDiff()
        assertEquals(listOf("Chats", "Amma"), d.update("wa", listOf("Chats", "Amma")))
        assertEquals(emptyList<String>(), d.update("wa", listOf("Chats", "Amma")))
        assertEquals(listOf("Ravi"), d.update("wa", listOf("Chats", "Amma", "Ravi")))
        d.update("yt", listOf("Video", "0:12 of 3:45"))
        assertEquals(emptyList<String>(), d.update("yt", listOf("Video", "0:13 of 3:45")))
        assertEquals(listOf("Chats"), d.update("wa", listOf("Chats")))
        d.update("calc", listOf("5")); assertEquals(listOf("12"), d.update("calc", listOf("12"))) // a result is news
    }

    @Test fun pagerSplitsAndFinishes() {
        val p = Pager(10)
        assertEquals(listOf("aaaa", "bbbb"), p.start(listOf("aaaa", "bbbb", "a line longer than the limit", "c")))
        assertEquals(listOf("a line longer than the limit"), p.next())
        assertEquals(listOf("c"), p.next())
        assertFalse(p.hasMore); assertEquals(emptyList<String>(), p.next())
    }

    @Test fun notificationHidesBodyWhenLocked() {
        assertEquals("Notification: WhatsApp, from Amma. Reached home?", NotificationText.phrase("WhatsApp", "Amma", "Reached home?", false))
        assertEquals("Notification: WhatsApp, from Amma.", NotificationText.phrase("WhatsApp", "Amma", "Reached home?", true))
        assertEquals("Notification: Clock.", NotificationText.phrase("Clock", "Clock", null, false))
    }

    @Test fun phoneNumbers() {
        assertEquals("+919876543210", Phone.normalise("98765 43210"))
        assertEquals("+919876543210", Phone.normalise("098765-43210"))
        assertEquals("+919876543210", Phone.normalise("91 98765 43210"))
        assertEquals("+14155550100", Phone.normalise("+1 415 555 0100"))
        assertNull(Phone.normalise("12345")); assertNull(Phone.normalise("amma"))
        assertTrue(Whatsapp.appUrl("98765 43210", "a b").startsWith("whatsapp://send?phone=919876543210&text=a%20b"))
    }

    @Test fun rupeeText() {
        assertEquals(500, Rupee.fromText("RESERVE BANK OF INDIA\nFIVE HUNDRED\nRUPEES 500"))
        assertEquals(200, Rupee.fromText("Reserve Bank of India 200 7AB 123456"))
        assertNull(Rupee.fromText("MRP 500 only"))
        assertNull(Rupee.fromText("reserve bank 100 500"))
        assertEquals("500 rupees. Please confirm by feel.", Rupee.phrase(500, "500" to 0.9f))
        assertTrue(Rupee.phrase(500, "20" to 0.95f)!!.startsWith("I am not sure"))
        assertTrue(Rupee.phrase(null, "20" to 0.95f)!!.startsWith("Probably 20"))
        assertNull(Rupee.phrase(null, "20" to 0.5f)); assertNull(Rupee.phrase(null, "none" to 0.99f))
    }

    @Test fun appMatching() {
        val apps = listOf("Google", "YouTube", "Chrome", "WhatsApp Business", "WhatsApp")
        assertEquals(4, AppMatch.best("whatsapp", apps))
        assertEquals(2, AppMatch.best("google chrome", apps.drop(1).let { listOf("Maps") + it }))
        assertEquals(1, AppMatch.best("you tube", apps))
        assertNull(AppMatch.best("spotify", apps))
    }

    @Test fun aNoIsNeverAYes() {
        for (t in listOf("that's not right", "no that's right number", "not okay", "wrong")) assertFalse(t, CommandParser.isYes(t))
        assertTrue(CommandParser.isYes("ok")); assertTrue(CommandParser.isYes("haan"))
    }

    @Test fun helpMeReadIsNotAnEmergency() {
        assertEquals(Command.Sos, CommandParser.parse("Help me!"))
        assertEquals(Command.Read, CommandParser.parse("help me read this letter"))
        assertNull(CommandParser.parseHandsFree("can you help me"))
        assertEquals(Command.Sos, CommandParser.parse("call for help"))
    }

    @Test fun moneyAndCalls() {
        assertEquals(Command.CountNotes, CommandParser.parse("Count my money")); assertEquals(Command.NextNote, CommandParser.parse("next note"))
        assertEquals(Command.CallName("Amma"), CommandParser.parse("call Amma")); assertEquals(Command.Call, CommandParser.parse("call"))
        assertNull(Rupee.value(500, "20" to 0.95f)); assertEquals(20, Rupee.value(null, "20" to 0.95f)); assertNull(Rupee.value(null, "20" to 0.5f))
    }

    @Test fun numbersSpokenAsWords() {
        assertEquals("+919876543355", Phone.normalise("nine eight seven six five four double three double five"))
        assertEquals("+919800076543", Phone.normalise("98 triple zero 76543"))
    }

    @Test fun cloudErrorsAreUnderstandable() {
        assertEquals(CloudError.NO_AI, CloudError.http(503, "provider_unavailable", "No AI provider is configured on the server."))
        assertEquals(CloudError.WAKING, CloudError.http(503, null, null))
        assertEquals("Place search service failed.", CloudError.http(502, "upstream_failed", "Place search service failed."))
        assertEquals(CloudError.WAKING, CloudError.network(java.net.SocketTimeoutException()))
        assertEquals(CloudError.OFFLINE, CloudError.network(java.net.UnknownHostException()))
    }

    @Test fun gettingAroundCommands() {
        val p = CommandParser::parse
        assertEquals(Command.WhereAmI, p("Where am I?")); assertEquals(Command.WayOut, p("take me out"))
        assertEquals(Command.Navigate("home"), p("take me home")); assertEquals(Command.Home, p("go home"))
        assertEquals(Command.Find("door"), p("find the door")); assertEquals(Command.Find("keys"), p("where is my keys"))
        assertEquals(Command.Navigate("pharmacy"), p("find the nearest pharmacy"))
        assertEquals(Command.SavePlace("home"), p("save this place as Home")); assertEquals(Command.SaveWay("kitchen"), p("save the way as kitchen"))
        assertEquals(Command.RecordWay, p("remember the way")); assertEquals(Command.WhichWay, p("which way"))
        assertEquals(Command.Sos, p("SOS")); assertEquals(Command.StopGuidance, p("stop"))
    }

    @Test fun wayIsLearnedAndPlayedBack() {
        val r = WayRecorder()
        repeat(12) { r.step(if (it == 5) 60.0 else 355.0 + it % 3 * 5) } // around north, with one sway
        repeat(6) { r.step(92.0) }
        val legs = Way.decode(Way.encode(r.finish()))
        assertEquals(listOf(12, 6), legs.map { it.steps })
        assertTrue(kotlin.math.abs(Way.turn(0.0, legs[0].heading)) < 6)

        val f = WayFollower(legs, "door")
        assertEquals("Turn around.", f.heading(180.0, 0)); assertNull(f.heading(180.0, 1000))
        assertNull("steps in the wrong direction do not count", f.step())
        assertEquals("Straight, 12 steps.", f.heading(5.0, 4000))
        val first = (1..12).mapNotNull { f.step() }
        assertEquals(listOf("Five more steps.", "Stop."), first)
        assertEquals("Turn right.", f.heading(0.0, 9000)); assertEquals("Straight, 6 steps.", f.heading(90.0, 9500))
        val end = (1..6).mapNotNull { f.step() }
        assertTrue(end.single().startsWith("You should be at door")); assertTrue(f.done)

        assertEquals(listOf(6, 12), Way.reverse(legs).map { it.steps })
        assertEquals("Turn left.", WayFollower(Way.reverse(legs), "start").heading(0.0, 0)) // back means west first
    }

    @Test fun offRouteAsksForANewRouteAndPointsAhead() {
        val a = LatLon(12.9700, 77.5900); val b = LatLon(12.9720, 77.5900)
        val t = RouteTracker(Route(listOf(Step("Walk north.", a), Step("Arrive.", b)), listOf(a, b)))
        assertEquals(b, t.ahead(a))
        repeat(3) { t.update(Fix(LatLon(12.9710, 77.5910), 5f)) }
        assertTrue(t.offRoute)
        assertEquals("Walk on MG Road.", RouteTracker.plain("Walk northeast on MG Road."))
    }

    @Test fun everydayQuestionsAreNotCommands() {
        val p = CommandParser::parse
        for (q in listOf("when does the movie start", "what is the emergency number", "how do i stop hiccups", "how much money does a nurse earn",
            "who wrote the note to self book", "how do i cancel my train ticket")) assertEquals(Command.Ask(q), p(q))
        // still commands
        assertEquals(Command.Sos, p("this is an emergency")); assertEquals(Command.Sos, p("how do I call for help"))
        assertEquals(Command.Sos, p("sos sos please come")); assertEquals(Command.StopGuidance, p("please stop now"))
        assertEquals(Command.Currency, p("what note is this")); assertEquals(Command.Currency, p("how much money is this"))
        assertEquals(Command.Describe, p("what is in front of me right now")); assertEquals(Command.Read, p("what does it say"))
        assertEquals(Command.Time, p("What day is it?")); assertEquals(Command.Weather, p("will it rain today")); assertEquals(Command.LightLevel, p("is the light on"))
    }

    @Test fun alarmsAndTimers() {
        val p = CommandParser::parse
        assertEquals(Command.Alarm(6, 30, true), p("Set an alarm for 6:30 a.m.")); assertEquals(Command.Alarm(18, 0, true), p("alarm at 6 pm"))
        assertEquals(Command.Alarm(0, 0, true), p("alarm for 12 am")); assertEquals(Command.Alarm(12, 0, true), p("alarm for 12 pm"))
        assertEquals(Command.Alarm(7, 0, true), p("wake me up at 7 in the morning")); assertEquals(Command.Alarm(7, 0, false), p("wake me up at seven"))
        assertEquals(7 to 0, Clock.next(Command.Alarm(7, 0, false), 23 * 60)); assertEquals(19 to 0, Clock.next(Command.Alarm(7, 0, false), 8 * 60))
        assertEquals(Command.Timer(600), p("set a timer for 10 minutes")); assertEquals(Command.Timer(3600), p("timer one hour"))
    }

    @Test fun otherLanguagesAndFraming() {
        assertTrue(CommandParser.foreign("ನಾನು ಎಲ್ಲಿದ್ದೇನೆ")); assertFalse(CommandParser.foreign("where am i"))
        assertEquals(Command.WhereAmI, CommandParser.fromTranslation("\"Where am I?\"")); assertNull(CommandParser.fromTranslation("Send it."))
        assertEquals(Command.Time, CommandParser.fromTranslation("The translation is: What time is it?"))
        assertEquals(Command.Weather, CommandParser.fromTranslation("The user is asking what the weather is like today."))
        assertEquals(Command.Ask("what is the weather in Delhi"), CommandParser.parse("what is the weather in Delhi"))
        assertEquals("+919876543210", Phone.normalise("೯೮೭೬೫೪೩೨೧೦"))
        assertNull(Framing.hint(0.1f, 0.1f, 0.9f, 0.9f)); assertTrue(Framing.hint(0f, 0.1f, 0.9f, 0.9f)!!.endsWith("to the left."))
        assertTrue(Framing.hint(0f, 0.1f, 1f, 0.9f)!!.endsWith("further away."))
    }

    @Test fun messagesAndProgress() {
        val p = CommandParser::parse
        assertEquals(Command.Message("Amma", "I will be late"), p("Message Amma saying I will be late."))
        assertEquals(Command.Message("Ravi", null), p("send a message to Ravi")); assertEquals(Command.Send, p("send message"))
        assertEquals(Command.HowFar, p("how far is it?"))
        val a = LatLon(12.9700, 77.5900); val b = LatLon(12.9720, 77.5900); val c = LatLon(12.9720, 77.5920)
        val t = RouteTracker(Route(listOf(Step("Turn right onto MG Road.", b), Step("Arrive.", c)), listOf(a, b, c)))
        assertEquals("About 430 metres to go. Next, in 220 metres, turn right onto MG Road.", t.progress(a)) // 222 m + 217 m
    }
}
