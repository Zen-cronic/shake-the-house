package com.kaungzinhein.shakethehouse.view

import android.util.Log
import com.kaungzinhein.shakethehouse.model.ArtGroup
import com.kaungzinhein.shakethehouse.model.ArtMeshes
import com.kaungzinhein.shakethehouse.model.ContactShadow
import com.kaungzinhein.shakethehouse.model.DrawnBox
import com.kaungzinhein.shakethehouse.model.Glb
import com.kaungzinhein.shakethehouse.model.Item
import com.kaungzinhein.shakethehouse.model.MarkingState
import com.kaungzinhein.shakethehouse.model.ModelColours
import com.kaungzinhein.shakethehouse.model.Outcome
import com.kaungzinhein.shakethehouse.model.Pose
import com.kaungzinhein.shakethehouse.model.Room
import com.kaungzinhein.shakethehouse.model.RoomArt
import com.kaungzinhein.shakethehouse.model.RoomLayout
import com.kaungzinhein.shakethehouse.model.RoomModels
import com.kaungzinhein.shakethehouse.model.Rot
import com.kaungzinhein.shakethehouse.model.SpilledBooks
import com.kaungzinhein.shakethehouse.model.StrapLayout
import com.kaungzinhein.shakethehouse.model.TintedMesh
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
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3

/** How the room is drawn: with its models, or as the plain boxes of the art data. */
enum class DrawStyle { MODELS, BOXES }

/**
 * The room as the person sees it, under one root, so the same model can sit on a table at one
 * tenth size or stand around the viewer at life size. What it draws comes from the art files. It
 * only copies positions from the physics room. Nothing here is simulated.
 *
 * [openModel] hands over the bytes of a model file by its name. Without it, and for any piece
 * whose file cannot be read, the room is drawn as plain boxes. With [keepBoxes] the boxes are
 * built as well as the models, so [show] can change from one to the other while the app runs.
 */
