package com.kaungzinhein.shakethehouse.model

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min

/** One model file, as art/models/manifest.json lists it. */
data class ModelFile(
    val id: String,
    val file: String,
    val kind: String,
    val triangles: Int,
    val vertices: Int,
    /** The collision box the model was built around, for a piece of furniture. */
    val collisionSize: Vec3? = null,
    /** Where the model hangs on the shelf, in the shelf's own directions, for the spilled books. */
    val anchorInShelf: Vec3? = null,
)

/**
 * Which model draws what. The models are for drawing only: a piece of furniture still collides
 * as the one box in [Room], and its model hangs on that box's middle. The list of files comes
 * from the generated [RoomModelData], which the build writes from the manifest.
 */
object RoomModels {
    /** The folder the build packs the model files into. */
    const val FOLDER = "models"

    const val SHELL = "room-shell"
    const val FIGURE = "figure"
    const val BOOKS = "books-spilled"
    const val SHADOW = "contact-shadow"
    private const val BODY = "body"

    fun file(id: String): ModelFile? = RoomModelData.files.firstOrNull { it.id == id }

    /**
     * The model that draws [item], or null when it has none and stays plain blocks. A piece on
     * trial carries blocks of its own and is some other size, so no model fits it.
     */
    fun of(item: Item): ModelFile? {
        if (item.parts.isNotEmpty()) return null
        val model = file(item.id)?.takeIf { it.kind == BODY } ?: return null
        val built = model.collisionSize ?: return null
        val same = abs(built.x - item.size.x) < 0.001f && abs(built.y - item.size.y) < 0.001f && abs(built.z - item.size.z) < 0.001f
        return if (same) model else null
    }
}

/**
 * The loose books beside the fallen shelf. They are a drawing and nothing else: they are not in
 * the physics room and no result counts them. Standing, the shelf's own model shows its books in
 * place, so the loose ones are drawn only while the shelf lies on its front on the floor.
 */
object SpilledBooks {
    private const val FRONT_DOWN_DEGREES = 10f
    private const val FLOOR_REACH = 0.03f

    /** Where the books hang on the shelf: the middle of its top front edge. */
    val anchor: Vec3 get() = RoomModels.file(RoomModels.BOOKS)?.anchorInShelf ?: Vec3.ZERO

    fun shown(shelf: Item, pose: Pose): Boolean {
        val front = Vec3(if (anchor.x < 0f) -1f else 1f, 0f, 0f)
        val facing = pose.rotation.rotate(front)
        val frontDown = -facing.y >= cos(Math.toRadians(FRONT_DOWN_DEGREES.toDouble())).toFloat()
        val onTheFloor = abs(pose.position.y - shelf.size.x / 2f) <= FLOOR_REACH
        return frontDown && onTheFloor
    }
}

/**
 * A soft shadow lying on the floor under a piece: where its middle is, how it is turned about the
 * upright axis, how long its two sides are, and how strong it is drawn, from 0 (not at all) to 1.
 */
data class ShadowCard(val centre: Vec3, val turn: Rot, val sizeX: Float, val sizeZ: Float, val strength: Float)

/**
 * Says where the shadow under a piece goes, so furniture reads as standing on the floor. A piece
 * resting flat on the floor has its full shadow under whichever face it rests on. The shadow
 * goes as the piece tips, and weakens the higher the piece is held off the floor: at the height
 * of the bed it is half as strong.
 */
object ContactShadow {
    /** The shadow reaches this much wider than the piece, where it fades to nothing. */
    const val SPREAD = 1.25f

    /** Height above the floor: over the floor markings. Each shadow lies a little higher than the last, so two never share a height. */
    const val HEIGHT = 0.012f
    const val HEIGHT_STEP = 0.0005f

    /** A piece leaning less than this is at rest, and one leaning more than [GONE_DEGREES] has no shadow. */
    const val FLAT_DEGREES = 4f
    const val GONE_DEGREES = 15f

    /** A piece held this far off the floor has no shadow. */
    const val GONE_LIFT = 0.8f

    /** The desk is fixed and the room's own model is already darker under it. */
    fun casts(item: Item): Boolean = !item.anchored

