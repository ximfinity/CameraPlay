package com.openplay.engine

import com.openplay.audio.SoundSink

/** Everything a game needs for one frame. Owned and mutated only by the render thread. */
class FrameState {
    var time = 0f
    var dt = 0f
    var nanoTime = 0L
    /** Screen width / height. Games work in screen units: x in [0, aspect], y in [0, 1]. */
    var aspect = 16f / 9f
    var widthPx = 1
    var heightPx = 1
    var sound: SoundSink = SoundSink.None
    val input = PlayerInput()
}
