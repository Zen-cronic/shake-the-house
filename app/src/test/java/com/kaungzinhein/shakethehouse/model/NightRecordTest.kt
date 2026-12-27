package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NightRecordTest {
    private val table = OutcomeTable.from(
        listOf(File("src/main/assets/rooms_at_rest.txt"), File("app/src/main/assets/rooms_at_rest.txt")).first { it.isFile }.readText()
    )
    private val first = Nights.plan[0]
    private val second = Nights.plan[1]
    private val third = Nights.plan[2]

    private val none = Fixes()
    private val shelf = Fixes(shelfStrapped = true)
    private val cupboard = Fixes(cupboardStrapped = true)
    private val bed = Fixes(bedMoved = true)
    private val shelfAndCupboard = Fixes(shelfStrapped = true, cupboardStrapped = true)
    private val shelfAndBed = Fixes(shelfStrapped = true, bedMoved = true)
    private val cupboardAndBed = Fixes(cupboardStrapped = true, bedMoved = true)

    private fun record(night: Night, fixes: Fixes) = NightRecord.of(night, fixes, table)

    /** Every night with every room its kit can make. */
    private fun everyRecord(): List<NightRecord> = Nights.plan.flatMap { night -> night.kit.rooms().map { record(night, it) } }

    @Test
    fun aRecordHoldsTheFixesUsedAndThePlacesHit() {
        val night = record(first, none)
        assertEquals(1, night.night)
        assertEquals("Night 1", night.title)
        assertEquals(none, night.fixes)
        assertEquals(setOf(Place.SLEEP, Place.WAY_OUT), night.placesHit)
        assertEquals(mapOf(Place.SLEEP to listOf("cupboard"), Place.WAY_OUT to listOf("shelf")), night.hit)
        assertTrue(night.calls.isEmpty())
    }

    @Test
    fun theCountAlwaysSaysWhatItCounts() {
        assertEquals("2 of 3 places hit", record(first, none).countLabel)
        assertEquals("1 of 3 places hit", record(second, shelf).countLabel)
        assertEquals("1 of 3 places hit", record(third, cupboardAndBed).countLabel)
        assertEquals("3 of 3 places hit", NightWords.count(3))
        for (night in everyRecord()) assertTrue(night.countLabel, night.countLabel.endsWith("places hit"))
    }

    @Test
    fun aRoomWithNoPlacesHitSaysSoInWordsAndNeverAsNoughtOfThree() {
        assertEquals("No places hit", record(third, shelfAndCupboard).countLabel)
        assertEquals("No places hit", record(third, shelfAndBed).countLabel)
        for (night in everyRecord()) assertFalse(night.countLabel, night.countLabel.startsWith("0"))
    }

    @Test
    fun aPlaceCalledClearWithSomethingInItReadsAsASentence() {
        val night = record(first, none).withCall(Place.WAY_OUT, Call.CLEAR).withCall(Place.SLEEP, Call.CLEAR)
        assertEquals(setOf(Place.SLEEP, Place.WAY_OUT), night.wrongCalls)
        assertEquals(
            listOf(
                "You called the bed clear, but the cupboard is on it.",
                "You called the way out clear, but the shelf is in it.",
            ),
            night.wrongCallLines,
        )
    }

    @Test
    fun aPlaceCalledNotClearWithNothingInItReadsAsASentence() {
        val night = record(third, shelfAndBed)
            .withCall(Place.SLEEP, Call.NOT_CLEAR)
            .withCall(Place.SHELTER, Call.NOT_CLEAR)
            .withCall(Place.WAY_OUT, Call.NOT_CLEAR)
        assertEquals(
            listOf(
                "You called the bed not clear, but nothing heavy is on it.",
                "You called the shelter under the desk not clear, but nothing heavy is in it.",
                "You called the way out not clear, but nothing heavy is in it.",
            ),
            night.wrongCallLines,
        )
    }

    @Test
    fun twoPiecesInOnePlaceAreBothNamed() {
        assertEquals(
            "You called the way out clear, but the shelf and the cupboard are in it.",
            NightWords.wrongCall(Place.WAY_OUT, listOf("shelf", "cupboard")),
        )
    }

    @Test
    fun callsThatMatchTheRoomAreNotWrong() {
        val night = record(second, cupboard)
            .withCall(Place.SLEEP, Call.CLEAR)
            .withCall(Place.SHELTER, Call.CLEAR)
            .withCall(Place.WAY_OUT, Call.NOT_CLEAR)
        assertTrue(night.allCalled)
        assertTrue(night.wrongCalls.isEmpty())
        assertTrue(night.wrongCallLines.isEmpty())
    }

    @Test
    fun aPlaceWithNoCallIsNeitherRightNorWrong() {
        val night = record(first, none)
        assertFalse(night.allCalled)
        assertNull(night.calls[Place.WAY_OUT])
        assertTrue(night.wrongCalls.isEmpty())
        val one = night.withCall(Place.WAY_OUT, Call.CLEAR)
        assertFalse(one.allCalled)
        assertEquals(setOf(Place.WAY_OUT), one.wrongCalls)
    }

    @Test
    fun aCallCanBeChangedOrTakenBack() {
        val wrong = record(first, none).withCall(Place.WAY_OUT, Call.CLEAR)
        assertTrue(wrong.withCall(Place.WAY_OUT, Call.NOT_CLEAR).wrongCalls.isEmpty())
        val takenBack = wrong.withCall(Place.WAY_OUT, null)
        assertNull(takenBack.calls[Place.WAY_OUT])
        assertTrue(takenBack.wrongCalls.isEmpty())
    }

    @Test
    fun theSummarySaysASaferRoomWasPossibleWhenTheKitCouldHaveDoneBetter() {
        val night = record(third, cupboardAndBed)
        assertTrue(night.saferRoomPossible)
        assertEquals("A safer room was possible with tonight's kit.", night.summaryLine)
    }

    @Test
    fun theSummarySaysNoSaferRoomWasPossibleWhenTheKitCouldNotHaveDoneBetter() {
        for (night in listOf(record(first, none), record(second, shelf), record(second, cupboard), record(second, bed), record(third, shelfAndCupboard), record(third, shelfAndBed))) {
            assertFalse(night.saferRoomPossible)
            assertEquals("No safer room was possible with tonight's kit.", night.summaryLine)
        }
    }

    @Test
    fun theSummaryNeverNamesARoomOrAFix() {
        val lines = everyRecord().map { it.summaryLine }.toSet()
        assertEquals(setOf(NightWords.SAFER_ROOM_POSSIBLE, NightWords.NO_SAFER_ROOM_POSSIBLE), lines)
        for (line in lines) {
            for (word in listOf("shelf", "cupboard", "bed", "strap", "move")) assertFalse("$line names $word", line.contains(word, ignoreCase = true))
        }
    }

    @Test
    fun theWordsForThePlacesAndTheCallsArePlain() {
        assertEquals(listOf("the bed", "the shelter under the desk", "the way out"), Place.entries.map { NightWords.place(it) })
        assertEquals(listOf("clear", "not clear"), Call.entries.map { NightWords.call(it) })
    }

    @Test
    fun noLabelCarriesAnArrowADotBetweenWordsOrAPaddedNumber() {
        val called = everyRecord().flatMap { night ->
            Call.entries.map { call -> Place.entries.fold(night) { n, place -> n.withCall(place, call) } }
        }
        val labels = called.flatMap { listOf(it.title, it.countLabel, it.summaryLine) + it.wrongCallLines } + NightWords.PLAY_AGAIN
        for (label in labels) {
            assertFalse(label, Regex("[\\u2190-\\u21FF\\u00B7\\u2022\\u203A\\u00BB]|->|=>").containsMatchIn(label))
            assertFalse(label, Regex("\\b0\\d").containsMatchIn(label))
        }
    }

    @Test
    fun aRecordTakesItsPlacesFromTheRunItIsGiven() {
        // A run of the last night's wrong room that ended with nothing in the way out.
        val standing = Room.layout(cupboardAndBed).let { layout -> PlaceTracker(layout).outcome(layout.items.associate { it.id to it.startPose }) }
        val night = NightRecord.of(third, cupboardAndBed, table, standing)
        assertEquals("No places hit", night.countLabel)
        assertFalse(night.saferRoomPossible)
    }

    @Test
    fun aRecordForFixesTheNightDoesNotAllowIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { record(first, shelf) }
        assertThrows(IllegalArgumentException::class.java) { record(second, shelfAndBed) }
        assertThrows(IllegalArgumentException::class.java) { record(third, none) }
    }

    @Test
    fun aPlaceCannotBeHitByNothing() {
        assertThrows(IllegalArgumentException::class.java) {
            NightRecord(night = 1, fixes = none, hit = mapOf(Place.WAY_OUT to emptyList()), saferRoomPossible = false)
        }
    }

    @Test
    fun threeNightsAreKeptInOrder() {
        var nights = ThreeNights()
        assertEquals(1, nights.nextNight)
        nights = nights.keep(record(first, none))
        assertEquals(2, nights.nextNight)
        assertFalse(nights.complete)
        nights = nights.keep(record(second, shelf)).keep(record(third, cupboardAndBed))
        assertTrue(nights.complete)
        assertNull(nights.nextNight)
        assertEquals(listOf(1, 2, 3), nights.nights.map { it.night })
        assertEquals(listOf(none, shelf, cupboardAndBed), nights.nights.map { it.fixes })
        assertEquals(listOf("2 of 3 places hit", "1 of 3 places hit", "1 of 3 places hit"), nights.nights.map { it.countLabel })
        assertEquals(shelf, nights.night(2)?.fixes)
        assertNull(ThreeNights().night(1))
    }

    @Test
    fun aNightCannotBePlayedBeforeTheOneBeforeIt() {
        assertThrows(IllegalArgumentException::class.java) { ThreeNights().keep(record(second, shelf)) }
        assertThrows(IllegalArgumentException::class.java) { ThreeNights(listOf(record(second, shelf))) }
        assertThrows(IllegalArgumentException::class.java) { ThreeNights(listOf(record(first, none), record(third, shelfAndBed))) }
    }

    @Test
    fun playThisNightAgainIsOfferedOnlyWhereASaferRoomWasPossible() {
        val nights = ThreeNights().keep(record(first, none)).keep(record(second, bed)).keep(record(third, cupboardAndBed))
        assertEquals(listOf(3), nights.playAgainOffered)
        assertEquals(listOf(false, false, true), nights.nights.map { it.playAgainOffered })
        assertEquals("Play this night again", NightWords.PLAY_AGAIN)
    }

    @Test
    fun aNightPlayedAgainTakesThePlaceOfItsEarlierRecord() {
        val played = ThreeNights().keep(record(first, none)).keep(record(second, bed)).keep(record(third, cupboardAndBed))
        val again = played.keep(record(third, shelfAndCupboard))
        assertEquals(listOf(1, 2, 3), again.nights.map { it.night })
        assertEquals(shelfAndCupboard, again.night(3)?.fixes)
        assertEquals(bed, again.night(2)?.fixes)
        assertEquals("No places hit", again.night(3)?.countLabel)
        assertEquals(emptyList<Int>(), again.playAgainOffered)
        // An earlier night played again leaves the later ones as they were.
        val earlier = played.keep(record(second, shelf))
        assertEquals(listOf(none, shelf, cupboardAndBed), earlier.nights.map { it.fixes })
    }
}
