package com.kaungzinhein.shakethehouse.model

import com.kaungzinhein.shakethehouse.view.Palette
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The model files against the tested room: which model draws what, and when the books and the shadows show. */
class RoomModelsTest {
    private val folder = listOf(File("../art/models"), File("art/models")).first { it.isDirectory }
    private val everyRoom = (0 until 8).map { Room.layout(Fixes(it and 1 != 0, it and 2 != 0, it and 4 != 0)) }
    private val layout = Room.layout(Fixes())
    private val palette = Palette.lights

    /** What the app draws with a model: the furniture, the figure, the room, the loose books and the shadow. */
    private val drawn = layout.items.map { it.id } + listOf(RoomModels.FIGURE, RoomModels.SHELL, RoomModels.BOOKS, RoomModels.SHADOW)

    private fun read(id: String): GlbMesh = Glb.read(File(folder, RoomModels.file(id)!!.file).readBytes())

    private fun item(id: String, from: RoomLayout = layout) = from.items.first { it.id == id }

    /** Where the stored shake leaves the shelf and the cupboard with no fix on, and the lamp in every room. */
    private val shelfDown = Pose(Vec3(0.687673f, 0.16f, -1.038043f), Rot(0.004847f, 0.004847f, 0.70709f, 0.70709f))
    private val cupboardOnTheBed = Pose(Vec3(-0.835277f, 0.57962f, -0.06575f), Rot(-0.002053f, 0.002155f, -0.707065f, 0.707143f))
    private val cupboardOnTheFloor = Pose(Vec3(-0.566907f, 0.18f, -0.070906f), Rot(-0.000339f, 0.000339f, -0.707107f, 0.707107f))
    private val lampLeaning = Pose(Vec3(-1.425285f, 0.751087f, 1.32279f), Rot(-0.011746f, -0.038899f, 0.286132f, 0.957328f))

    /** A piece turned about the room's depth by [degrees] with its lowest corner kept on the floor. */
    private fun tipped(item: Item, degrees: Float): Pose {
        val turn = Rot.aboutZ(degrees)
        val up = turn.rotate(Vec3(0f, 1f, 0f))
        val side = turn.rotate(Vec3(1f, 0f, 0f))
        val reach = abs(up.y) * item.halfSize.y + abs(side.y) * item.halfSize.x
        return Pose(Vec3(item.centre.x, reach, item.centre.z), turn)
    }

    @Test
    fun everyBodyOfEveryRoomHasAModelOnDisk() {
        for (room in everyRoom) for (item in room.items) {
            val model = RoomModels.of(item)
            assertNotNull("${item.id} has no model", model)
            assertEquals(item.id, model!!.id)
            assertTrue("${model.file} is not in art/models", File(folder, model.file).isFile)
        }
        assertEquals(layout.items.size, layout.items.map { RoomModels.of(it)!!.file }.distinct().size)
    }

    @Test
    fun everyListedFileIsOnDiskAndHoldsWhatTheManifestSays() {
        assertEquals(RoomModelData.files.size, RoomModelData.files.map { it.id }.distinct().size)
        for (file in RoomModelData.files) {
            val mesh = Glb.read(File(folder, file.file).readBytes())
            assertEquals("${file.file} triangles", file.triangles, mesh.triangles)
            assertEquals("${file.file} corners", file.vertices, mesh.vertices)
        }
    }

    @Test
    fun everythingTheAppDrawsWithAModelIsListed() {
        for (id in drawn) assertNotNull("$id is not in the manifest", RoomModels.file(id))
    }

    @Test
    fun everyBodyModelStaysWithinOneCentimetreOfItsCollisionBox() {
        for (item in layout.items) {
            val mesh = read(item.id)
            for (i in 0 until mesh.vertices) {
                val x = abs(mesh.positions[3 * i]) - item.halfSize.x
                val y = abs(mesh.positions[3 * i + 1]) - item.halfSize.y
                val z = abs(mesh.positions[3 * i + 2]) - item.halfSize.z
                assertTrue("${item.id} reaches ${max(x, max(y, z)) * 1000f} mm outside its box", max(x, max(y, z)) <= 0.01f + 1e-6f)
            }
        }
    }

    @Test
    fun everyBodyModelFillsItsCollisionBoxFromFloorToTop() {
        for (item in layout.items) {
            val mesh = read(item.id)
            val heights = (0 until mesh.vertices).map { mesh.positions[3 * it + 1] }
            assertEquals("${item.id} underside", -item.halfSize.y, heights.min(), 0.002f)
            assertEquals("${item.id} top", item.halfSize.y, heights.max(), 0.01f)
        }
    }

