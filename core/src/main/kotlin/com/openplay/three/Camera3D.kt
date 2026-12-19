package com.openplay.three

import kotlin.math.PI
import kotlin.math.tan

/**
 * A perspective camera that projects world points (meters) to the games' screen units
 * (x in [0, aspect], y in [0, 1], bottom to top). The fragment shaders that ray-trace the
 * field rebuild the same rays from [right], [up], [forward] and [tanHalfFov], so sprites
 * drawn from [project] sit exactly on the shaded ground.
 */
class Camera3D {
    val position = Vec3(0f, 1.3f, -3.2f)
    val target = Vec3(0f, 1.1f, 14f)
    /** Vertical field of view in degrees. */
    var fovDegrees = 50f
    var aspect = 16f / 9f

    val forward = Vec3()
    val right = Vec3()
    val up = Vec3()
    var tanHalfFov = 0f
        private set
    private val worldUp = Vec3(0f, 1f, 0f)
    private val rel = Vec3()

    /** Call after moving the camera, before projecting. */
    fun update() {
        forward.set(target.x - position.x, target.y - position.y, target.z - position.z).normalize()
        // World x is screen-right when looking out toward the pitcher (+z), so right = up x forward.
        Vec3.cross(worldUp, forward, right).normalize()
        Vec3.cross(forward, right, up).normalize()
        tanHalfFov = tan(fovDegrees * PI.toFloat() / 360f)
    }

    /**
     * Projects [p] into [out] = (screen x, screen y, depth along the view, screen units per
     * meter at that depth). Returns false if the point is behind the camera.
     */
    fun project(p: Vec3, out: FloatArray): Boolean {
        rel.set(p.x - position.x, p.y - position.y, p.z - position.z)
        val depth = rel.dot(forward)
        if (depth < 0.05f) return false
        val s = 0.5f / (tanHalfFov * depth)
        out[0] = aspect * 0.5f + rel.dot(right) * s
        out[1] = 0.5f + rel.dot(up) * s
        out[2] = depth
        out[3] = s
        return true
    }
}