class RoomView(
    private val openModel: ((String) -> ByteArray)? = null,
    private val keepBoxes: Boolean = false,
    startStyle: DrawStyle = DrawStyle.MODELS,
) {
    /** Carries the placement and the scale. */
    val root: Entity = Entity().apply { setName("room-view") }

    /** The plain figure sheltering under the desk. Touching it opens the life-size view. */
    val figure: Entity = Entity().apply { setName("person") }

    private val sway: Entity = Entity().apply { setName("room-sway") }
    private val items = LinkedHashMap<String, Entity>()
    private val grabTargets = HashSet<Long>()
    private val materials = HashMap<String, UnlitMaterial>()
    private val shadowMaterials = ArrayList<UnlitMaterial>()
    private val meshes = ArrayList<MeshResource>()
    private val straps = ArrayList<Strap>()
    private val trialStraps = HashMap<String, Entity>()
    private val markings = HashMap<MarkingState, Entity>()
    private var markingOnShow: Entity? = null
    private var shown: RoomLayout? = null

    /** What is drawn in one style only: the models and what goes with them, and the boxes they stand in for. */
    private val onlyAsModels = ArrayList<Entity>()
    private val onlyAsBoxes = ArrayList<Entity>()
    private val shadows = ArrayList<Shadow>()
    private var books: Books? = null
    private var modelTriangles = 0
    private var modelFiles = 0

    /** The style on show. A piece with no model is boxes in both. */
    var style: DrawStyle = startStyle
        private set

    /** Which way the figure faces, in degrees about the upright axis. Set before the first layout is shown. */
    var figureYawDegrees = 0f

    /** A strap as drawn: what stays on the wall, what rides on the furniture, and the run between the two. */
    private class Strap(val group: ArtGroup, val layout: StrapLayout, val onWall: Entity, val onFurniture: Entity, val run: Entity)

    /** The soft shadow on the floor under one piece. [strength] is what its material was last given. */
    private class Shadow(val item: Item, val index: Int, val card: Entity, val material: UnlitMaterial, var strength: Float = -1f)

    /** The loose books that lie beside the shelf once it is down. */
    private class Books(val shelf: Item, val entity: Entity)

    init {
        root.addChild(sway)
        buildShell()
        buildFigure()
    }

    /** Changes between the models and the plain boxes. Only a view built with both can do it. */
    fun show(next: DrawStyle) {
        style = next
        for (entity in onlyAsModels) if (entity.enabled != (next == DrawStyle.MODELS)) entity.enabled = next == DrawStyle.MODELS
        for (entity in onlyAsBoxes) if (entity.enabled != (next == DrawStyle.BOXES)) entity.enabled = next == DrawStyle.BOXES
    }

    /** What the models on show come to, for the log. */
    fun modelSummary(): String = "{\"files\":$modelFiles,\"triangles\":$modelTriangles,\"meshes\":${meshes.size},\"style\":\"${style.name.lowercase()}\"}"

    fun isGrabTarget(entity: Entity): Boolean = entity.id in grabTargets

    /** Removes the drawn room and frees what it was drawn with. The view cannot be used afterwards. */
    fun destroy() {
        root.destroy()
        materials.values.forEach { it.close() }
        materials.clear()
        shadowMaterials.forEach { it.close() }
        shadowMaterials.clear()
        meshes.forEach { it.close() }
        meshes.clear()
        items.clear()
        straps.clear()
        markings.clear()
        grabTargets.clear()
        onlyAsModels.clear()
        onlyAsBoxes.clear()
        shadows.clear()
        books = null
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
        for (shadow in shadows) poses[shadow.item.id]?.let { lay(shadow, it) }
        books?.let { loose ->
            val on = poses[loose.shelf.id]?.let { SpilledBooks.shown(loose.shelf, it) } ?: return@let
            if (loose.entity.enabled != on) loose.entity.enabled = on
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
        hang(sway, RoomModels.SHELL, "room-shell") {
            RoomArt.fixedFittings.flatMap { group ->
                RoomArt.placed(RoomArt.boxes(group), Pose(group.origin, Rot.aboutY(group.yawDegrees)))
            }
        }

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
        hang(figure, RoomModels.FIGURE, "person-shape") { RoomArt.fitting(RoomArt.PERSON)?.let { RoomArt.boxes(it) } ?: emptyList() }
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
            val holder = Entity().apply { setName("item-${item.id}") }
            hang(holder, RoomModels.of(item)?.id, "item-${item.id}-boxes") {
                val art = RoomArt.body(item.id)
                if (art != null && item.parts.isEmpty()) {
                    RoomArt.boxes(art)
                } else {
                    item.parts.map { DrawnBox(item.id, it.offset, it.size, Rot.IDENTITY, 0f, it.colour) }
                }
            }
            group.addChild(holder)
            items[item.id] = holder
            if (item.parts.isNotEmpty()) trialStraps[item.id] = trialStrap(item).also { group.addChild(it) }
        }
        sway.addChild(group)
        buildShadows(layout)
        buildBooks(layout)
        for (art in RoomArt.straps) {
            val item = layout.items.firstOrNull { it.id == art.target } ?: continue
            if (item.parts.isNotEmpty()) continue
            buildStrap(art, item)
        }
    }

    /**
     * Hangs what draws a piece on [holder]: its model when it has one that can be read, and its
     * plain boxes when it has none, or when both are kept so that one can be compared with the other.
     */
    private fun hang(holder: Entity, modelId: String?, name: String, boxes: () -> List<DrawnBox>) {
        val model = modelId?.let { model(it) }
        if (model != null) {
            model.enabled = style == DrawStyle.MODELS
            holder.addChild(model)
            onlyAsModels.add(model)
        }
        if (model == null || keepBoxes) {
            val plain = drawn(name, boxes())
            holder.addChild(plain)
            if (model != null) {
                plain.enabled = style == DrawStyle.BOXES
                onlyAsBoxes.add(plain)
            }
        }
    }

    /** The parts of the model called [id], one for each palette colour its triangles were handed to. Null when it cannot be read. */
    private fun tinted(id: String): List<TintedMesh>? {
        val open = openModel ?: return null
        val file = RoomModels.file(id) ?: return null
        return try {
            val mesh = Glb.read(open(file.file))
            modelFiles++
            modelTriangles += mesh.triangles
            ModelColours.split(mesh, Palette.lights)
        } catch (e: Exception) {
            Log.w(TAG, "The model ${file.file} could not be read, so plain boxes are drawn in its place", e)
            null
        }
    }

    /**
     * One entity that draws the model called [id], or null when it cannot be read. The colour of
     * every corner comes from the file. No shade is added here.
     */
    private fun model(id: String): Entity? {
        val parts = tinted(id) ?: return null
        val holder = Entity().apply { setName("model-$id") }
        for (part in parts) holder.addChild(ModelEntity(mesh("model-$id-${part.colour}", part), material(part.colour)))
        return holder
    }

    private fun mesh(name: String, part: TintedMesh): MeshResource {
        val count = part.vertices
        val positions = ArrayList<Vector3>(count)
        val normals = ArrayList<Vector3>(count)
        val shares = ArrayList<Color4>(count)
        for (i in 0 until count) {
            positions.add(Vector3(part.positions[3 * i], part.positions[3 * i + 1], part.positions[3 * i + 2]))
            normals.add(Vector3(part.normals[3 * i], part.normals[3 * i + 1], part.normals[3 * i + 2]))
            shares.add(Color4(part.shares[4 * i], part.shares[4 * i + 1], part.shares[4 * i + 2], part.shares[4 * i + 3]))
        }
        val model = MeshModel(positions = positions, triangleIndices = part.indices.toList(), normals = normals, colors = shares)
        return MeshResource.createWithMeshModel(model, name = name).also { meshes.add(it) }
    }

    /** One soft shadow for every piece that can move, all from the one shadow model. */
    private fun buildShadows(layout: RoomLayout) {
        val part = tinted(RoomModels.SHADOW)?.singleOrNull() ?: return
        val mesh = mesh("model-${RoomModels.SHADOW}", part)
        val colour = Palette.colourOf(part.colour)
        val group = Entity().apply { setName("shadows") }
        group.enabled = style == DrawStyle.MODELS
        onlyAsModels.add(group)
        for (item in layout.items) {
            if (!ContactShadow.casts(item)) continue
            // The shadow is see-through and leaves the depth of what lies under it alone.
            val material = UnlitMaterial.create(BlendingMode.TRANSPARENT).apply {
                setBaseColor(Color4(colour.r, colour.g, colour.b, 1f))
                setApplyToneMapping(false)
                setDepthWrite(false)
                toGlobal()
            }
            shadowMaterials.add(material)
            val card = ModelEntity(mesh, material).apply { setName("shadow-${item.id}") }
            group.addChild(card)
            shadows.add(Shadow(item, shadows.size, card, material))
        }
        sway.addChild(group)
    }

    /** Puts the shadow of a piece under it for [pose], as strong as the piece is close to resting on the floor. */
    private fun lay(shadow: Shadow, pose: Pose) {
        val card = ContactShadow.card(shadow.item, pose, shadow.index)
        val on = card.strength > SHADOW_LEAST
        if (shadow.card.enabled != on) shadow.card.enabled = on
        if (!on) return
        shadow.card.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(card.centre.x, card.centre.y, card.centre.z))
            quaternion = Quat(card.turn.x, card.turn.y, card.turn.z, card.turn.w)
            setScaleVector(Vector3(card.sizeX, 1f, card.sizeZ))
        }
        if (kotlin.math.abs(card.strength - shadow.strength) > SHADOW_LEAST) {
            shadow.material.setOpacity(card.strength)
            shadow.strength = card.strength
        }
    }

    /** The loose books ride on the shelf, at the middle of its top front edge, and are drawn once it lies on its front. */
    private fun buildBooks(layout: RoomLayout) {
        val shelf = layout.items.firstOrNull { it.id == Room.SHELF } ?: return
        val holder = items[shelf.id] ?: return
        if (RoomModels.of(shelf) == null) return
        val loose = model(RoomModels.BOOKS) ?: return
        val anchor = SpilledBooks.anchor
        loose.components[TransformComponent::class.java]?.setPosition(Vector3(anchor.x, anchor.y, anchor.z))
        loose.enabled = false
        val inStyle = Entity().apply { setName("books") }
        inStyle.enabled = style == DrawStyle.MODELS
        onlyAsModels.add(inStyle)
        inStyle.addChild(loose)
        holder.addChild(inStyle)
        books = Books(shelf, loose)
    }

    private fun buildStrap(art: ArtGroup, item: Item) {
        val holder = items[item.id] ?: return
        // Worked out, and refused if the data is wrong, before anything is made to draw it.
        val layout = RoomArt.strapLayout(art, item)
        val onWall = drawn("${art.id}-wall", layout.wall)
        val onFurniture = drawn("${art.id}-furniture", layout.furniture)
        val run = drawn("${art.id}-run", listOf(layout.run))
        sway.addChild(onWall)
        holder.addChild(onFurniture)
        sway.addChild(run)
        straps.add(Strap(art, layout, onWall, onFurniture, run))
    }

    /** Draws the run of a strap from its place on the wall to where its other end now is on the furniture. */
    private fun stretch(strap: Strap, pose: Pose) {
        val run = RoomArt.strapRun(strap.layout, pose) ?: return
        strap.run.components[TransformComponent::class.java]?.apply {
            setPosition(Vector3(run.middle.x, run.middle.y, run.middle.z))
            quaternion = Quat(run.turn.x, run.turn.y, run.turn.z, run.turn.w)
            setScaleVector(Vector3(run.stretch, 1f, 1f))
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

    /**
     * One entity that draws [boxes]: all the boxes of one colour are one mesh. Each face carries
     * its own shade in the mesh, so one material serves every face of a colour.
     */
    private fun drawn(name: String, boxes: List<DrawnBox>): Entity {
        val holder = Entity().apply { setName(name) }
        for ((colour, sameColour) in boxes.groupBy { it.colour }) {
            val triangles = ArtMeshes.of(sameColour)
            val count = triangles.positions.size / 3
            val positions = ArrayList<Vector3>(count)
            val normals = ArrayList<Vector3>(count)
            val shades = ArrayList<Color4>(count)
            for (i in 0 until count) {
                val normal = Vec3(triangles.normals[3 * i], triangles.normals[3 * i + 1], triangles.normals[3 * i + 2])
                positions.add(Vector3(triangles.positions[3 * i], triangles.positions[3 * i + 1], triangles.positions[3 * i + 2]))
                normals.add(Vector3(normal.x, normal.y, normal.z))
                val light = Palette.lightOf(Palette.shadeOf(normal))
                shades.add(Color4(light, light, light, 1f))
            }
            val model = MeshModel(positions = positions, triangleIndices = List(count) { it }, normals = normals, colors = shades)
            val mesh = MeshResource.createWithMeshModel(model, name = "$name-$colour")
            meshes.add(mesh)
            holder.addChild(ModelEntity(mesh, material(colour)))
        }
        return holder
    }

    /**
     * One opaque material for each palette colour, kept for the life of the view. It takes no
     * light from the place around it and is not tone mapped, so the colour on screen is the
     * palette colour times the face's shade.
     */
    private fun material(name: String): UnlitMaterial =
        materials.getOrPut(name) {
            val colour = Palette.colourOf(name)
            UnlitMaterial.create(BlendingMode.OPAQUE).apply {
                setBaseColor(Color4(colour.r, colour.g, colour.b, 1f))
                setApplyToneMapping(false)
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
        private const val TAG = "RoomView"
        private const val WALL = 0.08f

        /** A shadow weaker than this is not drawn, and a change smaller than this is not passed on. */
        private const val SHADOW_LEAST = 0.004f

        /** The palette colour of the plain bars that stand in for a strap on a piece on trial. */
        private const val TRIAL_STRAP = "tape"
    }
}