    @Test
    fun theFigureModelStaysWithinOneCentimetreOfTheShapeThatTakesTheTouch() {
        val mesh = read(RoomModels.FIGURE)
        val centre = RoomArt.personTouchCentre
        val size = RoomArt.personTouchSize
        for (i in 0 until mesh.vertices) {
            val x = abs(mesh.positions[3 * i] - centre.x) - size.x / 2f
            val y = abs(mesh.positions[3 * i + 1] - centre.y) - size.y / 2f
            val z = abs(mesh.positions[3 * i + 2] - centre.z) - size.z / 2f
            assertTrue("the figure reaches ${max(x, max(y, z)) * 1000f} mm outside", max(x, max(y, z)) <= 0.01f + 1e-6f)
        }
        assertEquals("the figure stands on the floor", 0f, (0 until mesh.vertices).minOf { mesh.positions[3 * it + 1] }, 0.002f)
    }

    @Test
    fun theRoomModelIsTheRoomTheFurnitureStandsIn() {
        val mesh = read(RoomModels.SHELL)
        val xs = (0 until mesh.vertices).map { mesh.positions[3 * it] }
        val ys = (0 until mesh.vertices).map { mesh.positions[3 * it + 1] }
        val zs = (0 until mesh.vertices).map { mesh.positions[3 * it + 2] }
        // The walls stand outside the room's inside faces, and the floor's top is the floor.
        assertTrue(xs.min() <= -Room.HALF_WIDTH && xs.max() >= Room.HALF_WIDTH)
        assertTrue(zs.min() <= -Room.HALF_DEPTH)
        assertEquals(Room.HEIGHT, ys.max(), 0.01f)
        assertTrue("the floor is drawn at the floor", (0 until mesh.vertices).any { abs(ys[it]) < 1e-4f && abs(xs[it]) < 0.5f && abs(zs[it]) < 0.5f })
    }

    @Test
    fun aPieceOnTrialKeepsItsPlainBoxes() {
        val wardrobe = Room.wardrobeItem(Wardrobe(0.6f, 2.0f, 0.9f, 95f, 0.65f), Fixes())
        assertNull(RoomModels.of(wardrobe))
        // A piece of another size has no model either, whatever it is called.
        assertNull(RoomModels.of(item(Room.CUPBOARD).copy(size = Vec3(0.6f, 1.9f, 0.9f))))
        assertNull(RoomModels.of(item(Room.SHELF).copy(id = RoomModels.FIGURE)))
    }

    @Test
    fun splittingAModelByColourChangesNoColour() {
        for (id in drawn) {
            val mesh = read(id)
            val parts = ModelColours.split(mesh, palette)
            assertEquals("$id triangles", mesh.triangles, parts.sumOf { it.triangles })
            // Every corner of every triangle, in the order the file gives them.
            val inFile = HashMap<List<Float>, Int>()
            for (corner in mesh.indices) {
                val key = (0..2).map { mesh.positions[3 * corner + it] } + (0..3).map { mesh.colours[4 * corner + it] }
                inFile[key] = (inFile[key] ?: 0) + 1
            }
            for (part in parts) {
                val base = palette.getValue(part.colour)
                for (corner in part.indices) {
                    val place = (0..2).map { part.positions[3 * corner + it] }
                    for (k in 0..3) assertTrue("$id ${part.colour} share", part.shares[4 * corner + k] in 0f..1f)
                    val rebuilt = (0..2).map { base[it] * part.shares[4 * corner + it] } + part.shares[4 * corner + 3]
                    val match = inFile.keys.any { key ->
                        key.subList(0, 3) == place && (0..3).all { abs(key[3 + it] - rebuilt[it]) <= 2e-4f * max(1e-3f, key[3 + it]) }
                    }
                    assertTrue("$id ${part.colour}: a corner at $place is drawn as $rebuilt, which is not its colour in the file", match)
                }
            }
        }
    }

    @Test
    fun everyPartOfAModelIsDrawnWithAPaletteColourBrightEnoughForIt() {
        for (id in drawn) for (part in ModelColours.split(read(id), palette)) {
            assertTrue("$id uses ${part.colour}", part.colour in palette)
            assertTrue("$id ${part.colour} has no triangles", part.triangles > 0)
        }
        // Nothing in a model is brighter than the brightest palette colour, so nothing is cut off.
        val brightest = FloatArray(3) { k -> palette.values.maxOf { it[k] } }
        for (id in drawn) {
            val mesh = read(id)
            for (i in 0 until mesh.vertices) for (k in 0..2) {
                assertTrue("$id has a corner brighter than the palette", mesh.colours[4 * i + k] <= brightest[k] * 1.0001f + 1e-7f)
            }
        }
    }

