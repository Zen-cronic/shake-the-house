package com.kaungzinhein.shakethehouse.view

import com.kaungzinhein.shakethehouse.model.RoomArtData
import com.kaungzinhein.shakethehouse.model.Vec3
import kotlin.math.pow

data class Colour(val r: Float, val g: Float, val b: Float)

/**
 * Every colour and shading setting of the drawn room, in one place. The colours themselves are
 * the chosen palette in art/tokens.json, which the build reads: nothing else in the app holds a
 * colour value, so the whole look changes by editing that file.
 *
 * The room is drawn in flat colour that the light of the place it stands in does not change, so
 * a face that looks up shows its palette colour exactly. Only the way a face looks makes it
 * darker, by the fixed shares below, which is what keeps a box readable as a solid.
 */
object Palette {
    /**
     * How much of its colour a face keeps when it looks straight up, along the room's depth, along
     * its width, and down. The first three are read off the art previews, where a wall across the
     * back keeps about 0.90 of its colour and a wall down the side about 0.71.
     */
    const val SHADE_UP = 1f
    const val SHADE_FRONT = 0.90f
    const val SHADE_SIDE = 0.72f
    const val SHADE_UNDER = 0.66f

    val names: Set<String> get() = RoomArtData.colours.keys

    /** The colour to give a material for the palette colour called [name]. */
    fun colourOf(name: String): Colour {
        val rgb = RoomArtData.colours[name] ?: error("The palette has no colour called $name")
        return Colour(channel(rgb shr 16 and 0xFF), channel(rgb shr 8 and 0xFF), channel(rgb and 0xFF))
    }

    /**
     * The share of its colour a face keeps, from the direction it looks in, in the frame of the
     * piece it belongs to. A slanted face lies between the faces it joins.
     */
    fun shadeOf(normal: Vec3): Float {
        val x = normal.x * normal.x
        val y = normal.y * normal.y
        val z = normal.z * normal.z
        val sum = x + y + z
        if (sum <= 0f) return SHADE_UP
        val upOrUnder = if (normal.y >= 0f) SHADE_UP else SHADE_UNDER
        return (y * upOrUnder + z * SHADE_FRONT + x * SHADE_SIDE) / sum
    }

    /**
     * A shade as the amount of light a mesh colour holds. A material takes a palette colour as it
     * looks on a screen, but the colour stored with a mesh corner multiplies it as light, so a
     * shade is turned first to come out on screen as the share it names.
     */
    fun lightOf(shade: Float): Float {
        val s = shade.coerceIn(0f, 1f)
        return if (s <= 0.04045f) s / 12.92f else ((s + 0.055f) / 1.055f).pow(2.4f)
    }

    /**
     * Every palette colour as amounts of red, green and blue light, the way a model file stores
     * the colour of a corner.
     */
    val lights: Map<String, FloatArray>
        get() = names.associateWith { name ->
            colourOf(name).let { floatArrayOf(lightOf(it.r), lightOf(it.g), lightOf(it.b)) }
        }

    /**
     * The palette lists colours as they look on a screen, and a material takes them the same way:
     * the engine turns them into amounts of light itself. Turning them here as well was tried and
     * came out much too dark.
     */
    private fun channel(value: Int): Float = value / 255f
}
