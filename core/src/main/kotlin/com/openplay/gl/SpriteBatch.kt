package com.openplay.gl

/**
 * Instanced quads for game shapes (balls, targets, the player skeleton, confetti). Each sprite is
 * 12 floats: position/angle/half-size, RGBA color, and 4 shape parameters for the fragment
 * shader. Pairs with `sprite.vert`; the scene supplies the fragment shader.
 */
class SpriteBatch(val capacity: Int) {

    private val data = FloatArray(capacity * FLOATS)
    private var vao = 0
    private var vbo = 0

    var count = 0
        private set

    /** Call on every new GL context. */
    fun onSurfaceCreated() {
        val ids = IntArray(1)
        GLES30.glGenVertexArrays(1, ids, 0)
        vao = ids[0]
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, capacity * FLOATS * 4, GLES30.GL_DYNAMIC_DRAW)
        val stride = FLOATS * 4
        for (attr in 0 until 3) {
            GLES30.glEnableVertexAttribArray(attr)
            GLES30.glVertexAttribPointer(attr, 4, GLES30.GL_FLOAT, false, stride, attr * 16)
            GLES30.glVertexAttribDivisor(attr, 1)
        }
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        pointersMoved = false
    }

    fun begin() {
        count = 0
    }

    /** Position and [size] (half-extent) in world units: x in [0, aspect], y in [0, 1]. */
    fun add(
        x: Float, y: Float, angle: Float, size: Float,
        r: Float, g: Float, b: Float, a: Float,
        p0: Float = 0f, p1: Float = 0f, p2: Float = 0f, p3: Float = 0f,
    ) {
        if (count >= capacity) return
        var o = count * FLOATS
        data[o++] = x; data[o++] = y; data[o++] = angle; data[o++] = size
        data[o++] = r; data[o++] = g; data[o++] = b; data[o++] = a
        data[o++] = p0; data[o++] = p1; data[o++] = p2; data[o] = p3
        count++
    }

    /** Copies sprite [index]'s 12 floats into [out] (CPU side, for tests). */
    fun read(index: Int, out: FloatArray) {
        data.copyInto(out, 0, index * FLOATS, index * FLOATS + FLOATS)
    }

    /** Uploads and draws everything added since [begin]. The caller binds the program and blend state. */
    fun draw() {
        upload()
        drawRange(0, count)
    }

    /** Sends the sprites added since [begin] to the GPU, ahead of one or more [drawRange] calls. */
    fun upload() {
        if (count == 0) return
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, data, count * FLOATS)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /**
     * Draws sprites [first] until [first] + [n] (uploaded by [upload]), so other drawing can go
     * between groups of sprites while keeping the order they were added in.
     */
    fun drawRange(first: Int, n: Int) {
        val end = minOf(first + n, count)
        if (first >= end) return
        GLES30.glBindVertexArray(vao)
        if (first > 0 || pointersMoved) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            val stride = FLOATS * 4
            for (attr in 0 until 3) GLES30.glVertexAttribPointer(attr, 4, GLES30.GL_FLOAT, false, stride, attr * 16 + first * stride)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            pointersMoved = first > 0
        }
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, end - first)
        GLES30.glBindVertexArray(0)
    }

    private var pointersMoved = false

    companion object {
        const val FLOATS = 12
    }
}
