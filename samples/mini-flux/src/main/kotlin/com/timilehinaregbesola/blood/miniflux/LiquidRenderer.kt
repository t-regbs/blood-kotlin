package com.timilehinaregbesola.blood.miniflux

import android.content.res.AssetManager
import android.opengl.GLES30 as GL
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal class Viewport(val width: Int, val height: Int) {
    private val portrait = height > width
    private val scale = if (portrait) {
        minOf(width / 114f, height / 184f)
    } else {
        minOf(width / 184f, height / 114f)
    }
    private val sx = 2 * scale / width
    private val sy = 2 * scale / height
    val projection = if (portrait) {
        floatArrayOf(0f, -sy, -sx, 0f)
    } else {
        floatArrayOf(sx, 0f, 0f, -sy)
    }

    fun vectorX(x: Float, y: Float) = if (portrait) y else x
    fun vectorY(x: Float, y: Float) = if (portrait) -x else y
    fun worldX(x: Float, y: Float) =
        (vectorX(x - width * .5f, y - height * .5f) / scale).coerceIn(-86f, 86f)

    fun worldY(x: Float, y: Float) =
        (vectorY(x - width * .5f, y - height * .5f) / scale).coerceIn(-51f, 51f)
}

/** All GL names belong to a single EGL context. Recreate on context loss. */
internal class LiquidRenderer(assets: AssetManager) {
    private val background = program(assets, "background.vert", "background.frag")
    private val back = program(assets, "surface.vert", "far.frag")
    private val front = program(assets, "surface.vert", "liquid.frag")
    private val time = GL.glGetUniformLocation(front, "time")
    private val backProjection = GL.glGetUniformLocation(back, "projection")
    private val frontProjection = GL.glGetUniformLocation(front, "projection")
    private val depthTarget = IntArray(1)
    private val depthTexture = IntArray(1)
    private val arrays = IntArray(2)
    private val buffers = IntArray(5)
    private var indexCount = 0
    private var beadCount = 0
    private var simulationTime = 0f

    init {
        Log.i(TAG, "GLES ${GL.glGetString(GL.GL_VERSION)} on ${GL.glGetString(GL.GL_RENDERER)}")
        GL.glGenFramebuffers(1, depthTarget, 0)
        GL.glGenVertexArrays(2, arrays, 0)
        GL.glGenBuffers(5, buffers, 0)

        GL.glBindVertexArray(arrays[0])
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buffers[0])
        attribute(0, 3, 24, 0)
        attribute(1, 3, 24, 12)
        GL.glBindBuffer(GL.GL_ELEMENT_ARRAY_BUFFER, buffers[1])

