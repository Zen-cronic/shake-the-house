package com.kaungzinhein.shakethehouse.model

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Plain vector in metres. Kept free of SDK types so the rules that use it can be unit tested. */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = Vec3(x * k, y * k, z * k)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(dot(this))

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
    }
}

/** Unit quaternion. */
data class Rot(val x: Float, val y: Float, val z: Float, val w: Float) {
    fun rotate(v: Vec3): Vec3 {
        val u = Vec3(x, y, z)
        val t = u.cross(v) * 2f
        return v + t * w + u.cross(t)
    }

    fun inverse() = Rot(-x, -y, -z, w)

    /** The rotation that turns by [o] first and then by this one. */
    operator fun times(o: Rot) = Rot(
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
        w * o.w - x * o.x - y * o.y - z * o.z,
    )

    /**
     * Smallest angle in degrees that turns this rotation into [other]. Worked out from the
     * rotation between the two, which stays exact for the very small angles a resting piece has.
     */
    fun angleTo(other: Rot): Float {
        val ax = x.toDouble(); val ay = y.toDouble(); val az = z.toDouble(); val aw = w.toDouble()
        val bx = other.x.toDouble(); val by = other.y.toDouble(); val bz = other.z.toDouble(); val bw = other.w.toDouble()
        val rx = (aw * bx - ax * bw) + (az * by - ay * bz)
        val ry = (aw * by - ay * bw) + (ax * bz - az * bx)
        val rz = (aw * bz - az * bw) + (ay * bx - ax * by)
        val rw = aw * bw + ax * bx + ay * by + az * bz
        val turn = Math.sqrt(rx * rx + ry * ry + rz * rz)
        return Math.toDegrees(2.0 * atan2(turn, Math.abs(rw))).toFloat()
    }

    companion object {
        val IDENTITY = Rot(0f, 0f, 0f, 1f)

        fun aboutY(degrees: Float): Rot {
            val half = Math.toRadians(degrees.toDouble()) / 2.0
            return Rot(0f, sin(half).toFloat(), 0f, cos(half).toFloat())
        }

        fun aboutX(degrees: Float): Rot {
            val half = Math.toRadians(degrees.toDouble()) / 2.0
            return Rot(sin(half).toFloat(), 0f, 0f, cos(half).toFloat())
        }

        fun aboutZ(degrees: Float): Rot {
            val half = Math.toRadians(degrees.toDouble()) / 2.0
            return Rot(0f, 0f, sin(half).toFloat(), cos(half).toFloat())
        }

        /** Turns given in degrees about each axis, applied about z first, then y, then x. */
        fun turns(xDegrees: Float, yDegrees: Float, zDegrees: Float): Rot {
            if (xDegrees == 0f && yDegrees == 0f && zDegrees == 0f) return IDENTITY
            return aboutX(xDegrees) * aboutY(yDegrees) * aboutZ(zDegrees)
        }

        /** The smallest turn that takes the direction [from] to the direction [to]. Both must have length. */
        fun between(from: Vec3, to: Vec3): Rot {
            val a = from * (1f / from.length())
            val b = to * (1f / to.length())
            val axis = a.cross(b)
            val w = 1f + a.dot(b)
            val length = sqrt(axis.dot(axis) + w * w)
            if (length < 1e-6f) {
                // Opposite directions: half a turn about any axis square to both.
                val other = if (kotlin.math.abs(a.x) < 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 1f, 0f)
                val square = a.cross(other)
                val size = square.length()
                return Rot(square.x / size, square.y / size, square.z / size, 0f)
            }
            return Rot(axis.x / length, axis.y / length, axis.z / length, w / length)
        }
    }
}

data class Pose(val position: Vec3, val rotation: Rot)

/** Axis-aligned box in room coordinates. */
data class Zone(val min: Vec3, val max: Vec3) {
    val centre get() = (min + max) * 0.5f
    val halfSize get() = (max - min) * 0.5f
}

object Boxes {
    /** Degrees between a box's own up axis and the room's up axis. */
    fun tiltDegrees(rotation: Rot): Float {
        val up = rotation.rotate(Vec3.UP)
        val sideways = sqrt((up.x * up.x + up.z * up.z).toDouble())
        return Math.toDegrees(atan2(sideways, up.y.toDouble())).toFloat()
    }

    /**
     * Separating axis test between an oriented box (centre, half size, rotation) and a zone.
     * A box that only touches the edge of a zone, within a few millimetres, does not count as inside it.
     */
    fun overlaps(centre: Vec3, halfSize: Vec3, rotation: Rot, zone: Zone): Boolean {
        val a = arrayOf(Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f))
        val b = arrayOf(rotation.rotate(a[0]), rotation.rotate(a[1]), rotation.rotate(a[2]))
        val ha = zone.halfSize
        val d = centre - zone.centre
        val axes = ArrayList<Vec3>(15)
        axes.addAll(a)
        axes.addAll(b)
        for (i in 0..2) for (j in 0..2) {
            val c = a[i].cross(b[j])
            val len = c.length()
            if (len > 1e-5f) axes.add(c * (1f / len))
        }
        for (axis in axes) {
            val ra = ha.x * abs(axis.dot(a[0])) + ha.y * abs(axis.dot(a[1])) + ha.z * abs(axis.dot(a[2]))
            val rb = halfSize.x * abs(axis.dot(b[0])) + halfSize.y * abs(axis.dot(b[1])) + halfSize.z * abs(axis.dot(b[2]))
            if (abs(d.dot(axis)) >= ra + rb - EDGE_SLACK) return false
        }
        return true
    }

    private const val EDGE_SLACK = 0.005f
}
