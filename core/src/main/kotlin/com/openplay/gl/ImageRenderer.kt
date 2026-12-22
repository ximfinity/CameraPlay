package com.openplay.gl

/**
 * Draws art files (`art/<name>.png`, or `.jpg` for opaque backdrops, generated cartoon art shipped with the app) as textured
 * quads in screen units. Each file is decoded once per GL context, on first use; a missing file
 * is remembered too, so [has] is cheap and games can fall back to their drawn shapes.
 * GL thread only.
 */
class ImageRenderer {

    private class Entry(val texture: Int, val aspect: Float)

    private lateinit var gl: GlResources
    private lateinit var program: GlProgram
    private val cache = HashMap<String, Entry?>()

    /** Call on every new GL context; old textures died with the old context. */
    fun onSurfaceCreated(gl: GlResources) {
        this.gl = gl
        program = gl.shaders.program("image.vert", "image.frag")
        cache.clear()
    }

    private fun entry(name: String): Entry? = cache.getOrPut(name) {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        val aspect = GLES30.backend.uploadImage(name)
        if (aspect <= 0f) {
            GLES30.glDeleteTextures(1, ids, 0)
            null
        } else {
            GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            Entry(ids[0], aspect)
        }
    }

    /**
     * Frees every decoded picture (they reload on next use). Called when its screen is left, so
     * only the screen on show holds its art in memory.
     */
    fun release() {
        for (e in cache.values) if (e != null) GLES30.glDeleteTextures(1, intArrayOf(e.texture), 0)
        cache.clear()
    }

    /** True if the art file [name] exists. */
    fun has(name: String): Boolean = entry(name) != null

    /** Width / height of [name], or 0 if it doesn't exist. */
    fun aspectOf(name: String): Float = entry(name)?.aspect ?: 0f

    /**
     * Draws [name] centred at ([x], [y]) [height] tall (width follows the picture), turned by
     * [angle] radians, optionally mirrored, tinted by ([r], [g], [b]) and faded by [a]. [flash]
     * mixes the picture toward white (0..1). Caller enables premultiplied blending.
     */
    fun draw(
        name: String, x: Float, y: Float, height: Float, screenAspect: Float,
        a: Float = 1f, angle: Float = 0f, flip: Boolean = false,
        r: Float = 1f, g: Float = 1f, b: Float = 1f, flash: Float = 0f,
    ): Boolean {
        val e = entry(name) ?: return false
        program.use()
        program.set2f("uCenter", x, y)
        program.set2f("uHalf", height * 0.5f * e.aspect * (if (flip) -1f else 1f), height * 0.5f)
        program.set1f("uAngle", angle)
        program.set1f("uAspect", screenAspect)
        program.set4f("uColor", r, g, b, a)
        program.set1f("uFlash", flash)
        program.texture("uTex", 0, e.texture)
        gl.drawQuad()
        return true
    }
}
