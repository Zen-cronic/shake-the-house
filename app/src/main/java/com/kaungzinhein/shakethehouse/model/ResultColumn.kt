package com.kaungzinhein.shakethehouse.model

/**
 * One column of the panel's before and after table: what one shaken room came to, as plain
 * values. Names are in lower case, ready to sit in a sentence.
 */
data class ResultColumn(
    val whereYouSleep: List<String>,
    val whereYouShelter: List<String>,
    val inTheWayOut: List<String>,
    val heavyItemsInPlaces: Int,
    val heavyItemsTotal: Int,
    val wayOutBlocked: Boolean,
    /** Heavy items that tipped over and rest in none of the three places. The count leaves them out. */
    val downElsewhere: List<String>,
) {
    companion object {
        fun of(outcome: Outcome): ResultColumn {
            // Heavy items only, the same rule as the count under them.
            fun namesIn(place: Place) =
                outcome.items.filter { it.countsAsHeavy && place in it.places }.map { it.label.lowercase() }
            return ResultColumn(
                whereYouSleep = namesIn(Place.SLEEP),
                whereYouShelter = namesIn(Place.SHELTER),
                inTheWayOut = namesIn(Place.WAY_OUT),
                heavyItemsInPlaces = outcome.heavyItemsInPlaces,
                heavyItemsTotal = outcome.heavyItemsTotal,
                wayOutBlocked = outcome.wayOutBlocked,
                downElsewhere = outcome.heavyItemsDownElsewhere.map { it.lowercase() },
            )
        }

        /** "shelf", "shelf and cupboard", "shelf, cupboard and bed". */
        fun inASentence(names: List<String>, and: String): String =
            if (names.size <= 1) names.joinToString("") else names.dropLast(1).joinToString(", ") + " $and " + names.last()

        /**
         * The result the life-size view speaks of: the room on show, once it has come to rest.
         * With any fix on that is the "after" result, otherwise the "before" one.
         */
        fun onShow(fixes: Fixes, settled: Boolean, before: Outcome?, after: Outcome?): Outcome? =
            if (!settled) null else if (fixes.any) after else before
    }
}
