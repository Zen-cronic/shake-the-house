package com.kaungzinhein.shakethehouse.model

/** One plain block of a piece that has no drawn art of its own, placed relative to the piece's middle. [colour] names a palette colour. */
data class BoxPart(val size: Vec3, val offset: Vec3, val colour: String)

/**
 * A piece of furniture. It collides as one box of [size], and [centre] is where the middle of
 * that box starts, in room coordinates. What it looks like comes from the art data under the
 * same [id]. Only a piece on trial, which has no art, carries its own [parts].
 * An [anchored] piece never moves. A strapped piece is still free to rock, but [strapStop] is a
 * fixed bar just in front of its top that catches it after a few degrees.
 */
data class Item(
    val id: String,
    val label: String,
    val massKg: Float,
    val size: Vec3,
    val centre: Vec3,
    val yawDegrees: Float = 0f,
    val anchored: Boolean = false,
    val countsAsHeavy: Boolean = true,
    val strapStop: Zone? = null,
    /** Where the centre of mass is, from the middle of the box. Zero for an evenly loaded piece. */
    val massCentreOffset: Vec3 = Vec3.ZERO,
    val parts: List<BoxPart> = emptyList(),
) {
    val halfSize get() = size * 0.5f
    val startPose get() = Pose(centre, Rot.aboutY(yawDegrees))
}

/** The changes a person can make before shaking the room again. */
data class Fixes(
    val shelfStrapped: Boolean = false,
    val bedMoved: Boolean = false,
    val cupboardStrapped: Boolean = false,
) {
    val any get() = shelfStrapped || bedMoved || cupboardStrapped
}

data class RoomLayout(
    val items: List<Item>,
    val sleepZone: Zone,
    val shelterZone: Zone,
    val wayOutZone: Zone,
    val personFloorPosition: Vec3,
    /** The fixes this room was laid out with. */
    val fixes: Fixes = Fixes(),
)

/**
 * A deeper, loaded wardrobe to try in the cupboard's place. It is not part of the tested room:
 * a debug build can ask for it to see how such a piece behaves in the same stored shake.
 */
data class Wardrobe(
    val depth: Float,
    val height: Float,
    val width: Float,
    val massKg: Float,
    /** Height of the centre of mass as a share of the wardrobe's height. Half is an evenly loaded box. */
    val massCentreShare: Float,
) {
    companion object {
        /** The bed starts 80 cm from the wall. A wardrobe on trial stays clear of it. */
        const val MAX_DEPTH = 0.75f

        /** "depth,height,width,mass,share", for example "0.6,2.0,0.9,95,0.65". Anything that does not fit the room is refused. */
        fun parse(text: String): Wardrobe? {
            val n = text.split(",").map { it.trim().toFloatOrNull() ?: return null }
            if (n.size != 5) return null
            val fits = n[0] in 0.2f..MAX_DEPTH && n[1] in 1f..2.3f && n[2] in 0.4f..1.5f && n[3] in 10f..300f && n[4] in 0.3f..0.8f
            return if (fits) Wardrobe(n[0], n[1], n[2], n[3], n[4]) else null
        }
    }
}

/** Inside of the room in metres. The floor is y = 0, the open front is +z, the door is in the back wall. */
object Room {
    const val WIDTH = 4.0f
    const val DEPTH = 3.2f
    const val HEIGHT = 2.4f
    const val DOOR_MIN_X = 0.8f
    const val DOOR_MAX_X = 1.7f
    const val DOOR_HEIGHT = 2.0f
    const val HALF_WIDTH = WIDTH / 2f
    const val HALF_DEPTH = DEPTH / 2f

    /** How far the top of a strapped piece can lean before the strap goes tight. */
    const val STRAP_SLACK = 0.04f

    const val SHELF = "shelf"
    const val CUPBOARD = "cupboard"
    const val LAMP = "lamp"
    const val BED = "bed"
    const val DESK = "desk"

    /** Set by a debug build before the first room is built. Null, as shipped, gives the tested room. */
    var wardrobeOnTrial: Wardrobe? = null

