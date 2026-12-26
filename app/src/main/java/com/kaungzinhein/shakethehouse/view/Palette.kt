package com.kaungzinhein.shakethehouse.view

import com.kaungzinhein.shakethehouse.model.RoomArtData

data class Colour(val r: Float, val g: Float, val b: Float)

/**
 * Every colour and material setting of the drawn room, in one place. The values themselves are
 * the chosen palette in art/tokens.json, which the build reads: nothing else in the app holds a
 * colour value, so the whole look changes by editing that file.
 */
object Palette {
    const val ROUGHNESS = RoomArtData.ROUGHNESS
    const val METALLIC = RoomArtData.METALLIC

    val names: Set<String> get() = RoomArtData.colours.keys

    /** The colour to give a material for the palette colour called [name]. */
    fun colourOf(name: String): Colour {
        val rgb = RoomArtData.colours[name] ?: error("The palette has no colour called $name")
        return Colour(channel(rgb shr 16 and 0xFF), channel(rgb shr 8 and 0xFF), channel(rgb and 0xFF))
    }

    /**
     * The palette lists colours as they look on a screen, and a material takes them the same way:
     * the engine turns them into amounts of light itself. Turning them here as well was tried and
     * came out much too dark.
     */
    private fun channel(value: Int): Float = value / 255f
}
