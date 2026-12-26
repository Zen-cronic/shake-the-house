package com.kaungzinhein.shakethehouse.sim

import com.kaungzinhein.shakethehouse.model.Item
import com.kaungzinhein.shakethehouse.model.Pose
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomLayout
import com.kaungzinhein.shakethehouse.model.Rot
import com.kaungzinhein.shakethehouse.model.Vec3
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.PhysicsForceComponent
import com.pico.spatial.core.ecs.PhysicsVelocityComponent
import com.pico.spatial.core.ecs.PhysicsWorldComponent
import com.pico.spatial.core.ecs.RigidBodyComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.simulation.CollisionFilter
import com.pico.spatial.core.ecs.simulation.CollisionInfoDetailLevel
import com.pico.spatial.core.ecs.simulation.CollisionResponseMode
import com.pico.spatial.core.ecs.simulation.MassProperties
import com.pico.spatial.core.ecs.simulation.RigidBodyMode
import com.pico.spatial.core.ecs.simulation.SimulationClock
import com.pico.spatial.core.ecs.simulation.SolverIterations
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

/**
 * The room as the physics engine sees it: life size, never drawn, in its own physics world.
 *
 * Two choices here are what make a replayed shake repeatable:
 *
 * 1. The room itself stays still. The shake reaches the furniture as a sideways push on each
 *    piece, equal to its mass times the floor's acceleration and pointing the other way, which is
 *    the same physics as moving the floor under it. No moving floor has to stay in step with the
 *    display's frame rate.
 * 2. The physics clock takes at most one fixed step per drawn frame (largest step = fixed step),
 *    and a counter body tells us exactly how many steps have run. The push is looked up by step
 *    number, so a slow frame slows the scene down instead of changing what happens in it.
 */
class RoomSim(private val anchor: Entity) {
    private class Body(val item: Item, val entity: Entity)

    private var world: Entity? = null
    private var counter: Entity? = null
    private val bodies = LinkedHashMap<String, Body>()
    private var lastCounterZ = 0f
    private var appliedAcceleration: Vec3? = null

    /** True once a piece could not be read back from the engine. A run that sees this does not count. */
    var lostAPiece = false
        private set

    /** Steps the physics engine has run since [build]. */
    var steps = 0
        private set

    /**
     * Throws the current physics world away and builds a new one from [layout]. Putting the pieces
     * back in a used world was tried and left runs up to 22 cm apart, so every run gets a new world.
     */
    fun build(layout: RoomLayout) {
        destroy()
        val root = Entity().apply { setName("room-physics") }
        root.components.set(
            PhysicsWorldComponent(
                gravity = Vector3(0f, -GRAVITY, 0f),
                solverIterations = SolverIterations(POSITION_ITERATIONS, VELOCITY_ITERATIONS),
                simulationClock = SimulationClock(stepSeconds, stepSeconds, 1f),
            )
        )
        addShell(root)
        for (item in layout.items) {
            val entity = Entity().apply { setName("body-${item.id}") }
            place(entity, item.startPose)
            entity.components.set(collider(item.size))
            if (!item.anchored) entity.components.set(rigidBody(item))
            root.addChild(entity)
            bodies[item.id] = Body(item, entity)
            item.strapStop?.let { stop ->
                slab(root, "strap-${item.id}", stop.halfSize * 2f, stop.centre)
            }
        }
        counter = Entity().apply {
            setName("step-counter")
            components[TransformComponent::class.java]?.setPosition(Vector3(COUNTER_X, COUNTER_Y, 0f))
            components.set(collider(Vec3(0.1f, 0.1f, 0.1f)))
            components.set(
                RigidBodyComponent().apply {
                    massProperties = MassProperties.generateByShapesAndMass(listOf(box(Vec3(0.1f, 0.1f, 0.1f))), 1f)
                    rigidBodyMode = RigidBodyMode.DYNAMIC
                    isAffectedByGravity = false
                    linearDamping = 0f
                    angularDamping = 0f
                }
            )
            components.set(PhysicsVelocityComponent(Vector3(0f, 0f, COUNTER_SPEED), Vector3.ZERO))
            root.addChild(this)
        }
        anchor.addChild(root)
        world = root
        steps = 0
        lastCounterZ = 0f
        appliedAcceleration = null
        lostAPiece = false
    }

    private fun rigidBody(item: Item) =
        RigidBodyComponent().apply {
            massProperties = MassProperties.generateByShapesAndMass(listOf(box(item.size)), item.massKg).apply {
                // A loaded piece carries its weight off the middle of its box. The spread of the
                // weight around that point is left as the even box's.
                val offset = item.massCentreOffset
                if (offset != Vec3.ZERO) centerOfMass = Vector3(offset.x, offset.y, offset.z)
            }
            rigidBodyMode = RigidBodyMode.DYNAMIC
            isAffectedByGravity = true
            angularDamping = ANGULAR_DAMPING
        }

    fun destroy() {
        world?.let {
            anchor.removeChild(it)
            it.destroy()
        }
        world = null
        counter = null
        bodies.clear()
    }

    /** Reads the counter body. Call once per frame. Returns how many steps ran since the last call. */
    fun pollSteps(): Int {
        val z = counter?.components?.get(TransformComponent::class.java)?.position?.z ?: return 0
        // A reading that is not a number counts as no step, and the caller's stall check ends the run.
        if (!z.isFinite()) return 0
        val delta = Math.round((z - lastCounterZ) / (COUNTER_SPEED * stepSeconds))
        if (delta > 0) {
            lastCounterZ += delta * COUNTER_SPEED * stepSeconds
            steps += delta
        }
        return delta // below zero means the counter went backwards, which the caller treats as a failed run
    }

