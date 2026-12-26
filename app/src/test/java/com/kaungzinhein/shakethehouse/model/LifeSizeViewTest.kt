package com.kaungzinhein.shakethehouse.model

import com.kaungzinhein.shakethehouse.sim.ShakeController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LifeSizeViewTest {
    private val layout = Room.layout(Fixes())

    /** The numbers the app uses: eyes under the desk's front edge, facing the near side of the door. */
    private val eye = layout.personFloorPosition + ShakeController.FIGURE_EYE
    private val aim = ShakeController.LIFE_SIZE_AIM
    private val yaw = LifeSizeView.roomYawDegrees(eye, aim)
    private val viewer = Vec3(0.2f, 1.6f, -0.1f)
    private val root = LifeSizeView.rootPosition(viewer, eye, 1f, yaw)

    private fun seen(point: Vec3) = LifeSizeView.seenAt(point, root, 1f, yaw)

    @Test
    fun theFiguresEyesLandOnTheViewersEyes() {
        val at = seen(eye)
        assertEquals(viewer.x, at.x, 1e-4f)
        assertEquals(viewer.y, at.y, 1e-4f)
        assertEquals(viewer.z, at.z, 1e-4f)
    }

    @Test
    fun theAimPointIsStraightAhead() {
        val at = seen(aim)
        assertEquals(0f, LifeSizeView.bearingDegrees(viewer, at), 0.01f)
        assertTrue(at.z < viewer.z)
    }

    @Test
    fun aRoomThatIsNotTurnedIsOnlyMoved() {
        val plain = LifeSizeView.rootPosition(viewer, eye, 1f, 0f)
        assertEquals(viewer.x - eye.x, plain.x, 1e-5f)
        assertEquals(viewer.z - eye.z, plain.z, 1e-5f)
    }

    @Test
    fun onTheTableTheScaleShrinksTheOffset() {
        val small = LifeSizeView.rootPosition(viewer, eye, 0.1f, 0f)
        assertEquals(viewer.x - eye.x * 0.1f, small.x, 1e-5f)
        assertEquals(viewer.y - eye.y * 0.1f, small.y, 1e-5f)
    }

    @Test
    fun theDoorAndTheFloorInFrontOfItAreWithinANarrowViewToTheRight() {
        val doorLeft = seen(Vec3(Room.DOOR_MIN_X, 1f, -Room.HALF_DEPTH))
        val doorRight = seen(Vec3(Room.DOOR_MAX_X, 1f, -Room.HALF_DEPTH))
        val wayOutNear = seen(Vec3(layout.wayOutZone.max.x, 0f, layout.wayOutZone.max.z))
        for (point in listOf(doorLeft, doorRight, wayOutNear)) {
            val bearing = LifeSizeView.bearingDegrees(viewer, point)
            assertTrue("bearing $bearing", bearing > -5f && bearing < 30f)
        }
    }

    @Test
    fun theEyesAreUnderTheDesk() {
        val desk = layout.items.first { it.id == Room.DESK }
        assertTrue(eye.x > desk.centre.x - desk.halfSize.x && eye.x < desk.centre.x + desk.halfSize.x)
        assertTrue(eye.z > desk.centre.z - desk.halfSize.z && eye.z < desk.centre.z + desk.halfSize.z)
        assertTrue(eye.y < desk.centre.y + desk.halfSize.y - 0.05f)
    }

    @Test
    fun theBedDoesNotHideAShelfLyingInFrontOfTheDoor() {
        // A sight line from the eyes to the top of a shelf lying in front of the door (32 cm high)
        // must pass over or beside the bed all the way.
        val bed = layout.items.first { it.id == Room.BED }
        val target = Vec3(1.3f, 0.32f, -1.0f)
        for (i in 1..99) {
            val p = eye + (target - eye) * (i / 100f)
            val overBed = p.x > bed.centre.x - bed.halfSize.x && p.x < bed.centre.x + bed.halfSize.x &&
                p.z > bed.centre.z - bed.halfSize.z && p.z < bed.centre.z + bed.halfSize.z
            if (overBed) assertTrue("at step $i the line is at height ${p.y}", p.y > bed.size.y)
        }
    }
}
