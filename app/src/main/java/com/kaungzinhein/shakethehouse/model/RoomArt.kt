package com.kaungzinhein.shakethehouse.model

import kotlin.math.min

/** Values a drawn box takes in one state of a floor marking, in place of its usual ones. */
data class ArtChange(
    val offset: Vec3? = null,
    val size: Vec3? = null,
    val colour: String? = null,
    val settled: ArtChange? = null,
    val occupied: ArtChange? = null,
)

/**
 * One box of the drawn room, as the art data describes it. [offset] is from the middle of the
 * collision box for a piece of furniture, and from the group's own origin for anything else.
 * [colour] is the name of a palette colour.
 */
data class ArtPart(
    val name: String,
    val offset: Vec3,
    val size: Vec3,
    val colour: String,
    val rotateX: Float = 0f,
    val rotateY: Float = 0f,
    val rotateZ: Float = 0f,
    val bevel: Float? = null,
    /** Set to "occupied" on a stripe that is drawn only when something heavy lies in the marked place. */
    val show: String? = null,
    /** Names a place. The part is left out while something heavy lies there. */
    val hideWhenOccupied: String? = null,
    val settled: ArtChange? = null,
    val occupied: ArtChange? = null,
    val bedMoved: ArtChange? = null,
)

data class ArtGroup(
    val id: String,
    val parts: List<ArtPart>,
    val origin: Vec3 = Vec3.ZERO,
    val yawDegrees: Float = 0f,
    /** When the group is drawn: always when null, else "table", "shelfStrapped", "cupboardStrapped" or "bedMoved". */
    val show: String? = null,
    /** The piece of furniture a strap holds. */
    val target: String? = null,
    /** The counted place a floor marking belongs to. */
    val zone: String? = null,
    val boardEdges: Boolean = false,
    val tokens: List<String> = emptyList(),
    val bedMovedOrigin: Vec3? = null,
    val bedMovedYawDegrees: Float? = null,
)

/** What the floor markings have to show. */
data class MarkingState(
    val bedMoved: Boolean = false,
    /** The room on show is at rest after a shake, with a result. */
    val settled: Boolean = false,
    /** Places a heavy piece came to rest in, in that result. Empty until the room has settled. */
    val occupied: Set<Place> = emptySet(),
)

/** A box ready to draw, in the coordinates of whatever carries its group. */
data class DrawnBox(
    val name: String,
    val centre: Vec3,
    val size: Vec3,
    val rotation: Rot,
    val bevel: Float,
    val colour: String,
)

/** Which side of a strap a part belongs to. */
enum class StrapSide {
    /** Fixed to the wall. */
    WALL,
    /** The flat run from the wall to the furniture. It is drawn between the two as the furniture rocks. */
    RUN,
    /** Fixed to the furniture, and moves with it. */
    FURNITURE,
}

/**
 * A strap worked out for the piece it holds: what stays on the wall in room metres, what rides on
 * the furniture measured from the middle of that piece, and the run that is redrawn between the two.
 */
class StrapLayout(
    val wall: List<DrawnBox>,
    val furniture: List<DrawnBox>,
    /** The run as drawn at rest: lying along x, centred on its own middle. */
    val run: DrawnBox,
    /** The wall end of the run, in room metres. It never moves. */
    val wallEnd: Vec3,
    /** The other end of the run, from the middle of the piece it holds, in that piece's own directions. */
    val furnitureEnd: Vec3,
    val restLength: Float,
) {
    /** The way from the furniture to the wall along the run as it was drawn. */
    val towardsWall: Vec3 get() = if (wallEnd.x > 0f) Vec3(1f, 0f, 0f) else Vec3(-1f, 0f, 0f)
}

/** Where the run of a strap is drawn for one pose of its furniture: its middle, its turn and its stretch along x. */
class StrapRun(val middle: Vec3, val turn: Rot, val stretch: Float)

/**
 * Reads the art data into boxes to draw. Every size, place and colour comes from the generated
 * [RoomArtData], which the build writes from the two JSON files under art. Nothing here touches
 * the physics: the tested collision boxes stay in [Room].
 */
object RoomArt {
    const val SHOW_ON_TABLE = "table"
    const val SHOW_SHELF_STRAPPED = "shelfStrapped"
    const val SHOW_CUPBOARD_STRAPPED = "cupboardStrapped"
    const val SHOW_BED_MOVED = "bedMoved"
    private const val SHOW_OCCUPIED = "occupied"
    const val PERSON = "person"

    /** The one shape around the figure that takes a touch, from the figure's place on the floor. */
    val personTouchCentre = Vec3(0f, 0.31f, -0.05f)
    val personTouchSize = Vec3(0.6f, 0.62f, 0.5f)

    private val places = mapOf("sleep" to Place.SLEEP, "shelter" to Place.SHELTER, "wayOut" to Place.WAY_OUT)

    fun body(id: String): ArtGroup? = RoomArtData.bodies.firstOrNull { it.id == id }

    fun fitting(id: String): ArtGroup? = RoomArtData.fittings.firstOrNull { it.id == id }

