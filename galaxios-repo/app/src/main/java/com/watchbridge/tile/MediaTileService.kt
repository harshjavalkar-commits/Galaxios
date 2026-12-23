package com.watchbridge.tile

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.wear.protolayout.DeviceParametersBuilders.DeviceParameters
import androidx.wear.protolayout.LayoutElementBuilders.LayoutElement
import com.watchbridge.R
import com.watchbridge.ams.AmsConstants
import com.watchbridge.ams.AmsMediaManager
import com.watchbridge.service.WatchBridgeService
import com.watchbridge.ui.MediaActivity
import kotlin.math.roundToInt

/**
 * What the iPhone is playing, with previous / play / next and the volume (the bezel only works
 * in the full player; tiles only take taps).
 */
class MediaTileService : GlanceTile() {
    companion object {
        private const val PREVIOUS = "previous"
        private const val PLAY_PAUSE = "play_pause"
        private const val NEXT = "next"
        private const val VOLUME_DOWN = "volume_down"
        private const val VOLUME_UP = "volume_up"

        /** iOS changes the volume in 16 steps. */
        private const val VOLUME_STEP = 1f / 16

        /** Ask the system to re-render the tile, e.g. when the track or play state changes. */
        fun requestUpdate(context: Context) = updateTile<MediaTileService>(context)
    }

    override val icons = listOf(
        R.drawable.ic_play, R.drawable.ic_pause, R.drawable.ic_skip_previous, R.drawable.ic_skip_next,
        R.drawable.ic_volume_down, R.drawable.ic_volume_up, R.drawable.ic_music_note
    )

    override fun content(device: DeviceParameters, tapped: String): LayoutElement {
        val media = WatchBridgeService.mediaManager
        var state = media?.state?.value ?: AmsMediaManager.MediaState()

        // Nothing known yet: ask the phone again (iOS only sends changes); the tile is
        // refreshed when the answer arrives
        if (state.available && !state.hasPlayer) media?.refresh()

        // Shows the new state right away; iOS confirms it a moment later
        when (tapped) {
            PREVIOUS -> media?.previousTrack()
            NEXT -> media?.nextTrack()
            PLAY_PAUSE -> {
                media?.togglePlayPause()
                state = state.copy(isPlaying = !state.isPlaying)
            }
            VOLUME_DOWN -> {
                media?.volumeDown()
                state = state.copy(volume = state.volume?.let { (it - VOLUME_STEP).coerceAtLeast(0f) })
            }
            VOLUME_UP -> {
                media?.volumeUp()
                state = state.copy(volume = state.volume?.let { (it + VOLUME_STEP).coerceAtMost(1f) })
            }
        }
        val player = open(MediaActivity::class.java, "open")
        return if (state.hasPlayer) controls(state, player) else column(
            icon(R.drawable.ic_music_note, 34f, PINK), space(5f),
            text(if (state.available) "Not Playing" else "Not Connected", 19f, bold = true),
            text(if (state.available) "Start something on your iPhone" else "Open Galaxios to connect", 13f, GRAY, lines = 2),
            click = player
        )
    }

    private fun controls(
        state: AmsMediaManager.MediaState, player: androidx.wear.protolayout.ModifiersBuilders.Clickable
    ): LayoutElement {
        // Until iOS says which commands the player supports, offer them all
        fun supported(command: Byte) = state.supportedCommands.isEmpty() || state.supports(command)
        fun button(id: String, @DrawableRes icon: Int, label: String, size: Float, command: Byte?) = circle(
            icon(icon, size * 0.5f, if (command == null || supported(command)) WHITE else GRAY),
            size, PLATTER, reload(id), label
        )
        return column(
            column(
                text(state.title.ifEmpty { state.playerName }, 16f, bold = true),
                text(state.artist.ifEmpty { if (state.title.isEmpty()) " " else state.playerName }, 13f, GRAY),
                click = player
            ),
            space(8f),
            row(
                button(PREVIOUS, R.drawable.ic_skip_previous, "Previous", 44f, AmsConstants.COMMAND_PREVIOUS_TRACK),
                space(7f),
                button(
                    PLAY_PAUSE, if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    if (state.isPlaying) "Pause" else "Play", 58f, null
                ),
                space(7f),
                button(NEXT, R.drawable.ic_skip_next, "Next", 44f, AmsConstants.COMMAND_NEXT_TRACK)
            ),
            space(7f),
            row(
                button(VOLUME_DOWN, R.drawable.ic_volume_down, "Volume down", 34f, AmsConstants.COMMAND_VOLUME_DOWN),
                space(8f), text(state.volume?.let { "${(it * 100).roundToInt()}%" } ?: "Vol", 13f, GRAY), space(8f),
                button(VOLUME_UP, R.drawable.ic_volume_up, "Volume up", 34f, AmsConstants.COMMAND_VOLUME_UP)
            )
        )
    }
}
