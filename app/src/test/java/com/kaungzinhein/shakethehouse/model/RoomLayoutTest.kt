package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomLayoutTest {
    private fun item(fixes: Fixes, id: String) = Room.layout(fixes).items.first { it.id == id }

    @Test
    fun noFixMeansNoStrapAnywhere() {
        assertFalse(Fixes().any)
        assertTrue(Room.layout(Fixes()).items.all { it.strapStop == null })
    }

    @Test
    fun eachStrapHoldsOnlyItsOwnPiece() {
        assertNotNull(item(Fixes(shelfStrapped = true), Room.SHELF).strapStop)
        assertNull(item(Fixes(shelfStrapped = true), Room.CUPBOARD).strapStop)
        assertNotNull(item(Fixes(cupboardStrapped = true), Room.CUPBOARD).strapStop)
        assertNull(item(Fixes(cupboardStrapped = true), Room.SHELF).strapStop)
    }

    @Test
    fun aStrapSitsJustInFrontOfTheTopOfItsPieceWithALittleSlack() {
        for ((fixes, id) in listOf(Fixes(shelfStrapped = true) to Room.SHELF, Fixes(cupboardStrapped = true) to Room.CUPBOARD)) {
            val piece = item(fixes, id)
            val stop = piece.strapStop!!
            // The piece stands against a side wall, so its free face is the one nearer the middle of the room.
            val freeFace = if (piece.centre.x > 0f) piece.centre.x - piece.halfSize.x else piece.centre.x + piece.halfSize.x
            val nearEdge = if (piece.centre.x > 0f) stop.max.x else stop.min.x
            assertEquals(id, Room.STRAP_SLACK, Math.abs(freeFace - nearEdge), 1e-4f)
            // The bar is near the top of the piece and spans its whole width.
            assertTrue(id, stop.min.y > piece.size.y * 0.8f && stop.min.y < piece.size.y)
            assertTrue(id, stop.min.z < piece.centre.z - piece.halfSize.z && stop.max.z > piece.centre.z + piece.halfSize.z)
            // It does not touch the piece while the piece stands straight.
            assertFalse(id, Boxes.overlaps(piece.centre, piece.halfSize, Rot.IDENTITY, stop))
        }
    }

    @Test
    fun aStrapDoesNotChangeWhereAnythingStands() {
        val plain = Room.layout(Fixes()).items.associate { it.id to it.startPose }
        val strapped = Room.layout(Fixes(shelfStrapped = true, cupboardStrapped = true)).items.associate { it.id to it.startPose }
        assertEquals(plain, strapped)
    }

    @Test
    fun movingTheBedTakesItAwayFromTheCupboardAndMovesTheSleepPlaceWithIt() {
        val before = Room.layout(Fixes())
        val after = Room.layout(Fixes(bedMoved = true))
        assertTrue(after.items.first { it.id == Room.BED }.centre.x > before.items.first { it.id == Room.BED }.centre.x + 1f)
        assertTrue(after.sleepZone.min.x > before.sleepZone.max.x - 0.5f)
        assertEquals(before.wayOutZone, after.wayOutZone)
        assertEquals(before.shelterZone, after.shelterZone)
    }

    @Test
    fun anyFixIsReported() {
        assertTrue(Fixes(shelfStrapped = true).any)
        assertTrue(Fixes(bedMoved = true).any)
        assertTrue(Fixes(cupboardStrapped = true).any)
    }
}
