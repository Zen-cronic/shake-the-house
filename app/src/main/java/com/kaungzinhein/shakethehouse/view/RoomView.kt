package com.kaungzinhein.shakethehouse.view

import com.kaungzinhein.shakethehouse.model.Item
import com.kaungzinhein.shakethehouse.model.Pose
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomLayout
import com.kaungzinhein.shakethehouse.model.Rot
import com.kaungzinhein.shakethehouse.model.Surface
import com.kaungzinhein.shakethehouse.model.Vec3
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.HoverEffectComponent
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

/**
 * The room as the person sees it: simple blocks under one root, so the same model can sit on a
 * table at one tenth size or stand around the viewer at life size. It only copies positions from
 * the physics room. Nothing here is simulated.
 */
class RoomView {
    /** Carries the placement and the scale. */
    val root: Entity = Entity().apply { setName("room-view") }

    /** The plain figure sheltering under the desk. Touching it opens the life-size view. */
    val figure: Entity = Entity().apply { setName("person") }

    private val sway: Entity = Entity().apply { setName("room-sway") }
    private val items = LinkedHashMap<String, Entity>()
    private val grabTargets = HashSet<Long>()
    private val materials = HashMap<Surface, PhysicallyBasedMaterial>()
    private var furniture: Entity? = null
    private var shown: List<Item>? = null

    /** Which way the figure faces, in degrees about the upright axis. Set before the first layout is shown. */
    var figureYawDegrees = 0f

    init {
        root.addChild(sway)
        buildShell()
        buildFigure()
    }

    fun isGrabTarget(entity: Entity): Boolean = entity.id in grabTargets

    /** Removes the drawn room and frees its materials. The view cannot be used afterwards. */
    fun destroy() {
        root.destroy()
        materials.values.forEach { it.close() }
        materials.clear()
        items.clear()
        grabTargets.clear()
        furniture = null
        shown = null
    }

    /** Draws the furniture of [layout]. Redraws only when the furniture itself changed. */
    fun showLayout(layout: RoomLayout) {
        if (layout.items == shown) {
            sync(layout.items.associate { it.id to it.startPose })
            return
        }
        shown = layout.items
        furniture?.let {
            sway.removeChild(it)
            it.destroy()
        }
        items.clear()
        val group = Entity().apply { setName("furniture") }
        for (item in layout.items) {
            val holder = Entity().apply { setName("item-${item.id}") }
            for (part in item.parts) holder.addChild(block(part.size, part.offset, part.surface))
            place(holder, item.startPose)
            group.addChild(holder)
            items[item.id] = holder
            item.strapStop?.let { stop ->
                // Two straps drawn from the nearer side wall to where the top of the piece is held.
                val onRightWall = item.centre.x > 0f
                val length = if (onRightWall) Room.HALF_WIDTH - stop.max.x else stop.min.x + Room.HALF_WIDTH
                val middleX = if (onRightWall) Room.HALF_WIDTH - length / 2f else -Room.HALF_WIDTH + length / 2f
                for (z in listOf(item.centre.z - 0.25f, item.centre.z + 0.25f)) {
                    group.addChild(block(Vec3(length, 0.03f, 0.06f), Vec3(middleX, item.size.y + 0.02f, z), Surface.STRAP))
                }
            }
        }
        place(figure, Pose(layout.personFloorPosition, Rot.aboutY(figureYawDegrees)))
        sway.addChild(group)
        furniture = group
    }

    fun sync(poses: Map<String, Pose>) {
        for ((id, pose) in poses) items[id]?.let { place(it, pose) }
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

    private fun buildShell() {
        val w = Room.WIDTH
        val d = Room.DEPTH
        val h = Room.HEIGHT
        val t = WALL
        grabbable(Vec3(w + 2 * t, t, d + t), Vec3(0f, -t / 2f, -t / 2f), Surface.FLOOR)
        grabbable(Vec3(t, h, d + t), Vec3(-Room.HALF_WIDTH - t / 2f, h / 2f, -t / 2f), Surface.WALL)
        grabbable(Vec3(t, h, d + t), Vec3(Room.HALF_WIDTH + t / 2f, h / 2f, -t / 2f), Surface.WALL)

        // Back wall in three pieces around the door opening.
        val backZ = -Room.HALF_DEPTH - t / 2f
        val leftWidth = Room.DOOR_MIN_X + Room.HALF_WIDTH
        val rightWidth = Room.HALF_WIDTH - Room.DOOR_MAX_X
        val doorWidth = Room.DOOR_MAX_X - Room.DOOR_MIN_X
        val doorMiddle = (Room.DOOR_MIN_X + Room.DOOR_MAX_X) / 2f
        grabbable(Vec3(leftWidth, h, t), Vec3(-Room.HALF_WIDTH + leftWidth / 2f, h / 2f, backZ), Surface.WALL)
        grabbable(Vec3(rightWidth, h, t), Vec3(Room.HALF_WIDTH - rightWidth / 2f, h / 2f, backZ), Surface.WALL)
        sway.addChild(block(Vec3(doorWidth, h - Room.DOOR_HEIGHT, t), Vec3(doorMiddle, (h + Room.DOOR_HEIGHT) / 2f, backZ), Surface.WALL))

        // The way out: a mat on the floor in front of the door opening.
        sway.addChild(block(Vec3(doorWidth - 0.1f, 0.01f, 0.9f), Vec3(doorMiddle, 0.005f, -Room.HALF_DEPTH + 0.5f), Surface.WAY_OUT))
    }

    /** A kneeling figure with no face: body, head, one arm over the head, one hand on the desk. */
    private fun buildFigure() {
        figure.addChild(block(Vec3(0.34f, 0.34f, 0.44f), Vec3(0f, 0.2f, 0f), Surface.PERSON))
        val head = ModelEntity(MeshResource.createSphere(0.1f), material(Surface.PERSON))
        head.components[TransformComponent::class.java]?.setPosition(Vector3(0f, 0.42f, -0.2f))
        figure.addChild(head)
        figure.addChild(block(Vec3(0.3f, 0.07f, 0.12f), Vec3(-0.02f, 0.53f, -0.2f), Surface.PERSON))
        figure.addChild(block(Vec3(0.42f, 0.07f, 0.07f), Vec3(0.36f, 0.36f, -0.1f), Surface.PERSON))
        figure.components.set(
            CollisionComponent(
                collisionShape = listOf(
                    ShapeResource.createBox(Vector3(0.6f, 0.62f, 0.5f)).offsetByTranslation(Vector3(0f, 0.31f, -0.05f))
                ),
                physicsMaterial = PhysicsMaterialResource(0.5f, 0.5f, 0f),
            )
        )
        figure.components.set(InteractableComponent())
        figure.components.set(HoverEffectComponent())
        sway.addChild(figure)
    }

    /** A wall or floor block that the hand can take hold of. */
    private fun grabbable(size: Vec3, centre: Vec3, surface: Surface) {
        val entity = block(size, centre, surface)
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

    private fun block(size: Vec3, centre: Vec3, surface: Surface): ModelEntity {
        val entity = ModelEntity(MeshResource.createBox(Vector3(size.x, size.y, size.z), 0f), material(surface))
        entity.components[TransformComponent::class.java]?.setPosition(Vector3(centre.x, centre.y, centre.z))
        return entity
    }

    /** One material per surface, kept for the life of the app so redrawn furniture can share it. */
    private fun material(surface: Surface): PhysicallyBasedMaterial =
        materials.getOrPut(surface) {
            val colour = Palette.colourOf(surface)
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
    }
}
