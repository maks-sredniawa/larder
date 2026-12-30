package com.maksforge.larder.ui.viewer

import android.content.Context
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.maksforge.larder.MainApplication
import com.maksforge.larder.media.ServerFileSource
import com.maksforge.larder.media.Trouble
import com.maksforge.larder.media.alwaysHasPicture
import com.maksforge.larder.media.troubleOf
import com.maksforge.larder.server.PairedServer
import com.maksforge.larder.server.Servers
import com.maksforge.larder.ui.common.OpenedFile
import com.maksforge.larder.ui.common.costsMobileData
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlayerUiState(
    val server: PairedServer? = null,
    /** Large, on mobile data, and not agreed to yet: nothing is fetched. */
    val asksFirst: Boolean = false,
    /** Null until the file says, which is after the first part of it has arrived. */
    val hasPicture: Boolean? = null,
    val aspectRatio: Float = 0f,
    val pictureDrawn: Boolean = false,
    /** The video plays, but this phone cannot decode its sound. */
    val soundMissing: Boolean = false,
    /** It would play if it had something to play. */
    val wantsToPlay: Boolean = false,
    val playing: Boolean = false,
    val waiting: Boolean = false,
    val started: Boolean = false,
    val ended: Boolean = false,
    val positionMs: Long = 0,
    val loadedMs: Long = 0,
    val durationMs: Long = 0,
    val trouble: Trouble? = null,
)

