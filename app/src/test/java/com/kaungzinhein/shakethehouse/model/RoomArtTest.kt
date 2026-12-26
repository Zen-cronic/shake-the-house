package com.kaungzinhein.shakethehouse.model

import com.kaungzinhein.shakethehouse.sim.ShakeController
import com.kaungzinhein.shakethehouse.view.Palette
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The art data against the tested room: what is drawn has to fit what collides. */
class RoomArtTest {
    private val layout = Room.layout(Fixes())
    private val everyGroup = RoomArtData.bodies + RoomArtData.fittings

    /** The eight corners of a part, turned and placed the way it is drawn. */
    private fun corners(box: DrawnBox): List<Vec3> =
        (0 until 8).map { i ->
            val corner = Vec3(
                box.size.x * ((i and 1) - 0.5f),
                box.size.y * ((i shr 1 and 1) - 0.5f),
                box.size.z * ((i shr 2 and 1) - 0.5f),
            )
            box.centre + box.rotation.rotate(corner)
        }

    /** How far a point lies outside a box of [size] around [centre]. Zero inside. */
    private fun outside(point: Vec3, centre: Vec3, size: Vec3): Float {
        val dx = max(0f, abs(point.x - centre.x) - size.x / 2f)
        val dy = max(0f, abs(point.y - centre.y) - size.y / 2f)
        val dz = max(0f, abs(point.z - centre.z) - size.z / 2f)
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    @Test
    fun everyDrawnBodyIsATestedBodyAndEveryTestedBodyIsDrawn() {
        assertEquals(layout.items.map { it.id }.toSet(), RoomArtData.bodies.map { it.id }.toSet())
        assertEquals(RoomArtData.bodies.size, RoomArtData.bodies.map { it.id }.distinct().size)
        for (item in layout.items) assertTrue("${item.id} carries blocks of its own", item.parts.isEmpty())
    }

    @Test
    fun everyPartOfABodyStaysWithinOneCentimetreOfItsCollisionBox() {
        for (item in layout.items) {
            val art = RoomArt.body(item.id)!!
            assertTrue("${item.id} has no parts", art.parts.isNotEmpty())
            for (box in RoomArt.boxes(art)) for (corner in corners(box)) {
                val excess = outside(corner, Vec3.ZERO, item.size)
                assertTrue("${item.id} ${box.name} is ${excess * 1000f} mm outside", excess <= 0.01f + 1e-6f)
            }
        }
    }

    @Test
    fun theFigureStaysWithinOneCentimetreOfTheShapeThatTakesTheTouch() {
        val person = RoomArt.fitting(RoomArt.PERSON)!!
        for (box in RoomArt.boxes(person)) for (corner in corners(box)) {
            val excess = outside(corner, RoomArt.personTouchCentre, RoomArt.personTouchSize)
            assertTrue("${box.name} is ${excess * 1000f} mm outside", excess <= 0.01f + 1e-6f)
        }
    }

    @Test
    fun theFigureIsDrawnWhereTheRoomPutsThePersonAndFacesTheWayTheViewerWill() {
        val person = RoomArt.fitting(RoomArt.PERSON)!!
        assertEquals(layout.personFloorPosition, person.origin)
        assertEquals(RoomArt.SHOW_ON_TABLE, person.show)
        val yaw = LifeSizeView.roomYawDegrees(layout.personFloorPosition + ShakeController.FIGURE_EYE, ShakeController.LIFE_SIZE_AIM)
        assertEquals(-yaw, person.yawDegrees, 0.01f)
    }

    @Test
    fun everyColourUsedIsInThePaletteAndListedByItsGroup() {
        assertTrue(RoomArtData.colours.isNotEmpty())
        for (group in everyGroup) {
            for (part in group.parts) {
                val used = listOfNotNull(
                    part.colour,
                    part.settled?.colour, part.occupied?.colour,
                    part.bedMoved?.colour, part.bedMoved?.settled?.colour, part.bedMoved?.occupied?.colour,
                )
                for (colour in used) {
                    assertTrue("${group.id} ${part.name} uses $colour, which the palette does not have", colour in RoomArtData.colours)
                    assertTrue("${group.id} does not list $colour", colour in group.tokens)
                    assertNotNull(Palette.colourOf(colour))
                }
            }
        }
    }

    @Test
    fun paletteColoursAreSixDigitValuesAndAnUnknownNameIsRefused() {
        for ((name, value) in RoomArtData.colours) assertTrue(name, value in 0..0xFFFFFF)
        // Whichever palette is chosen, a colour comes out as the three channels of its value.
        for ((name, value) in RoomArtData.colours) {
            val colour = Palette.colourOf(name)
            assertEquals(name, (value shr 16 and 0xFF) / 255f, colour.r, 1e-6f)
            assertEquals(name, (value shr 8 and 0xFF) / 255f, colour.g, 1e-6f)
            assertEquals(name, (value and 0xFF) / 255f, colour.b, 1e-6f)
        }
        // Three channels that differ, so that a swapped pair cannot pass.
        assertTrue(RoomArtData.colours.values.any { (it shr 16 and 0xFF) != (it shr 8 and 0xFF) && (it shr 8 and 0xFF) != (it and 0xFF) })
        var refused = false
        try {
            Palette.colourOf("no such colour")
        } catch (e: IllegalStateException) {
            refused = true
        }
        assertTrue(refused)
    }

    @Test
    fun everyFittingIsDrawnByExactlyOneRule() {
        for (group in RoomArtData.fittings) {
            val rules = listOf(
                group in RoomArt.fixedFittings,
                group in RoomArt.markings,
                group in RoomArt.straps,
                group.id == RoomArt.PERSON,
            ).count { it }
            assertEquals(group.id, 1, rules)
        }
        val shows = setOf(null, RoomArt.SHOW_ON_TABLE, RoomArt.SHOW_SHELF_STRAPPED, RoomArt.SHOW_CUPBOARD_STRAPPED, RoomArt.SHOW_BED_MOVED)
        for (group in everyGroup) assertTrue("${group.id} show ${group.show}", group.show in shows)
        for (group in everyGroup) for (part in group.parts) {
            assertTrue("${group.id} ${part.name}", part.show == null || part.show == "occupied")
            if (part.hideWhenOccupied != null) assertNotNull(RoomArt.placeOf(part.hideWhenOccupied))
            assertTrue("${group.id} ${part.name} size", part.size.x > 0f && part.size.y > 0f && part.size.z > 0f)
        }
    }

    @Test
    fun aStrapAppearsOnlyWithItsFixAndHoldsATestedBody() {
        assertEquals(2, RoomArt.straps.size)
        for (strap in RoomArt.straps) {
            assertNotNull(layout.items.firstOrNull { it.id == strap.target })
            assertFalse(RoomArt.strapShown(strap, Fixes()))
            assertFalse(RoomArt.strapShown(strap, Fixes(bedMoved = true)))
        }
        val shelf = RoomArt.straps.first { it.target == Room.SHELF }
        val cupboard = RoomArt.straps.first { it.target == Room.CUPBOARD }
        assertTrue(RoomArt.strapShown(shelf, Fixes(shelfStrapped = true)))
        assertFalse(RoomArt.strapShown(shelf, Fixes(cupboardStrapped = true)))
        assertTrue(RoomArt.strapShown(cupboard, Fixes(cupboardStrapped = true)))
        assertFalse(RoomArt.strapShown(cupboard, Fixes(shelfStrapped = true)))
    }

    @Test
    fun aStrapHasOneRunWithWallPartsOnTheWallAndTheRestOnTheFurniture() {
        for (strap in RoomArt.straps) {
            val item = layout.items.first { it.id == strap.target }
            assertEquals(strap.id, 1, strap.parts.count { RoomArt.strapSide(it) == StrapSide.RUN })
            assertTrue(strap.parts.any { RoomArt.strapSide(it) == StrapSide.WALL })
            assertTrue(strap.parts.any { RoomArt.strapSide(it) == StrapSide.FURNITURE })
            val pose = Pose(strap.origin, Rot.aboutY(strap.yawDegrees))
            for (part in strap.parts) {
                val box = RoomArt.placed(RoomArt.boxes(strap.copy(parts = listOf(part))), pose).single()
                for (corner in corners(box)) {
                    val gap = when (RoomArt.strapSide(part)) {
                        StrapSide.WALL -> abs(abs(corner.x) - Room.HALF_WIDTH)
                        else -> outside(corner, item.centre, item.size)
                    }
                    assertTrue("${strap.id} ${part.name} is ${gap * 1000f} mm away", gap <= 0.01f + 1e-6f)
                }
            }
        }
    }

    /** The two ends of a run as it is drawn for [pose]: the wall end first. */
    private fun drawnEnds(strap: StrapLayout, pose: Pose): Pair<Vec3, Vec3> {
        val run = RoomArt.strapRun(strap, pose)!!
        val half = run.turn.rotate(strap.towardsWall) * (strap.restLength * run.stretch / 2f)
        return (run.middle + half) to (run.middle - half)
    }

    private fun assertNear(message: String, expected: Vec3, actual: Vec3, within: Float = 1e-4f) =
        assertTrue("$message: expected $expected, was $actual", (expected - actual).length() <= within)

    @Test
    fun atRestAStrapIsDrawnWhereTheArtDataPutsIt() {
        for (art in RoomArt.straps) {
            val item = layout.items.first { it.id == art.target }
            val strap = RoomArt.strapLayout(art, item)
            val inRoom = Pose(art.origin, Rot.aboutY(art.yawDegrees))
            val band = RoomArt.placed(RoomArt.boxes(art.copy(parts = art.parts.filter { RoomArt.strapSide(it) == StrapSide.RUN })), inRoom).single()
            val run = RoomArt.strapRun(strap, item.startPose)!!
            assertEquals(art.id, 1f, run.stretch, 1e-4f)
            assertNear("${art.id} run", band.centre, run.middle)
            // It lies along the band of the art data, with its top face up.
            val lies = run.turn.rotate(strap.towardsWall)
            assertEquals(art.id, 1f, abs(lies.dot(band.rotation.rotate(Vec3(1f, 0f, 0f)))), 1e-4f)
            assertNear("${art.id} top face", Vec3(0f, 1f, 0f), run.turn.rotate(Vec3(0f, 1f, 0f)))
            // The wall end is the end at the side wall. The other end is on the furniture.
            assertTrue(art.id, abs(abs(strap.wallEnd.x) - Room.HALF_WIDTH) <= 0.01f + 1e-6f)
            assertTrue(art.id, outside(item.centre + item.startPose.rotation.rotate(strap.furnitureEnd), item.centre, item.size) <= 0.01f + 1e-6f)
            // What rides on the furniture comes back to its place in the room when the furniture stands as it starts.
            val expected = RoomArt.placed(RoomArt.boxes(art.copy(parts = art.parts.filter { RoomArt.strapSide(it) == StrapSide.FURNITURE })), inRoom)
            val carried = RoomArt.placed(strap.furniture, item.startPose)
            assertEquals(expected.size, carried.size)
            for ((want, got) in expected.zip(carried)) {
                assertNear("${art.id} ${want.name}", want.centre, got.centre)
                assertEquals(want.name, 0f, got.rotation.angleTo(want.rotation), 1e-2f)
            }
        }
    }

    @Test
    fun theRunOfAStrapFollowsTheFurnitureWhileItsWallEndStaysPut() {
        for (art in RoomArt.straps) {
            val item = layout.items.first { it.id == art.target }
            val strap = RoomArt.strapLayout(art, item)
            val start = item.startPose
            val awayFromWall = if (strap.wallEnd.x > 0f) -1f else 1f
            val poses = listOf(
                // Slid 3 cm away from the wall and 2 cm along it.
                Pose(start.position + Vec3(0.03f * awayFromWall, 0f, 0.02f), start.rotation),
                // Tipped 6 degrees away from the wall and lifted a little.
                Pose(start.position + Vec3(0.02f * awayFromWall, 0.01f, 0f), Rot.aboutZ(-6f * awayFromWall) * start.rotation),
                // Turned 8 degrees on the floor.
                Pose(start.position, Rot.aboutY(8f) * start.rotation),
            )
            for (pose in poses) {
                val (atWall, atFurniture) = drawnEnds(strap, pose)
                assertNear("${art.id} wall end", strap.wallEnd, atWall)
                assertNear("${art.id} furniture end", pose.position + pose.rotation.rotate(strap.furnitureEnd), atFurniture)
                // The run is stretched or shortened to fit, never left at its length at rest.
                val length = (atWall - atFurniture).length()
                assertEquals(art.id, length / strap.restLength, RoomArt.strapRun(strap, pose)!!.stretch, 1e-5f)
            }
            // A slide away from the wall makes the run longer.
            assertTrue(art.id, RoomArt.strapRun(strap, poses[0])!!.stretch > 1f)
        }
    }

    @Test
    fun aStrapWithoutExactlyOneRunIsRefused() {
        val art = RoomArt.straps.first()
        val item = layout.items.first { it.id == art.target }
        for (broken in listOf(
            art.copy(parts = art.parts.filter { RoomArt.strapSide(it) != StrapSide.RUN }),
            art.copy(parts = art.parts + art.parts.filter { RoomArt.strapSide(it) == StrapSide.RUN }),
        )) {
            var refused = false
            try {
                RoomArt.strapLayout(broken, item)
            } catch (e: IllegalStateException) {
                refused = true
            }
            assertTrue(refused)
        }
    }

    @Test
    fun everyCountedPlaceHasExactlyOneMarking() {
        for (place in Place.values()) {
            assertEquals(place.name, 1, RoomArt.markings.count { RoomArt.placeOf(it.zone) == place })
        }
        assertEquals(Place.values().size, RoomArt.markings.count { it.zone != null })
    }

    @Test
    fun aMarkingIsPlainLinesUntilTheRoomHasSettled() {
        for (group in RoomArt.markings.filter { it.zone != null }) {
            val lines = RoomArt.markingBoxes(group, MarkingState())
            assertEquals(group.id, 4, lines.size)
            for (line in lines) {
                assertEquals("tape", line.colour)
                assertEquals(0.038f, minOf(line.size.x, line.size.z), 1e-6f)
            }
        }
    }

    @Test
    fun aSettledMarkingIsAWideBandAndAnOccupiedOneTurnsDarkWithStripes() {
        for (group in RoomArt.markings.filter { it.zone != null }) {
            val place = RoomArt.placeOf(group.zone)!!
            val clear = RoomArt.markingBoxes(group, MarkingState(settled = true))
            assertEquals(4, clear.size)
            for (band in clear) {
                assertEquals("tape", band.colour)
                assertEquals(0.12f, minOf(band.size.x, band.size.z), 1e-6f)
            }
            val blocked = RoomArt.markingBoxes(group, MarkingState(settled = true, occupied = setOf(place)))
            assertEquals(14, blocked.size)
            assertEquals(4, blocked.count { it.colour == "ink" })
            assertEquals(10, blocked.count { it.colour == "paper" })
            assertTrue(blocked.none { it.colour == "tape" })
            // Another place being blocked does not change this one.
            val other = Place.values().first { it != place }
            assertEquals(clear, RoomArt.markingBoxes(group, MarkingState(settled = true, occupied = setOf(other))))
            // Nothing counts as blocked before the room has settled.
            assertEquals(
                RoomArt.markingBoxes(group, MarkingState()),
                RoomArt.markingBoxes(group, MarkingState(occupied = setOf(place))),
            )
        }
    }

    @Test
    fun theStripesOfABlockedMarkingLieOnItsBands() {
        for (moved in listOf(false, true)) for (group in RoomArt.markings.filter { it.zone != null }) {
            val place = RoomArt.placeOf(group.zone)!!
            val boxes = RoomArt.markingBoxes(group, MarkingState(bedMoved = moved, settled = true, occupied = setOf(place)))
            val bands = boxes.filter { it.colour == "ink" }
            assertEquals("${group.id} moved=$moved", 4, bands.size)
            assertEquals("${group.id} moved=$moved", 10, boxes.count { it.colour == "paper" })
            for (stripe in boxes.filter { it.colour == "paper" }) {
                assertTrue(stripe.centre.y - stripe.size.y / 2f >= bands.maxOf { it.centre.y + it.size.y / 2f } - 1e-6f)
                for (corner in corners(stripe)) {
                    val onABand = bands.any { abs(corner.x - it.centre.x) <= it.size.x / 2f + 1e-4f && abs(corner.z - it.centre.z) <= it.size.z / 2f + 1e-4f }
                    assertTrue("${group.id} ${stripe.name} runs past its band", onABand)
                }
            }
        }
    }

    @Test
    fun theSleepMarkingGoesWithTheMovedBedAndTheBedOutlineShowsOnlyThen() {
        val sleep = RoomArt.markings.first { it.zone == "sleep" }
        val outline = RoomArt.markings.first { it.show == RoomArt.SHOW_BED_MOVED }
        val usual = Room.layout(Fixes()).items.first { it.id == Room.BED }
        val moved = Room.layout(Fixes(bedMoved = true)).items.first { it.id == Room.BED }

        val at = RoomArt.markingPose(sleep, MarkingState())
        assertEquals(usual.centre.x, at.position.x, 1e-6f)
        assertEquals(usual.centre.z, at.position.z, 1e-6f)
        val then = RoomArt.markingPose(sleep, MarkingState(bedMoved = true))
        assertEquals(moved.centre.x, then.position.x, 1e-6f)
        assertEquals(moved.centre.z, then.position.z, 1e-6f)
        assertEquals(0f, then.rotation.angleTo(moved.startPose.rotation), 1e-3f)

        assertTrue(RoomArt.markingBoxes(outline, MarkingState()).isEmpty())
        assertEquals(4, RoomArt.markingBoxes(outline, MarkingState(bedMoved = true)).size)
        assertEquals(4, RoomArt.markingBoxes(outline, MarkingState(bedMoved = true, settled = true)).size)
        // With something heavy on the moved bed the outline gives way to the blocked marking.
        assertTrue(RoomArt.markingBoxes(outline, MarkingState(bedMoved = true, settled = true, occupied = setOf(Place.SLEEP))).isEmpty())
        assertEquals(Pose(outline.origin, Rot.aboutY(outline.yawDegrees)).position, RoomArt.markingPose(outline, MarkingState(bedMoved = true)).position)
    }

    @Test
    fun theMovedBedsMarkingTakesItsOwnSizesBeforeTheSettledOnes() {
        val sleep = RoomArt.markings.first { it.zone == "sleep" }
        val near = sleep.parts.first { it.name == "near" }
        val moved = near.bedMoved!!
        val base = RoomArt.markingBoxes(sleep, MarkingState(bedMoved = true)).first { it.name == "near" }
        assertEquals(moved.size, base.size)
        val settled = RoomArt.markingBoxes(sleep, MarkingState(bedMoved = true, settled = true)).first { it.name == "near" }
        assertEquals(moved.settled!!.size, settled.size)
        assertEquals("tape", settled.colour)
        val blocked = RoomArt.markingBoxes(sleep, MarkingState(bedMoved = true, settled = true, occupied = setOf(Place.SLEEP))).first { it.name == "near" }
        assertEquals("ink", blocked.colour)
        assertEquals(moved.settled!!.size, blocked.size)
    }

    @Test
    fun onlyHeavyPiecesThatCameToRestInAPlaceBlockIt() {
        fun result(id: String, heavy: Boolean, places: Set<Place>, reached: Set<Place>) =
            ItemResult(id, id, heavy, Pose(Vec3.ZERO, Rot.IDENTITY), 0f, 0f, false, places, reached)
        val outcome = Outcome(
            items = listOf(
                result("shelf", true, setOf(Place.WAY_OUT), setOf(Place.WAY_OUT)),
                result("cupboard", true, emptySet(), setOf(Place.SLEEP)),
                result("lamp", false, setOf(Place.SHELTER), setOf(Place.SHELTER)),
            ),
            wayOutBlocked = true,
            heavyItemsInPlaces = 1,
            heavyItemsTotal = 2,
        )
        assertEquals(setOf(Place.WAY_OUT), RoomArt.occupiedPlaces(outcome))
    }

    @Test
    fun turnsAreAppliedAboutZThenYThenX() {
        val turned = Rot.turns(90f, 0f, 90f).rotate(Vec3(1f, 0f, 0f))
        // About z first: x goes to y. Then about x: y goes to z.
        assertEquals(0f, turned.x, 1e-6f)
        assertEquals(0f, turned.y, 1e-6f)
        assertEquals(1f, turned.z, 1e-6f)
        assertEquals(Rot.IDENTITY, Rot.turns(0f, 0f, 0f))
        val quarter = Rot.turns(0f, 90f, 0f).rotate(Vec3(0f, 0f, 1f))
        assertEquals(1f, quarter.x, 1e-6f)
    }

    @Test
    fun theTurnBetweenTwoDirectionsTakesOneOntoTheOther() {
        val from = Vec3(1f, 0f, 0f)
        val to = Vec3(0.9f, -0.1f, 0.2f)
        val turned = Rot.between(from, to).rotate(from)
        val unit = to * (1f / to.length())
        assertEquals(unit.x, turned.x, 1e-5f)
        assertEquals(unit.y, turned.y, 1e-5f)
        assertEquals(unit.z, turned.z, 1e-5f)
        assertEquals(0f, Rot.between(from, from).angleTo(Rot.IDENTITY), 1e-3f)
    }

    @Test
    fun theTurnBetweenOppositeDirectionsIsAHalfTurn() {
        for (from in listOf(Vec3(1f, 0f, 0f), Vec3(0f, 2f, 0f), Vec3(0.3f, -0.4f, 0.5f))) {
            val turned = Rot.between(from, from * -1f).rotate(from)
            assertNear("half turn of $from", from * -1f, turned, 1e-5f)
        }
    }

    @Test
    fun aPlainBoxIsTwelveTrianglesFacingOutwards() {
        val box = DrawnBox("box", Vec3(1f, 2f, 3f), Vec3(0.2f, 0.4f, 0.6f), Rot.IDENTITY, 0f, "ink")
        val mesh = ArtMeshes.of(listOf(box))
        assertEquals(12, mesh.triangles)
        checkMesh(mesh, box)
    }

    @Test
    fun aBevelledBoxKeepsItsSizeAndFacesOutwards() {
        val box = DrawnBox("box", Vec3(-1f, 0.5f, 0f), Vec3(0.3f, 0.2f, 0.5f), Rot.turns(20f, 30f, 40f), 0.04f, "ink")
        val mesh = ArtMeshes.of(listOf(box))
        assertEquals(108, mesh.triangles)
        checkMesh(mesh, box)
        // The faces still reach the full size of the box.
        val local = (0 until mesh.positions.size / 3).map {
            box.rotation.inverse().rotate(Vec3(mesh.positions[3 * it], mesh.positions[3 * it + 1], mesh.positions[3 * it + 2]) - box.centre)
        }
        assertEquals(0.15f, local.maxOf { it.x }, 1e-5f)
        assertEquals(-0.1f, local.minOf { it.y }, 1e-5f)
        assertEquals(0.25f, local.maxOf { it.z }, 1e-5f)
    }

    @Test
    fun theWholeRoomTurnsIntoTriangles() {
        var boxes = 0
        for (group in everyGroup) {
            val all = group.parts.map { part -> RoomArt.boxes(group.copy(parts = listOf(part.copy(show = null)))).single() }
            val mesh = ArtMeshes.of(all)
            assertEquals(group.id, all.count { it.bevel > 0f } * 108 + all.count { it.bevel <= 0f } * 12, mesh.triangles)
            boxes += all.size
        }
        assertEquals(RoomArtData.bodies.sumOf { it.parts.size } + RoomArtData.fittings.sumOf { it.parts.size }, boxes)
    }

    @Test
    fun aFaceIsShadedByTheWayItLooks() {
        val up = Palette.shadeOf(Vec3(0f, 1f, 0f))
        val front = Palette.shadeOf(Vec3(0f, 0f, 1f))
        val side = Palette.shadeOf(Vec3(1f, 0f, 0f))
        val under = Palette.shadeOf(Vec3(0f, -1f, 0f))
        // A face that looks up keeps the palette colour exactly.
        assertEquals(1f, up, 0f)
        assertTrue(up > front && front > side && side > under)
        // A front face stays close to its colour, and a box still reads as solid.
        assertTrue("top to front step ${up - front}", up - front in 0.05f..0.12f)
        assertTrue("front to side step ${front - side}", front - side in 0.08f..0.25f)
        assertTrue(under >= 0.6f)
        // The two faces across a box from each other are drawn alike.
        assertEquals(front, Palette.shadeOf(Vec3(0f, 0f, -1f)), 0f)
        assertEquals(side, Palette.shadeOf(Vec3(-1f, 0f, 0f)), 0f)
        // A cut edge lies between the two faces it joins, and the length of the direction does not matter.
        val cut = Palette.shadeOf(Vec3(0f, 1f, 1f))
        assertTrue(cut < up && cut > front)
        assertEquals(cut, Palette.shadeOf(Vec3(0f, 0.2f, 0.2f)), 1e-6f)
        val lowCut = Palette.shadeOf(Vec3(1f, -1f, 0f))
        assertTrue(lowCut < side && lowCut > under)
    }

    @Test
    fun aShadeIsHandedOverAsAnAmountOfLight() {
        // Mesh colours are amounts of light, so a shade is turned before it is given to a mesh.
        assertEquals(1f, Palette.lightOf(1f), 0f)
        assertEquals(0f, Palette.lightOf(0f), 0f)
        assertEquals(0.2140f, Palette.lightOf(0.5f), 1e-4f)
        assertEquals(0.0031f, Palette.lightOf(0.04f), 1e-4f)
        var last = -1f
        for (i in 0..100) {
            val light = Palette.lightOf(i / 100f)
            assertTrue(light > last)
            last = light
        }
    }

    @Test
    fun everyDrawnFaceOfTheRoomGetsOneShade() {
        for (group in everyGroup) {
            val mesh = ArtMeshes.of(RoomArt.boxes(group))
            for (t in 0 until mesh.triangles) {
                val shades = (0 until 3).map {
                    Palette.shadeOf(Vec3(mesh.normals[9 * t + 3 * it], mesh.normals[9 * t + 3 * it + 1], mesh.normals[9 * t + 3 * it + 2]))
                }
                assertEquals(shades[0], shades[1], 0f)
                assertEquals(shades[0], shades[2], 0f)
                assertTrue("${group.id} triangle $t shade ${shades[0]}", shades[0] in Palette.shadeOf(Vec3(0f, -1f, 0f))..1f)
            }
        }
    }

    /** Every triangle has a unit normal that points away from the middle of the box, and no corner lies outside the box. */
    private fun checkMesh(mesh: ArtMesh, box: DrawnBox) {
        assertEquals(mesh.positions.size, mesh.normals.size)
        for (t in 0 until mesh.triangles) {
            val p = (0 until 3).map { Vec3(mesh.positions[9 * t + 3 * it], mesh.positions[9 * t + 3 * it + 1], mesh.positions[9 * t + 3 * it + 2]) }
            val n = Vec3(mesh.normals[9 * t], mesh.normals[9 * t + 1], mesh.normals[9 * t + 2])
            assertEquals(1f, n.length(), 1e-4f)
            val wound = (p[1] - p[0]).cross(p[2] - p[0])
            assertTrue("triangle $t is wound against its normal", wound.dot(n) > 0f)
            val middle = (p[0] + p[1] + p[2]) * (1f / 3f)
            assertTrue("triangle $t faces inwards", n.dot(middle - box.centre) > 0f)
            for (corner in p) {
                val local = box.rotation.inverse().rotate(corner - box.centre)
                assertTrue(outside(local, Vec3.ZERO, box.size) <= 1e-5f)
            }
        }
    }
}
