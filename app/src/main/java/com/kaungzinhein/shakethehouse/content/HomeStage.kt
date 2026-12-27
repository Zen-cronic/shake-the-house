package com.kaungzinhein.shakethehouse.content

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import com.kaungzinhein.shakethehouse.model.Fixes
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomModels
import com.kaungzinhein.shakethehouse.model.ShakeRecording
import com.kaungzinhein.shakethehouse.model.Vec3
import com.kaungzinhein.shakethehouse.model.Wardrobe
import com.kaungzinhein.shakethehouse.sim.RoomSim
import com.kaungzinhein.shakethehouse.sim.ShakeController
import com.kaungzinhein.shakethehouse.sim.ViewMode
import com.kaungzinhein.shakethehouse.view.DrawStyle
import com.kaungzinhein.shakethehouse.view.RoomView
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.SceneUpdateContext
import com.pico.spatial.core.ecs.System
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ViewCoordinateSpace
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.geometry.Offset3D

private const val PANEL = "controls"
private const val TAG = "ShakeStage"

/** Everything the stage owns. One instance lives for as long as the stage is shown. */
private class StageParts(context: Context) {
    init {
        if (context.isDebuggable()) {
            // Every setting is set every time, so one that has been cleared goes back to normal.
            RoomSim.stepSeconds = 1f / (DebugOptions.stepsPerSecond() ?: RoomSim.DEFAULT_STEPS_PER_SECOND)
            Room.wardrobeOnTrial = DebugOptions.wardrobe()
            ShakeController.steadyPushOnTrial = DebugOptions.steadyPush()
            val friction = DebugOptions.friction()
            RoomSim.staticFriction = friction ?: RoomSim.DEFAULT_STATIC_FRICTION
            RoomSim.dynamicFriction = friction?.let { it * 0.875f } ?: RoomSim.DEFAULT_DYNAMIC_FRICTION
        }
    }

    val recording = ShakeRecording.parseCsv(context.assets.open("recorded_shake.csv").bufferedReader().use { it.readText() })
    val simAnchor = Entity().apply {
        setName("physics-anchor")
        // The physics room is never drawn. It is kept well below the floor, out of the way of hands and gaze.
        components[TransformComponent::class.java]?.setPosition(Vector3(0f, -40f, 0f))
    }
    // The room is drawn with its models. A debug build keeps the plain boxes too, to compare the two.
    val view = RoomView(
        openModel = { name -> context.assets.open("${RoomModels.FOLDER}/$name").use { it.readBytes() } },
        keepBoxes = context.isDebuggable(),
        startStyle = if (context.isDebuggable()) DebugOptions.drawStyle() else DrawStyle.MODELS,
    )
    val sim = RoomSim(simAnchor)
    val head = HeadPose()
    private val places = if (context.isDebuggable()) DebugOptions.places() else emptyMap()
    val controller = ShakeController(recording, sim, view, places["table"], places["eye"], head::position)
    var content: SpatialViewContent? = null
    var grabAt: Offset3D? = null
}

/** Lets the frame system reach the controller. The SDK builds systems itself, so it cannot be handed one. */
private object ActiveStage {
    var controller: ShakeController? = null
}

class RoomSystem : System() {
    override fun update(context: SceneUpdateContext) {
        ActiveStage.controller?.onFrame(context.deltaTime)
    }
}

@Composable
fun HomeStage() {
    val context = LocalContext.current
    val parts = remember { StageParts(context) }

    DisposableEffect(Unit) {
        parts.head.start()
        ActiveStage.controller = parts.controller
        registerSystem<RoomSystem>()
        val receiver = if (context.isDebuggable()) DebugReceiver(parts.controller, parts.view) else null
        receiver?.let { context.registerReceiver(it, IntentFilter(DebugReceiver.ACTION), Context.RECEIVER_EXPORTED) }
        onDispose {
            receiver?.let { context.unregisterReceiver(it) }
            unregisterSystem<RoomSystem>()
            ActiveStage.controller = null
            parts.head.stop()
            parts.sim.destroy()
            parts.simAnchor.destroy()
            parts.view.destroy()
        }
    }

    SpatialView(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectSpatialDragGesture(
                    context = context,
                    targetedToEntity = TargetEntity.any { parts.view.isGrabTarget(it) },
                    onDragStart = { at, _ ->
                        parts.grabAt = at
                        parts.controller.onGrabStart()
                    },
                    onDragEnd = { parts.controller.onGrabEnd() },
                    onDragCancel = { parts.controller.onGrabEnd() },
                    onDrag = { value ->
                        val from = parts.grabAt ?: Offset3D(0f, 0f, 0f)
                        val to = from + value.dragAmount
                        parts.grabAt = to
                        parts.controller.onGrabMove(parts.metresBetween(from, to))
                    },
                )
            }
            .pointerInput(Unit) {
                detectSpatialTapGesture(context = context, targetedToEntity = TargetEntity.hit(parts.view.figure)) {
                    parts.controller.toggleView()
                }
            },
        initial = { content, attachments ->
            parts.content = content
            content.addEntity(parts.simAnchor)
            content.addEntity(parts.view.root)
            attachments.entity(PANEL)?.let {
                parts.controller.panelEntity = it
                content.addEntity(it)
            }
            parts.controller.start()
            Log.i(ShakeController.TAG, "MODELS ${parts.view.modelSummary()}")
        },
        attachments = {
            AttachmentPanel(id = PANEL) { ControlPanel(parts.controller) }
        },
    )
}

