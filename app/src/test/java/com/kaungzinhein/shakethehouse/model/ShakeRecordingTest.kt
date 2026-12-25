package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class ShakeRecordingTest {
    private val step = 1f / 60f

    /** Two seconds of a 1 Hz sine of 0.1 m along x, sampled at 60 Hz. */
    private fun sine(): ShakeRecording =
        ShakeRecording((0..120).map { i ->
            val t = i / 60f
            ShakeSample(t * 1000f, 0.1f * sin(2f * PI.toFloat() * t), 0f, 0f)
        })

    @Test
    fun parsesTheCsvFormatAndSkipsCommentsAndTheHeader() {
        val recording = ShakeRecording.parseCsv("# note\ntime_ms,x_m,y_m,z_m\n0,0,0,0\n100.5,0.1,0,-0.2\n")
        assertEquals(2, recording.samples.size)
        assertEquals(100.5f, recording.samples[1].timeMs, 1e-4f)
        assertEquals(-0.2f, recording.samples[1].z, 1e-6f)
    }

    @Test
    fun writingAndReadingBackGivesTheSameSamples() {
        val recording = sine()
        assertEquals(recording.samples, ShakeRecording.parseCsv(recording.toCsv()).samples)
    }

    @Test
    fun rejectsALineWithTheWrongNumberOfValues() {
        assertThrows(IllegalArgumentException::class.java) { ShakeRecording.parseCsv("0,0,0,0\n10,1,2\n") }
    }

    @Test
    fun rejectsARecordingWithOneSample() {
        assertThrows(IllegalArgumentException::class.java) { ShakeRecording.parseCsv("0,0,0,0\n") }
    }

    @Test
    fun positionIsInterpolatedBetweenSamplesAndHeldAtTheEnds() {
        val recording = ShakeRecording(listOf(ShakeSample(0f, 0f, 0f, 0f), ShakeSample(1000f, 1f, 0f, 2f)))
        assertEquals(0.25f, recording.positionAt(0.25f).x, 1e-5f)
        assertEquals(0.5f, recording.positionAt(0.25f).z, 1e-5f)
        assertEquals(0f, recording.positionAt(-1f).x, 1e-6f)
        assertEquals(1f, recording.positionAt(5f).x, 1e-6f)
    }

    @Test
    fun samplesGivenOutOfOrderAreSortedByTime() {
        val recording = ShakeRecording(listOf(ShakeSample(1000f, 1f, 0f, 0f), ShakeSample(0f, 0f, 0f, 0f)))
        assertEquals(0f, recording.samples.first().timeMs, 0f)
        assertEquals(1f, recording.durationSeconds, 1e-6f)
    }

    @Test
    fun accelerationOfASineMatchesTheTextbookPeak() {
        // The ends are left out: this test signal starts and stops at full speed, which a stored shake never does.
        val acceleration = sine().accelerationPerStep(step, limit = 100f).subList(20, 100)
        val peak = acceleration.maxOf { it.length() }
        val expected = 0.1f * (2f * PI.toFloat()) * (2f * PI.toFloat())
        assertEquals(expected, peak, expected * 0.05f)
    }

    @Test
    fun accelerationHasOneEntryPerStepAndStartsAtZero() {
        val recording = sine()
        val acceleration = recording.accelerationPerStep(step, limit = 100f)
        assertEquals(recording.stepCount(step), acceleration.size)
        assertEquals(Vec3.ZERO, acceleration.first())
    }

    @Test
    fun sevenSecondsAtSixtyStepsASecondIsFourHundredAndTwentySteps() {
        val recording = ShakeRecording((0..420).map { ShakeSample(it * 1000f / 60f, 0f, 0f, 0f) })
        assertEquals(420, recording.stepCount(step))
        assertEquals(630, recording.stepCount(1f / 90f))
        assertEquals(427, recording.stepCount(1f / 61f))
    }

    @Test
    fun theSameShakeIsAppliedWhateverTheStepLength() {
        val recording = rampedSine()
        val at60 = recording.accelerationPerStep(1f / 60f, 100f).maxOf { it.length() }
        for (stepsPerSecond in listOf(72f, 90f, 240f)) {
            val peak = recording.accelerationPerStep(1f / stepsPerSecond, 100f).maxOf { it.length() }
            assertEquals("at $stepsPerSecond steps a second", at60, peak, at60 * 0.01f)
        }
    }

    /** Three seconds of a 1 Hz sine that grows from nothing and dies away again, like a stored shake. */
    private fun rampedSine(): ShakeRecording =
        ShakeRecording((0..180).map { i ->
            val t = i / 60f
            val envelope = sin(PI.toFloat() * t / 3f)
            ShakeSample(t * 1000f, 0.1f * envelope * envelope * sin(2f * PI.toFloat() * t), 0f, 0f)
        })

    @Test
    fun accelerationIsCappedAtTheLimit() {
        val jolt = ShakeRecording(listOf(ShakeSample(0f, 0f, 0f, 0f), ShakeSample(50f, 1f, 0f, 0f), ShakeSample(100f, 0f, 0f, 0f), ShakeSample(500f, 0f, 0f, 0f)))
        val acceleration = jolt.accelerationPerStep(step, limit = 5f)
        assertTrue(acceleration.all { it.length() <= 5f + 1e-3f })
        assertTrue(acceleration.any { it.length() > 4.9f })
    }

    @Test
    fun theSameRecordingAlwaysGivesTheSameAcceleration() {
        assertEquals(sine().accelerationPerStep(step, 100f), sine().accelerationPerStep(step, 100f))
    }
}
