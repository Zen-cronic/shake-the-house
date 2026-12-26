package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettledRoomsTest {
    private fun settledFor(fixes: Fixes): Settled {
        val layout = Room.layout(fixes)
        val poses = layout.items.associate { it.id to it.startPose }
        return Settled(poses, PlaceTracker(layout).outcome(poses), EndState.hash(poses))
    }

    @Test
    fun aRoomHasNoResultUntilOneIsKept() {
        val rooms = SettledRooms(tries = 2)
        assertNull(rooms.of(Fixes()))
        assertTrue(rooms.worthTrying(Fixes()))
    }

    @Test
    fun theKeptResultIsTheOneGivenBack() {
        val rooms = SettledRooms(tries = 2)
        val kept = settledFor(Fixes())
        rooms.keep(Fixes(), kept)
        assertSame(kept, rooms.of(Fixes()))
        assertEquals(kept.hash, rooms.of(Fixes())!!.hash)
        assertFalse(rooms.worthTrying(Fixes()))
    }

    @Test
    fun eachSetOfFixesHasItsOwnResult() {
        val rooms = SettledRooms(tries = 2)
        rooms.keep(Fixes(), settledFor(Fixes()))
        assertNull(rooms.of(Fixes(shelfStrapped = true)))
        assertNull(rooms.of(Fixes(cupboardStrapped = true)))
        assertNull(rooms.of(Fixes(bedMoved = true)))
        val all = Fixes(shelfStrapped = true, bedMoved = true, cupboardStrapped = true)
        rooms.keep(all, settledFor(all))
        assertNotEquals(rooms.of(Fixes())!!.hash, rooms.of(all)!!.hash)
    }

    @Test
    fun aRoomThatKeepsFailingIsGivenUpOn() {
        val rooms = SettledRooms(tries = 2)
        assertTrue(rooms.failed(Fixes()))
        assertTrue(rooms.worthTrying(Fixes()))
        assertFalse(rooms.failed(Fixes()))
        assertFalse(rooms.worthTrying(Fixes()))
        // Another room is not affected.
        assertTrue(rooms.worthTrying(Fixes(bedMoved = true)))
    }

    @Test
    fun aKeptResultClearsEarlierFailures() {
        val rooms = SettledRooms(tries = 2)
        rooms.failed(Fixes())
        rooms.keep(Fixes(), settledFor(Fixes()))
        assertFalse(rooms.worthTrying(Fixes()))
        assertEquals(settledFor(Fixes()).hash, rooms.of(Fixes())!!.hash)
        // The count starts again: one more failure is the first of two, not the second.
        assertTrue(rooms.failed(Fixes()))
    }

    @Test
    fun theEndStateTextIsTheSameForTheSamePosesAndChangesWithAnyNumber() {
        val poses = Room.layout(Fixes()).items.associate { it.id to it.startPose }
        assertEquals(EndState.hash(poses), EndState.hash(LinkedHashMap(poses)))
        val shelf = poses.getValue(Room.SHELF)
        val nudged = poses + (Room.SHELF to Pose(shelf.position + Vec3(Math.ulp(shelf.position.x), 0f, 0f), shelf.rotation))
        assertNotEquals(EndState.hash(poses), EndState.hash(nudged))
    }

    @Test
    fun theEndStateTextOfTheStandingRoomIsPinned() {
        // Guards the way the text is made: the hashes written down from emulator runs stay comparable.
        val poses = Room.layout(Fixes()).items.associate { it.id to it.startPose }
        assertEquals("db16a665c64866b0", EndState.hash(poses))
    }
}
