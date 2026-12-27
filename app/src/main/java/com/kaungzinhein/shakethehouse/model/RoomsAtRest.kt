package com.kaungzinhein.shakethehouse.model

/** One run of the stored shake as the app logged it: the room, how it ended, and what the app counted there. */
data class LoggedRun(
    val fixes: Fixes,
    val gain: Float,
    val valid: Boolean,
    val hash: String,
    /** Where every piece came to rest, to the six decimals the log keeps. */
    val poses: Map<String, Pose>,
    /** The places each piece came to rest in, as the app worked them out on the exact end state. */
    val places: Map<String, Set<Place>>,
    val wayOutBlocked: Boolean,
    val heavyItemsInPlaces: Int,
)

object RunLine {
    private val marker = Regex("(?:^|\\s)(?:RUN|QUIET) (\\{.*)$")

    /**
     * Reads a `RUN {...}` or `QUIET {...}` line of the log, or the text between the braces on its
     * own. Any other line gives null. A run line that cannot be read is an error.
     */
    fun parse(line: String): LoggedRun? {
        val trimmed = line.trim()
        val text = marker.find(trimmed)?.groupValues?.get(1)
            ?: trimmed.takeIf { it.startsWith("{\"run\":") }
            ?: return null
        val run = try {
            Json.parse(text) as? Map<*, *>
        } catch (e: GlbException) {
            throw IllegalArgumentException("a run line cannot be read: ${e.message}")
        } ?: throw IllegalArgumentException("a run line cannot be read")

        fun <T> need(map: Map<*, *>, name: String, read: (Any?) -> T?): T =
            read(map[name]) ?: throw IllegalArgumentException("a run line has no usable $name")
        fun flag(map: Map<*, *>, name: String) = need(map, name) { it as? Boolean }
        fun number(map: Map<*, *>, name: String) = need(map, name) { (it as? Number)?.toFloat() }

        val poses = LinkedHashMap<String, Pose>()
        val places = LinkedHashMap<String, Set<Place>>()
        for (entry in need(run, "items") { it as? List<*> }) {
            val item = entry as? Map<*, *> ?: throw IllegalArgumentException("a run line lists a piece that cannot be read")
            val id = need(item, "id") { it as? String }
            poses[id] = Pose(
                Vec3(number(item, "x"), number(item, "y"), number(item, "z")),
                Rot(number(item, "qx"), number(item, "qy"), number(item, "qz"), number(item, "qw")),
            )
            places[id] = need(item, "places") { it as? List<*> }.map { name ->
                Place.entries.firstOrNull { it.name == name } ?: throw IllegalArgumentException("a run line names the unknown place $name")
            }.toSet()
        }
        return LoggedRun(
            fixes = Fixes(
                shelfStrapped = flag(run, "strap"),
                bedMoved = flag(run, "bed_moved"),
                cupboardStrapped = flag(run, "cupboard_strap"),
            ),
            gain = number(run, "gain"),
            valid = flag(run, "valid"),
            hash = need(run, "state_hash") { it as? String },
            poses = poses,
            places = places,
            wayOutBlocked = flag(run, "way_out_blocked"),
            heavyItemsInPlaces = need(run, "heavy_in_places") { (it as? Number)?.toInt() },
        )
    }
}

/** The eight rooms the three fixes can make, in the order they are always listed. */
object EightRooms {
    val inOrder: List<Fixes> = listOf(
        Fixes(),
        Fixes(shelfStrapped = true),
        Fixes(cupboardStrapped = true),
        Fixes(bedMoved = true),
        Fixes(shelfStrapped = true, cupboardStrapped = true),
        Fixes(shelfStrapped = true, bedMoved = true),
        Fixes(cupboardStrapped = true, bedMoved = true),
        Fixes(shelfStrapped = true, cupboardStrapped = true, bedMoved = true),
    )
}

object PlacesHit {
    /** What rests in each place that was hit: the heavy pieces there, named in lower case. A place with nothing heavy in it is left out. */
    fun whatIsThere(outcome: Outcome): Map<Place, List<String>> =
        Place.entries.associateWith { place ->
            outcome.items.filter { it.countsAsHeavy && place in it.places }.map { it.label.lowercase() }
        }.filterValues { it.isNotEmpty() }

    /** The places a heavy piece came to rest in. The same rule as the panel's rows: a light piece never counts. */
    fun of(outcome: Outcome): Set<Place> = whatIsThere(outcome).keys
}

/** What the stored shake does to one room: its end state, and the places a heavy piece came to rest in. */
class RoomResult(val fixes: Fixes, val hash: String, val outcome: Outcome) {
    val whatIsThere: Map<Place, List<String>> = PlacesHit.whatIsThere(outcome)
    val placesHit: Set<Place> get() = whatIsThere.keys
    val count: Int get() = placesHit.size
}

/**
 * What the stored shake does to each of the eight rooms. The physics runs only on the headset, so
 * the table is worked out from the rooms at rest that the app logged there (`rooms_at_rest.txt`),
 * with the same result rules a run uses. It speaks of the tested room and the stored shake only.
 */
class OutcomeTable(val rooms: List<RoomResult>) {
    fun of(fixes: Fixes): RoomResult = rooms.first { it.fixes == fixes }

    /** True when a run of this room ended in the very state the table was worked out from. */
    fun agreesWith(fixes: Fixes, hash: String): Boolean = rooms.any { it.fixes == fixes && it.hash == hash }

    companion object {
        /**
         * Reads the file of rooms at rest: one run line for each room, in the order of [EightRooms].
         * Lines that start with # are notes. A missing room, a room out of order, a run that did not
         * count, or a line whose logged result the result rules no longer give, is an error.
         */
        fun from(text: String): OutcomeTable {
            val runs = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { line ->
                RunLine.parse(line) ?: throw IllegalArgumentException("a line of the rooms at rest is not a run line")
            }.toList()
            require(runs.map { it.fixes } == EightRooms.inOrder) {
                "the rooms at rest must be the eight rooms, once each, in their usual order"
            }
            return OutcomeTable(runs.map { run ->
                require(run.valid && run.gain == 1f) { "the room at rest for ${run.fixes} is not from a run of the stored shake that counted" }
                val layout = Room.layout(run.fixes)
                require(run.poses.keys == layout.items.map { it.id }.toSet()) { "the room at rest for ${run.fixes} does not list the room's pieces" }
                val outcome = PlaceTracker(layout).outcome(layout.items.associate { it.id to run.poses.getValue(it.id) })
                val same = outcome.items.all { it.places == run.places[it.id] } &&
                    outcome.wayOutBlocked == run.wayOutBlocked &&
                    outcome.heavyItemsInPlaces == run.heavyItemsInPlaces
                require(same) { "the result rules no longer give what the app logged for ${run.fixes}" }
                RoomResult(run.fixes, run.hash, outcome)
            })
        }
    }
}
