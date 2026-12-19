package com.openplay.engine

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.Log
import com.openplay.gl.AndroidGlBackend
import com.openplay.gl.GLES30
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Runs the shared [GameEngine] on Android's GL thread, with OpenGL ES as the GL backend and
 * shaders from `assets/shaders/`. The same renderer moves between the phone's view and the TV's.
 */
class GameRenderer(private val context: Context, val engine: GameEngine) : GLSurfaceView.Renderer {

    init {
        engine.onError = { t -> Log.e(TAG, "Game failed", t) }
    }

    override fun onSurfaceCreated(unused: GL10?, config: EGLConfig?) {
        GLES30.backend = AndroidGlBackend
        AndroidGlBackend.assets = context.assets
        engine.onSurfaceCreated { name -> context.assets.open("shaders/$name").bufferedReader().use { it.readText() } }
    }

    override fun onSurfaceChanged(unused: GL10?, width: Int, height: Int) = engine.onSurfaceChanged(width, height)

    override fun onDrawFrame(unused: GL10?) = engine.drawFrame(System.nanoTime())

    companion object {
        private const val TAG = "GameRenderer"
    }
}
