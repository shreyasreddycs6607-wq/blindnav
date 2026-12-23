package com.blindnav.core

/** Text touching the edge of the photo is probably cut off; says how to move the phone. Edges are 0..1 of the photo. */
object Framing {
    private const val EDGE = 0.015f

    fun hint(l: Float, t: Float, r: Float, b: Float): String? {
        val left = l <= EDGE; val right = r >= 1 - EDGE; val top = t <= EDGE; val bottom = b >= 1 - EDGE
        return when {
            left && right || top && bottom -> "Some text may be cut off. Move the phone further away."
            left -> "Some text may be cut off. Move the phone to the left."
            right -> "Some text may be cut off. Move the phone to the right."
            top -> "Some text may be cut off. Move the phone up."
            bottom -> "Some text may be cut off. Move the phone down."
            else -> null
        }
    }
}

object Light {
    /** Lux from the phone's light sensor. Rough steps: a lit room is about 100-500, daylight thousands. */
    fun phrase(lux: Float) = when {
        lux < 3 -> "It is dark here. The light seems to be off."
        lux < 40 -> "It is dim here."
        lux < 2000 -> "It is light here."
        else -> "It is very bright here, like daylight."
    }
}

object Sky {
    /** WMO weather codes, as short words. */
    fun word(code: Int) = listOf(0 to "clear", 2 to "partly cloudy", 3 to "cloudy", 48 to "foggy", 57 to "drizzling", 67 to "raining",
        77 to "snowing", 82 to "raining in showers", 86 to "snowing in showers", 99 to "stormy with thunder").firstOrNull { code <= it.first }?.second ?: "unclear"
}

/** "set an alarm for 6 30 am", "timer 10 minutes". */
object Clock {
    private val alarm = Regex("^(?:please )?(?:set |put )?(?:an? |the |my )?(?:alarm|wake me(?: up)?)(?: for| at)? (\\d{1,2})(?:[:. ](\\d{2}))?(?: ?o'?clock)?(?: ?([ap])\\.? ?m)?(?: (?:in the )?(morning|afternoon|evening|night))?$")
    private val timer = Regex("^(?:please )?(?:set |start )?(?:an? |the )?(?:timer )?(?:for |of )?(\\d{1,3}) (second|minute|hour)s?(?: timer)?$")

    fun parse(t: String): Command? {
        val s = Phone.digits(t)
        timer.find(s)?.takeIf { "timer" in s }?.let { m ->
            val sec = m.groupValues[1].toInt() * when (m.groupValues[2]) { "second" -> 1; "minute" -> 60; else -> 3600 }
            return if (sec in 1..86_400) Command.Timer(sec) else null
        }
        val m = alarm.find(s) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].ifEmpty { "0" }.toInt()
        if (h > 23 || min > 59) return null
        val half = when { m.groupValues[3].isNotEmpty() -> m.groupValues[3]; m.groupValues[4] == "morning" -> "a"; m.groupValues[4].isNotEmpty() -> "p"; else -> "" }
        return when {
            half.isEmpty() || h > 12 || h == 0 -> Command.Alarm(h, min, exact = h > 12 || h == 0)
            m.groupValues[4] == "night" && h == 12 -> Command.Alarm(0, min, true)
            else -> Command.Alarm(h % 12 + if (half == "p") 12 else 0, min, true)
        }
    }

    /** "7" without am or pm means whichever comes first. */
    fun next(a: Command.Alarm, nowMinutes: Int): Pair<Int, Int> {
        if (a.exact) return a.hour to a.minute
        val h = a.hour % 12
        return listOf(h, h + 12).minByOrNull { (it * 60 + a.minute - nowMinutes - 1 + 2880) % 1440 }!! to a.minute
    }
}
