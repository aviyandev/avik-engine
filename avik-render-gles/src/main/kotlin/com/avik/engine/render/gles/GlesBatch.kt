package com.avik.engine.render.gles

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Pure Kotlin ring-buffer byte offset tracker.
 * Returns true from reserve() only when wrapping around (triggering a single VBO orphan).
 */
internal class VboRingCursor(val capacityBytes: Int) {
    var writeOffsetBytes: Int = 0
        private set
    var lastOffsetBytes: Int = 0
        private set
    var lastWrapped: Boolean = false
        private set

    init {
        require(capacityBytes > 0) { "capacityBytes must be > 0, got $capacityBytes" }
    }

    fun reserve(byteCount: Int): Boolean {
        require(byteCount in 1..capacityBytes) {
            "byteCount ($byteCount) must be in 1..$capacityBytes"
        }
        val wrapped = writeOffsetBytes + byteCount > capacityBytes
        val offset = if (wrapped) 0 else writeOffsetBytes
        lastOffsetBytes = offset
        lastWrapped = wrapped
        writeOffsetBytes = offset + byteCount
        return wrapped
    }

    fun reset() {
        writeOffsetBytes = 0
        lastOffsetBytes = 0
        lastWrapped = false
    }
}

/**
 * Indexed OpenGL ES 3.0 quad batcher using an advancing ring-buffered VBO
 * to avoid per-flush full-buffer orphaning during multi-texture draws.
 */
