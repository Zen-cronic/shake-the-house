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

    private val loadedWardrobe = Wardrobe(depth = 0.6f, height = 2.0f, width = 0.9f, massKg = 95f, massCentreShare = 0.65f)

    @Test
    fun theTestedRoomHasNoWardrobeAndEvenlyLoadedPieces() {
        assertNull(Room.wardrobeOnTrial)
        val items = Room.layout(Fixes()).items
        assertEquals("Cupboard", items.first { it.id == Room.CUPBOARD }.label)
        assertTrue(items.all { it.massCentreOffset == Vec3.ZERO })
    }

    @Test
    fun aWardrobeOnTrialStandsWhereTheCupboardStandsAndIsCountedTheSameWay() {
        val cupboard = item(Fixes(), Room.CUPBOARD)
        val wardrobe = Room.wardrobeItem(loadedWardrobe, Fixes())
        assertEquals(Room.CUPBOARD, wardrobe.id)
        assertTrue(wardrobe.countsAsHeavy)
        // Back against the same wall, standing on the floor, at the same place along the wall.
        assertEquals(cupboard.centre.x - cupboard.halfSize.x, wardrobe.centre.x - wardrobe.halfSize.x, 1e-5f)
        assertEquals(0f, wardrobe.centre.y - wardrobe.halfSize.y, 1e-5f)
        assertEquals(cupboard.centre.z, wardrobe.centre.z, 1e-5f)
        // It leaves a gap to the bed.
        val bed = item(Fixes(), Room.BED)
        assertTrue(wardrobe.centre.x + wardrobe.halfSize.x < bed.centre.x - bed.halfSize.x)
    }

    @Test
    fun aLoadedWardrobeCarriesItsWeightAboveTheMiddle() {
        val wardrobe = Room.wardrobeItem(loadedWardrobe, Fixes())
        assertEquals(0.3f, wardrobe.massCentreOffset.y, 1e-5f) // 65% of 2 m is 1.3 m, 30 cm above the middle
        assertEquals(0f, wardrobe.massCentreOffset.x, 0f)
        val even = Room.wardrobeItem(loadedWardrobe.copy(massCentreShare = 0.5f), Fixes())
        assertEquals(Vec3.ZERO, even.massCentreOffset)
    }

    @Test
    fun theCupboardStrapFitsAWardrobeOnTrial() {
        assertNull(Room.wardrobeItem(loadedWardrobe, Fixes()).strapStop)
        val wardrobe = Room.wardrobeItem(loadedWardrobe, Fixes(cupboardStrapped = true))
        val stop = wardrobe.strapStop!!
        assertEquals(Room.STRAP_SLACK, stop.min.x - (wardrobe.centre.x + wardrobe.halfSize.x), 1e-4f)
        assertTrue(stop.min.y > wardrobe.size.y * 0.8f && stop.min.y < wardrobe.size.y)
        assertFalse(Boxes.overlaps(wardrobe.centre, wardrobe.halfSize, Rot.IDENTITY, stop))
    }

    @Test
    fun aWardrobeOnTrialIsReadFromFiveNumbers() {
        assertEquals(loadedWardrobe, Wardrobe.parse("0.6, 2.0,0.9,95,0.65"))
        assertNull(Wardrobe.parse(""))
        assertNull(Wardrobe.parse("0.6,2.0,0.9,95"))
        assertNull(Wardrobe.parse("0.6,2.0,0.9,95,high"))
        // A word among five good numbers is refused, not skipped over.
        assertNull(Wardrobe.parse("0.6,2.0,0.9,95,high,0.65"))
        assertNull(Wardrobe.parse("0.6,2.0,0.9,95,0.65,1"))
    }

    @Test
    fun theDeepestWardrobeAllowedStartsClearOfEverythingElse() {
        assertNull(Wardrobe.parse("0.8,2.0,0.9,95,0.65"))
        val deepest = Wardrobe.parse("${Wardrobe.MAX_DEPTH},2.3,1.5,300,0.8")!!
        for (fixes in listOf(Fixes(), Fixes(bedMoved = true))) {
            val wardrobe = Room.wardrobeItem(deepest, fixes)
            val others = Room.layout(fixes).items.filter { it.id != Room.CUPBOARD }
            for (other in others) {
                val zone = Zone(other.centre - other.halfSize, other.centre + other.halfSize)
                val yawed = other.yawDegrees != 0f
                val box = if (yawed) Zone(
                    Vec3(other.centre.x - other.halfSize.z, other.centre.y - other.halfSize.y, other.centre.z - other.halfSize.x),
                    Vec3(other.centre.x + other.halfSize.z, other.centre.y + other.halfSize.y, other.centre.z + other.halfSize.x),
                ) else zone
                assertFalse("${other.id} with $fixes", Boxes.overlaps(wardrobe.centre, wardrobe.halfSize, Rot.IDENTITY, box))
            }
        }
    }

    @Test
    fun theRoomUsesTheWardrobeOnlyWhileOneIsOnTrial() {
        try {
            Room.wardrobeOnTrial = loadedWardrobe
            val items = Room.layout(Fixes()).items
            assertEquals("Wardrobe", items.first { it.id == Room.CUPBOARD }.label)
            assertEquals(5, items.size)
        } finally {
            Room.wardrobeOnTrial = null
        }
        assertEquals("Cupboard", Room.layout(Fixes()).items.first { it.id == Room.CUPBOARD }.label)
    }
}