    /** The fittings that never change: the shell of the room and what is fixed to it. */
    val fixedFittings: List<ArtGroup> get() = RoomArtData.fittings.filter { it.show == null && it.zone == null }

    /** The floor markings: one for each counted place, and the outline of the moved bed. */
    val markings: List<ArtGroup> get() = RoomArtData.fittings.filter { it.zone != null || it.show == SHOW_BED_MOVED }

    val straps: List<ArtGroup> get() = RoomArtData.fittings.filter { it.target != null }

    fun placeOf(name: String?): Place? = places[name]

    /** Whether a strap group is on show for these fixes. */
    fun strapShown(group: ArtGroup, fixes: Fixes): Boolean = when (group.show) {
        SHOW_SHELF_STRAPPED -> fixes.shelfStrapped
        SHOW_CUPBOARD_STRAPPED -> fixes.cupboardStrapped
        else -> false
    }

    fun strapSide(part: ArtPart): StrapSide = when {
        part.name == "top band" -> StrapSide.RUN
        "wall" in part.name || part.name == "lower bolt" || part.name == "upper bolt" -> StrapSide.WALL
        else -> StrapSide.FURNITURE
    }

    /**
     * Splits a strap for the piece of furniture it holds. A strap has exactly one run: anything else
     * is a mistake in the art data and is refused before anything is drawn.
     */
    fun strapLayout(art: ArtGroup, item: Item): StrapLayout {
        val inRoom = Pose(art.origin, Rot.aboutY(art.yawDegrees))
        val fromItem = item.startPose.rotation.inverse()
        fun side(side: StrapSide) = boxes(art.copy(parts = art.parts.filter { strapSide(it) == side }))
        val band = side(StrapSide.RUN).singleOrNull() ?: error("Strap ${art.id} needs exactly one run")
        val middle = inRoom.position + inRoom.rotation.rotate(band.centre)
        val alongWall = inRoom.rotation.rotate(Vec3(band.size.x / 2f, 0f, 0f))
        val ends = listOf(middle + alongWall, middle - alongWall).sortedBy { kotlin.math.abs(it.x) }
        return StrapLayout(
            wall = placed(side(StrapSide.WALL), inRoom),
            // What is fixed to the furniture is kept in the furniture's own coordinates.
            furniture = placed(side(StrapSide.FURNITURE), inRoom).map {
                it.copy(centre = fromItem.rotate(it.centre - item.centre), rotation = fromItem * it.rotation)
            },
            run = band.copy(centre = Vec3.ZERO),
            wallEnd = ends[1],
            furnitureEnd = fromItem.rotate(ends[0] - item.centre),
            restLength = band.size.x,
        )
    }

    /**
     * The run of a strap from its place on the wall to where its other end is with the furniture at
     * [pose]. The run was drawn lying along x. Pointing it from its far end to the wall keeps its top
     * face up. Null when the two ends meet.
     */
    fun strapRun(strap: StrapLayout, pose: Pose): StrapRun? {
        val to = pose.position + pose.rotation.rotate(strap.furnitureEnd)
        val along = to - strap.wallEnd
        val length = along.length()
        if (length < 1e-4f) return null
        return StrapRun(
            middle = (strap.wallEnd + to) * 0.5f,
            turn = Rot.between(strap.towardsWall, along * -1f),
            stretch = length / strap.restLength,
        )
    }

    /** Boards have a small cut edge, no larger than a fifth of their thinnest side. A part may name its own. */
    fun bevelOf(group: ArtGroup, part: ArtPart, size: Vec3 = part.size): Float =
        part.bevel ?: if (group.boardEdges) min(RoomArtData.BOARD_BEVEL, min(size.x, min(size.y, size.z)) * 0.2f) else 0f

    /** The parts of a group as they stand, with no marking state applied. In the group's own coordinates. */
    fun boxes(group: ArtGroup): List<DrawnBox> =
        group.parts.filter { it.show == null }.map { drawn(group, it, it.offset, it.size, it.colour) }

    /**
     * The boxes of a floor marking for [state]. The usual lines are drawn until the room has
     * settled. A moved bed takes its own values first, then the settled ones, and a place with
     * something heavy in it takes the occupied ones last and shows its stripes.
     */
    fun markingBoxes(group: ArtGroup, state: MarkingState): List<DrawnBox> {
        if (group.show == SHOW_BED_MOVED && !state.bedMoved) return emptyList()
        val occupied = state.settled && placeOf(group.zone) in state.occupied
        val result = ArrayList<DrawnBox>()
        for (part in group.parts) {
            if (part.show == SHOW_OCCUPIED && !occupied) continue
            if (state.settled && placeOf(part.hideWhenOccupied) in state.occupied) continue
            var offset = part.offset
            var size = part.size
            var colour = part.colour
            var whenSettled = part.settled
            var whenOccupied = part.occupied
            fun take(change: ArtChange?) {
                if (change == null) return
                change.offset?.let { offset = it }
                change.size?.let { size = it }
                change.colour?.let { colour = it }
                change.settled?.let { whenSettled = it }
                change.occupied?.let { whenOccupied = it }
            }
            if (state.bedMoved) take(part.bedMoved)
            if (state.settled) take(whenSettled)
            if (occupied) take(whenOccupied)
            result.add(drawn(group, part, offset, size, colour))
        }
        return result
    }

