package com.timilehinaregbesola.blood.miniflux

import android.content.Context
import android.content.Intent
import android.opengl.GLSurfaceView
import android.os.Trace
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot
import kotlin.math.min

internal class FluxSurface(context: Context, intent: Intent) :
    GLSurfaceView(context), Choreographer.FrameCallback {

    private val looping = intent.getBooleanExtra("benchmark", false)
    var measuring by mutableStateOf(looping)
        private set
    var replay by mutableStateOf(
        if (looping) Replay.PULL else when (intent.getStringExtra("replay")) {
            "pull" -> Replay.PULL
            "flick" -> Replay.FLICK
            "splash" -> Replay.SPLASH
            "idle" -> Replay.IDLE
            else -> Replay.LIVE
        }
    )
        private set
    var paused by mutableStateOf(false)
        private set
    var fault by mutableStateOf<String?>(null)
        private set
    var motion by mutableStateOf(false)
        private set

    private var resumed = false
    private val clock = Choreographer.getInstance()
    private var nextFrame = 0L
    private val controls = MotionControls(
        context, { display?.rotation ?: Surface.ROTATION_0 }, { input(Gesture(Action.SHAKE)) }
    )
    val supportsMotion get() = controls.available
    private val glLoop = FrameLoop(intent.getIntExtra("tick", -1).coerceIn(-1, 10_000))
    private var viewport = Viewport(1, 1)
    private var finger = MotionEvent.INVALID_POINTER_ID
    private var lastTime = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var travel = 0f

    init {
        contentDescription = "Liquid Blood. Drag to pull a thread or tap to scatter."
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 0, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(glLoop)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        schedule()
    }

    override fun onPause() {
        resumed = false
        schedule()
        cancelGrip()
        onGlThread { it.resetTime() }
        super.onPause()
    }

    private fun schedule() {
        clock.removeFrameCallback(this)
        val playing = resumed && !paused && fault == null
        controls.enable(motion && playing)
        if (playing) {
            nextFrame = 0
            clock.postFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (frameTimeNanos + 500_000L >= nextFrame) {
            // GLSurfaceView coalesces repeated requests while a frame is being produced.
            requestRender()
            if (frameTimeNanos - nextFrame > 16_666_667L) nextFrame = frameTimeNanos
            nextFrame += 16_666_667L
        }
        clock.postFrameCallback(this)
    }

    fun togglePause() {
        paused = !paused
        cancelGrip()
        val requestedPause = paused
        onGlThread { it.setPaused(requestedPause) }
        schedule()
    }

    fun toggleMotion() {
        motion = !motion
        if (motion) live()
        schedule()
    }

    fun restart(mode: Replay) {
        cancelGrip()
        paused = false
        replay = mode
        if (mode != Replay.LIVE) motion = false
        onGlThread { it.restart(mode) }
        schedule()
    }

    fun endBenchmark() {
        if (!measuring) return
        measuring = false
        keepScreenOn = false
        restart(Replay.LIVE)
    }

    private fun live() {
        replay = Replay.LIVE
        onGlThread { it.live() }
        if (paused) {
            paused = false
            schedule()
        }
    }

    private fun onGlThread(action: (FrameLoop) -> Unit) = queueEvent { action(glLoop) }

    private fun input(gesture: Gesture) = onGlThread { it.enqueue(gesture) }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cancelGrip()
        viewport = Viewport(maxOf(1, w), maxOf(1, h))
    }

    private fun cancelGrip() {
        if (finger != MotionEvent.INVALID_POINTER_ID) {
            finger = MotionEvent.INVALID_POINTER_ID
            input(Gesture(Action.CANCEL))
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (measuring) return true
        if (fault != null) return false
        if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
            cancelGrip()
            return true
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            live()
            finger = event.getPointerId(0)
            travel = 0f
        }
        val i = event.findPointerIndex(finger)
        if (i < 0) return false
        val x = viewport.worldX(event.getX(i), event.getY(i))
        val y = viewport.worldY(event.getX(i), event.getY(i))
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> input(Gesture(Action.DOWN, x, y))
            MotionEvent.ACTION_MOVE -> {
                val dt = maxOf(1, event.eventTime - lastTime) * .06f
                val dx = x - lastX
                val dy = y - lastY
                travel += hypot(dx, dy)
                input(Gesture(Action.MOVE, x, y,
                    (dx / dt).coerceIn(-4f, 4f), (dy / dt).coerceIn(-4f, 4f)))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.actionIndex != i) return true
                val tap = event.eventTime - event.downTime < 235 && travel < 3f
                input(Gesture(if (tap) Action.TAP else Action.UP, x, y))
                finger = MotionEvent.INVALID_POINTER_ID
                if (tap) performClick()
            }
            else -> return true
        }
        lastX = x
        lastY = y
        lastTime = event.eventTime
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private inner class FrameLoop(private var stopAt: Int) : Renderer {
        private val frame by lazy(LazyThreadSafetyMode.NONE) { FluxFrame() }
        private var renderer: LiquidRenderer? = null
        private var view = Viewport(1, 1)
        private var mode = replay
        private var reset = true
        private var upload = false
        private var previous = 0L
        private var debt = 0.0
        private val events = ArrayDeque<Gesture>()
        private var benchmark = looping
        private var elapsed = 0L
        private var interval = 0L
        private var dropped = 0L
        private var simulated = 0
        private var solverTime = 0L
        private var meshTime = 0L
        private var uploadTime = 0L
        private var drawTime = 0L
        private var frames = 0
        private var frozen = false
        private var failed = false

        fun resetTime() {
            previous = 0
            debt = 0.0
        }

        fun setPaused(value: Boolean) {
            frozen = value
            resetTime()
        }

        fun live() {
            benchmark = false
            mode = Replay.LIVE
            if (frozen) resetTime()
            frozen = false
            stopAt = -1
        }

        fun restart(selected: Replay) {
            live()
            events.clear()
            mode = selected
            reset = true
            resetTime()
        }

        fun enqueue(input: Gesture) {
            if (input.action == Action.MOVE && events.lastOrNull()?.action == Action.MOVE) {
                events.removeLast()
            }
            if (input.action == Action.CANCEL) events.clear()
            events.addLast(input)
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) = guarded {
            renderer = LiquidRenderer(context.assets)
            upload = true
            resetTime()
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) = guarded {
            view = Viewport(maxOf(1, width), maxOf(1, height))
            renderer?.resize(view)
        }

        override fun onDrawFrame(gl: GL10?) = guarded {
            val gpu = renderer ?: return@guarded
            if (!failed && !frozen && (!paused || reset)) {
                val now = System.nanoTime()
                val delta = if (previous == 0L) 0L else now - previous
                previous = now
                if (benchmark) {
                    elapsed += delta
                    val current = elapsed / 4_000_000_000L
                    if (current != interval) {
                        interval = current
                        mode = when (current % 3) {
                            0L -> Replay.PULL
                            1L -> Replay.FLICK
                            else -> Replay.SPLASH
                        }
                        val activeMode = mode
                        post { if (measuring) replay = activeMode }
                        reset = true
                        debt = 0.0
                        if (simulated > 0 && frames > 0) {
                            Log.i(TAG, "Interval $interval frames=$frames updates=$simulated dropped=$dropped " +
                                "mean_us solver=${solverTime / simulated / 1000} mesh=${meshTime / simulated / 1000} " +
                                "upload=${uploadTime / simulated / 1000} draw_submit=${drawTime / frames / 1000}")
                        }
                        frames = 0
                        simulated = 0
                        solverTime = 0
                        meshTime = 0
                        uploadTime = 0
                        drawTime = 0
                    }
                }
                if (delta > 50_000_000L) dropped += (delta - 50_000_000L) / 16_666_667L
                val rate = if (frame.tick < 111) .74 else 1.0
                debt += min(delta, 50_000_000L) * rate * 60.0 / 1e9
                val ticks = when {
                    reset -> 0
                    stopAt >= 0 -> min(3, stopAt - frame.tick)
                    else -> debt.toInt().coerceIn(0, 3)
                }
                if (stopAt < 0) debt -= ticks
                if (reset || ticks > 0 || events.isNotEmpty()) {
                    val x = controls.x
                    val y = controls.y
                    Trace.beginSection("Flux.advanceFrame")
                    try {
                        frame.advance(ticks, mode, reset, events.removeFirstOrNull(),
                            view.vectorX(x, y), view.vectorY(x, y))
                    } catch (e: Exception) {
                        gpu.drawUploadedMesh()
                        throw e
                    } finally {
                        Trace.endSection()
                    }
                    if (reset || frame.tick == stopAt) {
                        Log.i(TAG, "$mode tick=${frame.tick} vertices=${frame.vertexCount} " +
                            "indices=${frame.indexCount} beads=${frame.beadCount}")
                    }
                    if (benchmark) {
                        simulated++
                        solverTime += frame.solverNanos
                        meshTime += frame.meshNanos
                    }
                    reset = false
                    upload = true
                    if (frame.tick == stopAt) {
                        frozen = true
                        stopAt = -1
                        resetTime()
                        post { paused = true; schedule() }
                    }
                }
            }
            if (upload && !failed) {
                val start = if (benchmark) System.nanoTime() else 0L
                Trace.beginSection("Flux.upload")
                try {
                    gpu.upload(frame)
                    upload = false
                } finally {
                    Trace.endSection()
                }
                if (benchmark) uploadTime += System.nanoTime() - start
            }
            val start = if (benchmark) System.nanoTime() else 0L
            Trace.beginSection("Flux.draw")
            try {
                gpu.drawUploadedMesh()
            } finally {
                Trace.endSection()
            }
            if (benchmark) {
                drawTime += System.nanoTime() - start
                frames++
            }
        }

        private inline fun guarded(block: () -> Unit) {
            try {
                block()
            } catch (e: Exception) {
                report(e)
            } catch (e: LinkageError) {
                report(e)
            }
        }

        private fun report(e: Throwable) {
            if (failed) return
            failed = true
            Log.e(TAG, "Frame failed", e)
            post {
                fault = e.message ?: e.javaClass.simpleName
                schedule()
            }
        }
    }
}
