package com.kaungzinhein.shakethehouse.sim

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kaungzinhein.shakethehouse.model.Boxes
import com.kaungzinhein.shakethehouse.model.Fixes
import com.kaungzinhein.shakethehouse.model.Outcome
import com.kaungzinhein.shakethehouse.model.PlaceTracker
import com.kaungzinhein.shakethehouse.model.Pose
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomLayout
import com.kaungzinhein.shakethehouse.model.RunComparison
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

    private val floorAcceleration = recording.accelerationPerStep(RoomSim.stepSeconds, MAX_FLOOR_ACCELERATION)
    private val settleSteps = Math.round(SETTLE_SECONDS / RoomSim.stepSeconds)
    private val restSteps = Math.round(REST_SECONDS / RoomSim.stepSeconds)
    private val driftWindow = Math.round(DRIFT_SECONDS / RoomSim.stepSeconds)
    private var layout: RoomLayout = Room.layout(Fixes())
    private var started = false
    private var run: Run? = null
    private var test: Test? = null
    private var zoom = 0f
    private var grabPath = 0f
    private var grabOffset = Vec3.ZERO
    private var grabbing = false
    private var table = fixedTable ?: DEFAULT_TABLE
    private var eye = fixedEye ?: DEFAULT_EYE
    private var tablePlaced = fixedTable != null
    private var framesWithoutHead = 0

    private class Run(val layout: RoomLayout, val fixes: Fixes, val gain: Float, val trigger: String) {
        val tracker = PlaceTracker(layout)
        val frameMs = ArrayList<Float>()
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
    }

    fun start() {
        rebuild()
        started = true
        applyPlacement()
        Log.i(TAG, "READY shake_steps=${floorAcceleration.size} step_ms=${RoomSim.stepSeconds * 1000f} " +
            "peak_floor_accel=${fmt(floorAcceleration.maxOf { it.length() })}")
    }

    val isRunning: Boolean get() = run != null

    /** Shakes a fresh room once with the stored shake and keeps the result for the panel. */
    fun startShake(trigger: String, gain: Float = 1f) {
        if (!started || run != null) return
        rebuild()
        run = Run(layout, panel.fixes, gain, trigger)
        panel.phase = Phase.SETTLING
    }

    /** Replays the stored shake [runs] times, each on a fresh room, and logs every result. */
    fun startTest(runs: Int, fixes: Fixes, gain: Float) {
        if (!started) return
        stop()
        panel.fixes = fixes
        test = Test(runs.coerceAtLeast(1), fixes, gain)
        panel.testRuns = test!!.runs
        panel.testRun = 1
        rebuild()
        run = Run(layout, fixes, gain, "test")
        panel.phase = Phase.SETTLING
    }

    fun stop() {
        run = null
        test = null
        panel.testRun = 0
        panel.testRuns = 0
        sim.setFloorAcceleration(Vec3.ZERO)
        panel.phase = Phase.IDLE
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
            eye = fixedEye ?: headPosition() ?: eye
        }
        panel.viewMode = mode
        Log.i(TAG, "VIEW ${mode.name.lowercase()} eye=${fmt(eye.x)},${fmt(eye.y)},${fmt(eye.z)}")
    }

    /** Puts the model in front of the viewer and a little below eye level, once the headset reports a head pose. */
    private fun placeTable() {
        val head = headPosition()
        if (head == null && ++framesWithoutHead < HEAD_WAIT_FRAMES) return
        tablePlaced = true
        if (head != null) {
            table = head + TABLE_FROM_HEAD
            eye = fixedEye ?: head
        }
        applyPlacement()
        Log.i(TAG, "PLACED head=${head?.let { "${fmt(it.x)},${fmt(it.y)},${fmt(it.z)}" } ?: "none"} " +
            "table=${fmt(table.x)},${fmt(table.y)},${fmt(table.z)}")
    }

    fun toggleView() {
        setViewMode(if (panel.viewMode == ViewMode.TABLE) ViewMode.INSIDE else ViewMode.TABLE)
    }

    /** The hand has taken hold of the model. */
    fun onGrabStart() {
        grabbing = true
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
        if (grabPath >= GRAB_START_PATH && run == null && panel.viewMode == ViewMode.TABLE) {
            Log.i(TAG, "GRAB start path_m=${fmt(grabPath)}")
            startShake("hand")
        }
    }

    fun onGrabEnd() {
        grabbing = false
    }

    fun onFrame(deltaSeconds: Float) {
        if (!started) return
        val stepped = sim.pollSteps()
        val active = run
        if (active != null) {
            advance(active, stepped, deltaSeconds)
        } else {
            sim.setFloorAcceleration(Vec3.ZERO)
        }
        if (!tablePlaced) placeTable()
        view.sync(sim.poses())
        updateZoom(deltaSeconds)
        updateSway(deltaSeconds)
    }

    private fun rebuild() {
        layout = Room.layout(panel.fixes)
        sim.build(layout)
        view.showLayout(layout)
    }

    private fun advance(active: Run, stepped: Int, deltaSeconds: Float) {
        active.frameMs.add(deltaSeconds * 1000f)
        if (stepped == 0) active.framesWithoutStep++
        if (stepped > 1) active.framesWithManySteps++

        val done = sim.steps
        val shakeEnd = settleSteps + floorAcceleration.size
        val end = shakeEnd + restSteps
        panel.phase = when {
            done < settleSteps -> Phase.SETTLING
            done < shakeEnd -> Phase.SHAKING
            else -> Phase.RESTING
        }
        // The push for the step the engine runs next, looked up by step number.
        val next = if (done in settleSteps until shakeEnd) floorAcceleration[done - settleSteps] * active.gain else Vec3.ZERO
        sim.setFloorAcceleration(next)
        if (stepped == 0) return

        val poses = sim.poses()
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
        if (done >= end) finish(active, poses)
    }

    private fun finish(active: Run, poses: Map<String, Pose>) {
        val outcome = active.tracker.outcome(poses)
        val hash = stateHash(poses)
        val currentTest = test
        val index = (currentTest?.outcomes?.size ?: 0) + 1
        Log.i(TAG, "RUN " + runJson(active, outcome, hash, index, currentTest?.runs ?: 1))
        sim.setFloorAcceleration(Vec3.ZERO)
        run = null
        if (currentTest == null) {
            if (active.fixes == Fixes()) {
                panel.before = outcome
                panel.after = null
            } else {
                panel.after = outcome
            }
            panel.phase = Phase.IDLE
            return
        }
        currentTest.outcomes.add(outcome)
        currentTest.hashes.add(hash)
        if (currentTest.outcomes.size < currentTest.runs) {
            panel.testRun = currentTest.outcomes.size + 1
            rebuild()
            run = Run(layout, currentTest.fixes, currentTest.gain, "test")
            panel.phase = Phase.SETTLING
            return
        }
        val spread = RunComparison.spread(currentTest.outcomes)
        val summary = buildString {
            append("{\"runs\":${currentTest.runs},")
            append("\"same_outcome\":${RunComparison.sameOutcome(currentTest.outcomes)},")
            append("\"distinct_end_states\":${currentTest.hashes.distinct().size},")
            append("\"max_spread_cm\":${fmt(spread.maxOf { it.positionCm })},")
            append("\"max_spread_deg\":${fmt(spread.maxOf { it.rotationDegrees })},")
            append("\"spread\":[")
            append(spread.joinToString(",") { "{\"id\":\"${it.id}\",\"cm\":${fmt(it.positionCm)},\"deg\":${fmt(it.rotationDegrees)}}" })
            append("]}")
        }
        Log.i(TAG, "SUMMARY $summary")
        if (currentTest.fixes == Fixes()) panel.before = outcome else panel.after = outcome
        test = null
        panel.testRun = 0
        panel.testRuns = 0
        panel.phase = Phase.IDLE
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
        return buildString {
            append("{\"run\":$index,\"of\":$total,\"trigger\":\"${active.trigger}\",")
            append("\"strap\":${active.fixes.shelfStrapped},\"bed_moved\":${active.fixes.bedMoved},\"gain\":${fmt(active.gain)},")
            append("\"steps\":${sim.steps},\"frames\":${frames.size},\"counter_travel\":${fmt(sim.counterTravel())},")
            append("\"frames_without_step\":${active.framesWithoutStep},\"frames_with_many_steps\":${active.framesWithManySteps},")
            append("\"frame_ms_median\":${fmt(pick(0.5f))},\"frame_ms_p95\":${fmt(pick(0.95f))},\"frame_ms_max\":${fmt(pick(1f))},")
            append("\"rest_drift_cm\":${fmt(active.restDriftCm)},\"rest_drift_deg\":${fmt(active.restDriftDegrees)},")
            append("\"end_drift_cm\":${fmt(active.endDriftCm)},\"end_drift_deg\":${fmt(active.endDriftDegrees)},")
            append("\"way_out_blocked\":${outcome.wayOutBlocked},")
            append("\"heavy_in_places\":${outcome.heavyItemsInPlaces},\"heavy_total\":${outcome.heavyItemsTotal},")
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

    /** One short text for the exact end state, so two runs can be compared bit for bit. */
    private fun stateHash(poses: Map<String, Pose>): String {
        var h = 1125899906842597L
        fun mix(f: Float) { h = 31L * h + f.toRawBits() }
        for ((_, pose) in poses) {
            mix(pose.position.x); mix(pose.position.y); mix(pose.position.z)
            mix(pose.rotation.x); mix(pose.rotation.y); mix(pose.rotation.z); mix(pose.rotation.w)
        }
        return java.lang.Long.toHexString(h)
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
        view.setPlacement(travelling - focus * scale, scale)
        view.setFigureVisible(eased < 0.85f)
        val panelOnTable = table + PANEL_BY_TABLE
        val panelInside = eye + PANEL_INSIDE
        val panelAt = panelOnTable + (panelInside - panelOnTable) * eased
        panelEntity?.components?.get(TransformComponent::class.java)?.setPosition(Vector3(panelAt.x, panelAt.y, panelAt.z))
    }

    /** On the table the whole model moves with the stored shake. At life size only the furniture moves. */
    private fun updateSway(deltaSeconds: Float) {
        if (!grabbing) grabOffset = grabOffset * (1f - (deltaSeconds * 12f).coerceAtMost(1f))
        val shakeSeconds = (sim.steps - settleSteps) * RoomSim.stepSeconds
        val active = run
        val floor = if (active != null && shakeSeconds > 0f) recording.positionAt(shakeSeconds) * active.gain else Vec3.ZERO
        val onTable = 1f - zoom
        view.setSway((floor + grabOffset * (1f / TABLE_SCALE)) * onTable)
    }

    private fun fmt(value: Float) = String.format(Locale.US, "%.6f", value)

    companion object {
        const val TAG = "ShakeTest"
        const val TABLE_SCALE = 0.1f
        private const val SETTLE_SECONDS = 1f
        private const val REST_SECONDS = 6f
        private const val DRIFT_SECONDS = 0.5f
        private const val MAX_FLOOR_ACCELERATION = 12f
        private const val ZOOM_SECONDS = 1.4f
        private const val GRAB_START_PATH = 0.05f
        private const val GRAB_NUDGE_LIMIT = 0.02f
        private const val HEAD_WAIT_FRAMES = 120

        /** Used until the headset reports a head pose, and when it never does. */
        private val DEFAULT_TABLE = Vec3(0f, 1.3f, -1.05f)
        private val DEFAULT_EYE = Vec3(0f, 1.66f, 0f)

        /** The model's floor, from the viewer's head: in front and a little below eye level. */
        private val TABLE_FROM_HEAD = Vec3(0f, -0.36f, -1.05f)

        /** Where the viewer's eyes go at life size, from the spot the figure kneels on. */
        private val FIGURE_EYE = Vec3(0f, 0.55f, -0.25f)
        private val PANEL_BY_TABLE = Vec3(0.5f, 0.2f, 0.1f)
        private val PANEL_INSIDE = Vec3(-0.4f, -0.12f, -0.55f)
    }
}