    /** Where a marking group sits for [state]: the moved bed takes its marking with it. */
    fun markingPose(group: ArtGroup, state: MarkingState): Pose {
        val moved = state.bedMoved && group.bedMovedOrigin != null
        val origin = if (moved) group.bedMovedOrigin!! else group.origin
        val yaw = if (moved) group.bedMovedYawDegrees ?: group.yawDegrees else group.yawDegrees
        return Pose(origin, Rot.aboutY(yaw))
    }

    /** Places where a heavy piece lies at the end of a shake and did not stand at the start. */
    fun occupiedPlaces(outcome: Outcome): Set<Place> =
        outcome.items.filter { it.countsAsHeavy }.flatMapTo(HashSet()) { it.places }

    /** The same boxes moved into the coordinates of whatever carries [pose]. */
    fun placed(boxes: List<DrawnBox>, pose: Pose): List<DrawnBox> =
        boxes.map { it.copy(centre = pose.position + pose.rotation.rotate(it.centre), rotation = pose.rotation * it.rotation) }

    private fun drawn(group: ArtGroup, part: ArtPart, offset: Vec3, size: Vec3, colour: String) = DrawnBox(
        name = part.name,
        centre = offset,
        size = size,
        rotation = Rot.turns(part.rotateX, part.rotateY, part.rotateZ),
        bevel = bevelOf(group, part, size),
        colour = colour,
    )
}

/** Triangles with one flat normal each, three corners after another: nine numbers a triangle in both arrays. */
class ArtMesh(val positions: FloatArray, val normals: FloatArray) {
    val triangles get() = positions.size / 9
}

/**
 * Turns boxes into triangles. A box with a bevel has every edge cut back in two flat steps and
 * every corner cut to a point on the rounded corner: the same cut shape the art previews draw.
 * The shading differs. Every triangle here is flat, while the previews shade the small cut on a
 * board's edge smoothly and keep only the larger cuts flat.
 */
object ArtMeshes {
    fun of(boxes: List<DrawnBox>): ArtMesh {
        val positions = ArrayList<Float>(boxes.size * 108)
        val normals = ArrayList<Float>(boxes.size * 108)
        for (box in boxes) add(box, positions, normals)
        return ArtMesh(positions.toFloatArray(), normals.toFloatArray())
    }

    private fun add(box: DrawnBox, positions: MutableList<Float>, normals: MutableList<Float>) {
        val half = box.size * 0.5f
        val bevel = box.bevel.coerceIn(0f, min(half.x, min(half.y, half.z)))
        // Lattice lines along one axis: the two faces, and with a bevel the two lines where the flat part ends.
        val steps = if (bevel > 0f) 3 else 1
        fun point(i: Int, j: Int, k: Int): Vec3 {
            if (steps == 1) return Vec3((i - 0.5f) * box.size.x, (j - 0.5f) * box.size.y, (k - 0.5f) * box.size.z)
            fun flat(n: Int, h: Float) = ((n - 1).coerceIn(0, 1) - 0.5f) * 2f * (h - bevel)
            fun out(n: Int) = (n - 1 - (n - 1).coerceIn(0, 1)).toFloat()
            val dir = Vec3(out(i), out(j), out(k))
            val length = dir.length()
            val push = if (length > 0f) dir * (bevel / length) else Vec3.ZERO
            return Vec3(flat(i, half.x), flat(j, half.y), flat(k, half.z)) + push
        }
        fun triangle(a: Vec3, b: Vec3, c: Vec3) {
            var normal = (b - a).cross(c - a)
            val length = normal.length()
            if (length < 1e-12f) return
            normal = normal * (1f / length)
            // Corners are listed anticlockwise seen from outside the box.
            val outward = normal.dot((a + b + c) * (1f / 3f)) >= 0f
            val corners = if (outward) listOf(a, b, c) else listOf(a, c, b)
            if (!outward) normal = normal * -1f
            val turned = box.rotation.rotate(normal)
            for (corner in corners) {
                val p = box.centre + box.rotation.rotate(corner)
                positions.add(p.x); positions.add(p.y); positions.add(p.z)
                normals.add(turned.x); normals.add(turned.y); normals.add(turned.z)
            }
        }
        fun quad(a: Vec3, b: Vec3, c: Vec3, d: Vec3) {
            triangle(a, b, c)
            triangle(a, c, d)
        }
        for (side in listOf(0, steps)) {
            for (u in 0 until steps) for (v in 0 until steps) {
                quad(point(side, u, v), point(side, u + 1, v), point(side, u + 1, v + 1), point(side, u, v + 1))
                quad(point(u, side, v), point(u + 1, side, v), point(u + 1, side, v + 1), point(u, side, v + 1))
                quad(point(u, v, side), point(u + 1, v, side), point(u + 1, v + 1, side), point(u, v + 1, side))
            }
        }
    }
}
