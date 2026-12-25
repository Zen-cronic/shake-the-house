package com.kaungzinhein.shakethehouse.view

import com.kaungzinhein.shakethehouse.model.Surface

data class Colour(val r: Float, val g: Float, val b: Float)

/**
 * Every colour and material setting of the drawn room, in one place. Nothing else in the app
 * holds a colour value, so the whole look can be changed by editing this file.
 */
object Palette {
    const val ROUGHNESS = 0.85f
    const val METALLIC = 0f

    private val floor = Colour(0.80f, 0.74f, 0.64f)
    private val wall = Colour(0.93f, 0.92f, 0.89f)
    private val wayOut = Colour(0.55f, 0.70f, 0.52f)
    private val person = Colour(0.16f, 0.40f, 0.60f)
    private val strap = Colour(0.20f, 0.20f, 0.22f)
    private val wood = Colour(0.62f, 0.48f, 0.33f)
    private val darkWood = Colour(0.42f, 0.33f, 0.26f)
    private val paleWood = Colour(0.74f, 0.63f, 0.47f)
    private val books = Colour(0.30f, 0.42f, 0.47f)
    private val metal = Colour(0.24f, 0.25f, 0.27f)
    private val lampShade = Colour(0.95f, 0.90f, 0.76f)
    private val blanket = Colour(0.36f, 0.53f, 0.58f)
    private val pillow = Colour(0.93f, 0.92f, 0.88f)

    fun colourOf(surface: Surface): Colour = when (surface) {
        Surface.FLOOR -> floor
        Surface.WALL -> wall
        Surface.WAY_OUT -> wayOut
        Surface.PERSON -> person
        Surface.STRAP -> strap
        Surface.WOOD -> wood
        Surface.DARK_WOOD -> darkWood
        Surface.PALE_WOOD -> paleWood
        Surface.BOOKS -> books
        Surface.METAL -> metal
        Surface.LAMP_SHADE -> lampShade
        Surface.BLANKET -> blanket
        Surface.PILLOW -> pillow
    }
}
