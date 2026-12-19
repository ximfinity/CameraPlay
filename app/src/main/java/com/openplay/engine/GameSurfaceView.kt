package com.openplay.engine

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * The GLES 3.0 game surface. A finger dragged across it swings the bat (handy for trying the
 * game without the camera); a quick tap is a "press" (start, play again).
 */
class GameSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private var touches: TouchInput? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 1.5f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var isTap = false

    fun start(renderer: Renderer, touches: TouchInput) {
        this.touches = touches
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        // The renderer moves between this view and the TV's, so each resume rebuilds GL state.
        preserveEGLContextOnPause = false
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
        keepScreenOn = true
    }

    /** Screen units: x in [0, aspect], y in [0, 1] from the bottom. */
    private fun ux(px: Float) = px / height.coerceAtLeast(1)
    private fun uy(py: Float) = 1f - py / height.coerceAtLeast(1)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t = touches ?: return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; downTime = e.eventTime; isTap = true
                t.onDown(ux(e.x), uy(e.y))
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(e.x - downX, e.y - downY) > slop) isTap = false
                t.onMove(ux(e.x), uy(e.y))
            }
            MotionEvent.ACTION_POINTER_DOWN -> isTap = false
            MotionEvent.ACTION_UP -> {
                t.onUp()
                if (isTap && e.eventTime - downTime < TAP_MS) t.onTap()
            }
            MotionEvent.ACTION_CANCEL -> t.onUp()
        }
        return true
    }

    private companion object {
        const val TAP_MS = 300L
    }
}
