package com.openplay.pose

/** The body landmarks the games use (a subset of ML Kit's 33 pose landmarks). */
enum class Joint {
    NOSE,
    LEFT_SHOULDER, RIGHT_SHOULDER,
    LEFT_ELBOW, RIGHT_ELBOW,
    LEFT_WRIST, RIGHT_WRIST,
    LEFT_HIP, RIGHT_HIP,
    LEFT_KNEE, RIGHT_KNEE,
    LEFT_ANKLE, RIGHT_ANKLE,
}

/**
 * One camera frame's body pose. Coordinates are normalised to the upright camera image:
 * x in 0..1 left to right *as the player sees themselves* (front-camera images are mirrored),
 * y in 0..1 bottom to top. [imageAspect] is the image's width / height, so distances are
 * measured fairly with x scaled by it. [score] is the detector's in-frame likelihood (0..1).
 */
class BodyPose(
    val x: FloatArray,
    val y: FloatArray,
    val score: FloatArray,
    val imageAspect: Float,
    val timestampNanos: Long,
) {
    init {
        require(x.size == COUNT && y.size == COUNT && score.size == COUNT)
    }

    fun visible(j: Joint) = score[j.ordinal] >= MIN_SCORE
    fun x(j: Joint) = x[j.ordinal]
    fun y(j: Joint) = y[j.ordinal]

    companion object {
        val COUNT = Joint.entries.size
        const val MIN_SCORE = 0.5f

        /** Builds a pose from a joint -> (x, y) map; joints left out are invisible. */
        fun of(points: Map<Joint, Pair<Float, Float>>, imageAspect: Float, timestampNanos: Long): BodyPose {
            val x = FloatArray(COUNT)
            val y = FloatArray(COUNT)
            val s = FloatArray(COUNT)
            for ((j, p) in points) {
                x[j.ordinal] = p.first
                y[j.ordinal] = p.second
                s[j.ordinal] = 1f
            }
            return BodyPose(x, y, s, imageAspect, timestampNanos)
        }
    }
}

/** Where the frame loop gets the latest pose (camera + ML Kit on Android, scripted bots in tests). */
fun interface PoseSource {
    /** The newest pose, or null if nobody is in view. Called on the render thread. */
    fun latest(nowNanos: Long): BodyPose?
}
