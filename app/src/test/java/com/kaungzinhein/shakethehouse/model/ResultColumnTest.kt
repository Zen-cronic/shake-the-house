package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultColumnTest {
    private val lyingTowardTheRoom = Rot(0f, 0f, -0.70710677f, 0.70710677f)
    private val lyingTowardTheDoor = Rot(0f, 0f, 0.70710677f, 0.70710677f)

    /** The unfixed room as the stored shake leaves it: shelf across the door, cupboard on the bed. */
    private fun unfixedAfterTheShake(): Outcome {
        val layout = Room.layout(Fixes())
        val poses = layout.items.associate { it.id to it.startPose } +
            (Room.SHELF to Pose(Vec3(0.69f, 0.16f, -1.04f), lyingTowardTheDoor)) +
            (Room.CUPBOARD to Pose(Vec3(-0.84f, 0.58f, -0.07f), lyingTowardTheRoom))
        return PlaceTracker(layout).outcome(poses)
    }

    /** Shelf strapped and bed moved: the cupboard comes down on the open floor. */
    private fun twoFixesAfterTheShake(): Outcome {
        val layout = Room.layout(Fixes(shelfStrapped = true, bedMoved = true))
        val poses = layout.items.associate { it.id to it.startPose } +
            (Room.CUPBOARD to Pose(Vec3(-0.57f, 0.18f, -0.07f), lyingTowardTheRoom))
        return PlaceTracker(layout).outcome(poses)
    }

    @Test
    fun theUnfixedRoomFillsItsColumn() {
        val column = ResultColumn.of(unfixedAfterTheShake())
        assertEquals(listOf("cupboard"), column.whereYouSleep)
        assertTrue(column.whereYouShelter.isEmpty())
        assertEquals(listOf("shelf"), column.inTheWayOut)
        assertEquals(2, column.heavyItemsInPlaces)
        assertEquals(3, column.heavyItemsTotal)
        assertTrue(column.wayOutBlocked)
        assertTrue(column.downElsewhere.isEmpty())
    }

    @Test
    fun aCountOfNoneNeverHidesAHeavyItemOnTheFloor() {
        val column = ResultColumn.of(twoFixesAfterTheShake())
        assertEquals(0, column.heavyItemsInPlaces)
        assertFalse(column.wayOutBlocked)
        assertEquals(listOf("cupboard"), column.downElsewhere)
    }

    @Test
    fun aStandingRoomHasNothingInAnyCell() {
        val layout = Room.layout(Fixes(shelfStrapped = true, bedMoved = true, cupboardStrapped = true))
        val column = ResultColumn.of(PlaceTracker(layout).outcome(layout.items.associate { it.id to it.startPose }))
        assertTrue(column.whereYouSleep.isEmpty() && column.whereYouShelter.isEmpty() && column.inTheWayOut.isEmpty())
        assertEquals(0, column.heavyItemsInPlaces)
        assertTrue(column.downElsewhere.isEmpty())
    }

    @Test
    fun aLightItemIsNeverNamedBesideTheHeavyCount() {
        // The lamp lying where you shelter: it is logged, and it is in neither the rows nor the count.
        val layout = Room.layout(Fixes())
        val lamp = layout.items.first { it.id == Room.LAMP }
        val underTheDesk = Pose(Vec3(0f, lamp.halfSize.x, 1.0f), lyingTowardTheRoom)
        val outcome = PlaceTracker(layout).outcome(layout.items.associate { it.id to it.startPose } + (Room.LAMP to underTheDesk))
        assertTrue(Place.SHELTER in outcome.item(Room.LAMP).places)
        val column = ResultColumn.of(outcome)
        assertTrue(column.whereYouShelter.isEmpty())
        assertEquals(0, column.heavyItemsInPlaces)
        assertTrue(column.downElsewhere.isEmpty())
    }

    @Test
    fun namesReadAsASentence() {
        assertEquals("", ResultColumn.inASentence(emptyList(), "and"))
        assertEquals("cupboard", ResultColumn.inASentence(listOf("cupboard"), "and"))
        assertEquals("shelf and cupboard", ResultColumn.inASentence(listOf("shelf", "cupboard"), "and"))
        assertEquals("shelf, cupboard and bed", ResultColumn.inASentence(listOf("shelf", "cupboard", "bed"), "and"))
    }

    @Test
    fun theLifeSizeViewSpeaksOfTheRoomOnShowOnlyOnceItIsAtRest() {
        val before = unfixedAfterTheShake()
        val after = twoFixesAfterTheShake()
        assertNull(ResultColumn.onShow(Fixes(), settled = false, before = before, after = after))
        assertSame(before, ResultColumn.onShow(Fixes(), settled = true, before = before, after = after))
        assertSame(after, ResultColumn.onShow(Fixes(bedMoved = true), settled = true, before = before, after = after))
        assertNull(ResultColumn.onShow(Fixes(cupboardStrapped = true), settled = true, before = before, after = null))
    }
}
