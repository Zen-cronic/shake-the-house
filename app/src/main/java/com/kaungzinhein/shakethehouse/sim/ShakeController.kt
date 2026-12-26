package com.kaungzinhein.shakethehouse.sim

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kaungzinhein.shakethehouse.model.Boxes
import com.kaungzinhein.shakethehouse.model.EndState
import com.kaungzinhein.shakethehouse.model.Fixes
import com.kaungzinhein.shakethehouse.model.LifeSizeView
import com.kaungzinhein.shakethehouse.model.Outcome
import com.kaungzinhein.shakethehouse.model.PlaceTracker
import com.kaungzinhein.shakethehouse.model.Pose
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomLayout
import com.kaungzinhein.shakethehouse.model.RunComparison
import com.kaungzinhein.shakethehouse.model.Settled
import com.kaungzinhein.shakethehouse.model.SettledRooms
import com.kaungzinhein.shakethehouse.model.ShakeRecording
import com.kaungzinhein.shakethehouse.model.Vec3
import com.kaungzinhein.shakethehouse.view.RoomView
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Vector3
import java.util.Locale
import kotlin.math.pow

enum class Phase { IDLE, SETTLING, SHAKING, RESTING }

enum class ViewMode { TABLE, INSIDE }

/** What the control panel shows. */
class PanelState {
    var phase by mutableStateOf(Phase.IDLE)
    var viewMode by mutableStateOf(ViewMode.TABLE)
    var fixes by mutableStateOf(Fixes())
    var before by mutableStateOf<Outcome?>(null)
    var after by mutableStateOf<Outcome?>(null)
    var testRun by mutableStateOf(0)
    var testRuns by mutableStateOf(0)

    /** The picture shows the room at rest after the stored shake, for the fixes now chosen. */
    var settled by mutableStateOf(false)

    /** A skip was asked for and its result is still being worked out. */
    var working by mutableStateOf(false)

    /** The last shake or skip gave no result that could be checked, and the room was stood up again. */
    var noResult by mutableStateOf(false)
}

/**
 * Runs the stored shake on a fresh room, watches where the furniture goes, and moves the drawn
 * model between the table and life size. Everything is driven from [onFrame], on the main thread.
 */
