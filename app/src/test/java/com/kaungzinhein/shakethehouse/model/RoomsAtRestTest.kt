package com.kaungzinhein.shakethehouse.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RoomsAtRestTest {
    private val file = listOf(File("src/main/assets/rooms_at_rest.txt"), File("app/src/main/assets/rooms_at_rest.txt")).first { it.isFile }
    private val text = file.readText()
    private val lines = text.lines().filter { it.startsWith("{") }
    private val table = OutcomeTable.from(text)

    /** The end state of each of the eight rooms in the repeat test, in the order the rooms are always listed. */
    private val endStates = listOf(
        "7254361aa4f457d7",
        "c53bbf4aa47aeffe",
        "8770a76bc5aae858",
        "1b2e26060921139a",
        "e5d18d914f1535dd",
        "e2b515323880c6b0",
        "f39628589d4821f4",
        "2918e474384933bb",
    )

    private fun name(fixes: Fixes): String =
        listOfNotNull(
            "shelf".takeIf { fixes.shelfStrapped },
            "cupboard".takeIf { fixes.cupboardStrapped },
            "bed".takeIf { fixes.bedMoved },
        ).joinToString(" + ").ifEmpty { "none" }

    @Test
    fun theFileHoldsTheEightTestedEndStatesInOrder() {
        assertEquals(endStates, table.rooms.map { it.hash })
        assertEquals(EightRooms.inOrder, table.rooms.map { it.fixes })
    }

    @Test
    fun theEightRoomsAreEveryMixOfTheThreeFixesOnceEach() {
        assertEquals(8, EightRooms.inOrder.toSet().size)
        assertEquals(Fixes(), EightRooms.inOrder.first())
        assertEquals(Fixes(shelfStrapped = true, bedMoved = true, cupboardStrapped = true), EightRooms.inOrder.last())
    }

    @Test
    fun everyLineIsARunOfTheStoredShakeThatCounted() {
        assertEquals(8, lines.size)
        for (line in lines) {
            val run = RunLine.parse(line)!!
            assertTrue(run.valid)
            assertEquals(1f, run.gain, 0f)
        }
    }

    @Test
    fun theTableGivesThePlacesHitAndTheirCountForEveryRoom() {
        for (room in table.rooms) {
            println("${name(room.fixes)} | ${room.hash} | ${room.placesHit.joinToString(", ").ifEmpty { "none" }} | ${room.count}" +
                " | ${room.whatIsThere} | down elsewhere ${room.outcome.heavyItemsDownElsewhere}")
            assertEquals(room.placesHit.size, room.count)
            assertEquals(room.outcome.heavyItemsInPlaces > 0, room.count > 0)
            assertEquals(room.outcome.wayOutBlocked, Place.WAY_OUT in room.placesHit)
        }
        assertEquals(listOf(2, 1, 1, 1, 0, 0, 1, 0), table.rooms.map { it.count })
    }

    @Test
    fun theWayOutIsHitInEveryRoomWhereTheShelfIsNotStrapped() {
        for (room in table.rooms) assertEquals(name(room.fixes), !room.fixes.shelfStrapped, Place.WAY_OUT in room.placesHit)
        assertEquals(listOf("shelf"), table.of(Fixes()).whatIsThere[Place.WAY_OUT])
    }

    @Test
    fun theBedIsHitOnlyWhereTheCupboardIsLooseAndTheBedHasNotMoved() {
        for (room in table.rooms) {
            assertEquals(name(room.fixes), !room.fixes.cupboardStrapped && !room.fixes.bedMoved, Place.SLEEP in room.placesHit)
        }
        assertEquals(listOf("cupboard"), table.of(Fixes()).whatIsThere[Place.SLEEP])
    }

    @Test
    fun theShelterIsHitInNoRoom() {
        for (room in table.rooms) assertFalse(name(room.fixes), Place.SHELTER in room.placesHit)
    }

    @Test
    fun aLooseCupboardStillComesDownOnceTheBedHasMovedAndIsNotCounted() {
        for (room in table.rooms) {
            val loose = !room.fixes.cupboardStrapped && room.fixes.bedMoved
            assertEquals(name(room.fixes), if (loose) listOf("Cupboard") else emptyList<String>(), room.outcome.heavyItemsDownElsewhere)
        }
    }

    @Test
    fun aRunAgreesWithTheTableOnlyWhenItEndedInTheSameState() {
        assertTrue(table.agreesWith(Fixes(), "7254361aa4f457d7"))
        assertFalse(table.agreesWith(Fixes(), "c53bbf4aa47aeffe"))
        assertFalse(table.agreesWith(Fixes(shelfStrapped = true), "7254361aa4f457d7"))
    }

    @Test
    fun aFileWithARoomMissingIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from(lines.dropLast(1).joinToString("\n")) }
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from("") }
    }

    @Test
    fun aFileWithTheRoomsOutOfOrderOrTwiceIsRefused() {
        val swapped = listOf(lines[1], lines[0]) + lines.drop(2)
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from(swapped.joinToString("\n")) }
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from((lines + lines[0]).joinToString("\n")) }
    }

    @Test
    fun aRunThatDidNotCountOrPlayedAnotherStrengthIsRefused() {
        val notValid = listOf(lines[0].replace("\"valid\":true", "\"valid\":false")) + lines.drop(1)
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from(notValid.joinToString("\n")) }
        val weaker = listOf(lines[0].replace("\"gain\":1.000000", "\"gain\":0.750000")) + lines.drop(1)
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from(weaker.joinToString("\n")) }
    }

    @Test
    fun aLineWhoseLoggedResultTheRulesDoNotGiveIsRefused() {
        assertTrue(lines[0].contains("\"places\":[\"WAY_OUT\"]"))
        val changed = listOf(lines[0].replace("\"places\":[\"WAY_OUT\"]", "\"places\":[]")) + lines.drop(1)
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from(changed.joinToString("\n")) }
        val notBlocked = listOf(lines[0].replace("\"way_out_blocked\":true", "\"way_out_blocked\":false")) + lines.drop(1)
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from(notBlocked.joinToString("\n")) }
    }

    @Test
    fun aLineThatIsNotARunLineIsRefused() {
        assertThrows(IllegalArgumentException::class.java) { OutcomeTable.from((lines + "SUMMARY {\"runs\":10}").joinToString("\n")) }
    }

    @Test
    fun notesAndEmptyLinesInTheFileAreSkipped() {
        val withNotes = "# a note\n\n" + lines.joinToString("\n\n") + "\n# another\n"
        assertEquals(endStates, OutcomeTable.from(withNotes).rooms.map { it.hash })
    }

    @Test
    fun aRunLineIsReadWithOrWithoutTheLogInFrontOfIt() {
        val bare = RunLine.parse(lines[3])!!
        assertEquals(Fixes(bedMoved = true), bare.fixes)
        assertEquals("1b2e26060921139a", bare.hash)
        assertEquals(setOf(Place.WAY_OUT), bare.places[Room.SHELF])
        assertTrue(bare.wayOutBlocked)
        assertEquals(1, bare.heavyItemsInPlaces)
        assertEquals(listOf(Room.SHELF, Room.CUPBOARD, Room.LAMP, Room.BED, Room.DESK), bare.poses.keys.toList())
        assertEquals(bare, RunLine.parse("RUN " + lines[3]))
        assertEquals(bare, RunLine.parse("12-27 14:34:01.123  2301  2301 I ShakeTest: QUIET " + lines[3]))
    }

    @Test
    fun otherLinesOfTheLogAreNotRunLines() {
        assertNull(RunLine.parse("READY shake_steps=420 step_ms=16.666668 peak_floor_accel=6.784070"))
        assertNull(RunLine.parse("SKIP {\"source\":\"kept\",\"strap\":false,\"state_hash\":\"7254361aa4f457d7\"}"))
        assertNull(RunLine.parse("SUMMARY {\"runs\":10,\"valid_runs\":10}"))
        assertNull(RunLine.parse(""))
    }

    @Test
    fun aRunLineThatIsCutShortIsAnError() {
        assertThrows(IllegalArgumentException::class.java) { RunLine.parse("RUN " + lines[0].take(400)) }
        assertThrows(IllegalArgumentException::class.java) { RunLine.parse("RUN {\"run\":1}") }
    }
}