    fun card(item: Item, pose: Pose, index: Int = 0): ShadowCard {
        val half = item.halfSize
        val halves = floatArrayOf(half.x, half.y, half.z)
        val axes = arrayOf(
            pose.rotation.rotate(Vec3(1f, 0f, 0f)),
            pose.rotation.rotate(Vec3(0f, 1f, 0f)),
            pose.rotation.rotate(Vec3(0f, 0f, 1f)),
        )
        // The face the piece rests on is square to whichever of its own directions is most upright.
        var upright = 0
        for (k in 1..2) if (abs(axes[k].y) > abs(axes[upright].y)) upright = k
        val lean = Math.toDegrees(acos(min(1f, abs(axes[upright].y)).toDouble())).toFloat()
        val lowest = pose.position.y - (0..2).sumOf { (abs(axes[it].y) * halves[it]).toDouble() }.toFloat()
        val flat = 1f - smooth((lean - FLAT_DEGREES) / (GONE_DEGREES - FLAT_DEGREES))
        val near = 1f - (lowest / GONE_LIFT).coerceIn(0f, 1f)

        val across = (0..2).filter { it != upright }
        val along = axes[across[0]]
        // Turning about the upright axis by t takes the x direction to (cos t, 0, -sin t).
        val turn = Math.toDegrees(atan2(-along.z.toDouble(), along.x.toDouble())).toFloat()
        return ShadowCard(
            centre = Vec3(pose.position.x, HEIGHT + index * HEIGHT_STEP, pose.position.z),
            turn = Rot.aboutY(turn),
            sizeX = 2f * halves[across[0]] * SPREAD,
            sizeZ = 2f * halves[across[1]] * SPREAD,
            strength = (flat * near).coerceIn(0f, 1f),
        )
    }

    private fun smooth(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}

/**
 * Part of a model, drawn with the material of one palette colour. [shares] holds four numbers a
 * corner: how much of that colour's red, green and blue light the corner keeps, and how solid it is.
 */
class TintedMesh(
    val colour: String,
    val positions: FloatArray,
    val normals: FloatArray,
    val shares: FloatArray,
    val indices: IntArray,
) {
    val vertices get() = positions.size / 3
    val triangles get() = indices.size / 3
}

/**
 * Makes a model ready to draw without changing a colour in it. A model file gives every corner
 * its finished colour, shading and all, as amounts of light. A mesh keeps a corner's colour in
 * few steps, too few for the dark colours, so each triangle is handed to the darkest palette
 * colour that is still at least as bright as all three of its corners, and each corner keeps the
 * share of that colour it needs. The material's colour times the share is the colour in the file.
 * No shade is worked out here: the only shading is the one stored in the file.
 */
object ModelColours {
    private const val SLACK = 1e-4f

    /** [palette] gives each colour as amounts of light. */
    fun split(mesh: GlbMesh, palette: Map<String, FloatArray>): List<TintedMesh> {
        require(palette.isNotEmpty()) { "The palette is empty" }
        val ladder = palette.entries.sortedBy { it.value[0] + it.value[1] + it.value[2] }
        fun holds(base: FloatArray, corner: Int): Boolean {
            for (k in 0..2) if (mesh.colours[corner * 4 + k] > base[k] * (1f + SLACK) + 1e-7f) return false
            return true
        }
        val byColour = LinkedHashMap<String, ArrayList<Int>>()
        for (t in 0 until mesh.triangles) {
            val a = mesh.indices[3 * t]
            val b = mesh.indices[3 * t + 1]
            val c = mesh.indices[3 * t + 2]
            val base = ladder.firstOrNull { holds(it.value, a) && holds(it.value, b) && holds(it.value, c) } ?: ladder.last()
            byColour.getOrPut(base.key) { ArrayList() }.apply { add(a); add(b); add(c) }
        }
        return byColour.map { (name, corners) ->
            val base = palette.getValue(name)
            val newIndex = HashMap<Int, Int>()
            val positions = ArrayList<Float>()
            val normals = ArrayList<Float>()
            val shares = ArrayList<Float>()
            val indices = IntArray(corners.size)
            for ((i, corner) in corners.withIndex()) {
                indices[i] = newIndex.getOrPut(corner) {
                    for (k in 0..2) positions.add(mesh.positions[corner * 3 + k])
                    for (k in 0..2) normals.add(mesh.normals[corner * 3 + k])
                    for (k in 0..2) {
                        val light = mesh.colours[corner * 4 + k]
                        shares.add(if (base[k] > 0f) (light / base[k]).coerceIn(0f, 1f) else 0f)
                    }
                    shares.add(mesh.colours[corner * 4 + 3].coerceIn(0f, 1f))
                    newIndex.size
                }
            }
            TintedMesh(name, positions.toFloatArray(), normals.toFloatArray(), shares.toFloatArray(), indices)
        }
    }
}