/** Turns two gesture points into a move in metres in the stage. */
private fun StageParts.metresBetween(from: Offset3D, to: Offset3D): Vec3 {
    val content = content ?: return Vec3.ZERO
    return try {
        val a = content.convertPosition(Vector3(from.x, from.y, from.z), ViewCoordinateSpace.Global, content.localSpatialCoordinateSpace)
        val b = content.convertPosition(Vector3(to.x, to.y, to.z), ViewCoordinateSpace.Global, content.localSpatialCoordinateSpace)
        Vec3(b.x - a.x, b.y - a.y, b.z - a.z)
    } catch (e: RuntimeException) {
        Log.w(TAG, "Could not convert a drag to metres", e)
        Vec3.ZERO
    }
}

private fun Context.isDebuggable() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

/**
 * Debug builds only. Lets a test start the stored shake without a hand:
 * adb shell am broadcast -a com.kaungzinhein.shakethehouse.DEBUG --es cmd replay --ei runs 10
 */
private class DebugReceiver(private val controller: ShakeController, private val view: RoomView) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val fixes = Fixes(
            shelfStrapped = intent.getBooleanExtra("strap", false),
            bedMoved = intent.getBooleanExtra("bed", false),
            cupboardStrapped = intent.getBooleanExtra("cupboard", false),
        )
        when (val cmd = intent.getStringExtra("cmd")) {
            "replay" -> controller.startTest(intent.getIntExtra("runs", 1).coerceIn(1, MAX_RUNS), fixes, gain(intent))
            "shake" -> controller.startShake("debug")
            "fixes" -> controller.setFixes(fixes)
            "skip" -> controller.skipToResult()
            "stop" -> controller.stopShake()
            "reset" -> controller.resetRoom()
            "inside" -> controller.setViewMode(ViewMode.INSIDE)
            "table" -> controller.setViewMode(ViewMode.TABLE)
            // Draws the room as plain boxes or with its models again: --es style boxes, --es style models.
            "draw" -> {
                view.show(if (intent.getStringExtra("style") == "boxes") DrawStyle.BOXES else DrawStyle.MODELS)
                Log.i(ShakeController.TAG, "MODELS ${view.modelSummary()}")
            }
            "grab" -> {
                // Stands in for a hand: takes hold and moves the model by the given metres.
                controller.onGrabStart()
                val metres = intent.getFloatExtra("metres", 0.06f).takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: 0f
                controller.onGrabMove(Vec3(metres, 0f, 0f))
                controller.onGrabEnd()
            }
            else -> Log.w(TAG, "Unknown debug command: $cmd")
        }
    }

    /** Strength of the shake as a share of the stored one. Anything that is not a sensible number plays it as stored. */
    private fun gain(intent: Intent): Float =
        intent.getFloatExtra("gain", 1f).takeIf { it.isFinite() && it in 0.05f..3f } ?: 1f

    companion object {
        const val ACTION = "com.kaungzinhein.shakethehouse.DEBUG"
        private const val MAX_RUNS = 50
    }
}

/** Settings a debug build reads from system properties when it starts. */
private object DebugOptions {
    private fun read(name: String): String =
        try {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java, String::class.java)
                .invoke(null, name, "") as String
        } catch (e: ReflectiveOperationException) {
            ""
        }

    /** adb shell setprop debug.shakehouse.hz 90 */
    fun stepsPerSecond(): Float? = read("debug.shakehouse.hz").toFloatOrNull()?.takeIf { it in 30f..240f }

    /**
     * A deeper, loaded wardrobe in the cupboard's place: depth, height and width in metres, mass
     * in kilograms, and the height of its centre of mass as a share of its height.
     * adb shell setprop debug.shakehouse.wardrobe 0.6,1.8,0.9,95,0.62
     */
    fun wardrobe(): Wardrobe? = Wardrobe.parse(read("debug.shakehouse.wardrobe"))

    /** A steady sideways floor acceleration in place of the stored shake: adb shell setprop debug.shakehouse.push -2.6 */
    fun steadyPush(): Float? = read("debug.shakehouse.push").toFloatOrNull()?.takeIf { it in -10f..10f && it != 0f }

    /** Starts the room as plain boxes in place of its models: adb shell setprop debug.shakehouse.draw boxes */
    fun drawStyle(): DrawStyle = if (read("debug.shakehouse.draw") == "boxes") DrawStyle.BOXES else DrawStyle.MODELS

    /** adb shell setprop debug.shakehouse.friction 0.6 */
    fun friction(): Float? = read("debug.shakehouse.friction").toFloatOrNull()?.takeIf { it in 0.05f..2f }


    /** Fixed places in stage metres: adb shell setprop debug.shakehouse "table=0,1.3,-1.05;eye=0,1.66,0" */
    fun places(): Map<String, Vec3> =
        read("debug.shakehouse").split(";").mapNotNull { entry ->
            val pair = entry.split("=")
            val numbers = pair.getOrNull(1)?.split(",")?.mapNotNull { it.trim().toFloatOrNull() }
            if (pair.size == 2 && numbers?.size == 3) pair[0].trim() to Vec3(numbers[0], numbers[1], numbers[2]) else null
        }.toMap()
}
