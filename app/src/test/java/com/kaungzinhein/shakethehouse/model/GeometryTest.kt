package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeometryTest {
    private val zone = Zone(Vec3(0f, 0f, 0f), Vec3(1f, 2f, 1f))
    private val half = Vec3(0.16f, 0.9f, 0.4f)

    @Test
    fun uprightBoxInsideAZoneOverlapsIt() {
        assertTrue(Boxes.overlaps(Vec3(0.5f, 0.9f, 0.5f), half, Rot.IDENTITY, zone))
    }

    @Test
    fun boxBesideAZoneDoesNotOverlapIt() {
        assertFalse(Boxes.overlaps(Vec3(1.5f, 0.9f, 0.5f), half, Rot.IDENTITY, zone))
    }

    @Test
    fun boxThatOnlyTouchesTheEdgeDoesNotCount() {
        assertFalse(Boxes.overlaps(Vec3(1.16f, 0.9f, 0.5f), half, Rot.IDENTITY, zone))
    }

    @Test
    fun boxLyingOnItsSideReachesAZoneItMissedWhileUpright() {
        // Upright at x = 1.5 the box misses the zone. Tipped over towards it, its length reaches in.
        val onItsSide = Rot(0f, 0f, 0.70710677f, 0.70710677f)
        assertFalse(Boxes.overlaps(Vec3(1.5f, 0.9f, 0.5f), half, Rot.IDENTITY, zone))
        assertTrue(Boxes.overlaps(Vec3(1.5f, 0.16f, 0.5f), half, onItsSide, zone))
    }

    @Test
    fun turnedBoxIsTestedAlongItsOwnAxes() {
        // A long thin box turned 45 degrees near a zone corner: its bounding box overlaps, the box does not.
        val thin = Vec3(1f, 0.1f, 0.05f)
        val centre = Vec3(1.6f, 1f, 1.6f)
        val pointingAway = Rot.aboutY(45f)
        assertFalse(Boxes.overlaps(centre, thin, pointingAway, zone))
        assertTrue(Boxes.overlaps(centre, thin, Rot.aboutY(-45f), zone))
    }

    @Test
    fun tiltIsZeroUprightAndNinetyOnTheSide() {
        assertEquals(0f, Boxes.tiltDegrees(Rot.IDENTITY), 0.01f)
        assertEquals(90f, Boxes.tiltDegrees(Rot(0f, 0f, 0.70710677f, 0.70710677f)), 0.05f)
        assertEquals(0f, Boxes.tiltDegrees(Rot.aboutY(90f)), 0.01f)
    }

    @Test
    fun rotatingAndRotatingBackReturnsTheVector() {
        val q = Rot.aboutY(37f)
        val v = Vec3(1f, 2f, 3f)
        val back = q.inverse().rotate(q.rotate(v))
        assertEquals(v.x, back.x, 1e-4f)
        assertEquals(v.y, back.y, 1e-4f)
        assertEquals(v.z, back.z, 1e-4f)
    }

    @Test
    fun quarterTurnAboutYSendsXToMinusZ() {
        val turned = Rot.aboutY(90f).rotate(Vec3(1f, 0f, 0f))
        assertEquals(0f, turned.x, 1e-4f)
        assertEquals(-1f, turned.z, 1e-4f)
    }

    @Test
    fun angleBetweenRotationsIgnoresTheSignOfTheQuaternion() {
        val a = Rot.aboutY(30f)
        val b = Rot(-a.x, -a.y, -a.z, -a.w)
        assertEquals(0f, a.angleTo(b), 0f)
        assertEquals(30f, Rot.IDENTITY.angleTo(a), 0.01f)
    }

    @Test
    fun aRotationAboutSeveralAxesIsAtZeroDegreesFromItself() {
        val n = 1f / kotlin.math.sqrt(54f)
        val q = Rot(2f * n, 3f * n, 4f * n, 5f * n)
        assertEquals(0f, q.angleTo(q), 0f)
    }

    @Test
    fun verySmallAnglesAreNotLostToRounding() {
        val a = Rot.aboutY(20f)
        assertEquals(0f, a.angleTo(a), 0f)
        assertEquals(0.01f, a.angleTo(Rot.aboutY(20.01f)), 0.001f)
        assertEquals(0.02f, Boxes.tiltDegrees(Rot(0f, 0f, 0.00017453292f, 1f)), 0.001f)
    }
}
