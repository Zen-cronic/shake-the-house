package com.kaungzinhein.shakethehouse.model

import kotlin.math.atan2

/**
 * Where the room goes when the viewer stands in for the figure at life size. The room is turned
 * about the upright axis and moved, so that the figure's eyes land on the viewer's eyes and a
 * chosen point of the room is straight ahead. Nothing in the room itself changes.
 */
object LifeSizeView {
    /**
     * Degrees to turn the room so that [aim] is straight ahead of a viewer whose eyes are at room
     * point [eye] and who looks along minus z, the way a person faces when the app starts.
     */
    fun roomYawDegrees(eye: Vec3, aim: Vec3): Float =
        Math.toDegrees(atan2((aim.x - eye.x).toDouble(), -(aim.z - eye.z).toDouble())).toFloat()

    /** Where the room's origin goes so that room point [focus] lands on [at], for a room turned by [yawDegrees] and scaled by [scale]. */
    fun rootPosition(at: Vec3, focus: Vec3, scale: Float, yawDegrees: Float): Vec3 =
        at - Rot.aboutY(yawDegrees).rotate(focus * scale)

    /** Where a room point ends up for the viewer, given the placement above. */
    fun seenAt(point: Vec3, root: Vec3, scale: Float, yawDegrees: Float): Vec3 =
        root + Rot.aboutY(yawDegrees).rotate(point * scale)

    /** Degrees to the right (plus) or left (minus) of straight ahead at which a viewer at [eye] sees [point]. */
    fun bearingDegrees(eye: Vec3, point: Vec3): Float =
        Math.toDegrees(atan2((point.x - eye.x).toDouble(), -(point.z - eye.z).toDouble())).toFloat()
}
