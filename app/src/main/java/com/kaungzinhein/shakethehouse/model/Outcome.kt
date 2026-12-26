package com.kaungzinhein.shakethehouse.model

enum class Place { SLEEP, SHELTER, WAY_OUT }

data class ItemResult(
    val id: String,
    val label: String,
    /** Heavy enough to count in the result. A light piece is watched and logged, never counted. */
    val countsAsHeavy: Boolean,
    val pose: Pose,
    val tiltDegrees: Float,
    val movedCm: Float,
    val fell: Boolean,
    /** Places the item rests in at the end that it was not in at the start. */
    val places: Set<Place>,
    /** Places it reached at some point during the shake, whether or not it stayed. */
    val reached: Set<Place>,
)

/** What one shake did to the room. A count of things, not a score for a person. */
data class Outcome(
    val items: List<ItemResult>,
    val wayOutBlocked: Boolean,
    val heavyItemsInPlaces: Int,
    val heavyItemsTotal: Int,
    /**
     * Labels of heavy items that tipped over and rest in none of the three counted places.
     * They are not in the count, and the result names them so the count never hides them.
     */
    val heavyItemsDownElsewhere: List<String> = emptyList(),
) {
    fun item(id: String) = items.first { it.id == id }
    val fallen get() = items.filter { it.fell }.map { it.id }

    /** Short text used to compare two runs. */
    fun signature(): String =
        items.joinToString(";") { "${it.id}:${if (it.fell) "fell" else "up"}:${it.places.sortedBy { p -> p.ordinal }.joinToString("+")}" } +
            ";wayOut:${if (wayOutBlocked) "blocked" else "clear"}"
}

/**
 * Watches where the furniture goes during one shake. An item counts for a place when it was
 * outside that place at the start and its box rests in the place at the end. Places it only
 * passed through are kept as well, for the log.
 */
class PlaceTracker(private val layout: RoomLayout) {
    private val zones = mapOf(
        Place.SLEEP to layout.sleepZone,
        Place.SHELTER to layout.shelterZone,
        Place.WAY_OUT to layout.wayOutZone,
    )
    private val startedInside: Map<String, Set<Place>> =
        layout.items.associate { item -> item.id to placesOf(item, item.startPose) }
    private val entered: Map<String, MutableSet<Place>> = layout.items.associate { it.id to mutableSetOf() }

    fun observe(poses: Map<String, Pose>) {
        for (item in layout.items) {
            val pose = poses[item.id] ?: continue
            val now = placesOf(item, pose) - startedInside.getValue(item.id)
            entered.getValue(item.id).addAll(now)
        }
    }

    fun outcome(finalPoses: Map<String, Pose>): Outcome {
        observe(finalPoses)
        val atEnd = layout.items.associate { item ->
            item.id to (placesOf(item, finalPoses[item.id] ?: item.startPose) - startedInside.getValue(item.id))
        }
        val results = layout.items.map { item ->
            val pose = finalPoses[item.id] ?: item.startPose
            val tilt = Boxes.tiltDegrees(pose.rotation)
            ItemResult(
                id = item.id,
                label = item.label,
                countsAsHeavy = item.countsAsHeavy,
                pose = pose,
                tiltDegrees = tilt,
                movedCm = (pose.position - item.centre).length() * 100f,
                fell = tilt > FELL_TILT_DEGREES,
                places = atEnd.getValue(item.id),
                reached = entered.getValue(item.id).toSet(),
            )
        }
        val heavy = layout.items.filter { it.countsAsHeavy }
        return Outcome(
            items = results,
            wayOutBlocked = heavy.any { Place.WAY_OUT in atEnd.getValue(it.id) },
            heavyItemsInPlaces = heavy.count { atEnd.getValue(it.id).isNotEmpty() },
            heavyItemsTotal = heavy.size,
            heavyItemsDownElsewhere = heavy
                .filter { item -> atEnd.getValue(item.id).isEmpty() && results.first { it.id == item.id }.fell }
                .map { it.label },
        )
    }

    private fun placesOf(item: Item, pose: Pose): Set<Place> =
        zones.filterValues { Boxes.overlaps(pose.position, item.halfSize, pose.rotation, it) }.keys

    companion object {
        /** A piece leaning this far has tipped, even when a wall holds it up. */
        const val FELL_TILT_DEGREES = 15f
    }
}

/** How far apart repeated runs of the same shake ended, per item. */
data class Spread(val id: String, val positionCm: Float, val rotationDegrees: Float)

object RunComparison {
    /** Largest difference between any two runs, for each item. */
    fun spread(runs: List<Outcome>): List<Spread> {
        if (runs.isEmpty()) return emptyList()
        return runs.first().items.map { first ->
            var cm = 0f
            var deg = 0f
            for (i in runs.indices) for (j in i + 1 until runs.size) {
                val a = runs[i].item(first.id).pose
                val b = runs[j].item(first.id).pose
                cm = maxOf(cm, (a.position - b.position).length() * 100f)
                deg = maxOf(deg, a.rotation.angleTo(b.rotation))
            }
            Spread(first.id, cm, deg)
        }
    }

    /** True when every run ended the same way: the same pieces tipped, in the same places, with the same way-out state. */
    fun sameOutcome(runs: List<Outcome>): Boolean = runs.map { it.signature() }.distinct().size <= 1

    /** True when every piece also passed through the same places on the way, in every run. */
    fun samePlacesReached(runs: List<Outcome>): Boolean =
        runs.map { run -> run.items.joinToString(";") { "${it.id}:${it.reached.sortedBy { p -> p.ordinal }}" } }.distinct().size <= 1
}
