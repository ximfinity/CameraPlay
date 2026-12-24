package com.openplay.engine

import com.openplay.pose.BodyMapper
import com.openplay.pose.BodyPose
import com.openplay.pose.CameraImage
import com.openplay.pose.HandSample
import com.openplay.pose.PoseCoach
import com.openplay.pose.SwingDetector

/**
 * Finger input from the phone screen, in screen units. Written by the UI thread, read by the
 * render thread. A finger dragged across the screen swings the bat, so the games can be played
 * (and tested) without the camera; a quick tap is a "press".
 */
class TouchInput {
    private val lock = Any()
    private var down = false
    private var x = 0f
    private var y = 0f
    private var moved = false
    private var taps = 0

    fun onDown(x: Float, y: Float) = synchronized(lock) { down = true; this.x = x; this.y = y; moved = true }
    fun onMove(x: Float, y: Float) = synchronized(lock) { if (down) { this.x = x; this.y = y; moved = true } }
    fun onUp() = synchronized(lock) { down = false }
    fun onTap() = synchronized(lock) { taps++ }

    /** Render thread: (isDown, x, y, movedSinceLastPoll, tapsSinceLastPoll). */
    internal fun poll(out: FloatArray): Boolean = synchronized(lock) {
        out[0] = x; out[1] = y; out[2] = if (moved) 1f else 0f; out[3] = taps.toFloat()
        moved = false
        taps = 0
        down
    }
}

/** Everything the player did this frame, already in screen units. */
class PlayerInput {
    val body = BodyMapper()
    val swings = SwingDetector()
    /** A pointer driven by a raised hand (or a finger), for menus and grabbing things. */
    val cursor = com.openplay.pose.HandCursor()
    /** Hand samples that arrived this frame (camera or finger), oldest first. */
    val newSamples = ArrayList<HandSample>(4)
    var fingerDown = false
        internal set
    var fingerX = 0f
        internal set
    var fingerY = 0f
        internal set
    /** Taps on the screen since the last frame. */
    var taps = 0
        internal set
    /** Seconds since a camera pose was last seen (large if never). */
    var secondsSincePose = 999f
        internal set
    /** True while the latest hand samples come from the finger rather than the camera. */
    var usingTouch = false
        internal set

    val hasBody get() = body.hasBody && secondsSincePose < 0.5f

    /** The latest raw camera pose (image coordinates), for the camera window's skeleton. */
    var pose: BodyPose? = null
        internal set
    /** Where to stand: too close, too far, off to the side, or all good. */
    val coach = PoseCoach()
    /** The latest small camera picture, if the platform provides one. */
    var cameraImage: CameraImage? = null
        internal set
    /** True once any camera pose or picture has arrived (the camera is working). */
    var cameraActive = false
        internal set
    /** Live room-audio beat & tempo metrics (active in Dance Party My Music / Spotify mode). */
    var audioBeat: com.openplay.audio.AudioBeatState = com.openplay.audio.AudioBeatState()
        internal set
}