    @Test
    fun theOpenFloorKeepsItsPaletteColourExactly() {
        // A face that looks up with nothing near it carries no shade in the file, and none is added.
        val floor = ModelColours.split(read(RoomModels.SHELL), palette).first { it.colour == "floor" }
        val unshaded = (0 until floor.vertices).count { i ->
            floor.normals[3 * i + 1] > 0.99f && (0..2).all { floor.shares[4 * i + it] > 0.9995f }
        }
        assertTrue("only $unshaded corners of the floor keep the palette colour", unshaded > 100)
    }

    @Test
    fun theShadowModelIsOneFlatSquareThatFadesToNothingAtItsEdge() {
        val mesh = read(RoomModels.SHADOW)
        val part = ModelColours.split(mesh, palette).single()
        assertEquals("ink", part.colour)
        var strongest = 0f
        for (i in 0 until part.vertices) {
            val x = part.positions[3 * i]
            val y = part.positions[3 * i + 1]
            val z = part.positions[3 * i + 2]
            assertEquals(0f, y, 1e-6f)
            assertTrue(abs(x) <= 0.5f + 1e-6f && abs(z) <= 0.5f + 1e-6f)
            val solid = part.shares[4 * i + 3]
            strongest = max(strongest, solid)
            val atTheEdge = max(abs(x), abs(z)) > 0.4999f
            if (atTheEdge) assertEquals("the edge of the shadow", 0f, solid, 1e-6f)
            // Inside the piece's own footprint the shadow is at its full strength.
            if (max(abs(x), abs(z)) <= 0.5f / ContactShadow.SPREAD) assertEquals(RoomModelData.SHADOW_STRENGTH, solid, 1e-4f)
            for (k in 0..2) assertEquals(1f, part.shares[4 * i + k], 1e-4f)
        }
        assertEquals(RoomModelData.SHADOW_STRENGTH, strongest, 1e-4f)
    }

    @Test
    fun theLooseBooksShowOnlyWhileTheShelfLiesOnItsFront() {
        val shelf = item(Room.SHELF)
        assertFalse("standing", SpilledBooks.shown(shelf, shelf.startPose))
        assertTrue("down after the stored shake", SpilledBooks.shown(shelf, shelfDown))
        // Strapped, the shelf ends the shake standing a few millimetres from where it began.
        val strapped = Pose(Vec3(1.827879f, 0.900005f, -1.052599f), Rot(0.000006f, -0.000205f, 0.000019f, 1f))
        assertFalse("strapped", SpilledBooks.shown(shelf, strapped))
        for (degrees in listOf(10f, 30f, 45f, 60f, 75f)) {
            assertFalse("leaning $degrees degrees", SpilledBooks.shown(shelf, tipped(shelf, degrees)))
        }
        assertTrue("flat on its front", SpilledBooks.shown(shelf, tipped(shelf, 90f)))
        assertFalse("flat on its back", SpilledBooks.shown(shelf, tipped(shelf, -90f)))
        assertFalse("on its side", SpilledBooks.shown(shelf, Pose(Vec3(1f, shelf.halfSize.z, 0f), Rot.aboutX(90f))))
        val heldUp = shelfDown.copy(position = shelfDown.position + Vec3(0f, 0.4f, 0f))
        assertFalse("on its front but resting on something", SpilledBooks.shown(shelf, heldUp))
    }

    @Test
    fun theLooseBooksLieOnTheFloorBesideTheFallenShelfInsideTheRoom() {
        val shelf = item(Room.SHELF)
        assertEquals(Vec3(-shelf.halfSize.x, shelf.halfSize.y, 0f), SpilledBooks.anchor)
        val mesh = read(RoomModels.BOOKS)
        for (i in 0 until mesh.vertices) {
            val own = SpilledBooks.anchor + Vec3(mesh.positions[3 * i], mesh.positions[3 * i + 1], mesh.positions[3 * i + 2])
            assertTrue("a book lies inside the shelf", abs(own.z) > shelf.halfSize.z)
            val inRoom = shelfDown.position + shelfDown.rotation.rotate(own)
            assertTrue("a book is ${inRoom.y * 100f} cm from the floor", inRoom.y in -0.012f..0.07f)
            assertTrue("a book is outside the room", abs(inRoom.x) < Room.HALF_WIDTH && abs(inRoom.z) < Room.HALF_DEPTH)
        }
    }

