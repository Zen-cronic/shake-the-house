package com.kaungzinhein.shakethehouse.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The triangles of one model file. [positions] and [normals] hold three numbers a corner,
 * [colours] four (red, green, blue as amounts of light, then how solid the corner is), and
 * [indices] three corners a triangle.
 */
class GlbMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val colours: FloatArray,
    val indices: IntArray,
) {
    val vertices get() = positions.size / 3
    val triangles get() = indices.size / 3
}

/** A model file that cannot be drawn as it is. The message says what was wrong with it. */
class GlbException(message: String) : Exception(message)

/**
 * Reads the binary glTF files under art/models. Only what those files hold is understood: one
 * scene of nodes that are not moved, turned or scaled, triangles with a place, a direction and a
 * colour at every corner, and no textures. Anything else is refused, so a file that would be
 * drawn wrongly is never drawn at all.
 */
object Glb {
    private const val MAGIC = 0x46546C67
    private const val JSON_CHUNK = 0x4E4F534A
    private const val BIN_CHUNK = 0x004E4942
    private const val TRIANGLES = 4

    fun read(bytes: ByteArray): GlbMesh {
        val file = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        if (bytes.size < 20 || file.getInt(0) != MAGIC) throw GlbException("not a binary glTF file")
        if (file.getInt(4) != 2) throw GlbException("glTF version ${file.getInt(4)} is not read, only 2")
        val length = file.getInt(8)
        if (length > bytes.size) throw GlbException("the file is cut short")

        var json: Map<*, *>? = null
        var bin: ByteBuffer? = null
        var at = 12
        while (at + 8 <= length) {
            val size = file.getInt(at)
            val kind = file.getInt(at + 4)
            if (size < 0 || at + 8 + size > length) throw GlbException("a chunk runs past the end of the file")
            when (kind) {
                JSON_CHUNK -> json = Json.parse(String(bytes, at + 8, size, Charsets.UTF_8)) as? Map<*, *>
                BIN_CHUNK -> bin = ByteBuffer.wrap(bytes, at + 8, size).slice().order(ByteOrder.LITTLE_ENDIAN)
            }
            at += 8 + (size + 3) / 4 * 4
        }
        val doc = json ?: throw GlbException("no description in the file")
        val data = bin ?: throw GlbException("no data in the file")

        val nodes = list(doc["nodes"])
        val meshes = list(doc["meshes"])
        val positions = ArrayList<Float>()
        val normals = ArrayList<Float>()
        val colours = ArrayList<Float>()
        val indices = ArrayList<Int>()
        for (entry in nodes) {
            val node = entry as Map<*, *>
            for (key in listOf("translation", "rotation", "scale", "matrix", "children", "skin")) {
                if (node[key] != null) throw GlbException("a node has $key, which is not read")
            }
            val mesh = meshes.getOrNull(int(node["mesh"] ?: continue)) as? Map<*, *> ?: throw GlbException("a node names a missing mesh")
            for (item in list(mesh["primitives"])) {
                val primitive = item as Map<*, *>
                if (int(primitive["mode"] ?: TRIANGLES) != TRIANGLES) throw GlbException("only triangles are read")
                val attributes = primitive["attributes"] as? Map<*, *> ?: throw GlbException("a mesh has no corners")
                val first = positions.size / 3
                val place = accessor(doc, data, attributes["POSITION"] ?: throw GlbException("a mesh has no places"))
                val direction = accessor(doc, data, attributes["NORMAL"] ?: throw GlbException("a mesh has no directions"))
                val colour = accessor(doc, data, attributes["COLOR_0"] ?: throw GlbException("a mesh has no colours"))
                val corners = accessor(doc, data, primitive["indices"] ?: throw GlbException("a mesh has no triangle list"))
                if (place.width != 3 || direction.width != 3) throw GlbException("places and directions need three numbers each")
                if (colour.width != 3 && colour.width != 4) throw GlbException("a colour needs three or four numbers")
                if (direction.count != place.count || colour.count != place.count) throw GlbException("the corner lists differ in length")
                if (corners.width != 1 || corners.count % 3 != 0) throw GlbException("the triangle list is not in threes")
                for (v in place.values) positions.add(v)
                for (v in direction.values) normals.add(v)
                for (i in 0 until colour.count) {
                    for (k in 0 until 3) colours.add(colour.values[i * colour.width + k])
                    colours.add(if (colour.width == 4) colour.values[i * 4 + 3] else 1f)
                }
                for (v in corners.values) {
                    val corner = v.toInt()
                    if (corner < 0 || corner >= place.count) throw GlbException("a triangle names a missing corner")
                    indices.add(first + corner)
                }
            }
        }
        if (indices.isEmpty()) throw GlbException("the file has no triangles")
        return GlbMesh(positions.toFloatArray(), normals.toFloatArray(), colours.toFloatArray(), indices.toIntArray())
    }

    /** The numbers of one accessor, [width] to an entry. Whole numbers marked as shares come out between 0 and 1. */
    private class Numbers(val values: FloatArray, val width: Int) {
        val count get() = values.size / width
    }

