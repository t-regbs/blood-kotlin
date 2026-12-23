package com.timilehinaregbesola.blood.miniflux

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel

internal data class FluxUiState(
    val replay: Replay,
    val fullscreen: Boolean,
    val stopAt: Int,
    val paused: Boolean = false,
    val motion: Boolean = false,
    val fault: String? = null,
    val restartId: Int = 0,
)

internal sealed interface FluxEvent {
    data class Play(val replay: Replay) : FluxEvent
    data object TogglePause : FluxEvent
    data object ToggleMotion : FluxEvent
    data object Touch : FluxEvent
    data object Fullscreen : FluxEvent
    data object ShowControls : FluxEvent
    data object ReachedTick : FluxEvent
    data class Failed(val message: String) : FluxEvent
    data object Retry : FluxEvent
}

internal class FluxViewModel(args: SavedStateHandle) : ViewModel() {
    var state by mutableStateOf(
        FluxUiState(
            replay = when (args.get<String>("replay")) {
                "pull" -> Replay.PULL
                "flick" -> Replay.FLICK
                "splash" -> Replay.SPLASH
                "idle" -> Replay.IDLE
                else -> Replay.LIVE
            },
            fullscreen = args.get<Boolean>("clean") == true,
            stopAt = (args.get<Int>("tick") ?: -1).coerceIn(-1, 10_000),
        )
    )
        private set

    fun onEvent(event: FluxEvent) {
        state = with(state) {
            when (event) {
                is FluxEvent.Play -> copy(
                    replay = event.replay,
                    motion = event.replay == Replay.LIVE && motion,
                    paused = false,
                    stopAt = -1,
                    restartId = restartId + 1,
                )
                FluxEvent.TogglePause -> copy(paused = !paused)
                FluxEvent.ToggleMotion -> if (motion) copy(motion = false) else live().copy(motion = true)
                FluxEvent.Touch -> live()
                FluxEvent.Fullscreen -> copy(fullscreen = true)
                FluxEvent.ShowControls -> copy(fullscreen = false)
                FluxEvent.ReachedTick -> if (stopAt >= 0) copy(paused = true, stopAt = -1) else this
                is FluxEvent.Failed -> copy(fault = event.message)
                FluxEvent.Retry -> copy(fault = null)
            }
        }
    }

    private fun FluxUiState.live() = copy(replay = Replay.LIVE, paused = false, stopAt = -1)
}
