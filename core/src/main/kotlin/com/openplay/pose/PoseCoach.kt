package com.openplay.pose

/**
 * Helps the player stand where the camera can see them well: whole body in the picture, big
 * enough to track, near the middle. Works on the raw camera pose (image coordinates), and only
 * changes its advice once the new advice has held for [HOLD_SECONDS], so it doesn't flicker.
 */
class PoseCoach {

    enum class Advice(val message: String, val good: Boolean = false) {
        NOBODY("Step in front of the camera"),
        TOO_CLOSE("Too close! Take a few steps back"),
        TOO_FAR("Too far! Come a little closer"),
        MOVE_LEFT("Move this way"),
        MOVE_RIGHT("Move this way"),
        GOOD("Great! The camera can see you", good = true),
    }

    var advice = Advice.NOBODY
        private set
    private var candidate = Advice.NOBODY
    private var candidateSeconds = 0f

    /** Updates the advice from the latest [pose] (null = nobody in view). Call once per frame. */
    fun update(pose: BodyPose?, dt: Float): Advice {
        val now = assess(pose)
        if (now == advice) {
            candidate = now
            candidateSeconds = 0f
        } else {
            if (now != candidate) {
                candidate = now
                candidateSeconds = 0f
            }
            candidateSeconds += dt
            if (candidateSeconds >= HOLD_SECONDS || advice == Advice.NOBODY) advice = now
        }
        return advice
    }

    companion object {
        const val HOLD_SECONDS = 0.5f

        /** The advice for one pose, without smoothing. */
        fun assess(pose: BodyPose?): Advice {
            if (pose == null) return Advice.NOBODY
            val ls = pose.visible(Joint.LEFT_SHOULDER)
            val rs = pose.visible(Joint.RIGHT_SHOULDER)
            if (!ls && !rs) return Advice.NOBODY
            val shoulderY = avg(ls, pose.y(Joint.LEFT_SHOULDER), rs, pose.y(Joint.RIGHT_SHOULDER))
            val shoulderX = avg(ls, pose.x(Joint.LEFT_SHOULDER), rs, pose.x(Joint.RIGHT_SHOULDER))
            val lh = pose.visible(Joint.LEFT_HIP)
            val rh = pose.visible(Joint.RIGHT_HIP)
            val hipY = if (lh || rh) avg(lh, pose.y(Joint.LEFT_HIP), rh, pose.y(Joint.RIGHT_HIP)) else null
            val hipX = if (lh || rh) avg(lh, pose.x(Joint.LEFT_HIP), rh, pose.x(Joint.RIGHT_HIP)) else shoulderX
            val la = pose.visible(Joint.LEFT_ANKLE) && pose.y(Joint.LEFT_ANKLE) > 0.01f
            val ra = pose.visible(Joint.RIGHT_ANKLE) && pose.y(Joint.RIGHT_ANKLE) > 0.01f
            val feetY = if (la || ra) minOf(if (la) pose.y(Joint.LEFT_ANKLE) else 2f, if (ra) pose.y(Joint.RIGHT_ANKLE) else 2f) else null
            val headY = if (pose.visible(Joint.NOSE)) pose.y(Joint.NOSE) else null
            val torso = if (hipY != null) shoulderY - hipY else 0.5f

            // Head cut off at the top, or feet cut off with a big torso: they're too close.
            if (headY == null && shoulderY > 0.8f) return Advice.TOO_CLOSE
            if (headY != null && headY > 0.96f) return Advice.TOO_CLOSE
            if (feetY == null && (hipY == null || torso > 0.24f)) return Advice.TOO_CLOSE
            val top = headY ?: (shoulderY + torso * 0.45f)
            if (feetY != null && top - feetY > 0.92f) return Advice.TOO_CLOSE
            if (feetY != null && top - feetY < 0.38f) return Advice.TOO_FAR
            if (feetY == null && torso < 0.1f) return Advice.TOO_FAR
            if (hipX < 0.25f) return Advice.MOVE_RIGHT
            if (hipX > 0.75f) return Advice.MOVE_LEFT
            return Advice.GOOD
        }

        private fun avg(a: Boolean, av: Float, b: Boolean, bv: Float) = when {
            a && b -> (av + bv) * 0.5f
            a -> av
            else -> bv
        }
    }
}

/** A small colour picture from the camera for the on-screen camera window (rows top to bottom, RGBA). */
class CameraImage(val width: Int, val height: Int, val rgba: ByteArray, val timestampNanos: Long)

/** Where the engine gets the latest camera picture, or null if there is none. */
fun interface CameraImageSource {
    fun latest(): CameraImage?
}
