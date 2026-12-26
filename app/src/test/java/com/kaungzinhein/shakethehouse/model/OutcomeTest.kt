package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutcomeTest {
    private val layout = Room.layout(Fixes())
    private val start = layout.items.associate { it.id to it.startPose }

    /** The shelf lying on its long side across the floor in front of the door. */
    private val shelfDown = Pose(Vec3(0.9f, 0.16f, -1.05f), Rot(0f, 0f, 0.70710677f, 0.70710677f))

    @Test
    fun nothingCountsWhenNothingMoved() {
        val outcome = PlaceTracker(layout).outcome(start)
        assertEquals(0, outcome.heavyItemsInPlaces)
        assertFalse(outcome.wayOutBlocked)
        assertTrue(outcome.fallen.isEmpty())
    }

    @Test
    fun theBedDoesNotCountForThePlaceItStartsIn() {
        val outcome = PlaceTracker(layout).outcome(start)
        assertTrue(Place.SLEEP !in outcome.item(Room.BED).places)
    }

    @Test
    fun aShelfLyingAcrossTheDoorBlocksTheWayOut() {
        val outcome = PlaceTracker(layout).outcome(start + (Room.SHELF to shelfDown))
        assertTrue(outcome.wayOutBlocked)
        assertTrue(outcome.item(Room.SHELF).fell)
        assertTrue(Place.WAY_OUT in outcome.item(Room.SHELF).places)
        assertEquals(1, outcome.heavyItemsInPlaces)
    }

    @Test
    fun anItemThatOnlyPassedThroughAPlaceIsNotCounted() {
        val tracker = PlaceTracker(layout)
        tracker.observe(start + (Room.SHELF to shelfDown))
        val outcome = tracker.outcome(start)
        assertTrue(Place.WAY_OUT in outcome.item(Room.SHELF).reached)
        assertTrue(outcome.item(Room.SHELF).places.isEmpty())
        assertEquals(0, outcome.heavyItemsInPlaces)
        assertFalse(outcome.wayOutBlocked)
    }

    @Test
    fun aHeavyItemDownOnTheOpenFloorIsNamedEvenThoughItIsNotCounted() {
        val bedMoved = Room.layout(Fixes(bedMoved = true))
        val poses = bedMoved.items.associate { it.id to it.startPose }
        // The cupboard lying flat on the floor where the bed used to be.
        val cupboardDown = Pose(Vec3(-0.57f, 0.18f, -0.07f), Rot(0f, 0f, -0.70710677f, 0.70710677f))
        val outcome = PlaceTracker(bedMoved).outcome(poses + (Room.CUPBOARD to cupboardDown))
        assertEquals(0, outcome.heavyItemsInPlaces)
        assertEquals(listOf("Cupboard"), outcome.heavyItemsDownElsewhere)
    }

    @Test
    fun aHeavyItemDownInACountedPlaceIsNotNamedTwice() {
        val outcome = PlaceTracker(layout).outcome(start + (Room.SHELF to shelfDown))
        assertEquals(1, outcome.heavyItemsInPlaces)
        assertTrue(outcome.heavyItemsDownElsewhere.isEmpty())
    }

    @Test
    fun aLightItemDownOnTheOpenFloorIsNotNamed() {
        val lampDown = Pose(Vec3(-0.9f, 0.15f, 0.6f), Rot(0f, 0f, 0.70710677f, 0.70710677f))
        val outcome = PlaceTracker(layout).outcome(start + (Room.LAMP to lampDown))
        assertTrue(outcome.item(Room.LAMP).fell)
        assertTrue(outcome.heavyItemsDownElsewhere.isEmpty())
    }

    @Test
    fun aStandingRoomHasNothingDownElsewhere() {
        assertTrue(PlaceTracker(layout).outcome(start).heavyItemsDownElsewhere.isEmpty())
    }

    @Test
    fun aPieceLeaningOnAWallHasTippedAndARockingPieceHasNot() {
        val leaning = Pose(start.getValue(Room.LAMP).position, Rot(0f, 0f, 0.2923717f, 0.9563048f))
        assertTrue(PlaceTracker(layout).outcome(start + (Room.LAMP to leaning)).item(Room.LAMP).fell)
        val rocking = Pose(start.getValue(Room.LAMP).position, Rot(0f, 0f, 0.0871557f, 0.9961947f))
        assertFalse(PlaceTracker(layout).outcome(start + (Room.LAMP to rocking)).item(Room.LAMP).fell)
    }

    @Test
    fun theLampIsNotCountedAsAHeavyItemAndDoesNotBlockTheWayOut() {
        val lampDown = Pose(Vec3(1.25f, 0.15f, -1.1f), Rot(0f, 0f, 0.70710677f, 0.70710677f))
        val outcome = PlaceTracker(layout).outcome(start + (Room.LAMP to lampDown))
        assertTrue(Place.WAY_OUT in outcome.item(Room.LAMP).places)
        assertEquals(0, outcome.heavyItemsInPlaces)
        assertFalse(outcome.wayOutBlocked)
    }

    @Test
    fun heavyItemsAreTheShelfTheCupboardAndTheBed() {
        assertEquals(3, PlaceTracker(layout).outcome(start).heavyItemsTotal)
    }

    @Test
    fun aCupboardLyingOnTheBedCountsForWhereYouSleep() {
        val cupboardDown = Pose(Vec3(-0.94f, 0.58f, -0.075f), Rot(0f, 0f, -0.70710677f, 0.70710677f))
        val outcome = PlaceTracker(layout).outcome(start + (Room.CUPBOARD to cupboardDown))
        assertTrue(Place.SLEEP in outcome.item(Room.CUPBOARD).places)
    }

    @Test
    fun movingTheBedMovesThePlaceWhereYouSleep() {
        val moved = Room.layout(Fixes(bedMoved = true))
        assertTrue(moved.sleepZone.min.x > 0.9f)
        assertTrue(moved.sleepZone.max.x <= Room.HALF_WIDTH)
        assertTrue(moved.sleepZone.max.z <= Room.HALF_DEPTH)
    }

    @Test
    fun strappingTheShelfAddsAStopAndLeavesItFreeToRock() {
        val strapped = Room.layout(Fixes(shelfStrapped = true)).items.first { it.id == Room.SHELF }
        assertFalse(strapped.anchored)
        val stop = strapped.strapStop!!
        val shelfFront = strapped.centre.x - strapped.halfSize.x
        assertEquals(Room.STRAP_SLACK, shelfFront - stop.max.x, 1e-4f)
        assertEquals(null, layout.items.first { it.id == Room.SHELF }.strapStop)
    }

    @Test
    fun noFurnitureStartsInsideAnotherPieceOrOutsideTheRoom() {
        for (fixes in listOf(Fixes(), Fixes(true, false), Fixes(false, true), Fixes(true, true))) {
            val items = Room.layout(fixes).items
            for (item in items) {
                val quarter = (item.yawDegrees / 90f).toInt() % 2 != 0
                val hx = if (quarter) item.halfSize.z else item.halfSize.x
                val hz = if (quarter) item.halfSize.x else item.halfSize.z
                assertTrue("${item.id} inside the room", item.centre.x - hx >= -Room.HALF_WIDTH - 1e-4f && item.centre.x + hx <= Room.HALF_WIDTH + 1e-4f)
                assertTrue("${item.id} inside the room", item.centre.z - hz >= -Room.HALF_DEPTH - 1e-4f && item.centre.z + hz <= Room.HALF_DEPTH + 1e-4f)
                assertEquals("${item.id} stands on the floor", item.halfSize.y, item.centre.y, 1e-4f)
                for (other in items) {
                    if (other.id <= item.id) continue
                    val zone = Zone(other.centre - footprint(other), other.centre + footprint(other))
                    assertFalse("${item.id} overlaps ${other.id}", Boxes.overlaps(item.centre, item.halfSize, item.startPose.rotation, zone))
                }
            }
        }
    }

    private fun footprint(item: Item): Vec3 {
        val quarter = (item.yawDegrees / 90f).toInt() % 2 != 0
        return if (quarter) Vec3(item.halfSize.z, item.halfSize.y, item.halfSize.x) else item.halfSize
    }

    @Test
    fun twoIdenticalRunsHaveNoSpreadAndTheSameOutcome() {
        val a = PlaceTracker(layout).outcome(start + (Room.SHELF to shelfDown))
        val b = PlaceTracker(layout).outcome(start + (Room.SHELF to shelfDown))
        assertTrue(RunComparison.sameOutcome(listOf(a, b)))
        assertTrue(RunComparison.spread(listOf(a, b)).all { it.positionCm == 0f && it.rotationDegrees == 0f })
    }

    @Test
    fun spreadIsTheLargestGapBetweenAnyTwoRuns() {
        val a = PlaceTracker(layout).outcome(start)
        val nudged = start + (Room.LAMP to Pose(start.getValue(Room.LAMP).position + Vec3(0.03f, 0f, 0.04f), Rot.aboutY(10f)))
        val b = PlaceTracker(layout).outcome(nudged)
        val lamp = RunComparison.spread(listOf(a, b, a)).first { it.id == Room.LAMP }
        assertEquals(5f, lamp.positionCm, 0.01f)
        assertEquals(10f, lamp.rotationDegrees, 0.05f)
    }

    @Test
    fun runsThatEndTheSameButPassedThroughDifferentPlacesAreToldApart() {
        val a = PlaceTracker(layout).outcome(start)
        val tracker = PlaceTracker(layout)
        tracker.observe(start + (Room.SHELF to shelfDown))
        val b = tracker.outcome(start)
        assertTrue(RunComparison.sameOutcome(listOf(a, b)))
        assertFalse(RunComparison.samePlacesReached(listOf(a, b)))
    }

    @Test
    fun runsThatEndDifferentlyAreNotTheSameOutcome() {
        val a = PlaceTracker(layout).outcome(start)
        val b = PlaceTracker(layout).outcome(start + (Room.SHELF to shelfDown))
        assertFalse(RunComparison.sameOutcome(listOf(a, b)))
    }
}
