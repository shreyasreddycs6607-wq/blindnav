package com.blindnav

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.blindnav.core.Command
import com.blindnav.core.NotificationText
import com.blindnav.core.ScreenDiff

/**
 * Ultimate Assistant: reads the screen as it changes, announces notifications, and carries out spoken commands in any app.
 * The user has to enable it once in Android's accessibility settings; after that the switch in BlindNav turns it on and off.
 * While the switch is off it only watches the volume keys (S O S) and presses WhatsApp's send button when asked.
 * Password fields are never read. Screen text leaves the phone only for "summarise" or a question, and only with cloud features on.
 * ponytail: notifications come from accessibility events, so ones that arrive silently are not announced.
 * Add a NotificationListenerService if those matter; it needs a second permission screen.
 */
open class AssistantService : AccessibilityService() {
    private val app get() = application as BlindNavApp
    private val hub get() = app.hub
    private val main = Handler(Looper.getMainLooper())
    private val diff = ScreenDiff()
    private var scheduled = false
    private var lastNote = ""
    private var lastNoteMs = 0L
    private var usedKey = 0

    override fun onServiceConnected() { hub.service = this; hub.start(); hub.onServiceReady() }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); if (hub.service === this) hub.service = null; super.onDestroy() }

    override fun onInterrupt() { app.alerter.stop() }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN && e.keyCode != KeyEvent.KEYCODE_VOLUME_UP) return false
        if (e.action == KeyEvent.ACTION_UP) return (usedKey == e.keyCode).also { if (it) usedKey = 0 }
        if (e.repeatCount > 0) return usedKey == e.keyCode
        return hub.onVolume(e.keyCode).also { if (it) usedKey = e.keyCode }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (!hub.ultimate) return
        if (e.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) announce(e)
        else schedule(if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) 400 else 800)
    }

    // ---------- notifications ----------
    private fun announce(e: AccessibilityEvent) {
        val n = e.parcelableData as? Notification ?: return // toasts arrive here too
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        val x = n.extras
        val label = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault("An app")
        val phrase = NotificationText.phrase(label, x.getCharSequence(Notification.EXTRA_TITLE)?.toString(), x.getCharSequence(Notification.EXTRA_TEXT)?.toString(), hub.locked)
        val now = SystemClock.elapsedRealtime()
        if (phrase == lastNote && now - lastNoteMs < 5000) return // apps often post the same one twice
        lastNote = phrase; lastNoteMs = now
        speakWhenFree(phrase, 20)
    }

    private fun speakWhenFree(t: String, tries: Int) {
        if (tries == 0 || !hub.ultimate) return
        if (app.alerter.canSpeak(Priority.NAV, true) && !hub.voice.hearing && !hub.awaitingSend) app.alerter.speakLines(listOf(t), Priority.NAV, true)
        else main.postDelayed({ speakWhenFree(t, tries - 1) }, 1000)
    }

    // ---------- reading the screen ----------
    private fun schedule(ms: Long) { if (!scheduled) { scheduled = true; main.postDelayed(readScreen, ms) } }

    fun resetScreen() { diff.reset(); schedule(6000) }

    private val readScreen = Runnable {
        scheduled = false
        if (!hub.ultimate || hub.awaitingSend || hub.locked) return@Runnable
        val root = rootInActiveWindow ?: return@Runnable
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == packageName) return@Runnable // BlindNav speaks for itself
        val key = "$pkg|${root.windowId}"
        val fresh = diff.isNew(key)
        val a = app.alerter
        // A new screen interrupts the old one. Changes wait for a pause, so there is always a moment to say something.
        val free = a.canSpeak(Priority.AMBIENT, fresh) && !hub.voice.hearing && (fresh || SystemClock.elapsedRealtime() - hub.lastSpeakingMs > 2000)
        if (!free) { schedule(1000); return@Runnable }
        val lines = collect(root)
        if (lines.isEmpty()) return@Runnable
        val new = diff.update(key, lines)
        if (fresh) {
            val name = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
            hub.readAloud(listOfNotNull(name) + new, Priority.AMBIENT)
        } else if (new.isNotEmpty()) hub.readAloud(new, Priority.AMBIENT)
    }

    fun screenText(): String = rootInActiveWindow?.let(::collect).orEmpty().joinToString("\n").take(6000)

    private fun collect(root: AccessibilityNodeInfo) = ArrayList<String>().also { walk(root, it, 0) }

    private fun walk(n: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (!n.isVisibleToUser || out.size >= 400 || depth > 60) return
        if (n.isPassword) { out += "Password field"; return }
        val desc = n.contentDescription?.toString()?.trim().orEmpty()
        val label = desc.ifEmpty { n.text?.toString()?.trim().orEmpty() }.ifEmpty { if (n.isEditable) n.hintText?.toString()?.trim().orEmpty() else "" }
        val cls = n.className?.toString().orEmpty()
        val kind = when {
            n.isEditable -> "text box"
            n.isCheckable -> if (n.isChecked) "on" else "off"
            cls.endsWith("Button") -> "button"
            else -> ""
        }
        if (label.isNotEmpty()) out += if (kind.isEmpty()) label else "$label, $kind"
        else if (n.isEditable) out += "Text box"
        if (desc.isNotEmpty() && n.isClickable) return // the description already covers what is inside
        for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, out, depth + 1) }
    }

    // ---------- acting ----------
    private fun find(n: AccessibilityNodeInfo?, depth: Int = 0, ok: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null || depth > 60) return null
        if (n.isVisibleToUser && ok(n)) return n
        for (i in 0 until n.childCount) find(n.getChild(i), depth + 1, ok)?.let { return it }
        return null
    }

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var p: AccessibilityNodeInfo? = n
        while (p != null && !p.isClickable) p = p.parent
        return p?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun labels(n: AccessibilityNodeInfo) = listOfNotNull(n.contentDescription, n.text).map { it.toString().trim() }

    fun perform(c: Command) {
        val say = { t: String -> app.alerter.say(t) }
        val root = rootInActiveWindow
        when (c) {
            Command.Back -> performGlobalAction(GLOBAL_ACTION_BACK)
            Command.Home -> performGlobalAction(GLOBAL_ACTION_HOME)
            Command.Recents -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            Command.Notifications -> { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); if (!hub.ultimate) main.postDelayed({ perform(Command.ReadScreen) }, 1200) }
            Command.ReadScreen -> { val l = root?.let(::collect).orEmpty(); if (l.isEmpty()) say("The screen has no readable text.") else hub.readAloud(l) }
            Command.ScrollDown, Command.ScrollUp -> {
                val action = if (c == Command.ScrollDown) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                val moved = find(root) { n -> n.isScrollable && n.performAction(action) } != null
                if (!moved) say("I cannot scroll further.")
            }
            is Command.Tap -> {
                val tests = listOf<(String) -> Boolean>({ it.equals(c.label, true) }, { it.startsWith(c.label, true) }, { it.contains(c.label, true) })
                val hit = tests.firstNotNullOfOrNull { t -> find(root) { n -> labels(n).any(t) } }
                when { hit == null -> say("I cannot find ${c.label} on this screen."); !click(hit) -> say("${c.label} cannot be pressed."); else -> say("Pressed ${c.label}.") }
            }
            is Command.Type -> {
                val box = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: find(root) { it.isEditable }
                when {
                    box == null -> say("There is no text box on this screen.")
                    box.isPassword -> say("I do not type passwords.")
                    else -> {
                        val old = if (box.isShowingHintText) "" else box.text?.toString().orEmpty()
                        val ok = box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, (old.trimEnd() + " " + c.text).trim())
                        })
                        say(if (ok) "Typed: ${c.text}." else "I could not type here.")
                    }
                }
            }
            else -> {}
        }
    }

    private fun sendButton(onlyWhatsApp: Boolean): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (onlyWhatsApp && pkg !in Hub.WHATSAPP) return null
        return find(root) { it.viewIdResourceName == "$pkg:id/send" }
            ?: find(root) { n -> labels(n).any { it.lowercase() in SEND } }
    }

    /** Presses send, then checks that the button is gone (WhatsApp swaps it for the microphone once the message has left the box). */
    fun pressSend(onlyWhatsApp: Boolean, tries: Int = 6, done: (Boolean) -> Unit) {
        val b = sendButton(onlyWhatsApp)
        when {
            b != null && click(b) -> main.postDelayed({ done(sendButton(onlyWhatsApp) == null) }, 1200)
            tries > 1 && hub.awaitingSend -> main.postDelayed({ pressSend(onlyWhatsApp, tries - 1, done) }, 500) // still loading
            else -> done(false)
        }
    }

    private companion object { val SEND = setOf("send", "send message", "भेजें", "ಕಳುಹಿಸಿ", "ಕಳುಹಿಸು", "పంపు", "పంపండి") }
}
