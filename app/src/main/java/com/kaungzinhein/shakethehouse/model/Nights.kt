package com.kaungzinhein.shakethehouse.model

/** One change a person can make to the room. */
enum class Fix { STRAP_SHELF, STRAP_CUPBOARD, MOVE_BED }

/** The fixes a room was made with, as a set. */
val Fixes.used: Set<Fix>
    get() = setOfNotNull(
        Fix.STRAP_SHELF.takeIf { shelfStrapped },
        Fix.STRAP_CUPBOARD.takeIf { cupboardStrapped },
        Fix.MOVE_BED.takeIf { bedMoved },
    )

/** The room a set of fixes makes. */
fun roomWith(fixes: Set<Fix>): Fixes =
    Fixes(
        shelfStrapped = Fix.STRAP_SHELF in fixes,
        bedMoved = Fix.MOVE_BED in fixes,
        cupboardStrapped = Fix.STRAP_CUPBOARD in fixes,
    )

/**
 * What a night offers: the fixes on hand, and how many of them go into the room, from [fewest]
 * to [most]. A kit that says one number means exactly that many.
 */
data class Kit(val available: Set<Fix>, val fewest: Int, val most: Int = fewest) {
    init {
        require(fewest in 0..most && most <= available.size) { "a kit cannot use $fewest to $most of ${available.size} fixes" }
    }

    fun allows(fixes: Fixes): Boolean {
        val used = fixes.used
        return used.size in fewest..most && available.containsAll(used)
    }

    /** Every room this kit can make, in the order the eight rooms are always listed. */
    fun rooms(): List<Fixes> = EightRooms.inOrder.filter { allows(it) }
}

data class Night(val number: Int, val kit: Kit)

object Nights {
    private val everyFix = Fix.entries.toSet()

    /**
     * Three nights with a growing kit. The first is the room as found. The second brings all three
     * fixes and takes exactly one of them, the third takes exactly two. Each night starts from the
     * room as found: a fix used on one night is not carried into the next.
     */
    val plan: List<Night> = listOf(
        Night(1, Kit(emptySet(), 0)),
        Night(2, Kit(everyFix, 1)),
        Night(3, Kit(everyFix, 2)),
    )

    fun night(number: Int): Night? = plan.firstOrNull { it.number == number }

    /** The room a choice gives on a night, or null when there is no such night or its kit does not allow the choice. */
    fun room(number: Int, fixes: Fixes): Fixes? = night(number)?.takeIf { it.kit.allows(fixes) }?.let { fixes }
}

/** Checks a run of nights against what the stored shake does to each room. */
object NightRules {
    /**
     * What is wrong with these nights, in plain words. Empty when every night after the first can
     * be got wrong, by a room that leaves a place hit, and the last night can be got right, by a
     * room with no places hit.
     */
    fun problems(nights: List<Night>, table: OutcomeTable): List<String> {
        val problems = ArrayList<String>()
        if (nights.isEmpty()) return listOf("There are no nights.")
        if (nights.map { it.number } != (1..nights.size).toList()) problems.add("The nights are not numbered from 1 in order.")
        for (night in nights.drop(1)) {
            if (night.kit.rooms().none { table.of(it).count > 0 }) {
                problems.add("Night ${night.number} has no room that leaves a place hit, so there is nothing to get wrong.")
            }
        }
        val last = nights.last()
        if (last.kit.rooms().none { table.of(it).count == 0 }) {
            problems.add("Night ${last.number}, the last, has no room with no places hit.")
        }
        return problems
    }

    /** True when the kit can make a room with fewer places hit than [placesHit]. */
    fun saferRoomPossible(kit: Kit, placesHit: Int, table: OutcomeTable): Boolean =
        kit.rooms().any { table.of(it).count < placesHit }

    /** True when the kit's rooms do not all have the same number of places hit, so one choice can be bettered by another. */
    fun someRoomIsSaferThanAnother(kit: Kit, table: OutcomeTable): Boolean =
        kit.rooms().map { table.of(it).count }.distinct().size > 1
}
