package com.timiaregbesola.blood.miniflux

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.Choreographer
import android.view.MotionEvent
import android.view.Surface
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.hypot
import kotlin.math.min

internal class FluxSurface(
    context: Context,
    initial: FluxUiState,
    private val onEvent: (FluxEvent) -> Unit,
) : GLSurfaceView(context), Choreographer.FrameCallback {

    private var state = initial
    private var resumed = false
    private val clock = Choreographer.getInstance()
    private var nextFrame = 0L
    private val controls = MotionControls(
        context, { display?.rotation ?: Surface.ROTATION_0 }, { input(Gesture(Action.SHAKE)) }
    )
    val supportsMotion get() = controls.available
    private val glLoop = FrameLoop(initial)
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
        queueEvent { glLoop.resetTime() }
        super.onPause()
    }

    private fun schedule() {
        clock.removeFrameCallback(this)
        val playing = resumed && !state.paused && state.fault == null
        controls.enable(state.motion && playing)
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

    fun render(next: FluxUiState) {
        val previous = state
        if (next == previous) return
        state = next
        when {
            next.restartId != previous.restartId -> {
                cancelGrip()
                queueEvent { glLoop.restart(next.replay) }
            }
            next.paused && !previous.paused -> {
                cancelGrip()
                queueEvent { glLoop.setPaused(true) }
            }
            next.replay == Replay.LIVE && (previous.replay != Replay.LIVE || next.stopAt != previous.stopAt) ->
                queueEvent { glLoop.live() }
            !next.paused && previous.paused -> queueEvent { glLoop.setPaused(false) }
        }
        schedule()
    }

    private fun input(gesture: Gesture) = queueEvent { glLoop.enqueue(gesture) }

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
        if (state.fault != null) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> {
                cancelGrip()
                return true
            }
            MotionEvent.ACTION_DOWN -> {
                onEvent(FluxEvent.Touch)
                finger = event.getPointerId(0)
                travel = 0f
            }
        }
        val pointer = event.findPointerIndex(finger)
        val tracking = pointer >= 0
        if (tracking) trackPointer(event, pointer)
        return tracking
    }

    private fun trackPointer(event: MotionEvent, pointer: Int) {
        val screenX = event.getX(pointer)
        val screenY = event.getY(pointer)
        val x = viewport.worldX(screenX, screenY)
        val y = viewport.worldY(screenX, screenY)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> input(Gesture(Action.DOWN, x, y))
            MotionEvent.ACTION_MOVE -> {
                val dt = maxOf(1, event.eventTime - lastTime) * .06f
                val dx = x - lastX
                val dy = y - lastY
                travel += hypot(dx, dy)
                val vx = (dx / dt).coerceIn(-4f, 4f)
                val vy = (dy / dt).coerceIn(-4f, 4f)
                input(Gesture(Action.MOVE, x, y, vx, vy))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.actionIndex != pointer) return
                val tap = event.eventTime - event.downTime < 235 && travel < 3f
                input(Gesture(if (tap) Action.TAP else Action.UP, x, y))
                finger = MotionEvent.INVALID_POINTER_ID
                if (tap) performClick()
            }
            else -> return
        }
        lastX = x
        lastY = y
        lastTime = event.eventTime
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private inner class FrameLoop(initial: FluxUiState) : Renderer {
        private var stopAt = initial.stopAt
        private val frame by lazy(LazyThreadSafetyMode.NONE) { FluxFrame() }
        private var renderer: LiquidRenderer? = null
        private var view = Viewport(1, 1)
        private var mode = initial.replay
        private var reset = true
        private var upload = false
        private var previous = 0L
        private var debt = 0.0
        private val events = ArrayDeque<Gesture>()
        private var frozen = initial.paused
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

        override fun onDrawFrame(gl: GL10?) {
            val gpu = renderer ?: return
            if (!failed && (!frozen || reset)) guarded { advanceSimulation() }
            guarded {
                if (upload && !failed) {
                    gpu.upload(frame)
                    upload = false
                }
                gpu.drawUploadedMesh()
            }
        }

        private fun advanceSimulation() {
            val now = System.nanoTime()
            val delta = if (previous == 0L) 0L else now - previous
            previous = now
            val rate = if (frame.tick < 111) .74 else 1.0
            debt += min(delta, 50_000_000L) * rate * 60.0 / 1e9
            val ticks = when {
                reset -> 0
                stopAt >= 0 -> min(3, stopAt - frame.tick)
                else -> debt.toInt().coerceIn(0, 3)
            }
            if (stopAt < 0) debt -= ticks
            if (!reset && ticks <= 0 && events.isEmpty()) return

            val x = controls.x
            val y = controls.y
            frame.advance(
                ticks, mode, reset, events.removeFirstOrNull(),
                view.vectorX(x, y), view.vectorY(x, y),
            )
            if (reset || frame.tick == stopAt) {
                Log.i(
                    TAG,
                    "$mode tick=${frame.tick} vertices=${frame.vertexCount} " +
                        "indices=${frame.indexCount} beads=${frame.beadCount}",
                )
            }
            reset = false
            upload = true
            if (frame.tick == stopAt) {
                frozen = true
                stopAt = -1
                resetTime()
                post { onEvent(FluxEvent.ReachedTick) }
            }
        }

        // A native or renderer failure must reach the retry UI without terminating the GL thread.
        @Suppress("TooGenericExceptionCaught")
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
            post { onEvent(FluxEvent.Failed(e.message ?: e.javaClass.simpleName)) }
        }
    }
}
