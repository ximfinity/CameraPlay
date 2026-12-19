package com.openplay.three

import kotlin.math.sqrt

/** A small mutable 3D vector. World axes: x right (toward first base side), y up, z out toward the pitcher. */
class Vec3(var x: Float = 0f, var y: Float = 0f, var z: Float = 0f) {
    fun set(x: Float, y: Float, z: Float): Vec3 { this.x = x; this.y = y; this.z = z; return this }
    fun set(o: Vec3) = set(o.x, o.y, o.z)
    fun copy() = Vec3(x, y, z)
    fun length() = sqrt(x * x + y * y + z * z)
    fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun distanceTo(o: Vec3): Float {
        val dx = x - o.x; val dy = y - o.y; val dz = z - o.z
        return sqrt(dx * dx + dy * dy + dz * dz)
    }
    fun normalize(): Vec3 {
        val l = length()
        if (l > 1e-8f) { x /= l; y /= l; z /= l }
        return this
    }
    fun addScaled(o: Vec3, s: Float): Vec3 { x += o.x * s; y += o.y * s; z += o.z * s; return this }
    fun lerpTo(o: Vec3, t: Float): Vec3 { x += (o.x - x) * t; y += (o.y - y) * t; z += (o.z - z) * t; return this }
    override fun toString() = "($x, $y, $z)"

    companion object {
        fun cross(a: Vec3, b: Vec3, out: Vec3) = out.set(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
    }
}
