package com.kaungzinhein.shakethehouse.model

/** What a person says about one of the three places after the shake. */
enum class Call { CLEAR, NOT_CLEAR }

/** The words a night is reported in. Every count says what it counts, and no line names a better room. */
object NightWords {
    const val PLAY_AGAIN = "Play this night again"
    const val SAFER_ROOM_POSSIBLE = "A safer room was possible with tonight's kit."
    const val NO_SAFER_ROOM_POSSIBLE = "No safer room was possible with tonight's kit."

    fun night(number: Int): String = "Night $number"

    fun place(place: Place): String = when (place) {
        Place.SLEEP -> "the bed"
        Place.SHELTER -> "the shelter under the desk"
        Place.WAY_OUT -> "the way out"
    }

    fun call(call: Call): String = when (call) {
        Call.CLEAR -> "clear"
        Call.NOT_CLEAR -> "not clear"
    }

    /** "2 of 3 places hit", or "No places hit" when there are none. */
    fun count(hit: Int, places: Int = Place.entries.size): String =
        if (hit == 0) "No places hit" else "$hit of $places places hit"

    /**
     * One sentence for a call that was wrong, naming the place and what is there. With something
     * [there] the wrong call was "clear". With nothing there it was "not clear".
     */
    fun wrongCall(place: Place, there: List<String>): String {
        val where = if (place == Place.SLEEP) "on it" else "in it"
        if (there.isEmpty()) return "You called ${place(place)} ${call(Call.NOT_CLEAR)}, but nothing heavy is $where."
        val pieces = ResultColumn.inASentence(there.map { "the $it" }, "and")
        return "You called ${place(place)} ${call(Call.CLEAR)}, but $pieces ${if (there.size == 1) "is" else "are"} $where."
    }

    /** Says only whether tonight's kit could have made a room with fewer places hit, never which room. */
    fun summary(saferRoomPossible: Boolean): String =
        if (saferRoomPossible) SAFER_ROOM_POSSIBLE else NO_SAFER_ROOM_POSSIBLE
}

/**
 * One night: the fixes used, the places hit, and what the person called each place. A place with
 * no call yet is not in [calls]. Whether a safer room was possible is kept as a yes or no only.
 */
data class NightRecord(
    val night: Int,
    val fixes: Fixes,
    /** The places hit, each with the heavy pieces resting there, named in lower case. */
    val hit: Map<Place, List<String>>,
    /** True when the night's kit could have made a room with fewer places hit. */
    val saferRoomPossible: Boolean,
    val calls: Map<Place, Call> = emptyMap(),
) {
    init {
        require(hit.values.none { it.isEmpty() }) { "a place that is hit has something in it" }
    }

    val placesHit: Set<Place> get() = hit.keys
    val allCalled: Boolean get() = calls.keys.containsAll(Place.entries)

    /** The same night with one place called, or with its call taken back when [call] is null. */
    fun withCall(place: Place, call: Call?): NightRecord =
        copy(calls = if (call == null) calls - place else calls + (place to call))

    /** The places whose call does not match the room. A place with no call is neither right nor wrong. */
    val wrongCalls: Set<Place>
        get() = Place.entries.filter { place ->
            when (calls[place]) {
                Call.CLEAR -> place in hit
                Call.NOT_CLEAR -> place !in hit
                null -> false
            }
        }.toSet()

    val title: String get() = NightWords.night(night)
    val countLabel: String get() = NightWords.count(hit.size)
    val wrongCallLines: List<String> get() = wrongCalls.map { NightWords.wrongCall(it, hit[it].orEmpty()) }
    val summaryLine: String get() = NightWords.summary(saferRoomPossible)
    val playAgainOffered: Boolean get() = saferRoomPossible

    companion object {
        /**
         * The record of a night just shaken. [outcome] is what the run gave. Left out, it is what
         * the table holds for that room. The fixes must be a choice the night's kit allows.
         */
        fun of(night: Night, fixes: Fixes, table: OutcomeTable, outcome: Outcome = table.of(fixes).outcome): NightRecord {
            require(night.kit.allows(fixes)) { "night ${night.number} does not allow these fixes" }
            val hit = PlacesHit.whatIsThere(outcome)
            return NightRecord(
                night = night.number,
                fixes = fixes,
                hit = hit,
                saferRoomPossible = NightRules.saferRoomPossible(night.kit, hit.size, table),
            )
        }
    }
}

/** The nights played so far, in order, to be shown side by side at the end. */
data class ThreeNights(val nights: List<NightRecord> = emptyList()) {
    init {
        require(nights.size <= Nights.plan.size && nights.map { it.night } == (1..nights.size).toList()) {
            "the nights are kept in order from the first"
        }
    }

    val complete: Boolean get() = nights.size == Nights.plan.size

    /** The number of the night to play next, or null once all have been played. */
    val nextNight: Int? get() = if (complete) null else nights.size + 1

    fun night(number: Int): NightRecord? = nights.firstOrNull { it.night == number }

    /** Adds the next night, or puts a night played again in the place of its earlier record. */
    fun keep(record: NightRecord): ThreeNights {
        require(record.night in 1..minOf(nights.size + 1, Nights.plan.size)) { "night ${record.night} cannot be played yet" }
        return ThreeNights(nights.filter { it.night < record.night } + record + nights.filter { it.night > record.night })
    }

    /** The nights that offer "Play this night again": those where a safer room was possible. */
    val playAgainOffered: List<Int> get() = nights.filter { it.playAgainOffered }.map { it.night }
}