class ShakeController(
    private val recording: ShakeRecording,
    private val sim: RoomSim,
    private val view: RoomView,
    /** Fixed places for the model and the viewer's eyes, for tests. Null means follow the headset. */
    private val fixedTable: Vec3?,
    private val fixedEye: Vec3?,
    /** Where the viewer's head is now, in stage metres, or null when the headset does not say. */
    private val headPosition: () -> Vec3?,
) {
    val panel = PanelState()

    /** The panel's own entity, moved to stay in reach in both views. */
    var panelEntity: Entity? = null
    private var panelOwnScale: Vector3? = null

    private val floorAcceleration = steadyPushOnTrial?.let { push ->
        // A trial only: one steady sideways push for as long as the stored shake lasts.
        List(recording.stepCount(RoomSim.stepSeconds)) { Vec3(push, 0f, 0f) }
    } ?: recording.accelerationPerStep(RoomSim.stepSeconds, MAX_FLOOR_ACCELERATION)
    private val settleSteps = Math.round(SETTLE_SECONDS / RoomSim.stepSeconds)
    private val restSteps = Math.round(REST_SECONDS / RoomSim.stepSeconds)
    private val driftWindow = Math.round(DRIFT_SECONDS / RoomSim.stepSeconds)
    private var layout: RoomLayout = Room.layout(Fixes())
    private var started = false
    private var run: Run? = null
    private var queued: Queued? = null
    private var test: Test? = null
    private var zoom = 0f
    private var grabPath = 0f
    private var grabOffset = Vec3.ZERO
    private var grabbing = false
    private var grabHasStartedAShake = false
    private var table = fixedTable ?: (DEFAULT_HEAD + PICTURE_FROM_HEAD + TABLE_FROM_EYE)
    private var eye = fixedEye ?: (DEFAULT_HEAD + PICTURE_FROM_HEAD)
    private var tablePlaced = fixedTable != null
    private var framesWithoutHead = 0

    /** Rooms at rest after the stored shake, kept so "Skip to the result" can show one at once. */
    private val settledRooms = SettledRooms(QUIET_TRIES)
    private var skipPending = false
    private var idleFrames = 0

    /** A run that has been asked for and starts at the top of the next frame. */
    private class Queued(val fixes: Fixes, val gain: Float, val trigger: String, var quiet: Boolean = false)

    private class Run(
        val layout: RoomLayout,
        val fixes: Fixes,
        val gain: Float,
        val trigger: String,
        /** A quiet run goes through the same steps but is not drawn: the picture stays as it is. */
        var quiet: Boolean,
    ) {
        val tracker = PlaceTracker(layout)
        val frameMs = ArrayList<Float>()
        var frames = 0
        var framesSinceStep = 0
        var invalid: String? = null
        var framesWithoutStep = 0
        var framesWithManySteps = 0
        var restReference: Map<String, Pose>? = null
        var restDriftCm = 0f
        var restDriftDegrees = 0f
        var endReference: Map<String, Pose>? = null
        var endDriftCm = 0f
        var endDriftDegrees = 0f
        var peakTilt = HashMap<String, Float>()
    }

    private class Test(val runs: Int, val fixes: Fixes, val gain: Float) {
        val outcomes = ArrayList<Outcome>()
        val hashes = ArrayList<String>()
        var invalidRuns = 0
    }

    fun start() {
        // The figure looks the way the viewer will look at life size.
        view.figureYawDegrees = -lifeSizeYaw()
        rebuild()
        started = true
        applyPlacement()
        Log.i(TAG, "READY shake_steps=${floorAcceleration.size} step_ms=${RoomSim.stepSeconds * 1000f} " +
            "peak_floor_accel=${fmt(floorAcceleration.maxOf { it.length() })}")
    }

    /** A shake the viewer can see is running or about to. A quiet run does not count. */
    val isRunning: Boolean get() = run?.quiet == false || queued?.quiet == false

    /**
     * Shakes a fresh room once with the stored shake and keeps the result for the panel.
     * Every run, whoever asks for it, is built at the same point of a frame (see [onFrame]),
     * so a run started by hand and a run in a repeat test go through the same steps.
     */
    fun startShake(trigger: String) {
        if (!started || isRunning || skipPending) return
        run = null // a quiet run, if one was going, gives way
        panel.noResult = false
        queued = Queued(panel.fixes, 1f, trigger)
        panel.phase = Phase.SETTLING
    }

    /**
     * Shows the room at rest after the stored shake without playing the shake. The result is the
     * one a full run gives: it is either kept from an earlier run of the same room, or worked out
     * now by a run that goes through every step and is not drawn.
     */
    fun skipToResult() {
        if (!started || test != null || skipPending) return
        spendGrab()
        panel.noResult = false
        val fixes = panel.fixes
        val kept = settledRooms.of(fixes)
        if (kept != null) {
            showSettled(fixes, kept, "kept")
            return
        }
        skipPending = true
        panel.working = true
        panel.phase = Phase.IDLE
        view.setSway(Vec3.ZERO)
        val active = run
        val waiting = queued
        when {
            // A run of this room is already on its way: let it finish without drawing it.
            active != null && active.fixes == fixes && active.gain == 1f -> active.quiet = true
            waiting != null && waiting.fixes == fixes && waiting.gain == 1f -> waiting.quiet = true
            else -> {
                run = null
                queued = Queued(fixes, 1f, "skip", quiet = true)
            }
        }
    }

    /** Replays the stored shake [runs] times, each on a fresh room, and logs every result. */
    fun startTest(runs: Int, fixes: Fixes, gain: Float) {
        if (!started) return
        stop()
        // The panel only ever shows results of the shake as stored. A test at another strength
        // leaves a room on show that those results do not describe, so they are cleared.
        if (gain != 1f) {
            panel.before = null
            panel.after = null
        }
        val next = Test(runs.coerceAtLeast(1), fixes, gain)
        test = next
        panel.testRuns = next.runs
        panel.testRun = 1
        queued = Queued(fixes, gain, "test")
        panel.phase = Phase.SETTLING
    }

    /** Ends whatever is running. The picture is left as it is. */
    fun stop() {
        run = null
        queued = null
        test = null
        skipPending = false
        spendGrab()
        panel.working = false
        panel.noResult = false
        panel.testRun = 0
        panel.testRuns = 0
        sim.setFloorAcceleration(Vec3.ZERO)
        panel.phase = Phase.IDLE
    }

    /** The Stop control: ends the shake at once and stands the room up again, so nothing is left mid-fall. */
    fun stopShake() {
        if (!started) return
        val wasBusy = isRunning || skipPending || test != null
        stop()
        if (wasBusy) rebuild()
    }

    fun resetRoom() {
        if (!started) return
        stop()
        rebuild()
    }

    fun setFixes(fixes: Fixes) {
        if (!started || fixes == panel.fixes) return
        stop()
        panel.fixes = fixes
        panel.after = null
        rebuild()
    }

    fun setViewMode(mode: ViewMode) {
        if (mode == panel.viewMode) return
        if (mode == ViewMode.INSIDE && zoom == 0f) {
            // The room is put around the viewer once, where their eyes are now. It does not follow the head.
            eye = fixedEye ?: eyesNow() ?: eye
        }
        panel.viewMode = mode
        Log.i(TAG, "VIEW ${mode.name.lowercase()} eye=${fmt(eye.x)},${fmt(eye.y)},${fmt(eye.z)}")
    }

    /** Puts the model in front of the viewer and a little below eye level, once the headset reports a head pose. */
    private fun placeTable() {
        val eyes = eyesNow()
        if (eyes == null && ++framesWithoutHead < HEAD_WAIT_FRAMES) return
        tablePlaced = true
        if (eyes != null) {
            table = eyes + TABLE_FROM_EYE
            eye = fixedEye ?: eyes
        }
        applyPlacement()
        Log.i(TAG, "PLACED eyes=${eyes?.let { "${fmt(it.x)},${fmt(it.y)},${fmt(it.z)}" } ?: "none"} " +
            "table=${fmt(table.x)},${fmt(table.y)},${fmt(table.z)}")
    }

    /**
     * Where the picture is drawn from, in stage metres: the head position the headset reports,
     * moved by [PICTURE_FROM_HEAD]. Null when the headset does not say where the head is.
     */
    private fun eyesNow(): Vec3? = headPosition()?.let { it + PICTURE_FROM_HEAD }

    fun toggleView() {
        setViewMode(if (panel.viewMode == ViewMode.TABLE) ViewMode.INSIDE else ViewMode.TABLE)
    }

    /** The hand has taken hold of the model. */
    fun onGrabStart() {
        grabbing = true
        grabHasStartedAShake = false
        grabPath = 0f
        grabOffset = Vec3.ZERO
    }

    /**
     * The hand moved by [delta] metres. The hand only starts the stored shake: once it has moved
     * far enough the same shake plays whatever the hand does next.
     */
    fun onGrabMove(delta: Vec3) {
        if (!grabbing) return
        grabPath += delta.length()
        val moved = grabOffset + delta
        val reach = moved.length()
        grabOffset = if (reach > GRAB_NUDGE_LIMIT) moved * (GRAB_NUDGE_LIMIT / reach) else moved
        // A hold that was there while a shake ran, or while a skip was worked out, has had its
        // turn: it takes a fresh hold to start the next shake.
        if (isRunning || skipPending) spendGrab()
        // One hold starts one shake, however long the hand keeps moving.
        if (grabPath >= GRAB_START_PATH && !grabHasStartedAShake && !isRunning && panel.viewMode == ViewMode.TABLE) {
            grabHasStartedAShake = true
            Log.i(TAG, "GRAB start path_m=${fmt(grabPath)}")
            startShake("hand")
        }
    }

    fun onGrabEnd() {
        grabbing = false
    }

    /** After a stop, a reset or a skip, the hand that is still holding the model does not start a shake. */
    private fun spendGrab() {
        if (grabbing) grabHasStartedAShake = true
        grabPath = 0f
    }

    fun onFrame(deltaSeconds: Float) {
        if (!started) return
        queued?.let { next ->
            queued = null
            if (next.quiet) {
                // Same room, same steps, but the picture is left alone.
                layout = Room.layout(next.fixes)
                sim.build(layout)
            } else {
                // The "after" on the panel belongs to the fixes it was measured with.
                if (next.fixes != panel.fixes) panel.after = null
                panel.fixes = next.fixes
                rebuild()
            }
            run = Run(layout, next.fixes, next.gain, next.trigger, next.quiet)
        }
        val stepped = sim.pollSteps()
        val active = run
        if (active != null) {
            advance(active, stepped, deltaSeconds)
        } else {
            sim.setFloorAcceleration(Vec3.ZERO)
        }
        if (!tablePlaced) placeTable()
        // The picture follows the physics only during a run the viewer is meant to see.
        if (run?.quiet == false) view.sync(sim.poses())
        prepareResultWhenIdle()
        updateZoom(deltaSeconds)
        updateSway(deltaSeconds)
    }

    private fun rebuild() {
        layout = Room.layout(panel.fixes)
        sim.build(layout)
        view.showLayout(layout)
        panel.settled = false
    }

    /**
     * While nothing else is going on, works out the result for the room on show with a quiet run,
     * so that "Skip to the result" has it ready. Any shake the viewer starts takes its place.
     */
    private fun prepareResultWhenIdle() {
        if (run != null || queued != null || test != null || !tablePlaced) {
            idleFrames = 0
            return
        }
        if (++idleFrames < QUIET_AFTER_IDLE_FRAMES) return
        val fixes = panel.fixes
        if (settledRooms.worthTrying(fixes)) queued = Queued(fixes, 1f, "quiet", quiet = true)
    }

    /** Puts the kept room at rest on show, with its result on the panel. */
    private fun showSettled(fixes: Fixes, kept: Settled, source: String) {
        run = null
        queued = null
        skipPending = false
        sim.setFloorAcceleration(Vec3.ZERO)
        sim.destroy()
        layout = Room.layout(fixes)
        view.showLayout(layout)
        view.sync(kept.poses)
        view.showResult(kept.outcome)
        view.setSway(Vec3.ZERO)
        keepResult(fixes, kept.outcome)
        panel.working = false
        panel.phase = Phase.IDLE
        panel.settled = true
        Log.i(TAG, "SKIP {\"source\":\"$source\",\"strap\":${fixes.shelfStrapped},\"bed_moved\":${fixes.bedMoved}," +
            "\"cupboard_strap\":${fixes.cupboardStrapped},\"way_out_blocked\":${kept.outcome.wayOutBlocked}," +
            "\"heavy_in_places\":${kept.outcome.heavyItemsInPlaces},\"state_hash\":\"${kept.hash}\"}")
    }

    private fun advance(active: Run, stepped: Int, deltaSeconds: Float) {
        // The first frame's time covers work done before this run began, so it is left out.
        if (active.frames++ > 0) active.frameMs.add(deltaSeconds * 1000f)
        if (stepped == 0) active.framesWithoutStep++
        if (stepped > 1) {
            // A frame with more than one step means a push was held for too long: the run does not count.
            active.framesWithManySteps++
            active.invalid = "more than one physics step in a frame"
        }

        val done = sim.steps
        val shakeEnd = settleSteps + floorAcceleration.size
        val end = shakeEnd + restSteps
        if (!active.quiet) {
            panel.phase = when {
                done < settleSteps -> Phase.SETTLING
                done < shakeEnd -> Phase.SHAKING
                else -> Phase.RESTING
            }
        }
        // The push for the step the engine runs next, looked up by step number.
        val next = if (done in settleSteps until shakeEnd) floorAcceleration[done - settleSteps] * active.gain else Vec3.ZERO
        sim.setFloorAcceleration(next)
        if (stepped < 0) {
            active.invalid = "the step counter went backwards"
            finish(active, sim.poses())
            return
        }
        if (stepped == 0) {
            // The engine has stopped answering: end the run instead of waiting for ever.
            if (++active.framesSinceStep > STALLED_FRAMES) {
                active.invalid = "the physics stopped stepping"
                finish(active, sim.poses())
            }
            return
        }
        active.framesSinceStep = 0

        val poses = sim.poses()
        if (sim.lostAPiece) active.invalid = active.invalid ?: "a piece could not be read back"
        active.tracker.observe(poses)
        for ((id, pose) in poses) {
            val tilt = Boxes.tiltDegrees(pose.rotation)
            if (tilt > (active.peakTilt[id] ?: 0f)) active.peakTilt[id] = tilt
        }
        // How much the furniture creeps while it should be standing still, before and after.
        if (done >= settleSteps - driftWindow && done <= settleSteps) {
            val reference = active.restReference ?: poses.also { active.restReference = it }
            val (cm, degrees) = drift(reference, poses)
            active.restDriftCm = maxOf(active.restDriftCm, cm)
            active.restDriftDegrees = maxOf(active.restDriftDegrees, degrees)
        }
        if (done >= end - driftWindow) {
            val reference = active.endReference ?: poses.also { active.endReference = it }
            val (cm, degrees) = drift(reference, poses)
            active.endDriftCm = maxOf(active.endDriftCm, cm)
            active.endDriftDegrees = maxOf(active.endDriftDegrees, degrees)
        }
        if (done > end) active.invalid = active.invalid ?: "ran past the last step"
        if (done >= end) finish(active, poses)
    }

    private fun finish(active: Run, poses: Map<String, Pose>) {
        val outcome = active.tracker.outcome(poses)
        val hash = EndState.hash(poses)
        val valid = active.invalid == null
        // A hand that held the model through a shake or a skip, even without moving, has had its turn.
        if (!active.quiet || skipPending) spendGrab()
        if (active.quiet) {
            finishQuiet(active, poses, outcome, hash)
            return
        }
        val currentTest = test
        val index = (currentTest?.let { it.outcomes.size + it.invalidRuns } ?: 0) + 1
        Log.i(TAG, "RUN " + runJson(active, outcome, hash, index, currentTest?.runs ?: 1))
        run = null
        // What is on show is what was measured: the picture takes the final poses and the
        // physics room is put away until the next run.
        view.sync(poses)
        sim.setFloorAcceleration(Vec3.ZERO)
        sim.destroy()
        if (valid) showResult(active, outcome) else clearResult(active)
        // The floor is marked for the room on show, whatever strength was played.
        if (valid) view.showResult(outcome)
        if (valid && active.gain == 1f) {
            settledRooms.keep(active.fixes, Settled(poses, outcome, hash))
            panel.settled = true
        }
        if (currentTest == null) {
            panel.phase = Phase.IDLE
            if (!valid) {
                // A run that could not be checked leaves no fallen room on show without a result.
                rebuild()
                panel.noResult = true
            }
            return
        }
        if (valid) {
            currentTest.outcomes.add(outcome)
            currentTest.hashes.add(hash)
        } else {
            currentTest.invalidRuns++
        }
        val done = currentTest.outcomes.size + currentTest.invalidRuns
        if (done < currentTest.runs) {
            panel.testRun = done + 1
            queued = Queued(currentTest.fixes, currentTest.gain, "test")
            panel.phase = Phase.SETTLING
            return
        }
        // Agreement between runs means nothing with fewer than two runs that count.
        val comparable = currentTest.outcomes.size >= 2
        val spread = if (comparable) RunComparison.spread(currentTest.outcomes) else emptyList()
        val summary = buildString {
            append("{\"runs\":${currentTest.runs},\"valid_runs\":${currentTest.outcomes.size},\"invalid_runs\":${currentTest.invalidRuns},")
            append("\"same_outcome\":${if (comparable) RunComparison.sameOutcome(currentTest.outcomes) else null},")
            append("\"same_places_reached\":${if (comparable) RunComparison.samePlacesReached(currentTest.outcomes) else null},")
            append("\"distinct_end_states\":${currentTest.hashes.distinct().size},")
            append("\"max_spread_cm\":${spread.maxOfOrNull { it.positionCm }?.let { fmt(it) }},")
            append("\"max_spread_deg\":${spread.maxOfOrNull { it.rotationDegrees }?.let { fmt(it) }},")
            append("\"spread\":[")
            append(spread.joinToString(",") { "{\"id\":\"${it.id}\",\"cm\":${fmt(it.positionCm)},\"deg\":${fmt(it.rotationDegrees)}}" })
            append("]}")
        }
        Log.i(TAG, "SUMMARY $summary")
        test = null
        panel.testRun = 0
        panel.testRuns = 0
        panel.phase = Phase.IDLE
        if (!valid) {
            // As after a single run: a last run that could not be checked leaves no fallen room on show.
            rebuild()
            panel.noResult = true
        }
    }

    /** The end of a run that was not drawn: its result is kept, and shown if a skip is waiting for it. */
    private fun finishQuiet(active: Run, poses: Map<String, Pose>, outcome: Outcome, hash: String) {
        Log.i(TAG, "QUIET " + runJson(active, outcome, hash, 1, 1))
        run = null
        sim.setFloorAcceleration(Vec3.ZERO)
        sim.destroy()
        if (active.invalid == null) {
            val kept = Settled(poses, outcome, hash)
            settledRooms.keep(active.fixes, kept)
            if (skipPending) showSettled(active.fixes, kept, "run")
            return
        }
        val mayTryAgain = settledRooms.failed(active.fixes)
        if (!skipPending) return
        if (mayTryAgain) {
            queued = Queued(active.fixes, 1f, "skip", quiet = true)
        } else {
            // No result could be worked out. The room is stood up again and nothing is claimed.
            skipPending = false
            panel.working = false
            panel.noResult = true
            rebuild()
            Log.w(TAG, "SKIP {\"source\":\"none\",\"reason\":\"${active.invalid}\"}")
        }
    }

    /** A run that did not count leaves no result on the panel for the room it was run in. */
    private fun clearResult(active: Run) {
        if (!active.fixes.any) panel.before = null
        panel.after = null
    }

    /**
     * Keeps a result for the panel. Only the shake as stored is shown there, so a before and an
     * after always come from the same shake. A new result for the unfixed room clears the old "after".
     */
    private fun showResult(active: Run, outcome: Outcome) {
        if (active.gain != 1f) return
        keepResult(active.fixes, outcome)
    }

    private fun keepResult(fixes: Fixes, outcome: Outcome) {
        if (!fixes.any) {
            panel.before = outcome
            panel.after = null
        } else {
            panel.after = outcome
        }
    }

    private fun drift(reference: Map<String, Pose>, now: Map<String, Pose>): Pair<Float, Float> {
        var cm = 0f
        var degrees = 0f
        for ((id, pose) in now) {
            val start = reference[id] ?: continue
            cm = maxOf(cm, (pose.position - start.position).length() * 100f)
            degrees = maxOf(degrees, pose.rotation.angleTo(start.rotation))
        }
        return cm to degrees
    }

    private fun runJson(active: Run, outcome: Outcome, hash: String, index: Int, total: Int): String {
        val frames = active.frameMs.sorted()
        fun pick(q: Float) = if (frames.isEmpty()) 0f else frames[((frames.size - 1) * q).toInt()]
        val median = when {
            frames.isEmpty() -> 0f
            frames.size % 2 == 1 -> frames[frames.size / 2]
            else -> (frames[frames.size / 2 - 1] + frames[frames.size / 2]) / 2f
        }
        return buildString {
            append("{\"run\":$index,\"of\":$total,\"trigger\":\"${active.trigger}\",\"valid\":${active.invalid == null},")
            active.invalid?.let { append("\"invalid_reason\":\"$it\",") }
            append("\"strap\":${active.fixes.shelfStrapped},\"bed_moved\":${active.fixes.bedMoved},\"cupboard_strap\":${active.fixes.cupboardStrapped},\"gain\":${fmt(active.gain)},")
            append("\"steps\":${sim.steps},\"frames\":${active.frames},\"timed_frames\":${frames.size},\"counter_travel\":${fmt(sim.counterTravel())},")
            append("\"frames_without_step\":${active.framesWithoutStep},\"frames_with_many_steps\":${active.framesWithManySteps},")
            append("\"frame_ms_median\":${fmt(median)},\"frame_ms_p95\":${fmt(pick(0.95f))},\"frame_ms_max\":${fmt(pick(1f))},")
            append("\"rest_drift_cm\":${fmt(active.restDriftCm)},\"rest_drift_deg\":${fmt(active.restDriftDegrees)},")
            append("\"end_drift_cm\":${fmt(active.endDriftCm)},\"end_drift_deg\":${fmt(active.endDriftDegrees)},")
            append("\"way_out_blocked\":${outcome.wayOutBlocked},")
            append("\"heavy_in_places\":${outcome.heavyItemsInPlaces},\"heavy_total\":${outcome.heavyItemsTotal},")
            append("\"heavy_down_elsewhere\":[${outcome.heavyItemsDownElsewhere.joinToString(",") { "\"$it\"" }}],")
            append("\"state_hash\":\"$hash\",\"items\":[")
            append(outcome.items.joinToString(",") { item ->
                val p = item.pose.position
                val q = item.pose.rotation
                "{\"id\":\"${item.id}\",\"x\":${fmt(p.x)},\"y\":${fmt(p.y)},\"z\":${fmt(p.z)}," +
                    "\"qx\":${fmt(q.x)},\"qy\":${fmt(q.y)},\"qz\":${fmt(q.z)},\"qw\":${fmt(q.w)}," +
                    "\"tilt_deg\":${fmt(item.tiltDegrees)},\"peak_tilt_deg\":${fmt(active.peakTilt[item.id] ?: 0f)}," +
                    "\"moved_cm\":${fmt(item.movedCm)},\"fell\":${item.fell}," +
                    "\"places\":[${item.places.sortedBy { it.ordinal }.joinToString(",") { "\"${it.name}\"" }}]," +
                    "\"reached\":[${item.reached.sortedBy { it.ordinal }.joinToString(",") { "\"${it.name}\"" }}]}"
            })
            append("]}")
        }
    }

    private fun updateZoom(deltaSeconds: Float) {
        val target = if (panel.viewMode == ViewMode.INSIDE) 1f else 0f
        if (zoom == target) return
        val step = deltaSeconds.coerceAtMost(0.05f) / ZOOM_SECONDS
        zoom = if (target > zoom) minOf(target, zoom + step) else maxOf(target, zoom - step)
        applyPlacement()
    }

    /**
     * Places the model so that the spot between the figure's eyes travels in a straight line from
     * its place on the table to the viewer's own eyes while the room grows to life size.
     */
    private fun applyPlacement() {
        val eased = zoom * zoom * (3f - 2f * zoom)
        val scale = TABLE_SCALE * (1f / TABLE_SCALE).pow(eased)
        val focus = layout.personFloorPosition + FIGURE_EYE
        val onTable = table + focus * TABLE_SCALE
        val travelling = onTable + (eye - onTable) * eased
        // The room turns as it grows, so that at life size the viewer faces the way out.
        val yaw = lifeSizeYaw() * eased
        view.setPlacement(LifeSizeView.rootPosition(travelling, focus, scale, yaw), scale, yaw)
        view.setFigureVisible(eased < 0.85f)
        val panelOnTable = table + PANEL_BY_TABLE
        val panelInside = eye + PANEL_INSIDE
        val panelAt = panelOnTable + (panelInside - panelOnTable) * eased
        panelEntity?.components?.get(TransformComponent::class.java)?.let { transform ->
            // At life size the panel sits close and low, in front of the viewer's hands, so it is
            // drawn smaller there. Its own scale is read once and kept as the size by the table.
            val own = panelOwnScale ?: transform.scaleVector.let { Vector3(it.x, it.y, it.z) }.also { panelOwnScale = it }
            val shrink = 1f + (PANEL_INSIDE_SCALE - 1f) * eased
            transform.setPosition(Vector3(panelAt.x, panelAt.y, panelAt.z))
            transform.setScaleVector(Vector3(own.x * shrink, own.y * shrink, own.z * shrink))
        }
    }

    private fun lifeSizeYaw(): Float =
        LifeSizeView.roomYawDegrees(layout.personFloorPosition + FIGURE_EYE, LIFE_SIZE_AIM)

    /** On the table the whole model moves with the stored shake. At life size only the furniture moves. */
    private fun updateSway(deltaSeconds: Float) {
        if (!grabbing) grabOffset = grabOffset * (1f - (deltaSeconds * 12f).coerceAtMost(1f))
        val shakeSeconds = (sim.steps - settleSteps) * RoomSim.stepSeconds
        val active = run
        // A steady push on trial has no back and forth to draw.
        val drawn = active != null && !active.quiet && shakeSeconds > 0f && steadyPushOnTrial == null
        val floor = if (active != null && drawn) recording.positionAt(shakeSeconds) * active.gain else Vec3.ZERO
        val onTable = 1f - zoom
        view.setSway((floor + grabOffset * (1f / TABLE_SCALE)) * onTable)
    }

    private fun fmt(value: Float) = String.format(Locale.US, "%.6f", value)

    companion object {
        const val TAG = "ShakeTest"

        /**
         * Set by a debug build before the stage is made: a steady floor acceleration along the
         * room's width, in metres a second squared, played in place of the stored shake. Used to
         * check a piece against the simple tipping rule. Null, as shipped, plays the stored shake.
         */
        var steadyPushOnTrial: Float? = null
        const val TABLE_SCALE = 0.1f
        private const val SETTLE_SECONDS = 1f
        private const val REST_SECONDS = 6f
        private const val STALLED_FRAMES = 600
        private const val DRIFT_SECONDS = 0.5f
        private const val MAX_FLOOR_ACCELERATION = 12f
        private const val ZOOM_SECONDS = 1.4f
        private const val GRAB_START_PATH = 0.05f
        private const val GRAB_NUDGE_LIMIT = 0.02f
        private const val HEAD_WAIT_FRAMES = 120

        /** Idle frames before a result is worked out quietly, and how often that is tried for one room. */
        private const val QUIET_AFTER_IDLE_FRAMES = 30
        private const val QUIET_TRIES = 2

        /** Used until the headset reports a head pose, and when it never does. */
        private val DEFAULT_HEAD = Vec3(0f, 1.65f, 0f)

        /**
         * From the head position the headset reports to the point the picture is drawn from.
         * Measured in the emulator, where a marker placed in the stage at the reported head and a
         * marker fixed to the camera differ by 26 cm straight ahead. It has not been measured on
         * a headset: if the two agree there, this is zero.
         */
        private val PICTURE_FROM_HEAD = Vec3(0f, 0f, -0.26f)

        /** The model's floor, from the viewer's eyes: in front and a little below eye level. */
        private val TABLE_FROM_EYE = Vec3(-0.29f, -0.27f, -0.79f)

        /**
         * Where the viewer's eyes go at life size, from the spot the figure kneels on: under the
         * front edge of the desk, a little toward the door side, so the bed does not hide the
         * floor in front of the door.
         */
        val FIGURE_EYE = Vec3(0.35f, 0.62f, -0.25f)

        /** The point of the room that is straight ahead at life size: the near side of the door. */
        val LIFE_SIZE_AIM = Vec3(Room.DOOR_MIN_X + 0.05f, 0.6f, -Room.HALF_DEPTH)
        /** The panel's middle by the table, from the model's floor, and at life size, from the viewer's eyes. */
        private val PANEL_BY_TABLE = Vec3(0.5f, 0.2f, 0.1f)
        private val PANEL_INSIDE = Vec3(-0.137f, -0.168f, -0.55f)

        /** How much smaller the panel is drawn at life size, where it is closer. */
        private const val PANEL_INSIDE_SCALE = 0.75f
    }
}
