package com.kaungzinhein.shakethehouse.model

/** One moment of a shake: where the floor is, in metres from where it started. */
data class ShakeSample(val timeMs: Float, val x: Float, val y: Float, val z: Float) {
    val position get() = Vec3(x, y, z)
}

/**
 * A shake stored as a list of timed floor positions. The same list drives the picture of the room
 * moving and the push on the furniture, so replaying it gives the same input every time.
 */
class ShakeRecording(samples: List<ShakeSample>) {
    val samples: List<ShakeSample> = samples.sortedBy { it.timeMs }

    init {
        require(this.samples.size >= 2) { "A shake needs at least two samples" }
    }

    val durationSeconds: Float get() = (samples.last().timeMs - samples.first().timeMs) / 1000f

    /** Position at [seconds] from the first sample, held at the ends. */
    fun positionAt(seconds: Float): Vec3 {
        val t = samples.first().timeMs + seconds * 1000f
        if (t <= samples.first().timeMs) return samples.first().position
        if (t >= samples.last().timeMs) return samples.last().position
        var lo = 0
        var hi = samples.size - 1
        while (hi - lo > 1) {
            val mid = (lo + hi) ushr 1
            if (samples[mid].timeMs <= t) lo = mid else hi = mid
        }
        val a = samples[lo]
        val b = samples[hi]
        val span = (b.timeMs - a.timeMs).toFloat()
        val k = if (span <= 0f) 0f else (t - a.timeMs) / span
        return a.position + (b.position - a.position) * k
    }

    /** Number of physics steps that cover the recording: 420 for seven seconds at 60 steps a second. */
    fun stepCount(stepSeconds: Float): Int =
        Math.round(durationSeconds.toDouble() / stepSeconds.toDouble()).toInt().coerceAtLeast(1)

    /**
     * Floor acceleration for each physics step, in metres per second squared.
     *
     * It is worked out once at the recording's own sample spacing: the second difference of the
     * positions, then a five point weighted average so a noisy recording does not turn into
     * spikes. That curve is then read off at each step's time and capped at [limit], so the same
     * shake is applied whatever the step length. The first entry is zero.
     */
    fun accelerationPerStep(stepSeconds: Float, limit: Float): List<Vec3> {
        val own = ownAcceleration()
        val spacing = durationSeconds.toDouble() / (samples.size - 1)
        val steps = stepCount(stepSeconds)
        val out = ArrayList<Vec3>(steps)
        for (k in 0 until steps) {
            val at = (k * stepSeconds.toDouble() / spacing).coerceIn(0.0, (own.size - 1).toDouble())
            val nearest = Math.round(at)
            val value = if (Math.abs(at - nearest) < 1e-4) {
                own[nearest.toInt()]
            } else {
                val lo = Math.floor(at).toInt()
                val hi = (lo + 1).coerceAtMost(own.size - 1)
                own[lo] + (own[hi] - own[lo]) * (at - lo).toFloat()
            }
            out.add(cap(value, limit))
        }
        out[0] = Vec3.ZERO
        return out
    }

    /** Acceleration at each stored sample, taking the samples as evenly spaced. Zero at both ends. */
    private fun ownAcceleration(): List<Vec3> {
        val n = samples.size
        val spacing = durationSeconds / (n - 1)
        val inv = 1f / (spacing * spacing)
        fun position(i: Int) = samples[i.coerceIn(0, n - 1)].position
        val raw = List(n) { i -> (position(i + 1) - position(i) * 2f + position(i - 1)) * inv }
        val smooth = MutableList(n) { i ->
            var sum = Vec3.ZERO
            for ((offset, weight) in SMOOTHING) sum += raw[(i + offset).coerceIn(0, n - 1)] * weight
            sum
        }
        smooth[0] = Vec3.ZERO
        smooth[n - 1] = Vec3.ZERO
        return smooth
    }

    fun toCsv(): String = buildString {
        append(CSV_HEADER).append('\n')
        for (s in samples) append("${s.timeMs},${s.x},${s.y},${s.z}\n")
    }

    companion object {
        const val CSV_HEADER = "time_ms,x_m,y_m,z_m"
        private val SMOOTHING = listOf(-2 to 1f / 16f, -1 to 4f / 16f, 0 to 6f / 16f, 1 to 4f / 16f, 2 to 1f / 16f)

        fun parseCsv(text: String): ShakeRecording {
            val samples = text.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") && it != CSV_HEADER }
                .map { line ->
                    val cells = line.split(",").map { it.trim() }
                    require(cells.size == 4) { "Expected four values in: $line" }
                    ShakeSample(cells[0].toFloat(), cells[1].toFloat(), cells[2].toFloat(), cells[3].toFloat())
                }
                .toList()
            return ShakeRecording(samples)
        }

        private fun cap(v: Vec3, limit: Float): Vec3 {
            val len = v.length()
            return if (len <= limit || len == 0f) v else v * (limit / len)
        }
    }
}
