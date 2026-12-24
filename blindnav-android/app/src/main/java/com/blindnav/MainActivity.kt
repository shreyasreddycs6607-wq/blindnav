package com.blindnav

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var controller: AppController
    private var greet = false
    private var pendingPermission: ((Boolean) -> Unit)? = null
    private val hub get() = (application as BlindNavApp).hub

    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        pendingPermission?.invoke(granted(result))
        pendingPermission = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (hub.sosPending) setShowWhenLocked(true)
        greet = savedInstanceState == null && !hub.hasPending // opened to carry out a spoken command: do not talk over it
        controller = AppController(
            this,
            askPermission = { perms, cb -> if (!isDestroyed) { pendingPermission = cb; permissionLauncher.launch(perms) } },
            keepScreenOn = { on ->
                if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            },
        )
        hub.controller = controller
        setContent { AppUi(controller) }
    }

    override fun onStart() {
        super.onStart()
        hub.visible = true
        hub.start()
        Bg.run({ Backend(hub.controller!!.settings).wake() }) { }
    }

    override fun onResume() {
        super.onResume()
        hub.takePending()?.let { controller.run(it) }
        hub.onReturn()
        // Behind the lock screen nothing can be answered, so the greeting waits for the next time the screen is really shown.
        if (greet) window.decorView.postDelayed({
            if (greet && hub.visible && !hub.locked && !controller.sosCounting) { greet = false; controller.welcome() }
        }, 1500)
    }

    /** Volume keys, for when the assistant service is not enabled (otherwise it sees them first, in every app). */
    @SuppressLint("RestrictedApi") // known lint false positive on ComponentActivity.dispatchKeyEvent
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val vol = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (vol && hub.service == null && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && hub.onVolume(event.keyCode)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        hub.visible = false
        controller.onBackground()
        setShowWhenLocked(false) // only an S O S may show over the lock screen
        super.onStop()
    }

    override fun onDestroy() {
        controller.shutdown()
        if (hub.controller === controller) hub.controller = null
        super.onDestroy()
    }
}

/** Android answers a question that was interrupted with an empty list: that is not a yes. */
internal fun granted(r: Map<String, Boolean>) = r.isNotEmpty() && r.values.all { it }