internal class GlesQuadBatch(
    val maxQuads: Int = 2048,
    ringMultiplier: Int = 3
) {
    private val vertexData = FloatArray(maxQuads * GlesMath.FLOATS_PER_QUAD)
    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(vertexData.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
    private val vboCursor = VboRingCursor(capacityBytes = vertexData.size * 4 * ringMultiplier)

    private var program = 0
    private var uViewProjLoc = -1
    private var uTextureLoc = -1
    private var vao = 0
    private var vbo = 0
    private var ebo = 0

    private var currentTextureId = 0
    private var quadCount = 0
    private var lastBoundOffsetBytes = -1

    var frameDrawCalls = 0
        private set
    var frameQuads = 0
        private set
    var frameOrphans = 0
        private set

    init {
        require(maxQuads in 1..16_383) { "maxQuads must be in 1..16383 for 16-bit indices, got $maxQuads" }
        require(ringMultiplier >= 1) { "ringMultiplier must be >= 1, got $ringMultiplier" }
    }

    fun create() {
        release()
        program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        uViewProjLoc = GLES30.glGetUniformLocation(program, "uViewProj")
        uTextureLoc = GLES30.glGetUniformLocation(program, "uTexture")

        val indexArray = ShortArray(maxQuads * 6)
        var vi = 0
        var ii = 0
        while (ii < indexArray.size) {
            indexArray[ii] = vi.toShort()
            indexArray[ii + 1] = (vi + 1).toShort()
            indexArray[ii + 2] = (vi + 2).toShort()
            indexArray[ii + 3] = (vi + 2).toShort()
            indexArray[ii + 4] = (vi + 3).toShort()
            indexArray[ii + 5] = vi.toShort()
            vi += 4
            ii += 6
        }
        val indexBuffer = ByteBuffer
            .allocateDirect(indexArray.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(indexArray)
                position(0)
            }

        val vaoArr = IntArray(1)
        GLES30.glGenVertexArrays(1, vaoArr, 0)
        vao = vaoArr[0]

        val bufArr = IntArray(2)
        GLES30.glGenBuffers(2, bufArr, 0)
        vbo = bufArr[0]
        ebo = bufArr[1]

        val strideBytes = GlesMath.FLOATS_PER_VERTEX * 4
        GLES30.glBindVertexArray(vao)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            vboCursor.capacityBytes,
            null,
            GLES30.GL_DYNAMIC_DRAW
        )

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ebo)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER,
            indexArray.size * 2,
            indexBuffer,
            GLES30.GL_STATIC_DRAW
        )

        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glEnableVertexAttribArray(2)
        bindVertexAttributes(0, strideBytes)
        lastBoundOffsetBytes = 0
        vboCursor.reset()

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun begin(viewProjMatrix: FloatArray) {
        currentTextureId = 0
        quadCount = 0
        frameDrawCalls = 0
        frameQuads = 0
        frameOrphans = 0

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uViewProjLoc, 1, false, viewProjMatrix, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glUniform1i(uTextureLoc, 0)
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
    }

    fun prepareSlot(textureId: Int): Int {
        if (textureId == 0) return -1
        if (currentTextureId != 0 && currentTextureId != textureId) {
            flush()
        }
        if (quadCount >= maxQuads) {
            flush()
        }
        currentTextureId = textureId
        return quadCount * GlesMath.FLOATS_PER_QUAD
    }

    fun drawQuad(
        textureId: Int,
        centerX: Float,
        drawY: Float,
        localLeft: Float,
        localTop: Float,
        localRight: Float,
        localBottom: Float,
        rotationDegrees: Float,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        colorRgba: FloatArray
    ) {
        val offset = prepareSlot(textureId)
        if (offset < 0) return
        GlesMath.writeQuad(
            buf = vertexData,
            offset = offset,
            centerX = centerX,
            drawY = drawY,
            localLeft = localLeft,
            localTop = localTop,
            localRight = localRight,
            localBottom = localBottom,
            rotationDegrees = rotationDegrees,
            u0 = u0,
            v0 = v0,
            u1 = u1,
            v1 = v1,
            colorRgba = colorRgba
        )
        quadCount++
    }

    fun drawLine(
        textureId: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        thickness: Float,
        u: Float,
        v: Float,
        colorRgba: FloatArray
    ) {
        val offset = prepareSlot(textureId)
        if (offset < 0) return
        val written = GlesMath.writeLineQuad(vertexData, offset, x1, y1, x2, y2, thickness, u, v, colorRgba)
        if (written) quadCount++
    }

    fun end() {
        flush()
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
    }

    private fun flush() {
        if (quadCount == 0 || currentTextureId == 0) return
        val floatCount = quadCount * GlesMath.FLOATS_PER_QUAD
        val byteCount = floatCount * 4

        vertexBuffer.position(0)
        vertexBuffer.put(vertexData, 0, floatCount)
        vertexBuffer.position(0)

        val wrapped = vboCursor.reserve(byteCount)
        if (wrapped) {
            GLES30.glBufferData(
                GLES30.GL_ARRAY_BUFFER,
                vboCursor.capacityBytes,
                null,
                GLES30.GL_DYNAMIC_DRAW
            )
            frameOrphans++
        }

        val baseOffset = vboCursor.lastOffsetBytes
        GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, baseOffset, byteCount, vertexBuffer)

        if (wrapped || baseOffset != lastBoundOffsetBytes) {
            bindVertexAttributes(baseOffset, GlesMath.FLOATS_PER_VERTEX * 4)
            lastBoundOffsetBytes = baseOffset
        }

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentTextureId)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, quadCount * 6, GLES30.GL_UNSIGNED_SHORT, 0)

        frameDrawCalls++
        frameQuads += quadCount
        quadCount = 0
    }

    private fun bindVertexAttributes(baseOffset: Int, strideBytes: Int) {
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, strideBytes, baseOffset)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, strideBytes, baseOffset + 8)
        GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, strideBytes, baseOffset + 16)
    }

    fun release() {
        if (vbo != 0 || ebo != 0) {
            GLES30.glDeleteBuffers(2, intArrayOf(vbo, ebo), 0)
            vbo = 0
            ebo = 0
        }
        if (vao != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
            vao = 0
        }
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
        vboCursor.reset()
        lastBoundOffsetBytes = -1
        currentTextureId = 0
        quadCount = 0
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            Log.e(TAG, "Shader compile failed: $log")
            error("OpenGL ES shader compile failed: $log")
        }
        return shader
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc)
        val prog = GLES30.glCreateProgram()
        GLES30.glAttachShader(prog, vs)
        GLES30.glAttachShader(prog, fs)
        GLES30.glLinkProgram(prog)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)

        val status = IntArray(1)
        GLES30.glGetProgramiv(prog, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(prog)
            GLES30.glDeleteProgram(prog)
            Log.e(TAG, "Program link failed: $log")
            error("OpenGL ES program link failed: $log")
        }
        return prog
    }

    companion object {
        private const val TAG = "AvikGlesBatch"

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
layout(location = 2) in vec4 aColor;
uniform mat4 uViewProj;
out vec2 vUv;
out vec4 vColor;
void main() {
    vUv = aUv;
    vColor = aColor;
    gl_Position = uViewProj * vec4(aPos, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
in vec4 vColor;
uniform sampler2D uTexture;
out vec4 fragColor;
void main() {
    fragColor = texture(uTexture, vUv) * vColor;
}
"""
    }
}