    /**
     * Pushes every free piece as if the floor had this acceleration, until the next call.
     * The engine reads a force in the piece's own frame (checked with a lamp turned a quarter turn,
     * which then moved the same way as the unturned one), so the push is turned into that frame
     * from the piece's current rotation. Call it again after every step while the floor moves.
     */
    fun setFloorAcceleration(acceleration: Vec3) {
        val still = acceleration == Vec3.ZERO
        if (still && appliedAcceleration == Vec3.ZERO) return
        appliedAcceleration = acceleration
        for (body in bodies.values) {
            if (body.item.anchored) continue
            val push = acceleration * -body.item.massKg
            val local = if (still) push else pose(body.entity, body.item).rotation.inverse().rotate(push)
            body.entity.components.set(PhysicsForceComponent(Vector3(local.x, local.y, local.z), Vector3.ZERO))
        }
    }

    /** How far the counter body has really travelled, to check that every step had the same length. */
    fun counterTravel(): Float = counter?.components?.get(TransformComponent::class.java)?.position?.z ?: 0f

    fun poses(): Map<String, Pose> = bodies.mapValues { (_, body) -> pose(body.entity, body.item) }

    private fun pose(entity: Entity, item: Item): Pose {
        val t = entity.components[TransformComponent::class.java]
        val p = t?.position
        val q = t?.quaternion
        val readable = p != null && q != null &&
            listOf(p.x, p.y, p.z, q.x, q.y, q.z, q.w).all { it.isFinite() }
        if (!readable) {
            lostAPiece = true
            return item.startPose
        }
        return Pose(Vec3(p!!.x, p.y, p.z), Rot(q!!.x, q.y, q.z, q.w))
    }

    private fun place(entity: Entity, pose: Pose) {
        entity.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(pose.position.x, pose.position.y, pose.position.z))
            quaternion = Quat(pose.rotation.x, pose.rotation.y, pose.rotation.z, pose.rotation.w)
        }
    }

    /** Floor, ceiling and four walls as thick slabs just outside the room. */
    private fun addShell(root: Entity) {
        val t = SHELL_THICKNESS
        val w = Room.WIDTH + 2 * t
        val d = Room.DEPTH + 2 * t
        slab(root, "floor", Vec3(w, t, d), Vec3(0f, -t / 2f, 0f))
        slab(root, "ceiling", Vec3(w, t, d), Vec3(0f, Room.HEIGHT + t / 2f, 0f))
        slab(root, "wall-left", Vec3(t, Room.HEIGHT, d), Vec3(-Room.HALF_WIDTH - t / 2f, Room.HEIGHT / 2f, 0f))
        slab(root, "wall-right", Vec3(t, Room.HEIGHT, d), Vec3(Room.HALF_WIDTH + t / 2f, Room.HEIGHT / 2f, 0f))
        slab(root, "wall-back", Vec3(w, Room.HEIGHT, t), Vec3(0f, Room.HEIGHT / 2f, -Room.HALF_DEPTH - t / 2f))
        slab(root, "wall-front", Vec3(w, Room.HEIGHT, t), Vec3(0f, Room.HEIGHT / 2f, Room.HALF_DEPTH + t / 2f))
    }

    private fun slab(root: Entity, name: String, size: Vec3, centre: Vec3) {
        val entity = Entity().apply { setName(name) }
        entity.components[TransformComponent::class.java]?.setPosition(Vector3(centre.x, centre.y, centre.z))
        entity.components.set(collider(size))
        root.addChild(entity)
    }

    private fun box(size: Vec3) = ShapeResource.createBox(Vector3(size.x, size.y, size.z))

    private fun collider(size: Vec3) =
        CollisionComponent(
            collisionShape = listOf(box(size)),
            physicsMaterial = PhysicsMaterialResource(staticFriction, dynamicFriction, 0f),
            collisionResponseMode = CollisionResponseMode.COLLIDER_FULL,
            collisionFilter = CollisionFilter.COLLISION_FILTER_DEFAULT,
            collisionInfoDetailLevel = CollisionInfoDetailLevel.BRIEF,
        )

    companion object {
        /** Length of one physics step. Debug builds can change it before the first room is built. */
        const val DEFAULT_STEPS_PER_SECOND = 60f
        var stepSeconds = 1f / DEFAULT_STEPS_PER_SECOND
        const val GRAVITY = 9.81f
        /** Grip between furniture and floor. Debug builds can change it before a room is built. */
        const val DEFAULT_STATIC_FRICTION = 0.4f
        const val DEFAULT_DYNAMIC_FRICTION = 0.35f
        var staticFriction = DEFAULT_STATIC_FRICTION
        var dynamicFriction = DEFAULT_DYNAMIC_FRICTION
        private const val POSITION_ITERATIONS = 8
        private const val VELOCITY_ITERATIONS = 2
        private const val ANGULAR_DAMPING = 0.05f
        private const val SHELL_THICKNESS = 0.5f
        private const val COUNTER_SPEED = 1f
        private const val COUNTER_X = 60f
        private const val COUNTER_Y = 30f
    }
}