        GL.glBindVertexArray(arrays[1])
        sphere()
        GL.glBindBuffer(GL.GL_ARRAY_BUFFER, buffers[4])
        attribute(2, 4, 16, 0)
        GL.glVertexAttribDivisor(2, 1)
        GL.glBindVertexArray(0)
        checkGl("geometry setup")
    }

    fun resize(view: Viewport) {
        GL.glViewport(0, 0, view.width, view.height)
        GL.glUseProgram(front)
        GL.glUniformMatrix2fv(frontProjection, 1, false, view.projection, 0)
        GL.glUniform1i(GL.glGetUniformLocation(front, "rear"), 0)
        GL.glUseProgram(back)
        GL.glUniformMatrix2fv(backProjection, 1, false, view.projection, 0)

        GL.glDeleteTextures(1, depthTexture, 0)
        GL.glGenTextures(1, depthTexture, 0)
        GL.glBindTexture(GL.GL_TEXTURE_2D, depthTexture[0])
        GL.glTexStorage2D(GL.GL_TEXTURE_2D, 1, GL.GL_DEPTH_COMPONENT24, view.width, view.height)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, GL.GL_NEAREST)
        GL.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, GL.GL_NEAREST)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, depthTarget[0])
        GL.glFramebufferTexture2D(
            GL.GL_FRAMEBUFFER, GL.GL_DEPTH_ATTACHMENT, GL.GL_TEXTURE_2D, depthTexture[0], 0
        )
        GL.glDrawBuffers(1, intArrayOf(GL.GL_NONE), 0)
        GL.glReadBuffer(GL.GL_NONE)
        val status = GL.glCheckFramebufferStatus(GL.GL_FRAMEBUFFER)
        check(status == GL.GL_FRAMEBUFFER_COMPLETE) { "Depth target ${status.toString(16)}" }
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
        checkGl("depth setup")
    }

    fun upload(frame: FluxFrame) {
        GL.glBindVertexArray(arrays[0])
        upload(GL.GL_ARRAY_BUFFER, buffers[0], frame.vertices)
        upload(GL.GL_ELEMENT_ARRAY_BUFFER, buffers[1], frame.indices)
        upload(GL.GL_ARRAY_BUFFER, buffers[4], frame.beads)
        indexCount = frame.indexCount
        beadCount = frame.beadCount
        simulationTime = (frame.tick + 24) / 60f
        checkGl("upload")
    }

    fun drawUploadedMesh() {
        GL.glEnable(GL.GL_DEPTH_TEST)
        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, depthTarget[0])
        GL.glClearDepthf(0f)
        GL.glDepthFunc(GL.GL_GREATER)
        GL.glClear(GL.GL_DEPTH_BUFFER_BIT)
        GL.glUseProgram(back)
        geometry()

        GL.glBindFramebuffer(GL.GL_FRAMEBUFFER, 0)
        GL.glClearDepthf(1f)
        GL.glClear(GL.GL_DEPTH_BUFFER_BIT)
        GL.glDisable(GL.GL_DEPTH_TEST)
        GL.glUseProgram(background)
        GL.glDrawArrays(GL.GL_TRIANGLES, 0, 3)

        GL.glEnable(GL.GL_DEPTH_TEST)
        GL.glDepthFunc(GL.GL_LESS)
        GL.glUseProgram(front)
        GL.glUniform1f(time, simulationTime)
        geometry()
        checkGl("draw")
    }

    private fun geometry() {
        GL.glBindVertexArray(arrays[0])
        GL.glVertexAttrib4f(2, 0f, 0f, 0f, 1f)
        GL.glDrawElements(GL.GL_TRIANGLES, indexCount, GL.GL_UNSIGNED_INT, 0)
        GL.glBindVertexArray(arrays[1])
        GL.glDrawElementsInstanced(
            GL.GL_TRIANGLES, SPHERE_INDICES, GL.GL_UNSIGNED_SHORT, 0, beadCount
        )
        GL.glBindVertexArray(0)
    }

    private fun sphere() {
        val positions = ByteBuffer.allocateDirect((RINGS + 1) * SEGMENTS * 12)
            .order(ByteOrder.nativeOrder())
        val indices = ByteBuffer.allocateDirect(SPHERE_INDICES * 2).order(ByteOrder.nativeOrder())
        for (j in 0..RINGS) {
            val lat = PI * (j.toDouble() / RINGS - .5)
            for (i in 0 until SEGMENTS) {
                val lon = 2 * PI * i / SEGMENTS
                positions.putFloat((cos(lat) * cos(lon)).toFloat())
                    .putFloat(sin(lat).toFloat())
                    .putFloat((cos(lat) * sin(lon)).toFloat())
                if (j == 0) continue
                val a = j * SEGMENTS + i
                val b = j * SEGMENTS + (i + 1) % SEGMENTS
                indices.putShort(a.toShort()).putShort(b.toShort()).putShort((a - SEGMENTS).toShort())
                indices.putShort(b.toShort()).putShort((b - SEGMENTS).toShort())
                    .putShort((a - SEGMENTS).toShort())
            }
        }
        positions.flip()
        indices.flip()
        upload(GL.GL_ARRAY_BUFFER, buffers[2], positions, GL.GL_STATIC_DRAW)
        attribute(0, 3, 12, 0)
        attribute(1, 3, 12, 0)
        upload(GL.GL_ELEMENT_ARRAY_BUFFER, buffers[3], indices, GL.GL_STATIC_DRAW)
    }

    private fun attribute(slot: Int, size: Int, stride: Int, offset: Int) {
        GL.glEnableVertexAttribArray(slot)
        GL.glVertexAttribPointer(slot, size, GL.GL_FLOAT, false, stride, offset)
    }

    private fun upload(target: Int, name: Int, data: ByteBuffer, usage: Int = GL.GL_STREAM_DRAW) {
        GL.glBindBuffer(target, name)
        GL.glBufferData(target, data.remaining(), data, usage)
    }

    private fun checkGl(stage: String) {
        val error = GL.glGetError()
        check(error == GL.GL_NO_ERROR) { "GLES error 0x${error.toString(16)} during $stage" }
    }

    private fun program(assets: AssetManager, vertex: String, fragment: String): Int {
        val program = GL.glCreateProgram()
        fun attach(type: Int, name: String) {
            val shader = GL.glCreateShader(type)
            GL.glShaderSource(shader, assets.open("shaders/$name").bufferedReader().use { it.readText() })
            GL.glCompileShader(shader)
            val status = IntArray(1)
            GL.glGetShaderiv(shader, GL.GL_COMPILE_STATUS, status, 0)
            check(status[0] == GL.GL_TRUE) { "$name ${GL.glGetShaderInfoLog(shader)}" }
            GL.glAttachShader(program, shader)
            GL.glDeleteShader(shader)
        }
        attach(GL.GL_VERTEX_SHADER, vertex)
        attach(GL.GL_FRAGMENT_SHADER, fragment)
        GL.glLinkProgram(program)
        val status = IntArray(1)
        GL.glGetProgramiv(program, GL.GL_LINK_STATUS, status, 0)
        check(status[0] == GL.GL_TRUE) { "$vertex $fragment ${GL.glGetProgramInfoLog(program)}" }
        return program
    }

    private companion object {
        const val SEGMENTS = 16
        const val RINGS = 10
        const val SPHERE_INDICES = RINGS * SEGMENTS * 6
    }
}