/** Holds the player, so turning the phone does not start the file again. */
@OptIn(UnstableApi::class)
class PlayerViewModel(
    private val context: Context,
    private val servers: Servers,
    private val file: OpenedFile,
    /** Where it was when Android ended the app, or null when the user has just opened it. */
    private val leftAt: Long?,
) : ViewModel() {
    private val _state =
        MutableStateFlow(PlayerUiState(asksFirst = context.costsMobileData(file.entry.size, file.serverId)))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _player = MutableStateFlow<ExoPlayer?>(null)
    val player: StateFlow<ExoPlayer?> = _player.asStateFlow()

    init {
        viewModelScope.launch {
            val server =
                servers.book.servers
                    .first()
                    .firstOrNull { it.id == file.serverId }
            _state.update { it.copy(server = server) }
        }
        if (!_state.value.asksFirst) open()
    }

    fun playAnyway() {
        _state.update { it.copy(asksFirst = false) }
        open(play = true)
    }

    private fun open(play: Boolean = leftAt == null) {
        _state.update { it.copy(waiting = true, wantsToPlay = play) }
        viewModelScope.launch {
            val api = servers.connect(file.serverId)
            if (api == null) {
                _state.update { it.copy(trouble = Trouble.Unpaired) }
                return@launch
            }
            val source =
                ProgressiveMediaSource
                    .Factory(ServerFileSource.Factory(api, file.path, file.entry.size))
                    .setLoadErrorHandlingPolicy(OnlyLostConnections())
                    .createMediaSource(MediaItem.fromUri("larder:file"))
            val sound = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).build()
            val player =
                ExoPlayer
                    .Builder(context)
                    .setAudioAttributes(sound, true)
                    .setHandleAudioBecomingNoisy(true)
                    .setSeekBackIncrementMs(SKIP_MS)
                    .setSeekForwardIncrementMs(SKIP_MS)
                    .build()
            player.addListener(Watcher(player))
            player.setMediaSource(source, leftAt ?: 0)
            player.prepare()
            player.playWhenReady = play
            _player.value = player
            while (true) {
                delay(TICK_MS)
                if (player.isPlaying || player.isLoading) report(player)
            }
        }
    }

    fun playOrPause() {
        val player = _player.value ?: return
        when {
            _state.value.ended -> {
                player.seekTo(0)
                player.play()
            }
            player.playWhenReady -> player.pause()
            else -> player.play()
        }
    }

    fun pause() {
        _player.value?.pause()
    }

    fun skipBack() {
        _player.value?.seekBack()
    }

    fun skipForward() {
        _player.value?.seekForward()
    }

    fun seekTo(positionMs: Long) {
        _player.value?.seekTo(positionMs)
    }

    /** Carries on from the second it stopped at, paused if it was paused. */
    fun retry() {
        val player = _player.value
        _state.update { it.copy(trouble = null) }
        if (player == null) {
            open()
        } else {
            player.prepare()
        }
    }

    override fun onCleared() {
        _player.value?.release()
    }

    private fun report(player: Player) =
        _state.update {
            it.copy(
                wantsToPlay = player.playWhenReady,
                playing = player.isPlaying,
                waiting = player.playbackState == Player.STATE_BUFFERING,
                started = it.started || player.playbackState == Player.STATE_READY,
                ended = player.playbackState == Player.STATE_ENDED,
                positionMs = player.currentPosition,
                loadedMs = player.bufferedPosition,
                durationMs = player.duration.coerceAtLeast(0),
            )
        }

    private inner class Watcher(
        private val player: Player,
    ) : Player.Listener {
        override fun onEvents(
            player: Player,
            events: Player.Events,
        ) {
            report(player)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.height == 0) return
            val ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            _state.update { it.copy(aspectRatio = ratio) }
        }

        /** Without a decoder for the picture the player would go on with the sound alone and report nothing. */
        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.isEmpty) return
            val picture = tracks.containsType(C.TRACK_TYPE_VIDEO) || alwaysHasPicture(file.entry.name)
            val pictureDecodes = tracks.isTypeSupported(C.TRACK_TYPE_VIDEO, true)
            val soundDecodes = tracks.isTypeSupported(C.TRACK_TYPE_AUDIO, true)
            _state.update {
                it.copy(
                    hasPicture = picture,
                    aspectRatio = shapeOf(tracks) ?: it.aspectRatio,
                    soundMissing =
                        isSoundMissing(
                            pictureDecodes = picture && pictureDecodes,
                            hasSound = tracks.containsType(C.TRACK_TYPE_AUDIO),
                            soundDecodes = soundDecodes,
                        ),
                )
            }
            if (!(if (picture) pictureDecodes else soundDecodes)) {
                player.stop()
                _state.update { it.copy(trouble = Trouble.Unsupported) }
            }
        }

        override fun onRenderedFirstFrame() {
            _state.update { it.copy(pictureDrawn = true) }
        }

        override fun onPlayerError(error: PlaybackException) {
            _state.update { it.copy(trouble = troubleOf(error)) }
        }
    }

    /** Known before the first frame, so the picture does not appear in one shape and jump to another. */
    private fun shapeOf(tracks: Tracks): Float? {
        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }?.getTrackFormat(0) ?: return null
        if (video.width <= 0 || video.height <= 0) return null
        val ratio = video.width * video.pixelWidthHeightRatio / video.height
        return if (video.rotationDegrees % 180 == 0) ratio else 1 / ratio
    }

    /** The server's "no" and an unreachable server are answers already; only a broken read is worth repeating. */
    private class OnlyLostConnections : DefaultLoadErrorHandlingPolicy() {
        override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
            when (troubleOf(info.exception)) {
                is Trouble.Other -> super.getRetryDelayMsFor(info)
                else -> C.TIME_UNSET
            }
    }

    companion object {
        private const val SKIP_MS = 10_000L
        private const val TICK_MS = 250L

        fun factory(
            file: OpenedFile,
            leftAt: Long?,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    val app = this[APPLICATION_KEY] as MainApplication
                    PlayerViewModel(app, app.container.servers, file, leftAt)
                }
            }
    }
}

internal fun isSoundMissing(
    pictureDecodes: Boolean,
    hasSound: Boolean,
    soundDecodes: Boolean,
) = pictureDecodes && hasSound && !soundDecodes
