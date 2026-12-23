package com.blindnav.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A straight stretch of a remembered way: compass direction in degrees and number of steps. */
data class Leg(val heading: Double, val steps: Int)

/**
 * Indoor routes by dead reckoning: GPS and maps do not work inside a building, but steps and turns can be remembered.
 * ponytail: no position correction, so errors grow with distance and near steel or lifts. Good for a flat, not for a mall.
 * Bluetooth beacons or AR tracking would be the upgrade.
 */
object Way {
    /** Signed smallest turn from a to b, -180..180; positive = to the right. */
    fun turn(a: Double, b: Double) = ((b - a) % 360 + 540) % 360 - 180

    fun reverse(legs: List<Leg>) = legs.reversed().map { Leg((it.heading + 180) % 360, it.steps) }
    fun encode(legs: List<Leg>) = legs.joinToString(",") { "${it.heading.toInt()}:${it.steps}" }
    fun decode(s: String) = s.split(',').mapNotNull { p ->
        val (h, n) = p.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        Leg(h.toDoubleOrNull() ?: return@mapNotNull null, n.toIntOrNull() ?: return@mapNotNull null)
    }
}

/** Groups steps into straight legs while someone walks the way once. */
class WayRecorder {
    private class Acc { var x = 0.0; var y = 0.0; var n = 0
        fun add(h: Double) { x += cos(Math.toRadians(h)); y += sin(Math.toRadians(h)); n++ }
        val mean get() = (Math.toDegrees(atan2(y, x)) + 360) % 360 }

    private val legs = mutableListOf<Acc>()
    private val odd = mutableListOf<Double>()
    var steps = 0
        private set

    fun step(heading: Double) {
        steps++
        val cur = legs.lastOrNull()
        if (cur != null && abs(Way.turn(cur.mean, heading)) <= 40) { cur.n += odd.size; odd.clear(); cur.add(heading); return } // one odd step is a sway, not a turn
        odd += heading
        if (cur == null || odd.size >= 2) { legs += Acc().also { a -> odd.forEach(a::add) }; odd.clear() }
    }

    fun finish(): List<Leg> {
        legs.lastOrNull()?.let { it.n += odd.size }; odd.clear()
        return legs.map { Leg(it.mean, it.n) }
    }
}

/** Says how to turn until the phone points the right way. */
class Turner(private val target: Double) {
    var aligned = false
        private set
    private var saidMs = -10_000L

    /** Null = nothing new to say. */
    fun update(heading: Double, nowMs: Long): String? {
        val d = Way.turn(heading, target)
        if (abs(d) <= if (aligned) 45 else 20) { aligned = true; return null }
        aligned = false
        if (nowMs - saidMs < 3000) return null
        saidMs = nowMs
        val side = if (d > 0) "right" else "left"
        return when { abs(d) > 135 -> "Turn around."; abs(d) > 60 -> "Turn $side."; else -> "Turn slightly $side." }
    }
}

/** Plays a remembered way back: turn, then count the steps, leg by leg. */
class WayFollower(private val legs: List<Leg>, private val name: String) {
    private var i = 0
    private var left = legs.firstOrNull()?.steps ?: 0
    private var turner = Turner(legs.firstOrNull()?.heading ?: 0.0)
    var done = legs.isEmpty()
        private set

    fun heading(h: Double, nowMs: Long): String? {
        if (done) return null
        val before = turner.aligned
        val t = turner.update(h, nowMs)
        return if (!before && turner.aligned) "Straight, $left ${if (left == 1) "step" else "steps"}." else t
    }

    /** Steps taken while facing another way are not progress. */
    fun step(): String? {
        if (done || !turner.aligned) return null
        left--
        if (left > 0) return if (left == 5 && legs[i].steps >= 10) "Five more steps." else null
        if (++i == legs.size) { done = true; return "You should be at $name. Reach out and check." }
        left = legs[i].steps; turner = Turner(legs[i].heading)
        return "Stop."
    }
}
