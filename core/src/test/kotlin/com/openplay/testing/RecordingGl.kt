package com.openplay.testing

import com.openplay.gl.GLES30
import com.openplay.gl.GlBackend
import java.awt.Font
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.ceil

/**
 * A GL backend for JVM tests. Without [capturing] it just hands out object ids, so games run
 * headlessly. While capturing it also logs every call; `tools/render/replay.js` replays the log
 * in headless Chromium's WebGL2 to render the frame as the phone would, real shaders and all.
 *
 * Calls that only matter for drawing (uniforms, draws, clears) are logged only in captured
 * frames; calls that create or fill objects (shaders, textures, text) are always logged, so a
 * captured frame can use anything made earlier.
 */
class RecordingGl(
    /** Where `art/<name>.png` files are read from: the app's own assets. */
    private val artDir: File = File("../app/src/main/assets/art"),
) : GlBackend {

    var capturing = false
    private val log = StringBuilder()
    private var nextId = 1
    private val uniformIds = HashMap<String, Int>()
    private var ops = 0

    private fun always(name: String, vararg args: Any?) = emit(name, args)
    private fun drawing(name: String, vararg args: Any?) { if (capturing) emit(name, args) }

    private fun emit(name: String, args: Array<out Any?>) {
        syncBinds()
        emitRaw(name, args)
    }

    private fun emitRaw(name: String, args: Array<out Any?>) {
        log.append('[').append(json(name))
        for (a in args) log.append(',').append(json(a))
        log.append("],\n")
        ops++
    }

    private fun json(v: Any?): String = when (v) {
        null -> "null"
        is String -> buildString {
            append('"')
            for (c in v) when (c) {
                '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
            append('"')
        }
        is Boolean -> v.toString()
        is Float -> if (v.isFinite()) v.toString() else "0"
        is FloatArray -> v.joinToString(",", "[", "]") { if (it.isFinite()) it.toString() else "0" }
        else -> v.toString()
    }

    /** Marks a frame to render; call before the engine draws it. */
    fun beginCapture(name: String) {
        capturing = true
        always("frame", name)
        syncPointers()
        for ((tex, p) in pictures) {
            emitRaw("bindTexture", arrayOf(GLES30.GL_TEXTURE_2D, tex))
            emittedTex[emittedUnit] = tex
            emitPicture(p.first, p.second, p.third)
        }
        pictures.clear()
        syncBinds()
    }

    // Binding calls are not logged as they happen (games bind things many times a frame, and
    // most frames aren't captured). The log catches up on the bindings just before anything
    // that depends on them is logged.
    private var actualUnit = GLES30.GL_TEXTURE0
    private var emittedUnit = GLES30.GL_TEXTURE0
    private val actualTex = HashMap<Int, Int>()
    private val emittedTex = HashMap<Int, Int>()
    private var emittedVao = 0
    private var emittedArrayBuffer = 0

    private fun syncBinds() {
        for ((unit, tex) in actualTex) {
            if ((emittedTex[unit] ?: 0) == tex) continue
            if (emittedUnit != unit) { emitRaw("activeTexture", arrayOf(unit)); emittedUnit = unit }
            emitRaw("bindTexture", arrayOf(GLES30.GL_TEXTURE_2D, tex))
            emittedTex[unit] = tex
        }
        if (emittedUnit != actualUnit) { emitRaw("activeTexture", arrayOf(actualUnit)); emittedUnit = actualUnit }
        if (emittedArrayBuffer != boundArrayBuffer) { emitRaw("bindBuffer", arrayOf(GLES30.GL_ARRAY_BUFFER, boundArrayBuffer)); emittedArrayBuffer = boundArrayBuffer }
        if (emittedVao != boundVao) { emitRaw("bindVertexArray", arrayOf(boundVao)); emittedVao = boundVao }
    }

    fun endCapture(name: String) {
        always("capture", name)
        capturing = false
    }

    fun write(file: File, width: Int, height: Int) {
        file.parentFile.mkdirs()
        file.writeText("{\"width\":$width,\"height\":$height,\"ops\":[\n" + log.toString().trimEnd(',', '\n') + "\n]}\n")
    }

    private fun id() = nextId++

    override fun enable(cap: Int) = drawing("enable", cap)
    override fun disable(cap: Int) = drawing("disable", cap)
    override fun blendFunc(src: Int, dst: Int) = drawing("blendFunc", src, dst)
    override fun blendEquation(mode: Int) = drawing("blendEquation", mode)
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = always("clearColor", r, g, b, a)
    override fun clear(mask: Int) = drawing("clear", mask)
    override fun viewport(x: Int, y: Int, w: Int, h: Int) = drawing("viewport", x, y, w, h)
    override fun getString(name: Int): String = if (name == GLES30.GL_VERSION) "OpenGL ES 3.0 (recording)" else ""
    override fun getInteger(pname: Int) = 0

    override fun createShader(type: Int) = id().also { always("createShader", it, type) }
    override fun shaderSource(shader: Int, source: String) = always("shaderSource", shader, source)
    override fun compileShader(shader: Int) = always("compileShader", shader)
    override fun getShaderParameter(shader: Int, pname: Int) = 1
    override fun getShaderInfoLog(shader: Int) = ""
    override fun deleteShader(shader: Int) = Unit
    override fun createProgram() = id().also { always("createProgram", it) }
    override fun attachShader(program: Int, shader: Int) = always("attachShader", program, shader)
    override fun linkProgram(program: Int) = always("linkProgram", program)
    override fun getProgramParameter(program: Int, pname: Int) = 1
    override fun getProgramInfoLog(program: Int) = ""
    override fun deleteProgram(program: Int) = Unit
    override fun useProgram(program: Int) = drawing("useProgram", program)
    override fun getUniformLocation(program: Int, name: String): Int =
        uniformIds.getOrPut("$program/$name") { id().also { always("getUniformLocation", it, program, name) } }
    override fun uniform1f(l: Int, x: Float) = drawing("uniform1f", l, x)
    override fun uniform2f(l: Int, x: Float, y: Float) = drawing("uniform2f", l, x, y)
    override fun uniform3f(l: Int, x: Float, y: Float, z: Float) = drawing("uniform3f", l, x, y, z)
    override fun uniform4f(l: Int, x: Float, y: Float, z: Float, w: Float) = drawing("uniform4f", l, x, y, z, w)
    override fun uniform1i(l: Int, x: Int) = drawing("uniform1i", l, x)
    override fun uniform4fv(l: Int, count: Int, v: FloatArray, offset: Int) = drawing("uniform4fv", l, v.copyOfRange(offset, offset + count * 4))
    override fun uniformMatrix3fv(l: Int, count: Int, transpose: Boolean, v: FloatArray, offset: Int) =
        drawing("uniformMatrix3fv", l, v.copyOfRange(offset, offset + count * 9))

    override fun createBuffer() = id().also { always("createBuffer", it) }
    override fun bindBuffer(target: Int, buffer: Int) {
        if (target == GLES30.GL_ARRAY_BUFFER) boundArrayBuffer = buffer else always("bindBuffer", target, buffer)
    }
    override fun bufferData(target: Int, sizeBytes: Int, usage: Int) = always("bufferData", target, sizeBytes, usage)
    override fun bufferSubData(target: Int, offsetBytes: Int, data: FloatArray, count: Int) =
        drawing("bufferSubData", target, offsetBytes, data.copyOf(count))
    override fun createVertexArray() = id().also { always("createVertexArray", it) }
    override fun bindVertexArray(vao: Int) {
        boundVao = vao
    }
    override fun enableVertexAttribArray(index: Int) = always("enableVertexAttribArray", index)
    // Sprite batches re-point their attributes every frame to draw in groups. Outside captured
    // frames only the latest pointer of each (vertex array, attribute) is kept, and logged when
    // the next frame is captured if it differs from what the log last set.
    private var boundVao = 0
    private var boundArrayBuffer = 0
    private data class Pointer(val buffer: Int, val size: Int, val type: Int, val normalized: Boolean, val stride: Int, val offset: Int)
    private val loggedPointers = HashMap<Pair<Int, Int>, Pointer>()
    private val actualPointers = HashMap<Pair<Int, Int>, Pointer>()
    private fun emitPointer(index: Int, p: Pointer) =
        emit("vertexAttribPointer", arrayOf(index, p.size, p.type, p.normalized, p.stride, p.offset))
    override fun vertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int) {
        val key = boundVao to index
        val p = Pointer(boundArrayBuffer, size, type, normalized, stride, offset)
        actualPointers[key] = p
        if (capturing || key !in loggedPointers) {
            if (loggedPointers[key] != p) { emitPointer(index, p); loggedPointers[key] = p }
        }
    }
    private fun syncPointers() {
        var touched = false
        for ((key, p) in actualPointers) {
            if (loggedPointers[key] == p) continue
            emitRaw("bindVertexArray", arrayOf(key.first)); emittedVao = key.first
            emitRaw("bindBuffer", arrayOf(GLES30.GL_ARRAY_BUFFER, p.buffer)); emittedArrayBuffer = p.buffer
            emitRaw("vertexAttribPointer", arrayOf(key.second, p.size, p.type, p.normalized, p.stride, p.offset))
            loggedPointers[key] = p
            touched = true
        }
        if (touched) syncBinds()
    }
    override fun vertexAttribDivisor(index: Int, divisor: Int) = always("vertexAttribDivisor", index, divisor)
    override fun drawArrays(mode: Int, first: Int, count: Int) = drawing("drawArrays", mode, first, count)
    override fun drawArraysInstanced(mode: Int, first: Int, count: Int, instances: Int) =
        drawing("drawArraysInstanced", mode, first, count, instances)

    override fun createTexture() = id().also { always("createTexture", it) }
    override fun deleteTexture(texture: Int) {
        // Like GL: deleting the bound texture unbinds it.
        if (texture == boundTexture) boundTexture = 0
        for (m in listOf(actualTex, emittedTex)) for (k in m.keys.toList()) if (m[k] == texture) m[k] = 0
        pictures.remove(texture)
        always("deleteTexture", texture)
    }
    override fun bindTexture(target: Int, texture: Int) {
        boundTexture = texture
        actualTex[actualUnit] = texture
    }
    override fun activeTexture(unit: Int) { actualUnit = unit }
    override fun texParameteri(target: Int, pname: Int, value: Int) = always("texParameteri", target, pname, value)
    override fun texImage2D(target: Int, level: Int, internalFormat: Int, w: Int, h: Int, format: Int, type: Int) =
        always("texImage2D", target, level, internalFormat, w, h, format, type)
    // Camera pictures arrive many times a second: keep only each texture's latest one and log it
    // when a frame is captured, instead of logging megabytes of pixels per second.
    private var boundTexture = 0
    private val pictures = HashMap<Int, Triple<Int, Int, ByteArray>>()
    override fun texImage2DRgba(w: Int, h: Int, data: ByteArray) {
        if (capturing) { syncBinds(); emitPicture(w, h, data) } else pictures[boundTexture] = Triple(w, h, data.copyOf(w * h * 4))
    }
    // Raw: the caller has just bound the picture's own texture in the log.
    private fun emitPicture(w: Int, h: Int, data: ByteArray) =
        emitRaw("texImage2DRgba", arrayOf(w, h, java.util.Base64.getEncoder().encodeToString(data.copyOf(w * h * 4))))
    override fun createFramebuffer() = id().also { always("createFramebuffer", it) }
    override fun deleteFramebuffer(fbo: Int) = always("deleteFramebuffer", fbo)
    override fun bindFramebuffer(target: Int, fbo: Int) = always("bindFramebuffer", target, fbo)
    override fun framebufferTexture2D(target: Int, attachment: Int, texTarget: Int, texture: Int, level: Int) =
        always("framebufferTexture2D", target, attachment, texTarget, texture, level)
    override fun checkFramebufferStatus(target: Int) = GLES30.GL_FRAMEBUFFER_COMPLETE

    private val metrics = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics().apply {
        font = Font(Font.SANS_SERIF, Font.BOLD, 96)
    }.fontMetrics

    override fun uploadText(text: String): Float {
        val w = (ceil(metrics.stringWidth(text).toDouble()).toInt() + 32).coerceAtLeast(1)
        always("uploadText", text, w)
        return w / 128f
    }

    override fun generateMipmap(target: Int) = always("generateMipmap", target)

    /** Art is logged once, when uploaded, scaled down to [ART_MAX] px so logs stay small. */
    override fun uploadImage(name: String): Float {
        val file = listOf("$name.png", "$name.jpg").map { File(artDir, it) }.firstOrNull { it.isFile } ?: return 0f
        val src = javax.imageio.ImageIO.read(file) ?: return 0f
        val k = minOf(1.0, ART_MAX.toDouble() / maxOf(src.width, src.height))
        val w = maxOf(1, (src.width * k).toInt())
        val h = maxOf(1, (src.height * k).toInt())
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        img.createGraphics().apply {
            setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            setRenderingHint(java.awt.RenderingHints.KEY_RENDERING, java.awt.RenderingHints.VALUE_RENDER_QUALITY)
            drawImage(src, 0, 0, w, h, null)
            dispose()
        }
        val px = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val argb = img.getRGB(x, y)
            val a = argb ushr 24
            val o = (y * w + x) * 4
            px[o] = ((argb shr 16 and 255) * a / 255).toByte()
            px[o + 1] = ((argb shr 8 and 255) * a / 255).toByte()
            px[o + 2] = ((argb and 255) * a / 255).toByte()
            px[o + 3] = a.toByte()
        }
        always("uploadImage", w, h, java.util.Base64.getEncoder().encodeToString(px))
        return src.width.toFloat() / src.height
    }

    private companion object {
        const val ART_MAX = 384
    }
}