    private fun accessor(doc: Map<*, *>, data: ByteBuffer, index: Any): Numbers {
        val accessor = list(doc["accessors"]).getOrNull(int(index)) as? Map<*, *> ?: throw GlbException("a missing accessor is named")
        if (accessor["sparse"] != null) throw GlbException("sparse data is not read")
        val view = list(doc["bufferViews"]).getOrNull(int(accessor["bufferView"] ?: throw GlbException("an accessor has no data")))
            as? Map<*, *> ?: throw GlbException("a missing buffer view is named")
        if (int(view["buffer"] ?: 0) != 0) throw GlbException("only the data inside the file is read")
        val width = when (accessor["type"]) {
            "SCALAR" -> 1
            "VEC2" -> 2
            "VEC3" -> 3
            "VEC4" -> 4
            else -> throw GlbException("the type ${accessor["type"]} is not read")
        }
        val type = int(accessor["componentType"] ?: 0)
        val bytesEach = when (type) {
            5121 -> 1
            5123 -> 2
            5125, 5126 -> 4
            else -> throw GlbException("the number type $type is not read")
        }
        val count = int(accessor["count"] ?: 0)
        val start = int(view["byteOffset"] ?: 0) + int(accessor["byteOffset"] ?: 0)
        val stride = view["byteStride"]?.let { int(it) } ?: (bytesEach * width)
        if (count < 0 || stride < bytesEach * width) throw GlbException("an accessor is laid out wrongly")
        if (count > 0 && start + stride.toLong() * (count - 1) + bytesEach * width > data.limit()) {
            throw GlbException("an accessor runs past the end of the data")
        }
        val share = accessor["normalized"] == true
        val values = FloatArray(count * width)
        for (i in 0 until count) for (k in 0 until width) {
            val at = start + i * stride + k * bytesEach
            values[i * width + k] = when (type) {
                5121 -> (data.get(at).toInt() and 0xFF).let { if (share) it / 255f else it.toFloat() }
                5123 -> (data.getShort(at).toInt() and 0xFFFF).let { if (share) it / 65535f else it.toFloat() }
                5125 -> data.getInt(at).toFloat()
                else -> data.getFloat(at)
            }
        }
        return Numbers(values, width)
    }

    private fun list(value: Any?): List<*> = value as? List<*> ?: emptyList<Any>()

    private fun int(value: Any): Int = (value as? Number)?.toInt() ?: throw GlbException("a whole number was expected, not $value")
}

/**
 * A small JSON reader, enough for the description inside a model file. Objects come out as maps,
 * arrays as lists, numbers as doubles.
 */
object Json {
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.space()
        if (reader.at < text.length) throw GlbException("text after the end of the description")
        return value
    }

    private class Reader(val text: String) {
        var at = 0

        fun space() {
            while (at < text.length && text[at].isWhitespace()) at++
        }

        fun value(): Any? {
            space()
            if (at >= text.length) throw GlbException("the description ends early")
            return when (val c = text[at]) {
                '{' -> map()
                '[' -> list()
                '"' -> string()
                't' -> word("true", true)
                'f' -> word("false", false)
                'n' -> word("null", null)
                else -> if (c == '-' || c.isDigit()) number() else throw GlbException("unexpected $c in the description")
            }
        }

        private fun map(): Map<String, Any?> {
            val result = LinkedHashMap<String, Any?>()
            at++
            space()
            if (peek() == '}') {
                at++
                return result
            }
            while (true) {
                space()
                if (peek() != '"') throw GlbException("a name was expected in the description")
                val name = string()
                space()
                expect(':')
                result[name] = value()
                space()
                if (peek() == ',') at++ else break
            }
            expect('}')
            return result
        }

        private fun list(): List<Any?> {
            val result = ArrayList<Any?>()
            at++
            space()
            if (peek() == ']') {
                at++
                return result
            }
            while (true) {
                result.add(value())
                space()
                if (peek() == ',') at++ else break
            }
            expect(']')
            return result
        }

        private fun string(): String {
            val out = StringBuilder()
            at++
            while (true) {
                if (at >= text.length) throw GlbException("a text in the description is not closed")
                val c = text[at++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (at >= text.length) throw GlbException("a text in the description is not closed")
                        when (val e = text[at++]) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'r' -> out.append('\r')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (at + 4 > text.length) throw GlbException("a text in the description is not closed")
                                val code = text.substring(at, at + 4).toIntOrNull(16) ?: throw GlbException("a bad character code in the description")
                                out.append(code.toChar())
                                at += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun number(): Double {
            val start = at
            while (at < text.length && (text[at].isDigit() || text[at] in "+-.eE")) at++
            return text.substring(start, at).toDoubleOrNull() ?: throw GlbException("a bad number in the description")
        }

        private fun word(word: String, value: Any?): Any? {
            if (!text.startsWith(word, at)) throw GlbException("unexpected text in the description")
            at += word.length
            return value
        }

        private fun peek(): Char = if (at < text.length) text[at] else throw GlbException("the description ends early")

        private fun expect(c: Char) {
            if (peek() != c) throw GlbException("$c was expected in the description")
            at++
        }
    }
}
