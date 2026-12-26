package com.kaungzinhein.shakethehouse.view

import com.kaungzinhein.shakethehouse.model.ArtGroup
import com.kaungzinhein.shakethehouse.model.ArtMeshes
import com.kaungzinhein.shakethehouse.model.DrawnBox
import com.kaungzinhein.shakethehouse.model.Item
import com.kaungzinhein.shakethehouse.model.MarkingState
import com.kaungzinhein.shakethehouse.model.Outcome
import com.kaungzinhein.shakethehouse.model.Pose
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomArt
import com.kaungzinhein.shakethehouse.model.RoomLayout
import com.kaungzinhein.shakethehouse.model.Rot
import com.kaungzinhein.shakethehouse.model.StrapSide
import com.kaungzinhein.shakethehouse.model.Vec3
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

/**
 * The room as the person sees it, under one root, so the same model can sit on a table at one
 * tenth size or stand around the viewer at life size. What it draws comes from the art data. It
 * only copies positions from the physics room. Nothing here is simulated.
 */
class RoomView {
    /** Carries the placement and the scale. */
    val root: Entity = Entity().apply { setName("room-view") }

    /** The plain figure sheltering under the desk. Touching it opens the life-size view. */
    val figure: Entity = Entity().apply { setName("person") }

    private val sway: Entity = Entity().apply { setName("room-sway") }
    private val items = LinkedHashMap<String, Entity>()
    private val grabTargets = HashSet<Long>()
    private val materials = HashMap<String, PhysicallyBasedMaterial>()
    private val meshes = ArrayList<MeshResource>()
    private val straps = ArrayList<Strap>()
    private val trialStraps = HashMap<String, Entity>()
    private val markings = HashMap<MarkingState, Entity>()
    private var markingOnShow: Entity? = null
    private var shown: RoomLayout? = null

    /** Which way the figure faces, in degrees about the upright axis. Set before the first layout is shown. */
    var figureYawDegrees = 0f

    /** A strap as drawn: what stays on the wall, what rides on the furniture, and the run between the two. */
    private class Strap(
        val group: ArtGroup,
        val onWall: Entity,
        val onFurniture: Entity,
        val run: Entity,
        /** The wall end of the run, in room metres. */
        val wallEnd: Vec3,
        /** The furniture end of the run, from the middle of the piece it holds. */
        val furnitureEnd: Vec3,
        val restLength: Float,
    )

    init {
        root.addChild(sway)
        buildShell()
        buildFigure()
    }

    fun isGrabTarget(entity: Entity): Boolean = entity.id in grabTargets

    /** Removes the drawn room and frees what it was drawn with. The view cannot be used afterwards. */
    fun destroy() {
        root.destroy()
        materials.values.forEach { it.close() }
        materials.clear()
        meshes.forEach { it.close() }
        meshes.clear()
        items.clear()
        straps.clear()
        markings.clear()
        grabTargets.clear()
        markingOnShow = null
        shown = null
    }

    /**
     * Shows the room of [layout] standing as it starts: the furniture in place, the straps of the
     * fixes that are on, and the floor markings as plain lines.
     */
    fun showLayout(layout: RoomLayout) {
        if (items.isEmpty()) buildFurniture(layout)
        shown = layout
        place(figure, Pose(layout.personFloorPosition, Rot.aboutY(figureYawDegrees)))
        for (strap in straps) {
            val on = RoomArt.strapShown(strap.group, layout.fixes)
            for (entity in listOf(strap.onWall, strap.onFurniture, strap.run)) if (entity.enabled != on) entity.enabled = on
        }
        for (item in layout.items) {
            val bars = trialStraps[item.id] ?: continue
            val on = item.strapStop != null
            if (bars.enabled != on) bars.enabled = on
        }
        sync(layout.items.associate { it.id to it.startPose })
        showMarkings(MarkingState(bedMoved = layout.fixes.bedMoved))
    }

    /** Marks the floor for a room that has come to rest with [outcome]. */
    fun showResult(outcome: Outcome) {
        val layout = shown ?: return
        showMarkings(MarkingState(layout.fixes.bedMoved, settled = true, occupied = RoomArt.occupiedPlaces(outcome)))
    }

    fun sync(poses: Map<String, Pose>) {
        for ((id, pose) in poses) items[id]?.let { place(it, pose) }
        for (strap in straps) {
            if (!strap.run.enabled) continue
            val pose = poses[strap.group.target] ?: continue
            stretch(strap, pose)
        }
    }

    /** Offset of the whole model, in room metres. */
    fun setSway(offset: Vec3) {
        sway.components[TransformComponent::class.java]?.setPosition(Vector3(offset.x, offset.y, offset.z))
    }

    /** The figure is hidden at life size, where the viewer takes its place. */
    fun setFigureVisible(visible: Boolean) {
        if (figure.enabled != visible) figure.enabled = visible
    }