    @Test
    fun aPieceStandingOnTheFloorHasItsFullShadowUnderIt() {
        for (room in everyRoom) for (item in room.items) {
            val card = ContactShadow.card(item, item.startPose)
            assertEquals("${item.id} strength", 1f, card.strength, 1e-3f)
            assertEquals(item.centre.x, card.centre.x, 1e-6f)
            assertEquals(item.centre.z, card.centre.z, 1e-6f)
            assertEquals(item.size.x * ContactShadow.SPREAD, card.sizeX, 1e-5f)
            assertEquals(item.size.z * ContactShadow.SPREAD, card.sizeZ, 1e-5f)
            // The long side of the shadow lies along the long side of the piece, however the piece is turned.
            val along = card.turn.rotate(Vec3(1f, 0f, 0f))
            assertEquals("${item.id} turn", 1f, abs(along.dot(item.startPose.rotation.rotate(Vec3(1f, 0f, 0f)))), 1e-4f)
        }
    }

    @Test
    fun onlyTheFixedDeskCastsNoShadowOfItsOwn() {
        for (room in everyRoom) for (item in room.items) assertEquals(item.id, !item.anchored, ContactShadow.casts(item))
        assertFalse(ContactShadow.casts(item(Room.DESK)))
    }

    @Test
    fun theShadowGoesAsAPieceTipsAndComesBackWhenItLiesFlat() {
        val shelf = item(Room.SHELF)
        var last = 1f
        for (degrees in 0..45) {
            val strength = ContactShadow.card(shelf, tipped(shelf, degrees.toFloat())).strength
            assertTrue("the shadow grows at $degrees degrees", strength <= last + 1e-5f)
            last = strength
        }
        assertEquals(1f, ContactShadow.card(shelf, tipped(shelf, ContactShadow.FLAT_DEGREES)).strength, 1e-3f)
        for (degrees in listOf(15f, 30f, 45f, 60f, 75f)) {
            assertEquals("leaning $degrees degrees", 0f, ContactShadow.card(shelf, tipped(shelf, degrees)).strength, 1e-6f)
        }
        // The lamp ends every shake leaning on the wall: no shadow.
        assertEquals(0f, ContactShadow.card(item(Room.LAMP), lampLeaning).strength, 1e-6f)

        // Down on its front the shelf has a shadow again, as long and as wide as the face it lies on.
        val down = ContactShadow.card(shelf, shelfDown)
        assertEquals(1f, down.strength, 0.01f)
        assertEquals(shelf.size.y * ContactShadow.SPREAD, down.sizeX, 1e-5f)
        assertEquals(shelf.size.z * ContactShadow.SPREAD, down.sizeZ, 1e-5f)
        val along = down.turn.rotate(Vec3(1f, 0f, 0f))
        val length = shelfDown.rotation.rotate(Vec3(0f, 1f, 0f))
        assertEquals(1f, abs(along.dot(length)), 1e-3f)
        assertEquals(shelfDown.position.x, down.centre.x, 1e-6f)
        assertEquals(shelfDown.position.z, down.centre.z, 1e-6f)
    }

    @Test
    fun theShadowWeakensAsAPieceLeavesTheFloor() {
        val bed = item(Room.BED)
        var last = 1f
        for (step in 0..20) {
            val lift = step * 0.05f
            val strength = ContactShadow.card(bed, bed.startPose.copy(position = bed.centre + Vec3(0f, lift, 0f))).strength
            assertTrue("the shadow grows at a lift of $lift m", strength <= last + 1e-5f)
            last = strength
        }
        assertEquals(0f, ContactShadow.card(bed, bed.startPose.copy(position = bed.centre + Vec3(0f, ContactShadow.GONE_LIFT, 0f))).strength, 1e-5f)
        // The cupboard that came down on the bed lies 40 cm up: half a shadow. On the floor: all of it.
        assertEquals(0.5f, ContactShadow.card(item(Room.CUPBOARD), cupboardOnTheBed).strength, 0.02f)
        assertEquals(1f, ContactShadow.card(item(Room.CUPBOARD), cupboardOnTheFloor).strength, 0.01f)
    }

    @Test
    fun everyShadowLiesAtAHeightOfItsOwnAboveTheFloorMarkings() {
        val heights = layout.items.indices.map { ContactShadow.card(layout.items[it], layout.items[it].startPose, it).centre.y }
        assertEquals(heights.size, heights.distinct().size)
        val states = listOf(false, true).flatMap { moved ->
            listOf(MarkingState(moved), MarkingState(moved, settled = true), MarkingState(moved, settled = true, occupied = Place.values().toSet()))
        }
        var top = 0f
        for (state in states) for (group in RoomArt.markings) {
            for (box in RoomArt.placed(RoomArt.markingBoxes(group, state), RoomArt.markingPose(group, state))) {
                top = max(top, box.centre.y + box.size.y / 2f)
            }
        }
        assertTrue("a floor marking reaches ${top * 1000f} mm, the lowest shadow lies at ${heights.min() * 1000f} mm", top < heights.min())
        assertTrue("a shadow lies more than 2 cm above the floor", heights.max() < 0.02f)
    }
}
