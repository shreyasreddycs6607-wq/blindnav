package com.blindnav.core

import java.io.IOException
import java.net.SocketTimeoutException

/** Turns a server or network failure into a sentence that tells a listener what happened and what still works. */
object CloudError {
    const val NO_AI = "The online A I is not set up on the server yet. Reading English and Hindi text, checking notes and guidance still work."
    const val WAKING = "The server is still waking up. Wait one minute and try again."
    const val OFFLINE = "I cannot reach the internet. Reading English and Hindi text, checking notes, guidance and phone calls still work without it."

    /** [code] and [message] come from the server's own error reply; both are null if something in between answered. */
    fun http(status: Int, code: String?, message: String?): String = when {
        code == "provider_unavailable" && message?.contains("AI") == true -> NO_AI
        message != null -> message
        status in 502..504 -> WAKING
        else -> "The server has a problem. Try again later."
    }

    fun network(e: IOException): String = if (e is SocketTimeoutException) WAKING else OFFLINE
}