    /** Where the room's origin is, how big the room is drawn, and how far it is turned about the upright axis. */
    fun setPlacement(position: Vec3, scale: Float, yawDegrees: Float = 0f) {
        val turn = Rot.aboutY(yawDegrees)
        root.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(position.x, position.y, position.z))
            quaternion = Quat(turn.x, turn.y, turn.z, turn.w)
            setScaleVector(Vector3(scale))
        }
    }

    /** The walls, floor, window, door and rug, and the unseen shapes the hand takes hold of. */
    private fun buildShell() {
        val fixed = RoomArt.fixedFittings.flatMap { group ->
            RoomArt.placed(RoomArt.boxes(group), Pose(group.origin, Rot.aboutY(group.yawDegrees)))
        }
        sway.addChild(drawn("room-shell", fixed))

        val w = Room.WIDTH
        val d = Room.DEPTH
        val h = Room.HEIGHT
        val t = WALL
        grabbable(Vec3(w + 2 * t, t, d + t), Vec3(0f, -t / 2f, -t / 2f))
        grabbable(Vec3(t, h, d + t), Vec3(-Room.HALF_WIDTH - t / 2f, h / 2f, -t / 2f))
        grabbable(Vec3(t, h, d + t), Vec3(Room.HALF_WIDTH + t / 2f, h / 2f, -t / 2f))
        // The back wall on either side of the door opening.
        val backZ = -Room.HALF_DEPTH - t / 2f
        val leftWidth = Room.DOOR_MIN_X + Room.HALF_WIDTH
        val rightWidth = Room.HALF_WIDTH - Room.DOOR_MAX_X
        grabbable(Vec3(leftWidth, h, t), Vec3(-Room.HALF_WIDTH + leftWidth / 2f, h / 2f, backZ))
        grabbable(Vec3(rightWidth, h, t), Vec3(Room.HALF_WIDTH - rightWidth / 2f, h / 2f, backZ))
    }

    /** A kneeling figure with no face. One shape around all of it takes the touch. */
    private fun buildFigure() {
        RoomArt.fitting(RoomArt.PERSON)?.let { figure.addChild(drawn("person-shape", RoomArt.boxes(it))) }
        figure.components.set(
            CollisionComponent(
                collisionShape = listOf(
                    ShapeResource.createBox(RoomArt.personTouchSize.let { Vector3(it.x, it.y, it.z) })
                        .offsetByTranslation(RoomArt.personTouchCentre.let { Vector3(it.x, it.y, it.z) })
                ),
                physicsMaterial = PhysicsMaterialResource(0.5f, 0.5f, 0f),
            )
        )
        figure.components.set(InteractableComponent())
        figure.components.set(HoverEffectComponent())
        sway.addChild(figure)
    }

    /** One holder for each piece, built once. A holder takes the pose of its piece from then on. */
    private fun buildFurniture(layout: RoomLayout) {
        val group = Entity().apply { setName("furniture") }
        for (item in layout.items) {
            val art = RoomArt.body(item.id)
            val boxes = if (art != null && item.parts.isEmpty()) {
                RoomArt.boxes(art)
            } else {
                item.parts.map { DrawnBox(item.id, it.offset, it.size, Rot.IDENTITY, 0f, it.colour) }
            }
            val holder = drawn("item-${item.id}", boxes)
            group.addChild(holder)
            items[item.id] = holder
            if (item.parts.isNotEmpty()) trialStraps[item.id] = trialStrap(item).also { group.addChild(it) }
        }
        sway.addChild(group)
        for (art in RoomArt.straps) {
            val item = layout.items.firstOrNull { it.id == art.target } ?: continue
            if (item.parts.isNotEmpty()) continue
            buildStrap(art, item)
        }
    }

    private fun buildStrap(art: ArtGroup, item: Item) {
        val holder = items[item.id] ?: return
        val inRoom = Pose(art.origin, Rot.aboutY(art.yawDegrees))
        val fromItem = item.startPose.rotation.inverse()
        fun boxes(side: StrapSide) = RoomArt.boxes(art.copy(parts = art.parts.filter { RoomArt.strapSide(it) == side }))
        val onWall = drawn("${art.id}-wall", RoomArt.placed(boxes(StrapSide.WALL), inRoom))
        // What is fixed to the furniture is drawn in the furniture's own coordinates and rides on its holder.
        val onFurniture = drawn(
            "${art.id}-furniture",
            RoomArt.placed(boxes(StrapSide.FURNITURE), inRoom).map {
                it.copy(centre = fromItem.rotate(it.centre - item.centre), rotation = fromItem * it.rotation)
            },
        )
        val band = boxes(StrapSide.RUN).firstOrNull() ?: return
        val middle = inRoom.position + inRoom.rotation.rotate(band.centre)
        val alongWall = inRoom.rotation.rotate(Vec3(band.size.x / 2f, 0f, 0f))
        val ends = listOf(middle + alongWall, middle - alongWall).sortedBy { kotlin.math.abs(it.x) }
        val run = drawn("${art.id}-run", listOf(band.copy(centre = Vec3.ZERO)))
        sway.addChild(onWall)
        holder.addChild(onFurniture)
        sway.addChild(run)
        straps.add(Strap(art, onWall, onFurniture, run, ends[1], fromItem.rotate(ends[0] - item.centre), band.size.x))
    }

    /** Draws the run of a strap from its place on the wall to where its other end now is on the furniture. */
    private fun stretch(strap: Strap, pose: Pose) {
        val to = pose.position + pose.rotation.rotate(strap.furnitureEnd)
        val along = to - strap.wallEnd
        val length = along.length()
        if (length < 1e-4f) return
        val middle = (strap.wallEnd + to) * 0.5f
        // The run was drawn lying along x. Pointing it from its far end to the wall keeps its top face up.
        val towardsWall = if (strap.wallEnd.x > 0f) Vec3(1f, 0f, 0f) else Vec3(-1f, 0f, 0f)
        val turn = Rot.between(towardsWall, along * -1f)
        strap.run.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(middle.x, middle.y, middle.z))
            quaternion = Quat(turn.x, turn.y, turn.z, turn.w)
            setScaleVector(Vector3(length / strap.restLength, 1f, 1f))
        }
    }

    /** Two plain bars from the nearer side wall to the top of a piece on trial, which has no drawn strap. */
    private fun trialStrap(item: Item): Entity {
        val onRightWall = item.centre.x > 0f
        val reach = item.size.x + Room.STRAP_SLACK
        val middleX = if (onRightWall) Room.HALF_WIDTH - reach / 2f else -Room.HALF_WIDTH + reach / 2f
        val bars = listOf(item.centre.z - 0.25f, item.centre.z + 0.25f).map { z ->
            DrawnBox("bar", Vec3(middleX, item.size.y + 0.02f, z), Vec3(reach, 0.03f, 0.06f), Rot.IDENTITY, 0f, TRIAL_STRAP)
        }
        return drawn("trial-strap-${item.id}", bars).apply { enabled = false }
    }

    /** Each state of the floor markings is drawn the first time it is needed and kept. */
    private fun showMarkings(state: MarkingState) {
        val entity = markings.getOrPut(state) {
            val boxes = RoomArt.markings.flatMap { group ->
                RoomArt.placed(RoomArt.markingBoxes(group, state), RoomArt.markingPose(group, state))
            }
            drawn("floor-markings", boxes).apply { enabled = false }.also { sway.addChild(it) }
        }
        if (entity === markingOnShow) return
        markingOnShow?.enabled = false
        entity.enabled = true
        markingOnShow = entity
    }

    /** A shape the hand can take hold of. It is not drawn: the walls and floor are drawn from the art data. */
    private fun grabbable(size: Vec3, centre: Vec3) {
        val entity = Entity().apply { setName("grab") }
        entity.components[TransformComponent::class.java]?.setPosition(Vector3(centre.x, centre.y, centre.z))
        entity.components.set(
            CollisionComponent(
                collisionShape = listOf(ShapeResource.createBox(Vector3(size.x, size.y, size.z))),
                physicsMaterial = PhysicsMaterialResource(0.5f, 0.5f, 0f),
            )
        )
        entity.components.set(InteractableComponent())
        grabTargets.add(entity.id)
        sway.addChild(entity)
    }

    /** One entity that draws [boxes]: all the boxes of one colour are one mesh. */
    private fun drawn(name: String, boxes: List<DrawnBox>): Entity {
        val holder = Entity().apply { setName(name) }
        for ((colour, sameColour) in boxes.groupBy { it.colour }) {
            val triangles = ArtMeshes.of(sameColour)
            val count = triangles.positions.size / 3
            val positions = ArrayList<Vector3>(count)
            val normals = ArrayList<Vector3>(count)
            for (i in 0 until count) {
                positions.add(Vector3(triangles.positions[3 * i], triangles.positions[3 * i + 1], triangles.positions[3 * i + 2]))
                normals.add(Vector3(triangles.normals[3 * i], triangles.normals[3 * i + 1], triangles.normals[3 * i + 2]))
            }
            val mesh = MeshResource.createWithMeshModel(MeshModel(positions, List(count) { it }, normals), name = "$name-$colour")
            meshes.add(mesh)
            holder.addChild(ModelEntity(mesh, material(colour)))
        }
        return holder
    }

    /** One opaque material for each palette colour, kept for the life of the view. */
    private fun material(name: String): PhysicallyBasedMaterial =
        materials.getOrPut(name) {
            val colour = Palette.colourOf(name)
            PhysicallyBasedMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(colour.r, colour.g, colour.b, 1f))
                setRoughness(Palette.ROUGHNESS)
                setMetallic(Palette.METALLIC)
                toGlobal()
            }
        }

    private fun place(entity: Entity, pose: Pose) {
        entity.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(pose.position.x, pose.position.y, pose.position.z))
            quaternion = Quat(pose.rotation.x, pose.rotation.y, pose.rotation.z, pose.rotation.w)
        }
    }

    companion object {
        private const val WALL = 0.08f

        /** The palette colour of the plain bars that stand in for a strap on a piece on trial. */
        private const val TRIAL_STRAP = "tape"
    }
}