    /** The wardrobe on trial, standing where the cupboard stands, counted and strapped the same way. */
    fun wardrobeItem(wardrobe: Wardrobe, fixes: Fixes): Item =
        Item(
            id = CUPBOARD,
            label = "Wardrobe",
            massKg = wardrobe.massKg,
            size = Vec3(wardrobe.depth, wardrobe.height, wardrobe.width),
            centre = Vec3(-HALF_WIDTH + wardrobe.depth / 2f, wardrobe.height / 2f, -0.075f),
            strapStop = if (fixes.cupboardStrapped) {
                Zone(
                    Vec3(-HALF_WIDTH + wardrobe.depth + STRAP_SLACK, wardrobe.height - 0.25f, -0.075f - wardrobe.width / 2f - 0.3f),
                    Vec3(-HALF_WIDTH + wardrobe.depth + STRAP_SLACK + 0.04f, wardrobe.height + 0.05f, -0.075f + wardrobe.width / 2f + 0.3f),
                )
            } else {
                null
            },
            massCentreOffset = Vec3(0f, (wardrobe.massCentreShare - 0.5f) * wardrobe.height, 0f),
            parts = listOf(
                BoxPart(Vec3(wardrobe.depth, wardrobe.height, wardrobe.width), Vec3.ZERO, "board"),
                BoxPart(Vec3(0.02f, wardrobe.height - 0.2f, 0.02f), Vec3(wardrobe.depth / 2f, 0f, 0f), "ink"),
            ),
        )

    fun layout(fixes: Fixes): RoomLayout {
        val shelf = Item(
            id = SHELF,
            label = "Shelf",
            massKg = 60f,
            size = Vec3(0.32f, 1.8f, 0.8f),
            centre = Vec3(HALF_WIDTH - 0.16f, 0.9f, -1.05f),
            strapStop = if (fixes.shelfStrapped) {
                Zone(
                    Vec3(HALF_WIDTH - 0.32f - STRAP_SLACK - 0.04f, 1.55f, -1.75f),
                    Vec3(HALF_WIDTH - 0.32f - STRAP_SLACK, 1.85f, -0.35f),
                )
            } else {
                null
            },
        )
        // A tall, narrow cupboard. A deep wardrobe (60 cm) only rocked in this shake and never went over.
        val cupboard = Item(
            id = CUPBOARD,
            label = "Cupboard",
            massKg = 80f,
            size = Vec3(0.36f, 1.9f, 0.9f),
            centre = Vec3(-HALF_WIDTH + 0.18f, 0.95f, -0.075f),
            strapStop = if (fixes.cupboardStrapped) {
                Zone(
                    Vec3(-HALF_WIDTH + 0.36f + STRAP_SLACK, 1.65f, -0.825f),
                    Vec3(-HALF_WIDTH + 0.36f + STRAP_SLACK + 0.04f, 1.95f, 0.675f),
                )
            } else {
                null
            },
        )
        val tallPiece = wardrobeOnTrial?.let { wardrobeItem(it, fixes) } ?: cupboard
        val lamp = Item(
            id = LAMP,
            label = "Lamp",
            massKg = 8f,
            size = Vec3(0.3f, 1.6f, 0.3f),
            centre = Vec3(-0.95f, 0.8f, 1.35f),
            countsAsHeavy = false,
        )
        val bed = Item(
            id = BED,
            label = "Bed",
            massKg = 70f,
            size = Vec3(2.0f, 0.4f, 0.95f),
            centre = if (fixes.bedMoved) Vec3(1.5f, 0.2f, 0.55f) else Vec3(-0.2f, 0.2f, -0.075f),
            yawDegrees = if (fixes.bedMoved) 90f else 0f,
        )
        val desk = Item(
            id = DESK,
            label = "Desk",
            massKg = 40f,
            size = Vec3(1.2f, 0.75f, 0.6f),
            centre = Vec3(0f, 0.375f, HALF_DEPTH - 0.3f),
            anchored = true,
            countsAsHeavy = false,
        )
        return RoomLayout(
            items = listOf(shelf, tallPiece, lamp, bed, desk),
            sleepZone = footprintZone(bed, fromY = 0.3f, toY = 1.6f, margin = 0f),
            shelterZone = footprintZone(desk, fromY = 0f, toY = 1.4f, margin = 0.15f),
            wayOutZone = Zone(
                Vec3(DOOR_MIN_X + 0.05f, 0f, -HALF_DEPTH),
                Vec3(DOOR_MAX_X - 0.1f, DOOR_HEIGHT, -HALF_DEPTH + 1.0f),
            ),
            personFloorPosition = Vec3(0f, 0f, HALF_DEPTH - 0.3f),
            fixes = fixes,
        )
    }

    /** The floor area an item stands on, as a zone between two heights. Works for quarter turns. */
    private fun footprintZone(item: Item, fromY: Float, toY: Float, margin: Float): Zone {
        val turned = (item.yawDegrees / 90f).toInt() % 2 != 0
        val hx = (if (turned) item.halfSize.z else item.halfSize.x) + margin
        val hz = (if (turned) item.halfSize.x else item.halfSize.z) + margin
        return Zone(
            Vec3(item.centre.x - hx, fromY, item.centre.z - hz),
            Vec3(item.centre.x + hx, toY, item.centre.z + hz),
        )
    }
}
