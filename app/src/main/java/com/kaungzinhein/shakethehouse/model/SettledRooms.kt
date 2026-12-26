package com.kaungzinhein.shakethehouse.model

/** A room at rest after the stored shake: where everything lies, what that counts as, and its end-state text. */
class Settled(val poses: Map<String, Pose>, val outcome: Outcome, val hash: String)

/**
 * Keeps the room at rest for each set of fixes, so the result of the stored shake can be shown
 * again without playing the shake. Also counts how often working one out has failed, so a room
 * whose result cannot be worked out is not tried for ever.
 */
class SettledRooms(private val tries: Int) {
    private val kept = HashMap<Fixes, Settled>()
    private val failures = HashMap<Fixes, Int>()

    fun of(fixes: Fixes): Settled? = kept[fixes]

    fun keep(fixes: Fixes, settled: Settled) {
        kept[fixes] = settled
        failures.remove(fixes)
    }

    /** Records one failed try. Returns true while another try is still allowed. */
    fun failed(fixes: Fixes): Boolean {
        val count = (failures[fixes] ?: 0) + 1
        failures[fixes] = count
        return count < tries
    }

    /** True when this room has no kept result and may still be tried. */
    fun worthTrying(fixes: Fixes): Boolean = fixes !in kept && (failures[fixes] ?: 0) < tries
}

object EndState {
    /**
     * One short text for the exact end state, so two runs can be compared bit for bit. Every
     * number of every pose goes in, in the order the items are listed.
     */
    fun hash(poses: Map<String, Pose>): String {
        var h = 1125899906842597L
        fun mix(f: Float) { h = 31L * h + f.toRawBits() }
        for ((_, pose) in poses) {
            mix(pose.position.x); mix(pose.position.y); mix(pose.position.z)
            mix(pose.rotation.x); mix(pose.rotation.y); mix(pose.rotation.z); mix(pose.rotation.w)
        }
        return java.lang.Long.toHexString(h)
    }
}
