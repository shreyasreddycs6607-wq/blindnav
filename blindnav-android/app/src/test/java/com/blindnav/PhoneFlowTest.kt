package com.blindnav

import android.app.Application
import android.app.Notification
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.blindnav.core.Command
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Stands in for the phone: records which app would open and which button would be pressed. */
class FakeService : AssistantService() {
    var root: AccessibilityNodeInfo? = null
    override fun getRootInActiveWindow() = root
    public override fun onServiceConnected() = super.onServiceConnected()
    public override fun onKeyEvent(e: KeyEvent) = super.onKeyEvent(e)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneFlowTest {
    private val app get() = RuntimeEnvironment.getApplication() as BlindNavApp
    private fun idle(s: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(s))
    private fun started(): Intent? = shadowOf(app as Application).nextStartedActivity

    @Before fun setUp() {
        // Endless animations never let the simulated clock go idle.
        android.provider.Settings.Global.putFloat(app.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        app.settings.cloudEnabled = false
        app.settings.welcomed = true
    }

    private fun screen() = Robolectric.buildActivity(MainActivity::class.java).setup()

    private fun service(): FakeService = Robolectric.buildService(FakeService::class.java).create().get().also { it.onServiceConnected() }

    private fun node(text: String? = null, desc: String? = null, id: String? = null, clicked: MutableList<Int>? = null, set: (AccessibilityNodeInfo) -> Unit = {}) =
        AccessibilityNodeInfo.obtain().apply {
            this.text = text; contentDescription = desc; viewIdResourceName = id; isVisibleToUser = true; packageName = "com.whatsapp"
            if (clicked != null) { isClickable = true; shadowOf(this).setOnPerformActionListener { a, _ -> clicked += a; true } }
            set(this)
        }

    private fun tree(vararg kids: AccessibilityNodeInfo) = node().also { r -> kids.forEach { shadowOf(r).addChild(it) } }

    @Test fun sosOpensWhatsAppChatWithTheSavedContact() {
        app.settings.contacts = listOf(Contact("Amma", "9876543210")) // typed without +91, as people do
        screen()
        app.hub.handle(Command.Sos)
        idle(3); assertNull(started()) // still counting down
        idle(3)
        val i = started()!!
        assertEquals("com.whatsapp", i.`package`)
        assertTrue(i.dataString!!.startsWith("whatsapp://send?phone=919876543210&text=SOS%21"))
        assertTrue(app.hub.awaitingSend)
    }

    @Test fun sosWithoutContactStillOpensWhatsApp() {
        screen()
        app.hub.handle(Command.Sos); idle(6)
        val i = started()!!
        assertEquals("com.whatsapp", i.`package`); assertEquals(Intent.ACTION_SEND, i.action)
        assertTrue(i.getStringExtra(Intent.EXTRA_TEXT)!!.startsWith("SOS! I need help."))
    }

    @Test fun sosFallsBackToACallWhenWhatsAppIsMissing() {
        shadowOf(app as Application).checkActivities(true)
        app.settings.contacts = listOf(Contact("Amma", "+919876543210"))
        assertFalse(app.hub.openWhatsApp(app.settings.contacts.first(), "x"))
        shadowOf(app as Application).checkActivities(false)
        app.hub.callFirst("")
        assertEquals("tel:+919876543210", started()!!.dataString)
    }

    /** Draws the real home screen to app/build/home.png, so it can be looked at without a phone. */
    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
    fun homeScreenDraws() {
        val v = screen().get().window.decorView
        Thread.sleep(2200) // the splash waits in real time
        repeat(3) { idle(1) }
        val b = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        java.io.File("build/home.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue(v.width > 0)
    }

    @Test fun cancelStopsSos() {
        screen()
        app.hub.handle(Command.Sos); idle(2); app.hub.handle(Command.CancelSos); idle(10)
        assertNull(started())
    }

    @Test fun panickedFourthVolumePressDoesNotCancel() {
        screen()
        repeat(4) { app.hub.onVolume(KeyEvent.KEYCODE_VOLUME_DOWN) }
        assertTrue(app.hub.controller!!.sosCounting)
        idle(2); app.hub.onVolume(KeyEvent.KEYCODE_VOLUME_DOWN)
        assertFalse(app.hub.controller!!.sosCounting)
    }

    @Test fun sayingSendPressesWhatsAppsSendButtonOnly() {
        val sv = service()
        app.hub.openWhatsApp(Contact("Amma", "+919876543210"), "SOS")
        val other = mutableListOf<Int>(); val send = mutableListOf<Int>()
        sv.root = tree(node(desc = "Attach", clicked = other), node(desc = "Send", clicked = send))
        app.hub.handle(Command.Send)
        assertEquals(listOf(AccessibilityNodeInfo.ACTION_CLICK), send); assertTrue(other.isEmpty())
        sv.root = tree(node(desc = "Attach")) // sent: the button is gone
        idle(2)
        assertFalse(app.hub.awaitingSend)
    }

    @Test fun sendIsNotPressedInAnotherAppDuringSos() {
        val sv = service()
        app.hub.openWhatsApp(null, "SOS")
        val send = mutableListOf<Int>()
        sv.root = tree(node(desc = "Send", clicked = send)).also { it.packageName = "com.bank" }
        app.hub.handle(Command.Send); idle(5)
        assertTrue(send.isEmpty()); assertTrue(app.hub.awaitingSend)
    }

    @Test fun readsScreenButNeverPasswords() {
        val sv = service()
        sv.root = tree(node("Sign in"), node("hunter2") { it.isPassword = true }, node("Next") { it.className = "android.widget.Button" })
        assertEquals("Sign in\nPassword field\nNext, button", sv.screenText())
    }

    @Test fun tapFindsTheButtonByName() {
        val sv = service(); val a = mutableListOf<Int>(); val b = mutableListOf<Int>()
        sv.root = tree(node("Sign in with Google", clicked = a), node("Sign in", clicked = b))
        app.hub.handle(Command.Tap("sign in"))
        assertTrue(a.isEmpty()); assertEquals(1, b.size) // exact name beats a longer one
    }

    @Test fun notificationSaysWhoIsWriting() {
        val sv = service()
        shadowOf(shadowTts()).onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        app.hub.switchUltimate(true); idle(30)
        val e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED).apply {
            packageName = "com.unknown.chat"
            parcelableData = Notification.Builder(app, "c").setContentTitle("Amma").setContentText("Reached home?").build()
        }
        sv.onAccessibilityEvent(e); idle(25)
        val spoken = shadowOf(shadowTts()).spokenTextList
        assertTrue(spoken.toString(), spoken.any { it.contains("from Amma. Reached home?") })
    }

    private fun shadowTts() = org.robolectric.shadows.ShadowTextToSpeech.getLastTextToSpeechInstance()

    @Test fun assistantSwitchGuidesToSettingsOnce() {
        screen()
        app.hub.switchUltimate(true)
        assertEquals(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS, started()!!.action)
        assertTrue(app.settings.ultimate)
    }

    private fun lockPhone() = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(true)

    @Test fun sosOnALockedPhoneCallsInstead() {
        shadowOf(app as Application).grantPermissions(android.Manifest.permission.CALL_PHONE)
        app.settings.contacts = listOf(Contact("Amma", "+919876543210"))
        val a = screen(); a.pause().stop(); lockPhone()
        repeat(3) { app.hub.onVolume(KeyEvent.KEYCODE_VOLUME_DOWN) }
        assertTrue("countdown must start behind the lock screen", app.hub.controller!!.sosCounting)
        idle(6)
        val all = generateSequence { started() }.toList()
        assertTrue(all.toString(), all.any { it.action == Intent.ACTION_CALL && it.dataString == "tel:+919876543210" })
        assertTrue(all.none { it.`package` == "com.whatsapp" })
    }

    @Test fun refusedMicrophoneLeadsToTheSettingsPage() {
        val a = screen()
        app.hub.listenNow() // no permission yet: Android asks
        val req = shadowOf(a.get()).lastRequestedPermission
        assertEquals(android.Manifest.permission.RECORD_AUDIO, req.requestedPermissions.single())
        a.get().onRequestPermissionsResult(req.requestCode, req.requestedPermissions, intArrayOf(-1)); idle(1)
        val all = generateSequence { started() }.toList()
        assertTrue(all.toString(), all.any { it.action == android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS })
    }

    @Test fun assistantLeftOffExplainsRestrictedSettings() {
        val a = screen()
        shadowOf(shadowTts()).onInitListener.onInit(android.speech.tts.TextToSpeech.SUCCESS)
        app.hub.switchUltimate(true); idle(1)
        a.pause().stop().restart().start().resume(); idle(3)
        assertTrue(app.hub.status, app.hub.status.contains("allow restricted settings"))
    }

    @Test fun emergencyNumberIsOnlyDialled() {
        screen(); app.hub.handle(Command.CallName("ambulance"))
        val i = started()!!; assertEquals(Intent.ACTION_DIAL, i.action); assertEquals("tel:112", i.dataString)
    }

    private fun services() = generateSequence { shadowOf(app as Application).nextStartedService }.map { it.component?.shortClassName }.toList()
    private val track get() = Track("a", "b", "https://x/t/a", System.currentTimeMillis() / 1000 + 3600)

    /** On a real phone this killed the app in the middle of an S O S. */
    @Test fun liveLocationWithoutPermissionNeverStartsTheService() {
        app.share.begin(track)
        assertTrue(services().isEmpty())
        shadowOf(app as Application).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        app.share.begin(track)
        assertEquals(listOf(".GuidanceService"), services())
        while (shadowOf(app as Application).nextStoppedService != null) { } // from the refused start above
        app.share.stop() // before Android has started it: must not be cancelled, the service ends itself
        assertNull(shadowOf(app as Application).nextStoppedService)
        val sv = Robolectric.buildService(GuidanceService::class.java).create().startCommand(0, 1).get()
        assertTrue("startForeground must have been called", shadowOf(sv).lastForegroundNotificationId == 1)
        assertTrue(shadowOf(sv).isStoppedBySelf)
    }

    @Test fun firstLaunchOnALockedPhoneGreetsAfterUnlocking() {
        app.settings.welcomed = false
        lockPhone()
        val a = screen(); idle(3)
        assertNull(shadowOf(a.get()).lastRequestedPermission)
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setKeyguardLocked(false)
        a.pause().stop().restart().start().resume(); idle(3)
        assertTrue(shadowOf(a.get()).lastRequestedPermission.requestedPermissions.contains(android.Manifest.permission.ACCESS_FINE_LOCATION))
    }

    @Test fun talkButtonIsAPlainSwitch() {
        shadowOf(app as Application).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        shadowOf(app.packageManager).addResolveInfoForIntent(Intent(android.speech.RecognitionService.SERVICE_INTERFACE),
            android.content.pm.ResolveInfo().apply { serviceInfo = android.content.pm.ServiceInfo().apply { packageName = "x"; name = "y" } })
        val a = screen(); val hub = app.hub
        idle(5)
        assertFalse("must not listen by itself", hub.voice.active || hub.listening)
        hub.toggleMic(); idle(3)
        assertTrue("one press starts it", hub.voice.active && hub.listening)
        hub.toggleMic()
        repeat(20) { idle(1); assertFalse("off stays off", hub.voice.active || hub.listening) }
        hub.ask(null) { }; idle(1)
        assertTrue(hub.listening)
        hub.toggleMic(); idle(5)
        assertFalse("a press also ends a question", hub.voice.active || hub.listening)
        hub.toggleMic(); idle(1); a.pause().stop(); idle(2)
        assertFalse("leaving the app switches it off", hub.voice.active || hub.micOn)
    }

    @Test fun sosWithoutInternetCallsInsteadOfWhatsApp() {
        shadowOf(app.getSystemService(android.net.ConnectivityManager::class.java)).setDefaultNetworkActive(false)
        app.settings.contacts = listOf(Contact("Amma", "+919876543210"))
        screen(); app.hub.handle(Command.Sos); idle(6)
        assertEquals("tel:+919876543210", started()!!.dataString)
    }

    @Test fun messageIsOnlyPreparedNeverSentByItself() {
        val sv = service(); val send = mutableListOf<Int>()
        sv.root = tree(node(desc = "Send", clicked = send))
        assertTrue(app.hub.openWhatsApp(Contact("Amma", "+919876543210"), "I will be late", sos = false))
        assertTrue(started()!!.dataString!!.endsWith("text=I%20will%20be%20late"))
        assertTrue(app.hub.status, app.hub.awaitingSend); idle(30); assertTrue(send.isEmpty())
        app.hub.handle(Command.CancelSos); assertFalse(app.hub.awaitingSend); idle(60); assertTrue(send.isEmpty())
    }

    @Test fun weatherInWords() {
        assertEquals("It is 24 degrees and raining, and feels like 26. Today between 19 and 28 degrees, with a 70 percent chance of rain.", weatherText(
            """{"current":{"temperature_2m":24.4,"apparent_temperature":25.6,"weather_code":61},"daily":{"temperature_2m_max":[28.1],"temperature_2m_min":[18.7],"precipitation_probability_max":[70]}}"""))
        assertNull(weatherText("{}"))
    }

    /** route.json is a real reply for India Gate, New Delhi. */
    @Test fun phoneReadsTheRouteServicesReply() {
        val (r, metres) = valhallaRoute(javaClass.getResource("/route.json")!!.readText())!!
        assertEquals(1218, metres); assertEquals(8, r.steps.size)
        val start = com.blindnav.core.LatLon(28.6129, 77.2295); val end = com.blindnav.core.LatLon(28.6143, 77.2190)
        assertTrue(com.blindnav.core.Geo.distanceM(r.path.first(), start) < 60); assertTrue(com.blindnav.core.Geo.distanceM(r.path.last(), end) < 60)
        assertNull(valhallaRoute("{}"))
    }

    @Test fun oneAccidentalBackSwipeDoesNotCloseTheApp() {
        val a = screen().get(); idle(3)
        a.onBackPressedDispatcher.onBackPressed()
        assertFalse(a.isFinishing); assertTrue(app.hub.status.startsWith("BlindNav is still open"))
        idle(10); app.hub.status = ""
        a.onBackPressedDispatcher.onBackPressed() // much later: counts as the first one again
        assertTrue(app.hub.status.startsWith("BlindNav is still open"))
        app.hub.status = ""
        a.onBackPressedDispatcher.onBackPressed()
        assertEquals("", app.hub.status) // the second one closes
    }

    @Test fun interruptedPermissionQuestionIsNotAYes() {
        assertFalse(granted(emptyMap())); assertFalse(granted(mapOf("a" to true, "b" to false))); assertTrue(granted(mapOf("a" to true)))
    }
}
