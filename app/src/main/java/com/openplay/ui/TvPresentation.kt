package com.openplay.ui

import android.app.Presentation
import android.content.Context
import android.graphics.Matrix
import android.os.Bundle
import android.view.Display
import android.view.MotionEvent
import android.view.WindowManager
import com.openplay.engine.GameRenderer
import com.openplay.engine.GameSurfaceView
import com.openplay.engine.TouchInput

/**
 * The game full-screen on a second display: a TV connected by HDMI / USB-C, or a wireless
 * display the phone presents to. The phone keeps the controls; touches on it are forwarded here.
 */
class TvPresentation(
    context: Context,
    display: Display,
    private val renderer: GameRenderer,
    private val touches: TouchInput,
) : Presentation(context, display) {

    private lateinit var view: GameSurfaceView
    private val scale = Matrix()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = GameSurfaceView(context)
        view.start(renderer, touches)
        setContentView(view)
    }

    fun onResume() { if (::view.isInitialized) view.onResume() }

    fun onPause() { if (::view.isInitialized) view.onPause() }

    /** Replays a touch from a phone-side view of size [srcW] x [srcH] onto the TV output. */
    fun forwardTouch(event: MotionEvent, srcW: Int, srcH: Int) {
        if (!::view.isInitialized || srcW == 0 || srcH == 0 || view.width == 0) return
        val copy = MotionEvent.obtain(event)
        scale.setScale(view.width.toFloat() / srcW, view.height.toFloat() / srcH)
        copy.transform(scale)
        view.dispatchTouchEvent(copy)
        copy.recycle()
    }
}
