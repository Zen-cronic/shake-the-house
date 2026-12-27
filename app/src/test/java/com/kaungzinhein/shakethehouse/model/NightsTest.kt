package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NightsTest {
    private val table = OutcomeTable.from(
        listOf(File("src/main/assets/rooms_at_rest.txt"), File("app/src/main/assets/rooms_at_rest.txt")).first { it.isFile }.readText()
    )
    private val everyFix = Fix.entries.toSet()

    private val none = Fixes()
    private val shelf = Fixes(shelfStrapped = true)
    private val cupboard = Fixes(cupboardStrapped = true)
    private val bed = Fixes(bedMoved = true)
    private val shelfAndCupboard = Fixes(shelfStrapped = true, cupboardStrapped = true)
    private val shelfAndBed = Fixes(shelfStrapped = true, bedMoved = true)
    private val cupboardAndBed = Fixes(cupboardStrapped = true, bedMoved = true)
    private val allThree = Fixes(shelfStrapped = true, cupboardStrapped = true, bedMoved = true)

    private fun counts(night: Night) = night.kit.rooms().map { table.of(it).count }

    @Test
    fun aSetOfFixesAndItsRoomAreTheSameThing() {
        for (room in EightRooms.inOrder) assertEquals(room, roomWith(room.used))
        assertEquals(emptySet<Fix>(), none.used)
        assertEquals(setOf(Fix.STRAP_CUPBOARD, Fix.MOVE_BED), cupboardAndBed.used)
        assertEquals(everyFix, allThree.used)
    }

    @Test
    fun theFirstNightIsTheRoomAsFound() {
        assertEquals(listOf(none), Nights.plan[0].kit.rooms())
    }

    @Test
    fun theSecondNightTakesExactlyOneOfTheThreeFixes() {
        assertEquals(listOf(shelf, cupboard, bed), Nights.plan[1].kit.rooms())
    }

    @Test
    fun theThirdNightTakesExactlyTwoOfTheThreeFixes() {
        assertEquals(listOf(shelfAndCupboard, shelfAndBed, cupboardAndBed), Nights.plan[2].kit.rooms())
    }

    @Test
    fun thereAreThreeNightsNumberedInOrder() {
        assertEquals(listOf(1, 2, 3), Nights.plan.map { it.number })
        assertEquals(Nights.plan[1], Nights.night(2))
        assertNull(Nights.night(0))
        assertNull(Nights.night(4))
    }

    @Test
    fun theThreeNightsPassTheRules() {
        assertEquals(emptyList<String>(), NightRules.problems(Nights.plan, table))
    }

    @Test
    fun everyNightAfterTheFirstHasARoomThatLeavesAPlaceHit() {
        for (night in Nights.plan.drop(1)) {
            assertTrue("night ${night.number}", night.kit.rooms().any { table.of(it).placesHit.isNotEmpty() })
        }
    }

    @Test
    fun theLastNightHasARoomWithNoPlacesHit() {
        assertTrue(Nights.plan.last().kit.rooms().any { table.of(it).placesHit.isEmpty() })
    }

    @Test
    fun onTheLastNightOnePairOfFixesIsWrongAndItIsThePairThatLeavesTheShelfLoose() {
        val wrong = Nights.plan[2].kit.rooms().filter { table.of(it).count > 0 }
        assertEquals(listOf(cupboardAndBed), wrong)
        assertEquals(setOf(Place.WAY_OUT), table.of(cupboardAndBed).placesHit)
    }

    @Test
    fun onTheSecondNightEveryFixLeavesOnePlaceHitSoNoRoomIsSaferThanAnother() {
        assertEquals(listOf(1, 1, 1), counts(Nights.plan[1]))
        assertFalse(NightRules.someRoomIsSaferThanAnother(Nights.plan[1].kit, table))
        assertFalse(NightRules.saferRoomPossible(Nights.plan[1].kit, 1, table))
        // What differs is the place: the bed with the shelf strapped, the way out with either other fix.
        assertEquals(setOf(Place.SLEEP), table.of(shelf).placesHit)
        assertEquals(setOf(Place.WAY_OUT), table.of(cupboard).placesHit)
        assertEquals(setOf(Place.WAY_OUT), table.of(bed).placesHit)
    }

    @Test
    fun onlyTheLastNightHasOneRoomSaferThanAnother() {
        assertEquals(listOf(false, false, true), Nights.plan.map { NightRules.someRoomIsSaferThanAnother(it.kit, table) })
        assertEquals(listOf(0, 0, 1), counts(Nights.plan[2]))
    }

    @Test
    fun aSaferRoomIsPossibleOnlyBelowTheCountPlayed() {
        val lastKit = Nights.plan[2].kit
        assertTrue(NightRules.saferRoomPossible(lastKit, 1, table))
        assertFalse(NightRules.saferRoomPossible(lastKit, 0, table))
        assertFalse(NightRules.saferRoomPossible(Nights.plan[0].kit, 2, table))
    }

    @Test
    fun aLastNightWithAllThreeFixesIsAForegoneResultAndFailsTheRules() {
        val foregone = Nights.plan.take(2) + Night(3, Kit(everyFix, 3))
        assertEquals(listOf(allThree), foregone.last().kit.rooms())
        assertEquals(
            listOf("Night 3 has no room that leaves a place hit, so there is nothing to get wrong."),
            NightRules.problems(foregone, table),
        )
    }

    @Test
    fun aLastNightThatCannotBeGotRightFailsTheRules() {
        assertEquals(
            listOf("Night 2, the last, has no room with no places hit."),
            NightRules.problems(Nights.plan.take(2), table),
        )
    }

    @Test
    fun nightsOutOfOrderOrMissingFailTheRules() {
        assertEquals(listOf("There are no nights."), NightRules.problems(emptyList(), table))
        assertTrue(NightRules.problems(listOf(Nights.plan[0], Nights.plan[2]), table).contains("The nights are not numbered from 1 in order."))
    }

    @Test
    fun twoOfTheFourRoomsWithOneStrapStillHaveTheWayOutHit() {
        val oneStrap = EightRooms.inOrder.filter { it.shelfStrapped != it.cupboardStrapped }
        assertEquals(listOf(shelf, cupboard, shelfAndBed, cupboardAndBed), oneStrap)
        assertEquals(listOf(cupboard, cupboardAndBed), oneStrap.filter { table.of(it).outcome.wayOutBlocked })
    }

    @Test
    fun withTheBedWhereItIsOneStrapLeavesAPlaceHitWhicheverPieceItGoesOn() {
        assertEquals(setOf(Place.SLEEP), table.of(shelf).placesHit)
        assertEquals(setOf(Place.WAY_OUT), table.of(cupboard).placesHit)
    }

    @Test
    fun withTheBedMovedOneStrapOnTheShelfLeavesNoPlaceHit() {
        assertEquals(emptySet<Place>(), table.of(shelfAndBed).placesHit)
        assertEquals(setOf(Place.WAY_OUT), table.of(cupboardAndBed).placesHit)
    }

    @Test
    fun aKitAllowsOnlyItsOwnFixesInItsOwnNumber() {
        val straps = Kit(setOf(Fix.STRAP_SHELF, Fix.STRAP_CUPBOARD), 1)
        assertEquals(listOf(shelf, cupboard), straps.rooms())
        assertTrue(straps.allows(shelf))
        assertFalse(straps.allows(bed))
        assertFalse(straps.allows(none))
        assertFalse(straps.allows(shelfAndCupboard))
    }

    @Test
    fun aKitCanTakeUpToANumberOfFixes() {
        val upToOne = Kit(everyFix, 0, 1)
        assertEquals(listOf(none, shelf, cupboard, bed), upToOne.rooms())
        assertTrue(NightRules.someRoomIsSaferThanAnother(upToOne, table))
        assertEquals(EightRooms.inOrder, Kit(everyFix, 0, 3).rooms())
    }

    @Test
    fun aKitCannotUseMoreFixesThanItHolds() {
        assertThrows(IllegalArgumentException::class.java) { Kit(setOf(Fix.MOVE_BED), 2) }
        assertThrows(IllegalArgumentException::class.java) { Kit(everyFix, 2, 1) }
        assertThrows(IllegalArgumentException::class.java) { Kit(everyFix, -1, 1) }
    }

    @Test
    fun aChoiceGivesARoomOnlyOnANightWhoseKitAllowsIt() {
        assertEquals(none, Nights.room(1, none))
        assertNull(Nights.room(1, shelf))
        assertEquals(bed, Nights.room(2, bed))
        assertNull(Nights.room(2, none))
        assertNull(Nights.room(2, shelfAndBed))
        assertEquals(shelfAndBed, Nights.room(3, shelfAndBed))
        assertNull(Nights.room(3, allThree))
        assertNull(Nights.room(4, none))
    }
}
