package com.kaungzinhein.shakethehouse.model

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Reading a model file: what is in it comes out unchanged, and a file that cannot be drawn as it is gets refused. */
class GlbTest {
    private val places = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f)
    private val directions = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f)
    private val colours = floatArrayOf(0.5f, 0.25f, 0.125f, 1f, 0f, 0f, 0f, 0.75f, 0.0625f)

    /** A file with one triangle. [node] and [attributes] are the parts a test changes. */
    private fun file(
        node: String = """{"mesh":0}""",
        attributes: String = """{"POSITION":0,"NORMAL":1,"COLOR_0":2}""",
        colour: FloatArray = colours,
        colourType: String = "VEC3",
        mode: String = "",
    ): ByteArray {
        val data = ByteBuffer.allocate(4 * (places.size + directions.size + colour.size) + 8).order(ByteOrder.LITTLE_ENDIAN)
        for (v in places) data.putFloat(v)
        for (v in directions) data.putFloat(v)
        for (v in colour) data.putFloat(v)
        for (v in shortArrayOf(0, 1, 2)) data.putShort(v)
        val coloursAt = 72
        val cornersAt = coloursAt + 4 * colour.size
        var json = """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[$node],""" +
            """"meshes":[{"primitives":[{"attributes":$attributes,"indices":3$mode}]}],"accessors":[""" +
            """{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},""" +
            """{"bufferView":1,"componentType":5126,"count":3,"type":"VEC3"},""" +
            """{"bufferView":2,"componentType":5126,"count":3,"type":"$colourType"},""" +
            """{"bufferView":3,"componentType":5123,"count":3,"type":"SCALAR"}],"bufferViews":[""" +
            """{"buffer":0,"byteLength":36,"byteOffset":0},{"buffer":0,"byteLength":36,"byteOffset":36},""" +
            """{"buffer":0,"byteLength":${4 * colour.size},"byteOffset":$coloursAt},""" +
            """{"buffer":0,"byteLength":6,"byteOffset":$cornersAt}],"buffers":[{"byteLength":${cornersAt + 8}}]}"""
        while (json.length % 4 != 0) json += " "
        val text = json.toByteArray(Charsets.UTF_8)
        val out = ByteBuffer.allocate(12 + 8 + text.size + 8 + data.capacity()).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67).putInt(2).putInt(out.capacity())
        out.putInt(text.size).putInt(0x4E4F534A).put(text)
        out.putInt(data.capacity()).putInt(0x004E4942).put(data.array())
        return out.array()
    }

    private fun refused(bytes: ByteArray, because: String) {
        try {
            Glb.read(bytes)
            fail("A file was read that should have been refused: $because")
        } catch (e: GlbException) {
            assertTrue("refused for another reason: ${e.message}", e.message!!.contains(because))
        }
    }

    @Test
    fun aTriangleComesOutAsItIsInTheFile() {
        val mesh = Glb.read(file())
        assertEquals(1, mesh.triangles)
        assertEquals(3, mesh.vertices)
        assertArrayEquals(places, mesh.positions, 0f)
        assertArrayEquals(directions, mesh.normals, 0f)
        assertArrayEquals(intArrayOf(0, 1, 2), mesh.indices)
        // A colour of three numbers is fully solid.
        assertArrayEquals(floatArrayOf(0.5f, 0.25f, 0.125f, 1f, 1f, 0f, 0f, 1f, 0f, 0.75f, 0.0625f, 1f), mesh.colours, 0f)
    }

    @Test
    fun aColourOfFourNumbersKeepsHowSolidItIs() {
        val four = floatArrayOf(0.1f, 0.2f, 0.3f, 0.34f, 0.1f, 0.2f, 0.3f, 0f, 0.1f, 0.2f, 0.3f, 0.17f)
        assertArrayEquals(four, Glb.read(file(colour = four, colourType = "VEC4")).colours, 0f)
    }

    @Test
    fun aFileThatIsNotAModelIsRefused() {
        refused(ByteArray(64), "not a binary glTF file")
        refused("glTF".toByteArray(), "not a binary glTF file")
        val whole = file()
        refused(whole.copyOf(whole.size - 16), "cut short")
    }

    @Test
    fun aNodeThatIsMovedTurnedOrScaledIsRefused() {
        refused(file(node = """{"mesh":0,"translation":[0,1,0]}"""), "translation")
        refused(file(node = """{"mesh":0,"rotation":[0,0,0,1]}"""), "rotation")
        refused(file(node = """{"mesh":0,"scale":[2,2,2]}"""), "scale")
    }

    @Test
    fun aMeshWithoutAColourAtEveryCornerIsRefused() {
        refused(file(attributes = """{"POSITION":0,"NORMAL":1}"""), "no colours")
        refused(file(attributes = """{"NORMAL":1,"COLOR_0":2}"""), "no places")
    }

    @Test
    fun anythingButTrianglesIsRefused() {
        refused(file(mode = ""","mode":1"""), "only triangles")
    }

    @Test
    fun aTriangleThatNamesAMissingCornerIsRefused() {
        val bytes = file()
        // The last corner of the triangle list is the last two bytes but two of padding.
        bytes[bytes.size - 4] = 9
        refused(bytes, "missing corner")
    }

    @Test
    fun theDescriptionIsReadAsMapsListsTextsAndNumbers() {
        val read = Json.parse(""" {"a":[1,-2.5e1,true,false,null],"b":{"c":"line\nbreak \"quoted\" \u0041"},"d":{},"e":[]} """) as Map<*, *>
        assertEquals(listOf(1.0, -25.0, true, false, null), read["a"])
        assertEquals("line\nbreak \"quoted\" A", (read["b"] as Map<*, *>)["c"])
        assertEquals(emptyMap<String, Any?>(), read["d"])
        assertEquals(emptyList<Any?>(), read["e"])
        for (broken in listOf("{", """{"a":}""", """{"a":1} x""", """["a""", "{1:2}")) {
            try {
                Json.parse(broken)
                fail("$broken was read")
            } catch (e: GlbException) {
                // refused, as it should be
            }
        }
    }
}
